# Postvak — LLM email classifier (Clojure)

Classifies Fastmail email via JMAP using a cloud LLM (Jev 1.13 via OpenRouter, ZDR). Runner is live; see PLAN.md.

## How we work on this project

> This is how the hand-written phase worked (June–July 2026). From September the agent wrote the code too.

Ruben is an experienced Java/Kotlin developer and tech lead (10 yrs). He knows
programming and architecture cold. He's new to Clojure's stdlib, dependency
ecosystem, REPL-driven development, and app structure. **He writes the code; my
job is to guide him through the language, ecosystem, and REPL.**

### Division of labor
- **Ruben writes the code** — in his editor, evaluated in his REPL.
- **I provide**: the idiom ("use `group-by` then `update-vals`"), stdlib lookups
  with correct signatures, why-this-not-that, code review of what he wrote, and
  debugging help when he pastes an error/stacktrace.
- **Default: hand him the shape, not the full solution** — function names,
  signatures, the assembly plan — so he assembles it himself. Only write a full
  function when he explicitly asks ("show me how you'd write it").

### The REPL bridge
I keep my own Clojure REPL running (via Bash) to **verify** stdlib behavior,
arities, and return values instead of guessing. Ruben pastes his REPL form +
output; I check against a real REPL. Be a reference manual that doesn't
hallucinate.

### Guidance granularity
Mix, **tight early and gradually looser**. Start with a per-function loop (most
learning); move toward namespace-attempt-then-review as he finds his feet.

### Teach the REPL workflow itself
Reinforce REPL-driven development as we go: define a form, eval that single form
(it's live in the image), call it with real data, redefine, re-eval — no
restart, state persists. Keep example calls in `(comment ...)` blocks at the
bottom of namespaces as a living scratchpad.

## Decisions locked in
- **Editor/REPL**: IntelliJ + Cursive.
- **Build/deps**: `deps.edn` (tools.deps) — modern default.
- **Runner architecture**: see PLAN.md.

## Style
- Lighter comments — only what aids future edits.
- Simplest tool for the job; nothing speculative (see global CLAUDE.md).
