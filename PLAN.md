# Postvak — design

Stateless Clojure service that classifies Fastmail email with an LLM and writes category
labels back via JMAP. **No local database: Fastmail holds all state.** The model choice is
in `eval/RESULTS.md`; earlier versions of this plan are in the git history.

## Current production (since 2026-10-02)

- **Model**: TypeSafe **Jev 1.13** (`typesafe/jev-1.13`) via OpenRouter's **decisions API**
  (`POST /api/alpha/decisions`). The rules prompt is sent as one Choice question in
  *criteria mode*: each category block becomes that option's criteria, intro + boundary
  rules the instructions (`classify/criteria-question`). Jev returns a float confidence;
  **< 0.6 → `"low"`** (→ `Unsure`). Eval set (v2): 96.6%, ~$0.00006/email, sub-second. On that set
  the threshold caught none of the 4 misses, so `Unsure` isn't a safety net.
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

Before that: local granite during development, then Gemini flash-lite on v1's seven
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
  corrections → future tuning data.
- `ai_unsure` — immutable mirror of the `Unsure` label (added 2026-10-02). Lets review
  read back: keyword + label still on = unreviewed; label removed, category unchanged =
  **confirmed**; category label ≠ `ai_category_<cat>` = corrected.
- `ai_model_<model-id>` — which model made the prediction.

**Dropped**: `ai_labeled` (redundant — the version keyword is the gate).

**Category-set change ≠ version bump.** Writes are additive, so a bump alone would stack
the new label next to the old one. The v1 → v2 switch instead stripped the v1 labels and
`ai_category_*` / `ai_model_*` / `ai_labeler_v1` keywords from the inbox
with a one-off script, so the unchanged `ai_labeler_v1` gate re-queued everything.
No user corrections existed to lose (checked: 0 label≠keyword diffs in the inbox).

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

**One loop**, inbox only, newest first, back to `BACKLOG_SINCE`. New mail and backlog share it.

**Trigger**: polling (not JMAP push). Push is a later optimization.

**Posture**: additive labels only — mail stays in Inbox, nothing moved or deleted.
Suggest-only.

**Error handling** (falls out of idempotency — little to build):
- *Transient* (network, 5xx, rate-limit, LLM down, per-item `notUpdated` transient):
  skip, leave unprocessed, retried next pass. No queue. If the Fastmail query itself fails, the
  whole pass is retried.
- *Permanent* (auth/token expired, `invalidArguments`, malformed): **fail loud** —
  log at error and stop the app. Do not retry.
- `Email/set` reports success per id → handle each email's write independently.

## Observability

- **One log line per pass**: fetched, per-category counts, unsure count, errors, duration.
  (Logs are outputs, not state.)
- **Health marker**: `OK_MARKER` names a file that gets the time of the last error-free pass.
- **Labels are queryable truth** — counts per category / `Unsure` live on the server.
- **Dev**: `tap>` + Portal for live inspection of classifications.

## Application skeleton (Clojure)

**Namespaces** (one responsibility each):
- `postvak.config` — token, endpoints, intervals, scope.
- `postvak.jmap` — raw JMAP HTTP+JSON: session, `Email/query`, `Email/get`, `Email/set`.
- `postvak.llm` — call the model: `decide` (decisions API) or `chat` (any OpenAI-compatible endpoint).
- `postvak.classify` — build the question from the rules file, parse + validate `{category, confidence}`.
- `postvak.labels` — pure category/label-name logic; **no mailbox ids, no context** (domain
  stays id-free). Mailbox-id resolution (`:by-name` in context) and the `Email/set` payload
  live in `postvak.jmap`.
- `postvak.worker` — the core op: one pass.
- `postvak.main` — wire it up, run the poll loop.

**Tooling / library decisions:**
- Build: `deps.edn` (tools.deps).
- Editor/REPL: IntelliJ + Cursive.
- HTTP: `clj-http`.
- JSON: `org.clojure/data.json`.
- Concurrency: none. One thread, one email at a time, `Thread/sleep` between passes.
- Lifecycle: a `stop?` atom and a shutdown hook, no framework.

**Bias**: fewest deps, least magic, most visible — learn the language, not a framework.

## Config / secrets

- Fastmail **read-write** API token.
  File `~/.fastmail-token`, mounted, uncommitted.
- JMAP session endpoint `https://api.fastmail.com/jmap/session`, Bearer token.
- OpenRouter token: `~/.openrouter-token` (or `OPENROUTER_TOKEN`), mounted, uncommitted.
- Env: `LLM_BACKEND` (`decisions` | `chat`), `LLM_MODEL`, `LLM_BASE_URL` override the backend
  defaults in `config.clj`; `BATCH_SIZE` (10), `POLL_INTERVAL_MS` (30000), `BACKLOG_SINCE`
  (2025-01-01), `DRY_RUN` (true unless `"false"`; one pass, then exit).

## Cloud or local (decided 2026-07-03, acted on 2026-09-12)

The mail already lives in plaintext at Fastmail, transits Google (Gmail correspondents) and passes
through the server's host. A cloud model with zero data retention (ZDR) barely grows that set, as long as
ZDR is enforced on the account and on every request. Local models reached 81% on the same prompt where
cloud models reached 89–92%, so the cloud won. The local route still works: `LLM_BACKEND=chat` with
`LLM_BASE_URL` pointing at a local server.
