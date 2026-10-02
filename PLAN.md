# Postvak — Runner Design (PLAN)

Stateless Clojure service that classifies Fastmail email with an LLM (cloud, ZDR)
and writes category labels back via JMAP. **No local database — Fastmail holds
all state.** This doc is the runner's source of truth; model/eval work lives in
`eval/` (`PLAN.md`, `RESULTS.md`, the harness scripts and gold sets).

## Locked inputs (current production, 2026-10-02)

- **Model**: TypeSafe **Jev 1.13** (`typesafe/jev-1.13`) via OpenRouter's **decisions API**
  (`POST /api/alpha/decisions`). The rules prompt is sent as one Choice question in
  *criteria mode*: each category block becomes that option's criteria, intro + boundary
  rules the instructions (`classify/criteria-question`). Jev returns a float confidence;
  **< 0.6 → `"low"`** (→ `Unsure`). Eval set (v2): 96.6%, ~$0.00006/email, sub-second.
- **Switch back**: `LLM_BACKEND=chat` → `google/gemini-3.1-flash-lite` on `/api/v1/chat/completions`
  with a strict JSON schema (v2 eval set: 94.8%). Same prompt file, same output contract.
- **ZDR**: every request carries `provider: {zdr: true, data_collection: deny}`; OpenRouter
  refuses to route to a retaining provider (verified 2026-10-02 on the decisions endpoint).
- **Output contract**: `{"category": "...", "confidence": "high|low"}`.
- **Categories (6, v2 since 2026-10-02)**: `Feed · Purchase · Notice · Work · Personal · Other`.
  Feed = Promo + Newsletter + broadcast notices (terms updates, welcome series); Notice
  narrowed to mail about you or asking you to act. Prompt `resources/classifier_rules_v2.txt`.
  Why: see `eval/RESULTS.md` § "Backlog comparison and v2 categories".
- **Input**: the blob from `classify/blob` — from, domain, subject, preview, bulk, attachment.
  No body.

History: local granite on llama-server (to 2026-09), Gemini flash-lite on v1's seven
categories (2026-09-14 → 10-02). Details in `eval/RESULTS.md`.

## Data model — state lives in Fastmail

**Labels (editable, user-facing):**
- `<Category>` — the prediction; exactly one per email.
- `Unsure` — applied iff `confidence = "low"`.

**Keywords (machine bookkeeping):**
- `ai_labeler_v<n>` — **gate + version in one**. An email is "processed by the current
  version" iff it carries `ai_labeler_v<n>`. A version bump → old mail lacks the new keyword
  → **full re-run on bump** (accepted trade-off for one keyword instead of two).
- `ai_category_<cat>` — immutable mirror of the *original* prediction; the **correction
  signal**. Diffing the editable `<Category>` label against this keyword reveals user
  corrections → future tuning data (e.g. the gemma-retry).

- `ai_unsure` — immutable mirror of the `Unsure` label (added 2026-10-02). Lets review
  read back: keyword + label still on = unreviewed; label removed, category unchanged =
  **confirmed**; category label ≠ `ai_category_<cat>` = corrected.

**Dropped**: `ai_labeled` (redundant — the version keyword is the gate).

**Category-set change ≠ version bump.** Writes are additive, so a bump alone would stack
the new label next to the old one. The v1 → v2 switch instead strips the v1 labels and
`ai_category_*` / `ai_model_*` / `ai_labeler_v1` keywords from the inbox
(`eval/strip_v1_labels.py`), so the unchanged `ai_labeler_v1` gate re-queues everything.
No user corrections existed to lose (checked: 0 label≠keyword diffs in the inbox).
Model provenance: `ai_model_<model-id>` keyword per email.

**Consequence**: the work-queue query is the simple `inMailbox(scope) AND
notKeyword(ai_labeler_v<n>)`. The per-email write sets `ai_labeler_v<n>` +
`ai_category_<cat>` together with the labels.

## Behavior model

**Core op** (idempotent, resumable, stateless):
1. `Email/query` — unprocessed mail in scope (`notKeyword:"ai_labeler_v<n>"`).
2. `Email/get` — fetch features for each.
3. classify → `{category, confidence}`.
4. one `Email/set` per email — add `<Category>` (+ `Unsure` if low) + the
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
- **Labels are queryable truth** — counts per category / `Unsure` live on the server.
- **Dev**: `tap>` + Portal for live inspection of classifications.

## Application skeleton (Clojure)

**Namespaces** (one responsibility each):
- `postvak.config` — token, endpoints, intervals, scope.
- `postvak.jmap` — raw JMAP HTTP+JSON: session, `Email/query`, `Email/get`, `Email/set`.
- `postvak.ollama` — call the model, return raw completion. **Now talks to
  llama-server (`/v1/chat/completions`); rename to `postvak.llm` recommended
  (classify aliases it `:as llm`). Exact swap in `~/server/llama-server/README.md`.**
- `postvak.classify` — build the prompt (loads `rules_hybrid.txt`), parse + validate `{category, confidence}`.
- `postvak.labels` — pure category/label-name logic; **no mailbox ids, no context** (domain
  stays id-free). Mailbox-id resolution (`:by-name` in context) and the `Email/set` payload
  live in `postvak.jmap`.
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
- OpenRouter token: `~/.openrouter-token` (or `OPENROUTER_TOKEN`), mounted, uncommitted.
- Env: `LLM_BACKEND` (`decisions` | `chat`), `LLM_MODEL`, `LLM_BASE_URL` override the backend
  defaults in `config.clj`; `BATCH_SIZE` (10), `POLL_INTERVAL_MS` (30000), `BACKLOG_SINCE`
  (2025-01-01), `DRY_RUN` (true unless `"false"`).

