# gaps.md

Judgement calls the agent made while finishing the runner, without asking first. Walk through
these together — this file exists so nothing gets silently baked in.

> Written on 12 September 2026 and kept as it was. 1, 3, 4, 9 and 16 have been overtaken since. Some paths,
> files and PLAN.md sections mentioned here aren't in the public repo.

1. **blob mismatch** — `prompts.blob` (Python, `~/server/fastmail-classifier/`) puts
   `Bulk:` and `Attachment:` on one line; `classify.clj/blob` puts them on two.
   Production has never been byte-identical to what was evaluated. Must be
   reconciled before any eval number is claimed to transfer.
2. **Gold set has no JMAP id** — `eval_gold.jsonl` carries a sequential index, and
   `sample_year.json` has no id either. The snippet and body eval columns therefore
   require re-identifying the 116 emails in Fastmail by (date, domain, subject) and
   fetching `bodyValues`. Expect some misses (deleted mail); body columns run on the
   matched subset, and the match rate gets reported.
3. **Version-bump re-run is now expensive** — PLAN accepts "bump `ai_labeler_v<n>` →
   full re-run" as a deliberate tradeoff. At 30k emails × Opus 5 that's ~$586 per
   bump. Proposed fix: stamp model + prompt version into the keywords so a bump can
   re-run selectively instead of everything.
4. **Mixed provenance** — backlog labeled by a cheap model, new mail by a better
   one. The keywords must record which model produced each label or the label set
   becomes uninterpretable later.
5. **Dry-run defaults to on** (`config/load-config`'s `DRY_RUN` default is `"true"`)
   for the first live deployment.
6. **Logging** — plain structured `println` of a map (`worker/run-pass!`) rather
   than adding `tools.logging` + logback, per the "fewest deps, least magic" bias.
   Revisit if the hub ever needs real log levels/aggregation.
7. **Uberjar tooling** — used `tools.build` (`build.clj`) rather than running the
   `clojure` CLI directly inside the image. Standard choice, but it's a new dep.
8. **API key location** — `~/.openrouter-token`, mirroring the existing
   `~/.fastmail-token` convention; read in `postvak.config`, overridable by the
   `OPENROUTER_TOKEN` env var for the container.
9. **Anthropic direct ZDR rejected** — it's per-organisation, granted via their
   account team, not self-serve; OpenRouter's account-level ZDR is. Revisit if a
   direct agreement ever becomes obtainable — it removes a party from the path.
10. **ZDR keeps big tech in the path** — `anthropic/claude-opus-5` via OpenRouter
    routes through Azure, AWS Bedrock, Google Vertex, Claude Platform on AWS, and
    Anthropic first-party. ZDR constrains what those clouds may retain; it doesn't
    avoid them. Accepted knowingly, per PLAN.md's decision table.
11. **Batch API unavailable under ZDR** — no 50% discount; the cost table in PLAN.md
    already assumes non-batch rates.
12. **`postvak.llm/chat` signature changed** — was `[instructions input schema]`
    hardcoded to local llama-server with no auth; now
    `[{:keys [base-url api-key model]} instructions input schema]`. Breaking change
    to a namespace Ruben wrote by hand. `postvak.classify/classify` now takes
    `llm-config` as its first argument for the same reason — both call sites in the
    `(comment ...)` blocks are updated to match.
13. **Rate limits / concurrency against a cloud backend** — unaddressed; the worker
    is strictly sequential (one email at a time, one pass at a time), matching
    PLAN's "no queue" error policy. Revisit if OpenRouter rate-limits a 30k backlog
    run.
14. **`email-ids` paging** — added `limit`/`position` params to
    `jmap/email-ids`/`unprocessed-email-ids`, but the worker itself only ever
    queries `position 0` per pass: since `notKeyword` drops already-labeled mail
    from the result set, each pass's first page is naturally the next unprocessed
    batch — no cursor bookkeeping needed for the queue-drain case. `position` is
    there for a caller that wants to fetch more than one server-capped page in a
    single request (e.g. a backlog size estimate), not currently exercised.
15. **Error classification (`worker/permanent-error?`)** — treats HTTP 401/403 and
    JMAP `invalidArguments`/`accountNotFound`/`forbidden`/`notFound` as permanent
    (stop the pass); everything else (network errors, 5xx, timeouts, JMAP
    `notUpdated` transient reasons that surface as an exception) is treated as
    transient (skip, retry next pass). Not exhaustively tested against real
    OpenRouter/JMAP error shapes yet — first dry-run against live mail is the real
    test.
16. **Packaging built but not deployed**: `Dockerfile`, `build.clj`, and
    `compose-snippet.yml` are committed and the image builds/smoke-tests locally.
    `~/server/docker-compose.yml` is untouched and `deploy.sh` was not run —
    deployment stays a separate, later decision.
17. **`llm/chat` max_tokens raised 512 → 1536** (2026-09-12, after the eval grid) —
    extended-thinking models (Opus 5, gpt-oss-120b confirmed) can spend hundreds of
    tokens on hidden reasoning before the JSON answer, exhausting a 512 budget and
    returning `content: null`. `worker/classify-one!`'s existing try/catch would
    treat that as a transient error and retry rather than crash the pass — correct
    per PLAN's error policy, but if a chosen production model *always* runs out of
    budget, the affected emails would retry forever without ever succeeding. Raised
    the ceiling as a safety margin; not yet an issue with any model actually chosen
    for production. Also not in PLAN.md's cost model, which assumed ~20 output
    tokens/call — reasoning tokens are billed as output. See RESULTS.md's
    2026-09-12 section for the numbers this surfaced from.
