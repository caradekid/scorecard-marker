# Foundations

State of the project on 4 December 2026. Update this file when a decision changes or a new measurement lands; keep the reasons.

## What this is

A package that turns a phone photo of a golf scorecard into scores an app can register, and that knows when not to trust itself.
A vision model only transcribes the card. A Kotlin layer decides, per player row, whether to register it, register it with a note, or ask the player.
It never corrects a number by itself.

Why it exists: in Spain, general-play scores (Resultados Fuera de Competición) are still handed in on paper. The package is the reading
half of "photograph the card and you are done".

## Architecture

```
photo ──► vision model, twice (independent prompts) ──► 2 x ScoreCard JSON        harness/extract.py (Python)
                                                              │
                     Consensus.merge ◄────────────────────────┘   cells where the readings differ are marked
                           │
              KnownCourse.apply (optional)        par and stroke index from the app's course data, not from the photo
                           │
              CardValidator / Reconciler / Diagnoser    sums, net, running total, marks; what a failed sum could mean
                           │
              Policy.decide(card, minReads = 2)   ACCEPT | ACCEPT_WITH_FLAG | ASK, with coded questions and notes
```

- `core/` is Kotlin Multiplatform (`commonMain`), kotlinx-serialization, Kotlin 2.1.0. Only the JVM target is built and tested.
  Other targets are declared behind `-PallTargets=true` and have never been built.
- JSON (`ScoreCard`) is the contract between the reader and the core. The core never calls a network.
- `core/src/jvmMain`: a CLI (`validate`, `merge`, `course`, `decide`, `simulate`, `serve`) and an HTTP service
  (`POST /v1/decide`, `GET /health`; no authentication, no TLS, listens on 127.0.0.1). `./gradlew :core:serviceJar` builds one runnable jar.
- Also in the core: WHS course handicap and strokes received (`Handicap`), Stableford, par/bogey, match play, net double bogey (`Scoring`).
  Team formats throw on purpose. See `docs/FORMATOS.md`.
- `harness/`: the reader (`extract.py`), the evaluation (`eval.py`, `aggregate.py`, `quality_report.py`), batch scripts
  (`run.sh`, `run_all.sh` with `SKIP_DONE=1`, `redecide.sh`) and a synthetic card generator (`synth/make_cards.py`).
- CI: GitHub Actions runs the Kotlin and Python tests on every pull request and on `main`.

## Defences, and what each one cannot see

| Defence | Catches | Blind to |
|---|---|---|
| Printed totals (OUT, IN, TOTAL, net) | a wrong digit that changes a nine's sum | errors that cancel inside a nine; columns shifted by one; cards with no totals |
| Two independent readings | a cell the two readers read differently | both readers making the same mistake |
| Reader's per-cell confidence | a row the reader doubts as a whole (more than 4 doubtful cells is asked) | a confident wrong reading |
| Known course data | wrong or unread par row | wrong strokes |

No single defence is enough. On one synthetic card both readers got 4 cells wrong in the same way; the sums and the whole-row doubt rule stopped it.

## What was measured

| Sample | Rows | Silent errors | Notes |
|---|---|---|---|
| Synthetic easy and medium | 57 | 0 | nothing asked, all right |
| Synthetic hard, seeds 1 and 2 | 145 | 0 after the rule; 1 before | the whole-row doubt rule was fitted here (in-sample) |
| Synthetic hard, seeds 3 and 4 | 171 | 0 | fresh batches read after the rule existed |
| Real photos (5 web images) | 14 | 0 | **0 rows accepted automatically**; 11 asked, 9 of them although right |

- All 373 synthetic rows together: 0 silent errors, upper bound about 0.8% at 95%. Zero failures is not a zero failure rate.
- On hard synthetic cards roughly 4 in 10 rows are asked, and nearly 3 in 10 of the correct rows are asked needlessly. On easy and medium, none.
- With the true course as known course (28 readings, 85 rows): ACCEPT 42 to 52, ACCEPT_WITH_FLAG 10 to 0, ASK unchanged at 33, silent 0.
- Reader's `imageQuality` (seed 4, 53 rows): it separates photos (4 of 15 rows wrong on POOR, 1 of 36 on FAIR), but one wrong row on a FAIR
  photo was asked only because of the whole-row doubt rule. The policy therefore does not read the field.

Full record with the reasoning: [MEASUREMENTS.md](MEASUREMENTS.md).

## Decisions and why

- **Never correct silently.** A suggestion appears only inside a question.
- **Two readings are required for ACCEPT.** One reading can be at most ACCEPT_WITH_FLAG.
- **A row with more than 4 doubtful cells is asked even when its sums pass.** It exists because of one real silent error (a column shift that the sums could not see).
- **Silent error is strict:** a wrong stroke or a wrong printed OUT, IN, TOTAL, handicap or net registered as ACCEPT.
- **`imageQuality` is recorded but not used by the policy.** Evidence above. An app may use POOR to offer a retake first.
- **Questions and notes carry stable codes** (`QuestionCode`, `NoteCode`). UIs and translations build on codes, not on the English text.
- **Par should come from course data when the app has it.**
- **Licence:** AGPL-3.0. A separate commercial licence is possible.

## Known gaps

- Real handwriting is barely measured: 14 rows. This is the gap that blocks any reliability claim. It needs 10 to 15 real cards photographed with a phone.
- The reader returns no cell coordinates, so an app cannot crop the doubtful cell. The prototype's crop was made by hand.
- The hard synthetic cards are about 900 px on the long side; a phone gives several times more. Capture guidance (frame, minimum resolution) is not built.
- No published artifact, no container image, no authentication on the service.
- Production would need a paid vision API (cost per card not measured), consent and retention rules: the photo carries other players' names.
- iOS and other non-JVM targets have never been built.