## Deployment

Docker on the hub: `docker build -t postvak:latest .` here, then
`cd ~/server && docker compose up -d postvak`. The compose service sets `DRY_RUN=false`
and mounts the token files. Inference is OpenRouter; the old standalone llama-server
(`~/server/llama-server/`) is no longer in the production path.

## Cloud vs self-host — decided 2026-07-03: eval on cloud, decide on evidence

**Trust-set framing** (the deciding argument): the mail already lives plaintext at
Fastmail, transits Google (Gmail correspondents), and passes through Hetzner. Cloud
inference under ZDR + provider pinning barely grows that set:
- **Eval via OpenRouter** (its value = breadth: one key, every model). New parties:
  OpenRouter + the pinned providers — bounded to the test set, once, no-retain terms.
- **Production direct to Google** (Gemini API, OpenAI-compatible — same one-line swap
  as llama-server) *if* flash-lite wins: **zero net-new trust** vs today. No OpenRouter
  in the production path; also kills provider-routing variance (the cloud analogue of
  our sha256-pinned GGUF).

**Guardrails before the first request**: account-wide ZDR/no-training enforcement
(refuses non-compliant endpoints structurally; survives endpoint churn) + provider
allowlist; one-time $10 credit (raises `:free` limit 50 → 1000 req/day, permanent).
Endpoint policies are self-reported + churn — as verified 2026-07-03: Venice
(llama/qwen `:free`), W&B (granite-8b), Vertex EU (flash-lite) all no-train/no-retain;
`gpt-oss-120b:free` **trains** (OpenInference), `gemma-4:free` retains (AI Studio, 55d)
— both excluded; ZDR enforcement makes them unroutable anyway.

**Eval ladder** (same harness / test set / `rules_hybrid`, preview-only input first —
one variable at a time; runs in `~/server/fastmail-classifier/`):
1. `ibm-granite/granite-4.1-8b` (W&B, ~1¢/run) — isolates scale within our own family.
2. `meta-llama/llama-3.3-70b-instruct:free` (Venice) — the free ceiling. **Decision
   gate: if 70B doesn't clearly beat 81%/57%, the bottleneck is prompt/inputs, not the
   model → tune locally, stay local.**
3. `qwen/qwen3-next-80b-a3b-instruct:free` (Venice); `google/gemini-2.5-flash-lite`
   (Vertex EU, $0.10/M in) — the production-intent candidate.
4. Winner only: **+ full body** (deliberately reopens the preview-only input contract),
   then **+ few-shot** built from `ai_category_<cat>` correction diffs.
   Sanity-check the test set's Dutch/English mix before trusting cross-model deltas.
5. Once the body plumbing from rung 4 exists (JMAP `bodyValues` + HTML→text in the
   harness), two **granite-4.1-3b local** rows ride along free: **extended snippet**
   (~500–1000 chars stripped body — the better bet) and **full body**. The only
   stay-local improvement path besides prompt tuning. Expectations low: CPU prefill
   ≈ 1–2 min/email on full body, and small models get distracted by boilerplate.

**Fallout if cloud wins**: decommission llama-server (or keep as fallback at first);
adopt `response_format` JSON schema over prompt-begged JSON; Gemini key joins
config/secrets. **If local wins**: prompt-tune Work precision (33%), nothing changes.

## Open / next

(Runner built and live; the checklist below is the original build log, kept for history.)

- [x] Keyword scheme: `ai_labeler_v<n>` (gate+version) + `ai_category_<cat>` (mirror); `ai_labeled` dropped.
- [x] Inference runtime: **llama-server** (left Ollama on ethics); standalone in `~/server/llama-server/`.
- [x] Apply the llama-server HTTP swap; `postvak.ollama` → `postvak.llm` (done, pushed `5e434e0`).
- [ ] When postvak is containerized on the hub: bridge llama-server's `127.0.0.1`-only publish into
  the container (host-gateway / `host.docker.internal`) — host loopback only reaches it from the host today.
- [x] Re-run `rules_hybrid` through llama-server (full quant sweep, `~/server/fastmail-classifier/RESULTS.md`):
  Q6 82% / Q4 79% category (84% was Ollama-runtime, 2pt noise). **Pinned bartowski Q4_K_M** 2026-07-01 for +22pt
  Personal recall & speed over the 3pt category edge; revisit with a gemma2:2b retry after correcting live labels.
- [x] Bigger-granite eval (2026-07-03): **granite-4.1-3b Q4_K_M** 81% category / 57% Personal recall
  — re-pinned production (`fetch-model.sh` + `run.sh`). Weak spot: Work precision 33% (absorbs
  event blasts + named humans). Prompt tune + OpenRouter comparison deferred until the
  cloud-vs-self-host decision (made 2026-07-03 — see the section above).
- [x] Verify Fastmail account labels-vs-folders mode: **labels** (confirmed live 2026-07-02 via `Mailbox/set` test).
- [ ] OpenRouter account setup: ZDR/no-training enforcement + provider allowlist +
  one-time $10 unlock — **before any request**; then run the eval ladder above.
- [ ] Category mailbox-id resolution + create-if-missing.
- [ ] Scaffold `deps.edn` + namespace skeleton, jack in from Cursive.
- [ ] Build `postvak.jmap` first, in the REPL, against real mail (read-only calls first).
