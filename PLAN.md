# Postvak — Runner Design (PLAN)

Stateless Clojure service that classifies Fastmail email with a small local LLM
and writes category labels back via JMAP. **No local database — Fastmail holds
all state.** This doc is the runner's source of truth; model/eval work lives in
`~/server/fastmail-classifier/` (`PLAN.md`, `RESULTS.md`, `rules_hybrid.txt`).

## Locked inputs (from the model bake-off)

- **Model**: `granite3.1-dense:2b`, `RULES_HYBRID` 0-shot — 84% category, ~6s/email.
  Prompt file `rules_hybrid.txt` (sha256 `cc989182`). Category-only; action axis dropped.
- **Output contract**: `{"category": "...", "confidence": "high|low"}` — JSON only.
- **Categories (7)**: `Promo · Newsletter · Purchase · Notices · Work · Personal · Other`.
- **Inference**: **llama.cpp `llama-server`** (OpenAI-compatible), CPU-only VPS (bound
  `127.0.0.1:11434`). Left Ollama on ethics/licensing grounds — runtime proved
  quality- and speed-neutral. Build + model are pinned in `~/server/llama-server/`
  (see its `README.md` for the decision, bake-off numbers, and the GGUF choice).
- **Model file**: granite-3.1-2b-instruct **Q4_K_M** GGUF (bartowski), pinned by sha256 `774269c8…`
  (switched from Q6_K 2026-07-01 — favours Personal recall + speed over 3pt category; see `~/server/llama-server/README.md`).

## Data model — state lives in Fastmail

**Labels (editable, user-facing):**
- `AI_<Category>` — the prediction; exactly one per email.
- `AI_Unsure` — applied iff `confidence = "low"`.

**Keywords (machine bookkeeping):**
- `ai_labeler_v<n>` — **gate + version in one**. An email is "processed by the current
  version" iff it carries `ai_labeler_v<n>`. A version bump → old mail lacks the new keyword
  → **full re-run on bump** (accepted trade-off for one keyword instead of two).
- `ai_category_<cat>` — immutable mirror of the *original* prediction; the **correction
  signal**. Diffing the editable `AI_<Category>` label against this keyword reveals user
  corrections → future tuning data (e.g. the gemma-retry).

**Dropped**: `ai_labeled` (redundant — the version keyword is the gate).

**Consequence**: the work-queue query is the simple `inMailbox(scope) AND
notKeyword(ai_labeler_v<n>)`. The per-email write sets `ai_labeler_v<n>` +
`ai_category_<cat>` together with the labels.

## Behavior model

**Core op** (idempotent, resumable, stateless):
1. `Email/query` — unprocessed mail in scope (`notKeyword:"ai_labeler_v<n>"`).
2. `Email/get` — fetch features for each.
3. classify → `{category, confidence}`.
4. one `Email/set` per email — add `AI_<Category>` (+ `AI_Unsure` if low) + the
   `ai_labeler_v<n>` and `ai_category_<cat>` keywords, **together**. If the set fails,
   nothing lands and the email is retried next pass.

**Two loops = same op, different scope + cadence:**
- **Fast lane** — inbox / recent, frequent poll.
- **Slow lane** — full backlog, throttled, no hurry.
- Both share one Ollama → slow lane yields to fast lane.

**Trigger**: polling (not JMAP push). Push is a later optimization.

**Posture**: additive labels only — mail stays in Inbox, nothing moved or deleted.
Suggest-only.

**Error handling** (falls out of idempotency — little to build):
- *Transient* (network, 5xx, rate-limit, LLM down, per-item `notUpdated` transient):
  skip, leave unprocessed, retried next pass. No queue.
- *Permanent* (auth/token expired, `invalidArguments`, malformed): **fail loud** —
  log at error, stop the run/batch. Do not retry.
- `Email/set` reports success per id → handle each email's write independently.

## Observability

- **Structured log line per run**: scope, fetched, per-category counts, unsure count,
  errors by type, duration. (Logs are outputs, not state.)
