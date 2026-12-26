# Integration guide for developers

How to put the scorecard reader inside your own app (a golf club system, a scoring app, a tournament tool).
Read the "What this does not do" section before you promise anything to your users.

## What you get

A decision layer in Kotlin Multiplatform. You give it what a vision model transcribed from a photo of a scorecard.
It tells you, per player row, one of three things:

| Decision | Meaning | What your app does |
|---|---|---|
| `ACCEPT` | Every printed total that applies adds up, every cell is covered by one, and two independent readings agree | Register the row without bothering the player |
| `ACCEPT_WITH_FLAG` | Nothing contradicts the card, but something could not be verified (for example a par that differs between readings) | Register the row and show the note |
| `ASK` | A check failed, a cell is unreadable, or the readings disagree | Register nothing for that row until the player answers |

It never corrects a number by itself. A best guess comes only as a `suggestion` inside a question.

It does not read photos. The vision model is yours to choose. The core never calls a network.

## The flow

```
photo ──► your app calls a vision model twice ──► 2 x ScoreCard JSON
                                                        │
                    Consensus.merge  ◄──────────────────┘   (cells where the readings differ are marked)
                          │
                    Policy.decide(card, minReads = 2)
                          │
          ┌───────────────┼────────────────┐
       ACCEPT      ACCEPT_WITH_FLAG        ASK ──► your UI shows each Question, the player answers,
                                                   your app writes the answer into the row
```

Two independent readings matter. A sum verifies a nine, not each cell: two misreads that cancel inside a nine pass every
sum check. Only a cell where two readings differ exposes that. A row read once can be at most `ACCEPT_WITH_FLAG`.

## Try it on a photo

