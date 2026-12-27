# Postvak

Labels my Fastmail inbox with an LLM: Feed, Purchase, Notice, Work, Personal or Other, plus Unsure when the model doubts. It only suggests: it adds labels and never moves or deletes mail.

The app is under 500 lines of Clojure. The interesting part is how the model, the prompt and the categories were chosen: by measuring, and by changing my mind when the numbers said so.

## Who wrote what

I started this to learn Clojure and wrote the Fastmail, model and labelling code myself through July 2026, with Claude Code as a tutor. That state is tagged [`handwritten-v1`](../../tree/handwritten-v1). From September an agent finished it: the poll loop, configuration, packaging and the model switches. The condition was that it logged the judgement calls it made without asking, in [`gaps.md`](gaps.md). AI also drafted the current prompt.

About half of the current source still dates from the hand-written part.

## Choosing a model

Everything was tested on the same 116 emails. AI proposed the right answers and I corrected them. The prompt, some of those answers and finally the categories changed along the way, so the scores show the path I took, not a clean ranking.

### Round 1: local

The plan was a small model on my own server, so no mail would leave it. The server has 4 cores, 7.6 GB of memory and no GPU, which limits you to models of about 1.5 to 4 billion parameters.

I started on Ollama. Keyword rules without any model scored 58%, so that was the floor.

| Model | Best category accuracy |
|---|---|
| EuroLLM 1.7B | 47% |
| Qwen2.5 3B | 76% |
| Llama 3.2 3B | 76% |
| Gemma 2 2B | 81% |
| **Granite 3.1 2B** | **84%** |

- **Not a level field.** On the first prompt Gemma led Granite 80% to 78%. Only those two, the best, got an improved prompt.
- **Examples in the prompt rescued the weak models but hurt Granite.** Sharpening Granite's rules made it worse too: 84% became 74%.
- **I left Ollama for llama.cpp on principle, not for speed.** I didn't like how Ollama treated the open source project it's built on. The same model file scored about the same on both.
- **The model file matters more than the program running it.** Two files of the same model with the same compression, from different makers, differed by 3 to 6 points.
- **I ended on Granite 4.1 3B at 81%.** A larger Granite 3.1 file scored 82%, but found only 3 of the 14 messages from real people, the mail I least want to miss. The new one found 8.

### Round 2: cloud

81% wasn't good enough to trust. My mail already passes through Fastmail and Google, so I accepted a cloud model, on the condition of zero data retention, which every request now enforces.

| Step | Model | Category accuracy |
|---|---|---|
| Same prompt as local | Gemini 3.1 Flash Lite | 92% |
| After fixing wrong answers in the test set | Gemini 3.1 Flash Lite | 93% |
| After rewriting the prompt | Gemini 3.1 Flash Lite | 96–97% |
| New categories, new prompt | Gemini 3.1 Flash Lite | 94.8% |
| New categories, new prompt (in production) | Jev 1.13 | 96.6% |

Jev isn't a chat model: you give it a question with fixed options, and it returns one of them with a confidence score.

- **Distrust the test set.** When I went through the 11 mistakes of the most expensive model, 3 turned out to be wrong answers in my test set.
- **On the first prompt, price didn't predict quality.** One of the cheapest models matched one that cost 20 times as much. After the rewrite the expensive one did score highest, 98% against 96%, but that's within the noise and it cost 28 times as much per email.
- **More input didn't help.** Sending the full body cost 4 times as much and scored slightly lower than the preview.
- **If I can't decide on a category either, the category is wrong.** Two models disagreed on 221 of 5,656 emails, mostly between Promo, Newsletter and Notice. I merged most of that into one category, Feed. That didn't raise the score, but the labels now match what I do with the mail.
- **I switched to Jev partly because it was the shiny new toy.** It looked made for this kind of job and I wanted to try it. Being extremely cheap helped a bit too. The score wasn't the reason: on the old categories Gemini was slightly ahead, 97% to 96%, which is noise. I did wait until I'd confirmed zero data retention.

Two caveats. The final prompt was tuned on the same 116 emails it's scored on, and at that size a few points is noise. The full record is in [`eval/RESULTS.md`](eval/RESULTS.md).

**Not in this repo:** the test set, the predictions and the evaluation scripts, because they contain or quote real mail. They were also removed from the git history.

## How it works

Postvak has no database. It keeps track of its work in Fastmail itself, by putting two things on each email:

- **A label** you can see and change, such as `Purchase`.
- **Keywords**, which are hidden tags that only programs look at:

| Keyword | Meaning |
|---|---|
| `ai_labeler_v1` | Postvak has processed this email. `v1` is a version number: raise it in the code and the mail is processed again. Old labels stay, so remove those first. |
| `ai_category_purchase` | What the model originally chose. If the label differs, I corrected it. |
| `ai_model_typesafe-jev-1-13` | Which model chose it. |
| `ai_unsure` | The model had doubts. The email also gets the label `Unsure`. Don't rely on it: on the test set it caught none of the 4 remaining mistakes. |

Every 30 seconds it does one pass:

1. **Find new mail.** Ask Fastmail for inbox mail that doesn't have `ai_labeler_v1` yet.
2. **Classify it.** Send the model the sender, subject, a short preview, and whether it's bulk mail or has an attachment. Never the full body.
3. **Save the result.** Add the label and the keywords in one go. The email now has `ai_labeler_v1`, so the next pass skips it.

If an email fails, it doesn't get the keyword and the next pass picks it up again. If Fastmail can't be reached during a pass, the next one tries again. A refused token stops the app, and so does Fastmail being unreachable at startup. The full design is in [`PLAN.md`](PLAN.md).

## Running it

You need Docker and a read-write Fastmail API token in `~/.fastmail-token`. Build the image first:

```sh
docker compose build
```

Both commands below are dry runs: they classify the 10 newest emails, print what each would get, and stop. They do create the missing labels in Fastmail.

To label for real, add `-e DRY_RUN=false`. Postvak then keeps running and works through **all inbox mail since 1 January 2025**; set `-e BACKLOG_SINCE=2026-12-01T00:00:00Z` or similar to limit that. If you already have a label called `Work` or `Personal`, for example, it uses that one.

**With a cloud model.** This needs an [OpenRouter](https://openrouter.ai/) key in `~/.openrouter-token`. The sender, subject and preview of each email go to OpenRouter and the model's provider.

```sh
docker run --rm \
  -v ~/.fastmail-token:/root/.fastmail-token:ro \
  -v ~/.openrouter-token:/root/.openrouter-token:ro \
  postvak:latest
```

**With a local model.** No OpenRouter account needed, and mail goes nowhere except your own machine. Start [`llama-server`](https://github.com/ggml-org/llama.cpp) on port 11434, then:

```sh
docker run --rm --network host \
  -v ~/.fastmail-token:/root/.fastmail-token:ro \
  -e LLM_BACKEND=chat \
  -e LLM_BASE_URL=http://localhost:11434/v1 \
  -e LLM_MODEL=granite-4.1-3b \
  postvak:latest
```

I haven't measured local models on the current prompt and categories.

The other settings are in [`config.clj`](src/postvak/config.clj).
