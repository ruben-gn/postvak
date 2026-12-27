# postvak — eval results

> Public copy: descriptions of individual emails are generalised. The gold set, the predictions and the
> harness scripts named below aren't in this repo, because they contain or quote real mail.

> **In production since 2026-10-02: Jev 1.13 on the v2 categories, 96.6%.** This file is a log, oldest first.
> The prompt, some gold labels and finally the categories changed along the way, so compare within a section.

> **Superseded. Locked 2026-06-21: `granite3.1-dense:2b` + `RULES_HYBRID` 0-shot — 84% category, ~6s/email, single model.**
> Close second: `gemma2:2b` + ruleHybrid_fs (kept-5) = 81% cat / 64% Personal recall — **retry when more corrected
> eval data exists** (better Personal needle, worth the 3pt cat / latency cost if Personal matters more).
> ActionNeeded not shipped (best = granite-tight F1 50, borderline). Full reasoning below.


Scored by `score.py` against `eval_gold.jsonl` (116 emails: 90 headline + 26 personal-oracle).
Taxonomy: 6 buckets + Other. Add a row per candidate run; the baseline is the floor to beat.

The three numbers that matter (per PLAN Decision #5): **Category accuracy**, **ActionNeeded recall**,
**Personal recall** (the two recalls are the expensive misses).

| Date | Model / method | Few-shot | Cat acc | Action recall | Personal recall | Notes |
|---|---|---|---|---|---|---|
| 2026-06-17 | keyword heuristic (baseline) | — | **58%** | **33%** (4/12) | **14%** (2/14) | the floor; keyword rules can't see Personal or urgency |
| 2026-06-20 | **gemma2:2b** | 5-shot (both) | **80%** | 33% (4/12) | **50%** (7/14) | ★ pick #1 — best cat + best needle; ~24s/email |
| 2026-06-20 | **granite3.1-dense:2b** | 0-shot (rules) | 78% | **58%** (7/12) | 36% (5/14) | ★ pick #2 — only model that catches action needles (prec just 26%, fp=20); few-shot didn't help it; ~6s/email |
| 2026-06-20 | qwen2.5:3b | 5-shot (both) | 76% | 17% (2/12) | 43% (6/14) | dominated by gemma; weak action recall |
| 2026-06-20 | llama3.2:3b | 5-shot (both) | 76% | 8% (1/12) | 43% (6/14) | biggest rules→both jump (56→76%); worst action recall |
| 2026-06-20 | eurollm:1.7b | 5-shot (both) | 47% | 0% (0/12) | 0% (0/14) | reject — too weak; never flags action; `cas/eurollm-1.7b-instruct-q8` (not in Ollama lib) |

### Baseline detail (2026-06-17, `python3 score.py`)
Per-category P/R/F1 (support): Promo 89/53/67 (32) · Newsletter 67/67/67 (12) · Purchase 73/70/71 (23) ·
Notices 63/73/68 (26) · Work 62/56/59 (9) · Personal **100/14/25** (14).
ActionNeeded: 100% prec / **33% recall** / 50% F1 (tp=4 fp=0 fn=8).
Confusion is clean (no contradictory cells); errors are "no keyword → Other" dumps (Personal→Other 10, Notices→Other 6).

**Goal for Phase 4:** any candidate (Gemma 2 2B / Qwen2.5 3B / EuroLLM 1.7B) must beat 58% / 33% / 14%,
optimizing Personal-recall and ActionNeeded-recall first; per-email CPU latency breaks ties.

### Phase-4 bake-off outcome (2026-06-20)
All but EuroLLM clear the baseline. **`both` (5-shot) >> `rules` for gemma/qwen/llama** (examples are what make
Personal usable) **but slightly hurts granite** (76 vs 78) — it already follows the rules. **Carried into prompt
tuning: gemma2:2b + granite3.1-dense:2b.** They're complementary, not redundant:
- **gemma2:2b** owns category (80%) and the Personal needle (50%).
- **granite3.1-dense:2b** is the *only* model to break the ActionNeeded-recall ceiling (58% vs ≤33%) — proving
  high action-recall is reachable, at an over-flagging operating point (26% prec). Directly relevant to the
  unverified security-tripwire bet. Also ~4× faster (~6s vs ~24s/email on `both`).
- ActionNeeded recall is otherwise **flat across model size** (the standalone `act_*` runs match the combined
  ones) → it's prompt/data-limited, not model-limited. **Next lever is the prompt, not a bigger model.**

### Prompt-tuning round (2026-06-20, scores in `hybrid_scores.txt` + `experiments_scores.txt`)

**Category — `RULES_HYBRID` prompt:**

| Model · variant | Cat acc | Personal recall | Notes |
|---|---|---|---|
| **granite3.1-dense:2b · ruleHybrid (0-shot)** | **84%** | 57% (8/14) | best category; Purchase 100% rec, clean confusion; ~6s/email |
| gemma2:2b · ruleHybrid_fs (5-shot) | 81% | **64%** (9/14) | best Personal needle; ~24s/email |
| gemma2:2b · ruleHybrid (0-shot) | 78% | 36% (5/14) | confirms few-shot is load-bearing for gemma |

ruleHybrid lifted granite category 78→**84%**.

**ActionNeeded — prompt sweep** (granite over-flags, gemma under-flags — opposite pathologies):

| Model · prompt | Recall | Prec | F1 | fp | Verdict |
|---|---|---|---|---|---|
| **granite TIGHT (`ACTION_SYS_V2`)** | 50% (6/12) | 50% | **50** | 6 | ★ best balanced — granite's answer |
| granite old/rules | 58% (7/12) | 26% | 36 | 20 | over-flags |
| granite ruleHybrid + actV2 (untightened) | 100% | 14% | 24 | 74 | flags everything |
| gemma eager + fewshot | 58% (7/12) | 22% | 32 | 25 | max-recall option |
| gemma TIGHT + fewshot | 58% (7/12) | 18% | 28 | 31 | tight didn't brake it |
| gemma v1 (conservative) | 33% (4/12) | 44% | 38 | 5 | under-flags |

**Action conclusion: gemma's precision can't be braked by prompt.** Both eager and tight base prompts overshoot to
~58% recall / low-20s precision once examples are added — examples lift recall but never restrain false positives.
**Granite tight (50/50/50) is the only balanced action operating point**, supporting a **two-model split**
(granite = action axis, gemma = category + Personal needle). Single-model granite is also viable
(84% cat / 50% action F1 / 57% Personal, ~6s/email) — simpler & 4× faster, weaker only on the Personal needle.

### Category follow-ups (2026-06-21) — focus narrowed to category; ActionNeeded to be skipped if not good enough

Bar to beat: **granite · ruleHybrid 0-shot = 84%** (the leader once the two-model rationale drops).

| Run | Model · method | Cat acc | Personal recall | Verdict |
|---|---|---|---|---|
| #1 | gemma · ruleHybrid all-8 few-shot | 78% | **79%** | +15pt Personal but −3pt cat (Personal-trigger-happy, 9 Notices→Pers); kept-5 trim was right |
| #2A | granite · ruleHybrid**V2** (sharpened rules) | **74%** | 36% | regressed −10 — "event=Promo" emphasis made Promo an over-magnet (prec 69%) |
| #2B | granite · ruleHybrid + curated-8 few-shot | **72%** | 57% | regressed −12 — confirms few-shot hurts granite (News prec 52%, Work 47%) |

**Conclusion: granite · ruleHybrid 0-shot (84%) is the category pick and is brittle to tuning** — both sharpening
the prompt and adding curated examples over-rotate and regress it. Its residual 16% errors are the genuinely
ambiguous Personal-needle slice (business-From human replies that look transactional) + idiosyncratic Notices
noise — not cheaply fixable without collateral damage. **Category tuning is done; stop at 84%.**

### Runtime migration — Ollama → llama.cpp (2026-06-30)

Evaluated moving inference off Ollama (ethics/licensing; full write-up in
`~/server/llama-server/README.md`). Spike used the eval-harness plain `rules` prompt (NOT `rules_hybrid`),
so these are the ~78% `rules` baseline, not the locked 84% — they isolate **runtime + quant**, which
are prompt-independent. Runner: `run_llama.py` (copy of `run.py`, category-only, `/v1/chat/completions`).

| GGUF | runtime | Cat acc | Latency | Notes |
|---|---|---|---|---|
| granite Q4_K_M (Ollama's own) | Ollama | 78% (91/116) | 5.5s | existing baseline |
| granite Q4_K_M (Ollama's own) | **llama.cpp** | **78% (91/116)** | 7.0s | same file → same score: runtime is quality-neutral |
| granite Q4_K_M (bartowski imatrix) | llama.cpp | 72% (84/116) | 7.0s | −6pt: "Q4_K_M" is not portable across providers |
| granite Q6_K (bartowski) | llama.cpp | 78% (90/116) | 11.5s | Q6 recovers the gap; **chosen GGUF** (latency moot for a bg poller) |

**Conclusions:** runtime is quality- and ~speed-neutral (same ggml engine; the "1.8× faster" claims are
GPU/large-model and don't transfer to CPU+2B+short-prompt). Decision rests on ethics. **GGUF provenance
matters more than the runtime.** Chosen (spike-era): bartowski **Q6_K**, pinned by sha256 in
`~/server/llama-server/` — *superseded 2026-07-01, pin switched to Q4_K_M; see the quant sweep below.*
TODO: re-run `rules_hybrid` on llama-server+Q6 to confirm the locked 84%. → **done below.**

### Quant sweep on the production prompt — `rules_hybrid` on llama-server (2026-07-01)

Closes the runtime-migration TODO: the spike above used the plain `rules` prompt; this re-runs the *locked*
`RULES_HYBRID` prompt on llama-server across all three candidate GGUFs, so the quant choice rests on production
numbers. Runner: `run_hybrid_llama.py` (bridges `rules_hybrid.txt` to `run_llama.chat()`), scored by `score.py`.
Each: 116/116, 0 fallbacks.

| GGUF | Provenance | Cat acc | Personal recall | Latency | Preds file |
|---|---|---|---|---|---|
| granite **Q6_K** (bartowski) | clean (HF, sha256) | **82%** (95/116) | 21% (3/14) | ~10s | `preds_granite-q6k_ruleHybrid.jsonl` |
| granite Q4_K_M (Ollama's own) | extracted from Ollama | **82%** (95/116) | **50%** (7/14) | ~7s | `preds_granite-ollamaq4km_ruleHybrid.jsonl` |
| granite Q4_K_M (bartowski imatrix) | clean (HF, sha256) | 79% (92/116) | 43% (6/14) | ~7s | `preds_granite-bartowski-q4km_ruleHybrid.jsonl` |

(The 84% locked number was Ollama-runtime; llama.cpp lands at 82% on the same Ollama weights — 2pt runtime noise,
migration stays vindicated.)

**Conclusions:**
- **Q6 pin is justified on category accuracy.** bartowski-Q4 does *not* hold — 79%, 3pt below Q6. Same shape as the
  plain-`rules` spike (bartowski Q4 72% → Q6 78%): Q6 buys back what bartowski's imatrix Q4 loses. Among
  clean-provenance options, Q6 wins category.
- **But the Personal needle disagrees:** Q6 is the *worst* at 21% recall; both Q4s beat it (43–50%). The
  best-on-both is Ollama-Q4 (82% / 50%) — blocked by provenance (the dependency the migration exists to shed).
- **Open tradeoff:** clean-provenance is Q6 (82% / 21%) vs bartowski-Q4 (79% / **43%**) — +3 category vs +22pt
  Personal recall & faster. Same Personal-recall tension as the gemma2:2b retry note.

**Decision (2026-07-01): pin switched to bartowski Q4_K_M** (sha256 `774269c8…0cfc9c`). Prioritizes the
Personal needle (43% vs Q6's 21%) + speed over the 3pt category edge, keeping clean provenance. Pinned in
`~/server/llama-server/fetch-model.sh`; served by the `llama-server` container on `127.0.0.1:11434`. Plan:
run live, correct labels, then revisit (few-shot from corrections favours a **gemma2:2b** retry — granite is
brittle to few-shot — and more corrected data firms up the noisy 14-email Personal slice). Q6 remains a
one-line revert in git history if the 3pt category loss bites.

---

## 2026-07-03 — bigger granite on the same box: granite-4.1-3b

The "more parameters" question, constrained to the 7.6GiB/4-core VPS (dense 8Bs don't fit; granite-4.0-h-tiny
at 4.3GB would need the live server stopped). granite-4.1-3b Q4_K_M (bartowski, sha256 `d5c3d3d2…3f9465`) is
2.2GB — evaluated on a throwaway container (port 11436) off the existing `llama-server:latest` image (the
pinned June-30 llama.cpp build already supports granite 4.x). Same locked `RULES_HYBRID` prompt, same runner
(`run_hybrid_llama.py`). 116/116, 0 fallbacks.

| GGUF | Provenance | Cat acc | Personal recall | Latency | Preds file |
|---|---|---|---|---|---|
| granite-4.1-3b **Q4_K_M** (bartowski) | clean (HF, sha256) | 81% (94/116) | **57%** (8/14) | ~8s | `preds_granite41-3b-q4km_ruleHybrid.jsonl` |
| granite-3.1-2b Q4_K_M (bartowski) — prior pin | clean (HF, sha256) | 79% (92/116) | 43% (6/14) | ~7s | `preds_granite-bartowski-q4km_ruleHybrid.jsonl` |

**Conclusions:**
- **Dominates the prior pin on both axes** at the same speed — and beats every earlier llama.cpp run on Personal recall,
  including the provenance-blocked Ollama-Q4 (50%). The 2b-vs-3b+newer-generation jump resolves the
  category-vs-Personal-needle tension the quant sweep couldn't.
- **Weak spot: Work precision 33%** — the Work column absorbs errors (6 Promo→Work public event/tech blasts,
  4 Personal→Work named humans on work-adjacent topics). Sharpening Work-vs-Promo/Personal in the prompt is
  the highest-leverage tune; 4 of the 6 remaining Personal misses go to Work.

**Decision (2026-07-03): pin switched to granite-4.1-3b Q4_K_M.** Updated `~/server/llama-server/fetch-model.sh`
+ `run.sh` MODEL default; relaunched + smoke-tested on `127.0.0.1:11434`. 2b pin is a one-line revert in git
history. **Deferred by decision:** the Work-confusion prompt tune and an OpenRouter/big-model comparison both
wait until the cloud-vs-self-host question is settled (no point tuning a prompt for a backend that might change).

---

## 2026-09-12 — OpenRouter frontier grid: preview column

The cloud decision from 2026-07-03 is being executed: 81%/57% (granite-4.1-3b local) was
rejected as not good enough, bar raised to ~95%. Same locked `RULES_HYBRID` prompt, same
`prompts.blob` preview-only input, same `eval_gold.jsonl` (116) and `score.py` — only the
backend changes, via a new sibling runner `run_hybrid_api.py` (OpenRouter, ZDR enforced
per-request on top of account-wide enforcement). 116/116 for all four, 0 fallbacks after
two operational bugs (below) were fixed.

| Model | $/M in | Cat acc | Personal recall | Preds file |
|---|---|---|---|---|
| granite-4.1-3b (local, prior pin) | — | 81% (94/116) | 57% (8/14) | `preds_granite41-3b-q4km_ruleHybrid.jsonl` |
| **Gemini 3.1 Flash Lite** | 0.25 | **92%** (107/116) | **79%** (11/14) | `preds_geminiflashlite-preview_ruleHybrid.jsonl` |
| Haiku 4.5 | 1.00 | 91% (105/116) | 71% (10/14) | `preds_haiku45-preview_ruleHybrid.jsonl` |
| Opus 5 | 5.00 | 91% (105/116) | 64% (9/14) | `preds_opus5-preview_ruleHybrid.jsonl` |
| gpt-oss-120b | 0.04 | 89% (103/116) | 57% (8/14) | `preds_gptoss120b-preview_ruleHybrid.jsonl` |

Actual OpenRouter spend so far (verified via `/api/v1/credits`): **$0.97 of $10.00** — covers
this whole column plus a wasted rate-limited Haiku run and ZDR/batch verification calls.

**Two operational bugs hit and fixed in `run_hybrid_api.py`, not model behavior:**
1. Running all four models concurrently tripped OpenRouter rate limiting; the harness had
   no retry and silently wrote `"Other"` as a fallback for every remaining email once hit —
   Haiku's first run scored a bogus 20%/0% this way (89/116 predictions were `lat_cat: 0.0`
   fallbacks, not real answers). Added 429 retry-with-backoff (5/15/30/60s); re-run clean.
2. Extended-thinking models (Opus 5, gpt-oss-120b) sometimes exhaust `max_tokens` on hidden
   reasoning before emitting the JSON answer, leaving `content: null` — crashed the run on
   an uncaught `TypeError`. Raised `max_tokens` 512→1536 and now fall back cleanly instead
   of crashing. Reasoning tokens are billed as output and were **not in the PLAN.md cost
   model** (which assumed ~20 output tokens/call) — Opus alone showed 212 reasoning tokens
   for one boundary-case email that would otherwise have been ~10 tokens of output.

**Findings (preview column only — not yet a decision):**
- All four clearly beat the 81%/57% local baseline — the cloud-vs-local question is settled.
- **None clear the ~95% bar.** All four cluster at 89–92% category, which at n=116 (±4pt CI)
  is statistically one indistinguishable band. Four models spanning a 125x price range
  landing in the same narrow band, on the same prompt, points at **the prompt** (tuned
  against `granite-4.1-3b`'s specific pathologies) as the current ceiling — exactly the risk
  PLAN.md flagged for "prompt rewrite, deliberately last."
- **Price does not track quality here.** Gemini 3.1 Flash Lite — the second-cheapest model
  in the grid — has both the best category accuracy *and* the best Personal recall. Opus 5,
  20x the price, ties Haiku on category and has the *worst* Personal recall of the three
  paid frontier models (64% vs 71%/79%).
- gpt-oss-120b, at $0.04/M in (125x cheaper than Opus), still clears the local baseline
  cleanly on category and matches it on Personal recall.

**Not yet decided:** whether to run the snippet/full-body input columns, do the gold-set
adjudication (also unblocks whether 89–92% is being *understated* by a noisy/wrong gold
label somewhere), or rewrite the prompt for a frontier model before spending on more
columns. Discuss with Ruben before continuing.

### Gold-set adjudication (2026-09-12, same day)

Reviewed all 11 Opus-vs-gold disagreements with full cross-model context (Ruben). Findings:

- **2 clear gold errors, fixed**: an event registration blast labelled Newsletter (4/4 models said Promo)
  and a support-desk reply labelled Personal (4/4 said Notices).
- **1 close call, gold changed on Ruben's lean**: a company's holiday greeting — Personal → Promo.
- **4 genuinely ambiguous** (Ruben's calls). One of them was relabelled later.
- **1 scoring artifact, not a labeling issue**: Opus answered `"newsletter"` (lowercase) despite the strict
  schema enum. Fixed in `score.py` (case-folds before comparing) rather than in the data.
- **1 input-signal gap, not gold or prompt**: self-sent mail reads as Personal to every model; no prompt
  wording fixes a missing signal. Left for the input-contract discussion (deferred, see PLAN.md).

**Re-scored all four preview-column preds against the corrected gold (no re-querying —
same predictions, corrected ground truth):**

| Model | Cat acc (was) | Personal recall (was) |
|---|---|---|
| Opus 5 | **94%** (91%) | 75% (64%) |
| Gemini 3.1 Flash Lite | **93%** (92%) | 83% (79%) |
| Haiku 4.5 | 91% (91%) | 75% (71%) |
| gpt-oss-120b | 91% (89%) | 67% (57%) |

All four now sit at or within striking distance of the ~95% bar (CI ±4pt at n=116 — 91-94%
is one band). About a third of the original "error" was bad gold, not model failure.

**Systematic model issue found, not a gold problem** (id=3, id=8): three of four models
(Opus, Haiku, Gemini) mislabel a professional group's "Partner Newsletter"/"Partner mailing" event invites as
Work, when the sender is explicitly a *partner*, not the group itself. `rules_hybrid`'s
existing carve-out ("your own membership meetups/JUG events, not promotional event blasts")
isn't sharp enough for a frontier reader to apply correctly. Targeted for the prompt rewrite.

### Prompt rewrite and full-body test (2026-09-12, same day)

`RULES_HYBRID` patched the failures of a 2B model. The rewrite (AI-drafted) decides from the sender's
relationship and the reason the mail was sent, plus a short list of tie-breaks. Corrected gold, preview input:

| Model | Cat acc | Personal recall | Cost / 116 |
|---|---|---|---|
| Opus 5 | **98.3%** (114/116) | 11/11 | $1.08 |
| **Gemini 3.1 Flash Lite** (chosen) | 95.7% (111/116) | 10/11 | $0.038 |
| Haiku 4.5 | 95.7% (111/116) | 8/11 | $0.17 |
| Grok 4.20 | 94.8% (110/116) | 10/11 | $0.08 |
| gpt-oss-120b | 93.1% (108/116) | 8/11 | $0.011 |

Opus scored highest, but 3 emails is within noise at n=116 and it cost about 28x as much as Gemini.

**Full body instead of the preview** (Gemini, the 102 emails that could be matched again): 96/102 against
98/102 for the preview on the same emails, at about 4x the cost. The preview stayed.

### Notice-prompt rename check (2026-09-14)

Ruben renamed the JMAP labels (`AI_<Category>` → bare `<Category>`) and singularized
`Notices` → `Notice`, including in the classifier enum and the already-adopted frontier
prompt itself — not just the display label. That makes the *live* prompt differ from
`rules_hybrid_draft_v3.txt` (the `-frontier` preds below) by one word, repeated 6 times.
Reran the 116-email gold set through the production model (Gemini 3.1 Flash Lite) with
the renamed prompt/schema (`rules_hybrid_notice_v1.txt` — byte-identical to
`rules_hybrid_draft_v3.txt` apart from the singular) to confirm no regression before
trusting the merge. Gold's `gold_category` still reads "Notices" (frozen data, not
touched); scored with Notice/Notices folded to the same bucket for comparison.

| | Cat acc | Personal recall |
|---|---|---|
| Baseline — `-frontier` preds, "Notices" | 95.7% (111/116) | 91% (10/11) |
| Renamed — `-notice` preds, "Notice" | 97.4% (113/116) | 100% (11/11) |

2 categorical flips, both fixes not regressions (id=65 Newsletter→Promo, id=95
Work→Personal) — well within n=116 noise. No evidence the rename hurt anything; both
numbers already clear the ~95% bar this whole eval ladder was chasing.

### TypeSafe Jev 1.13 (2026-09-27)

`typesafe/jev-1.13` is a "System One" decisions model, not a chat LLM: OpenRouter rejects
it on `/chat/completions` and serves it on `/api/alpha/decisions`. The request is a
`state` plus typed questions; a Choice returns the pick, a probability per option, and a
calibrated confidence. New adapter `run_decisions_api.py` (same preds/score.py handoff as
`run_hybrid_api.py`) with two ways of feeding `rules_hybrid_notice_v1.txt`:
`prompt` = whole file as instructions; `criteria` = each category block as that
option's description, intro + boundary rules as instructions.

| | Cat acc | Personal recall | Cost / 116 | Median latency |
|---|---|---|---|---|
| Gemini 3.1 Flash Lite `-notice` (prod) | 97.4% (113/116) | 100% (11/11) | $0.038 | 0.79s |
| Jev 1.13 `prompt` | 95.7% (111/116) | 91% (10/11) | $0.0069 | 0.31s |
| Jev 1.13 `criteria` | 95.7% (111/116) | 91% (10/11) | $0.0066 | 0.30s |

Same misses in both modes bar one: id=64/65 (a sports event's mail, Newsletter↔Promo),
id=103/106 (Work→Personal), and one Personal miss (id=93 →Work in `prompt`, id=94
→Notice in `criteria`). 4 of 5 misses have confidence ≤0.60; id=103 (self-sent) is a
confident 0.92 miss. Gap to prod is 2 emails — the same size as the flip from the
one-word Notice rename, so within noise, but the prompt was tuned on Gemini over this
exact set. Not adopted.

`split` mode (TypeSafe-style, added after): structured JSON state, two yes/no
questions — `written_for_you`, `about_work` — plus a Choice over the non-Personal
categories, composed in code with fixed 0.5 cuts (human → Work if about_work else
Personal; otherwise the Choice).

| | Cat acc | Personal recall | Cost / 116 | Median latency |
|---|---|---|---|---|
| Jev 1.13 `split` | 95.7% (111/116) | 82% (9/11), 100% precision | $0.0047 | 0.29s |

`written_for_you` cleanly separates human-composed mail (all 11 gold Personal at
0.62–0.94, no false positives); both Personal misses are the composition rule's
fault: personal messages that touch on work, which the broad `about_work` question
tips to Work. Not tuned further:
the remaining misses are debatable labels, and the 2-email gap to prod is noise.

**Decision: stay on Gemini.** Jev is cheaper, faster and gives calibrated
confidence, but cost/latency don't matter for a background classifier, the
decisions endpoint is alpha, ZDR on it is unverified, and Jev's non-English accuracy
is weaker on mostly-Dutch mail. Revisit if we want a confidence-driven review queue,
or once the API leaves alpha with confirmed ZDR — then with a held-out set.

## 2026-10-02 — Jev to production; backlog comparison and v2 categories

**ZDR verified** on the decisions endpoint: the same request is refused (404, empty
routing funnel after the ZDR step) without a compliant provider and served (200) with
`provider: {zdr: true, data_collection: deny}`. That removed the main blocker from the
09-27 decision; prod switched to Jev (`criteria` mode, confidence < 0.6 → Unsure), with
`LLM_BACKEND=chat` as the one-variable switch back to Gemini.

### Backlog comparison (`compare_backlog.py`)

Jev re-asked, read-only, about all 5,656 emails Gemini had labelled in prod; Gemini's
answer read from the `ai_category_*` keyword. $0.32, no errors.

- **96.1% agreement, 221 disagreements.** (A first pass said 22% — pre-rename
  `ai_category_notices` keywords weren't mapped to Notice.)
- 128 of the 221 sit on the Promo / Newsletter / Notice triangle, in both directions;
  25 Notice→Purchase; 18 Work→Newsletter/Promo; 16 involve Personal.
- Jev confidence < 0.6 on 114 of the 221 (281 across the backlog, ~5%).

Hand-labelling the disagreements (`render_backlog.py` / `serve_backlog.py`, a tailnet
page) stalled on the obvious: the Promo/Newsletter/Notice cases go either way for a
human too. The labelling page was cut to the 53 Personal/Work disagreements — the
ones where a miss costs — and the category set itself was questioned instead.

### v2 categories

Promo/Newsletter distinguishes genre, not what you do with the mail; Notice mixed
mail that matters (security, government, your account) with broadcasts (terms
updates, welcome series). v2 (`rules_v2_draft.txt` → `resources/classifier_rules_v2.txt`):

- **Feed** = Promo + Newsletter + broadcast notices. **Notice** = about your account or
  asks you to act; a change to what you pay / get / are enrolled in stays Notice even
  when every customer gets it. Purchase, Work, Personal, Other unchanged; mail from your
  own professional group is Work.
- Merging Notice+Purchase was also checked: +0 on the gold set, Purchase is crisp and
  useful for retrieval — kept separate.

Gold set relabelled to v2 (`eval_gold_v2.jsonl`): Promo/Newsletter → Feed; the 28 v1
Notices pre-labelled and hand-reviewed (`notice_v2_gold.jsonl`: 21 Notice, 7 Feed).
Runner `run_v2.py`, ZDR on both.

| 116 eval emails, v2 gold | Cat acc | Notice recall | Personal recall | Cost |
|---|---|---|---|---|
| Gemini, v2 draft | 93.1% | 17/21 | 11/11 | $0.039 |
| Jev, v2 draft | 95.7% | 18/21 | 11/11 | $0.007 |
| Gemini, v2 + "act / pay / enrolled" first test | 94.8% | 19/21 | 11/11 | $0.040 |
| **Jev, v2 + "act / pay / enrolled" first test (prod)** | **96.6%** | **21/21** | **11/11** | $0.007 |

The draft's misses were the price/contract exception (changed tariffs, new contract
terms, changed course rules → Feed); making it the first question fixed them. Jev's
remaining 4: two payment-terms updates → Notice (the cheap direction) and the
long-standing Work→Personal pair (id=103 self-sent, id=106). Caveat: the rule was tuned
on the same 116 emails it's scored on — the live backlog relabel is the real check.

**Decision: Jev + v2 in production.** The inbox backlog is stripped
of v1 labels (`strip_v1_labels.py`) and relabelled by the worker.