`python3 harness/decide.py --json card.jpg` runs the whole flow and prints what `POST /v1/decide` answers (option B below).
It reads with Claude; setup is in the [README](../README.md#read-a-photo). Without `--json` it prints the decisions and questions as text.

## The JSON contract: `ScoreCard`

JSON is the interface between the reader and the core. Source: `core/src/commonMain/kotlin/scorecard/Model.kt`.

```json
{
  "id": "card-1",
  "course": { "name": "Club de Golf", "holes": [ { "n": 1, "par": 4, "si": 7 }, { "n": 2, "par": 3, "si": 15 } ] },
  "markConvention": { "CIRCLE": "UNDER_PAR", "SQUARE": "DOUBLE_OR_WORSE" },
  "players": [
    {
      "name": "T",
      "strokes": [4, 5],
      "alternatives": [[], [3]],
      "confidence": [0.95, 0.6],
      "out": 9, "in": null, "total": null, "handicap": 12, "net": null
    }
  ]
}
```

Rules the reader must follow (they are in the prompts of `harness/extract.py`, reuse them):

- Lists are aligned to `course.holes`, hole 1 first. A blank or illegible cell is `null`.
- Copy what is written. Never change a number so that the sums work out: the core checks the sums.
- An ambiguous digit: best reading in `strokes`, the other plausible readings in `alternatives` for that hole.
- `confidence` per stroke cell from 0 to 1, below 0.9 whenever a digit is ambiguous, overwritten or struck out.
- Printed `out`, `in`, `total`, `handicap`, `net` exactly as printed, even if they look wrong.
- Circles and squares around scores go in `marks`, and what they mean on this card in `markConvention`. There is no standard.
- Optional fields (`putts`, `gir`, `fairway`, `cumulative`, `puttsFront`, `puttsBack`, `puttsTotal`) are checked when present.
- `imageQuality` for the photo as a whole: `{"legibility": "GOOD" | "FAIR" | "POOR", "issues": ["BLUR", "LOW_RESOLUTION", "GLARE", "SHADOW", "CROPPED", "ANGLE", "OCCLUDED"]}`.
  Optional. The merged card carries the worse of the two readings. The policy does not use it yet; your app can already use it to
  offer a retake before showing any question when it is `POOR`. An unknown `legibility` fails decoding, so clean it as `extract.py` does.
- Unknown JSON fields are ignored by the CLI (`ignoreUnknownKeys`). Do the same in your own decoder.

## Use your own course data for par

The par row is printed small and readers get a hole or two wrong. Your system already knows the course, so pass it:

```kotlin
val known = Course("Club de Golf", listOf(Hole(1, 4, si = 7), Hole(2, 3, si = 15) /* ... */))
val card = KnownCourse.apply(Consensus.merge(a, b).card, known).card
val decisions = Policy.decide(card, minReads = 2)
```

Par and stroke index then come from your data; the strokes stay exactly as read. Holes are matched by number, so a 9-hole card of
an 18-hole course works. A hole on the card that the course does not have becomes a card-level disagreement and every row is asked.
`Result.parDifferences` lists the holes where the photo said another par. From the CLI: `cli course merged.json course.json`.

Measured on 28 saved readings of synthetic hard cards (85 rows), with the true course as the known course: rows registered with only
a par note went from 10 to 0, accepted rows from 42 to 52, asked rows stayed at 33 and silent errors at 0. Synthetic cards, not handwriting.

## Option A: Kotlin, Android, desktop JVM

There is no published artifact yet (no Maven coordinates). Today you consume the module as source:

- Add this repository as a Git submodule, or copy `core/` into your build, and `include(":core")` in your `settings.gradle.kts`.
- Only the JVM target has been built and tested. Android and desktop use the JVM artifact. Other targets (iOS, macOS, Linux, Windows, JS)
  are declared behind `-PallTargets=true` and have not been built.
- Dependency: `kotlinx-serialization-json` 1.7.3, Kotlin 2.1.0, JVM 17.

```kotlin
import kotlinx.serialization.json.Json
import scorecard.*

private val json = Json { ignoreUnknownKeys = true }

fun decideFromReadings(readingA: String, readingB: String): List<RowDecision> {
    val a = json.decodeFromString(ScoreCard.serializer(), readingA)
    val b = json.decodeFromString(ScoreCard.serializer(), readingB)
    val card = Consensus.merge(a, b).card          // disputed cells and card-level disagreements are marked
    return Policy.decide(card, minReads = 2)       // never corrects a number
}
```

`Consensus.merge` returns a `Result` with the merged `card` and the counts `cellsCompared` and `cellsDisputed`.
`Policy.decide` returns one `RowDecision` per player: `decision`, the strokes exactly as read, `questions` and `notes`.
Use `minReads = 2` for two readings. The default 1 is for tests and simulation.

Other things you can call: `CardValidator.validate(card)` (sums, net, running total, marks, GIR, putts), `Reconciler`, `Diagnoser`,
`Handicap` (WHS course handicap, strokes received) and `Scoring` (Stableford, par/bogey, match play, net double bogey).
Scoring formats and their allowances are in `docs/FORMATOS.md`; team formats (foursomes, greensomes, scramble)
throw `UnsupportedOperationException` on purpose instead of returning a wrong number.

## Option B: any other language (HTTP service)

The decision layer runs as a small HTTP service. It does not read photos and calls no network: you send the readings your own
vision model produced.

```
./gradlew :core:serviceJar
java -jar core/build/libs/scorecard-service.jar serve 8080
```

```
curl -s -X POST http://127.0.0.1:8080/v1/decide --data-binary @request.json
```

Request: `{"readings": [ScoreCard, ScoreCard], "course": Course}`. One or two readings; `course` is optional (your course data, see above).
Response: `{"card", "decisions", "cellsCompared", "cellsDisputed", "parDifferences"}`. `card` is the merged card the decisions refer to.
One reading alone can be at most `ACCEPT_WITH_FLAG`. `GET /health` answers `{"status":"ok"}`.
Errors are JSON `{"error": "..."}`: 400 for a body that is not a valid request, 405 for the wrong method, 413 above 1 MB.

What it is not: there is no authentication, no TLS and no rate limit, and it listens on 127.0.0.1 unless `SCORECARD_HOST` says otherwise.
Put it behind your own gateway. It keeps nothing: no photo, no card, no log of the body. There is no container image yet.

The same steps exist as a command line for scripts and tests (`cli merge`, `cli course`, `cli decide`, JSON on stdout, and
`cli request request.json` for the whole request); each call
starts a JVM, so use the service for anything live.

Shape of `decisions` (the CLI's `decide` prints the same list):

```json
[
  { "player": "L", "decision": "ASK", "strokes": [3, 4, 2],
    "questions": [ { "player": "L", "holes": [17], "options": [7, 1],
                     "reason": "Two independent readings of the photo disagree on this cell", "suggestion": {},
                     "code": "READINGS_DISAGREE_CELL", "check": null } ],
    "notes": [], "noteCodes": [] }
]
```

## Showing the questions

A `Question` has `code`, `player`, `holes` (may be empty), `options` (a few numbers to tap, may be null), `reason` and `suggestion`
(hole number to suggested value). The kinds you will see:

- **A cell the readings disagree on:** one hole, two or three options. One tap.
- **A nine that does not add up:** one hole with the digit that would make it add up as a `suggestion`, or two options (the sum and the printed total).
- **A printed figure that does not add up:** no hole, ask which one is right.
- **A row the reader doubts as a whole** (more than 4 unclear cells): one question for the row. Offer "retake the photo" and "enter this row by hand".
- **A different number of holes or players between the readings:** every row of the card is asked. Offer a retake.

Apply the player's answer yourself, in your data, and mark the cell as confirmed by the player. The core never writes a number.
After applying an answer, run `CardValidator.validate` again. If the nine still does not add up (the player chose a number that
contradicts the printed total), say so and let the player decide.

Build the UI and the translations on `code`, never on the English `reason` text (it is for logs and may change):

| `code` | Show |
|---|---|
| `READINGS_DISAGREE_CELL`, `LOW_CONFIDENCE_CELL` | the cell and its `options`, one tap |
| `SUM_MISMATCH_DIGIT` | the hole, the read value and the `suggestion` that makes the nine add up |
| `SUM_MISMATCH`, `READINGS_DISAGREE_FIGURE` | which figure is right (`options`) |
| `BLANK_CELL` | a number pad for the hole |
| `ROW_DOUBTED`, `MANY_UNCLEAR_CELLS`, `CARD_DISAGREEMENT` | retake the photo, or enter the row by hand |
| `ROW_LENGTH` | retake the photo |
| `CHECK_FAILED` | another check failed; `check` names it (`TOTAL`, `NET`, `CUMULATIVE`, `PUTTS_SUM`, ...) |

Notes have `noteCodes`, one per entry of `notes`, in the same order: `CHECK_WARNING`, `NOT_COVERED_BY_TOTAL`, `PAR_ROW_NOT_READ`,
`PAR_DISPUTED`, `READ_ONCE`. The message of a `CHECK_FAILED` question and of a `CHECK_WARNING` note still carries its numbers
only as English text.

## What this does not do

- It does not make photos readable. On blurry or small photos the reader doubts whole rows, and the policy asks. Measured on
  synthetic hard cards, about 37% of rows are asked, 27% of the correct ones needlessly.
- Two readings that make the same mistake look like agreement and are invisible.
- A wrong digit on a card with no printed totals is not caught by the sums, only by a disagreement between readings.
- No cell coordinates: the reader does not return where each number is, so your app cannot crop the exact cell for a question
  unless you add coordinates to your reader and handle them yourself.
- Team formats (foursomes, greensomes, scramble) are allowances only; per-team handicaps are not implemented.
- Real handwriting is barely measured. On 5 real photos (14 rows) nothing was accepted automatically and nothing passed wrongly,
  which allows a silent-error rate of up to 19% at 95% confidence. On 320 synthetic rows, 0 silent errors (up to 0.9%), but synthetic
  cards do not measure handwriting. Do not quote the synthetic number as reliability on real cards. See [MEASUREMENTS.md](MEASUREMENTS.md).

## Privacy and costs

- The photo goes to whichever vision model you call. Decide consent, retention and the provider yourself. Other players' names are on the card.
- Each photo costs two model calls. `harness/extract.py` shows both backends: the Anthropic API (billed per use) and `claude -p`
  (Claude Code on a subscription, meant for experiments on your own account).

## Test your integration

- Generate cards with known answers: `python3 harness/synth/make_cards.py --n 20 --difficulty medium --seed 1`
  (needs `pillow` and `numpy`; writes to `fixtures/` and `truth/`, git-ignored).
- `harness/run.sh fixtures/card.jpg truth/card.json` runs one photo end to end and prints `SILENT ERRORS`, the number that matters.
- `harness/run_all.sh` runs a batch and prints an AGGREGATE. `SKIP_DONE=1` resumes after a usage limit and
  `harness/redecide.sh` recomputes decisions on saved readings without model calls.
- `gradle :core:jvmTest` runs the unit tests of the core and of the HTTP service.

## License

AGPL-3.0 (`LICENSE`). You can use it commercially, but if you distribute it, or let users use it over a network (for example through
the HTTP service), you must publish your source, including your changes, under the same license. If you cannot do that, open an issue
to ask about a commercial license. This guide is not legal advice.