- **Labels are queryable truth** — counts per category / `AI_Unsure` live on the server.
- **Dev**: `tap>` + Portal for live inspection of classifications.

## Application skeleton (Clojure)

**Namespaces** (one responsibility each):
- `postvak.config` — token, endpoints, intervals, scope.
- `postvak.jmap` — raw JMAP HTTP+JSON: session, `Email/query`, `Email/get`, `Email/set`.
- `postvak.ollama` — call the model, return raw completion. **Now talks to
  llama-server (`/v1/chat/completions`); rename to `postvak.llm` recommended
  (classify aliases it `:as llm`). Exact swap in `~/server/llama-server/README.md`.**
- `postvak.classify` — build the prompt (loads `rules_hybrid.txt`), parse + validate `{category, confidence}`.
- `postvak.labels` — category → mailbox-id resolution, build the `Email/set` payload.
- `postvak.worker` — the poll loop (core op); fast + slow lanes.
- `postvak.main` — wire it up, start the lanes.

**Tooling / library decisions:**
- Build: `deps.edn` (tools.deps).
- Editor/REPL: IntelliJ + Cursive.
- HTTP: `clj-http`.
- JSON: `cheshire` (most used; `jsonista` if we ever want Jackson speed).
- Concurrency: **plain threads + `Thread/sleep`** to start (most visible). core.async only
  if the lanes need real channel coordination / backpressure on the shared Ollama.
- Lifecycle: **hand-rolled `start!`/`stop!`** first (an atom holding stop-fns) — feel the
  problem before adopting **Integrant**, which we swap in when the start/stop dance hurts
  (it pays off for REPL `(reset)`).

**Bias**: fewest deps, least magic, most visible — learn the language, not a framework.

## Config / secrets

- Fastmail **read-write** API token.
  File `~/.fastmail-token`, mounted, uncommitted.
- JMAP session endpoint `https://api.fastmail.com/jmap/session`, Bearer token.
- llama-server endpoint `127.0.0.1:11434` (OpenAI-compatible `/v1/chat/completions`).

## Deployment

Docker on the hub (`~/server` consumes `postvak:latest`). The inference runtime is a
**standalone `llama-server` container** (image `llama-server:latest`), built + run from
`~/server/llama-server/` (Dockerfile + `fetch-model.sh` + `run.sh`) on host loopback
`127.0.0.1:11434` — deliberately **not** on the hub's internal Docker network; postvak
reaches it as a host service, same as the dev REPL. Model lives in
`~/server/llama-server/models/`, fetched by hash. (See `~/server/llama-server/README.md`;
container caps in `~/server/fastmail-classifier/PLAN.md`.)

## Open / next

- [x] Keyword scheme: `ai_labeler_v<n>` (gate+version) + `ai_category_<cat>` (mirror); `ai_labeled` dropped.
- [x] Inference runtime: **llama-server** (left Ollama on ethics); standalone in `~/server/llama-server/`.
- [x] Apply the llama-server HTTP swap; `postvak.ollama` → `postvak.llm` (done, pushed `5e434e0`).
- [ ] When postvak is containerized on the hub: bridge llama-server's `127.0.0.1`-only publish into
  the container (host-gateway / `host.docker.internal`) — host loopback only reaches it from the host today.
- [x] Re-run `rules_hybrid` through llama-server (full quant sweep, `~/server/fastmail-classifier/RESULTS.md`):
  Q6 82% / Q4 79% category (84% was Ollama-runtime, 2pt noise). **Pinned bartowski Q4_K_M** 2026-07-01 for +22pt
  Personal recall & speed over the 3pt category edge; revisit with a gemma2:2b retry after correcting live labels.
- [ ] Verify Fastmail account labels-vs-folders mode before relying on label UI.
- [ ] `AI_*` mailbox-id resolution + create-if-missing.
- [ ] Scaffold `deps.edn` + namespace skeleton, jack in from Cursive.
- [ ] Build `postvak.jmap` first, in the REPL, against real mail (read-only calls first).
