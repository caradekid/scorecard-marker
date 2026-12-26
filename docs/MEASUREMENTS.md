# Measurements

How the decision policy works, what was measured and what was not.

## Real cards

Five hand-transcribed cards in `truth/` (images are not in the repo). Arithmetic on the transcriptions:

| Card | Result |
|---|---|
| US 4-player card | 0 findings: all sums, nets and marks consistent |
| Santander handwritten card | 0 errors, 1 warning (hole 7: double circle on a bogey) |
| Vintage partial card | rows D and E verify; row A (adds to 55, card says 51) and row B (blank cell cannot make 41) are flagged |
| Clean green card | both rows verify on all four nines |
| 1960s card, 3 rows | all three rows verify. P2 hole 18 is an overwritten digit: first read 6, corrected to 5 because both readings and both printed figures (IN 59, TOTAL 120) agree with 5 |

First real run with a vision model, **two readings** per photo (`claude -p`, 215 stroke cells in 14 scored rows). Decisions below come
from re-running merge and policy on the real readings of that run after two fixes it exposed (par disagreements and unclear-cell
grouping, below); the model was not called again.

| Card | Strokes right (first reading) | Rows asked | Rows registered with a note | Silent errors |
|---|---|---|---|---|
| green-two-rows | 36/36 | 0/2 | 2/2 | 0 |
| santander | 18/18 | 1/1 (hole 5: readings say 4 and 3) | 0/1 | 0 |
| us-4-player | 70/72 | 2/4 | 2/4 | 0 |
| vintage-1960s | 54/54 | 1/3 (hole 5 and printed OUT and TOTAL differ between readings) | 2/3 | 0 |
| vintage-partial | 33/35 | 4/4 (a photo cut at the fold) | 0/4 | 0 |
| cloth-angled | not scored | 2/2 (the readings found 11 and 18 holes: retake) | 0/2 | n/a |

- Wrong stroke cells: reading A 4, reading B 7. Wrong in both: 3 (us-4-player H hole 6, and two on vintage-partial that may be errors in my transcription of a half-visible card). The sums caught the us-4-player one because it was a single cell.
- No pair of compensating misreads showed up in this run. One did in an earlier single-read run (us-4-player M, holes 13 and 18 read 5 and 4 for 4 and 5, both at high confidence); in this run both readings got M right. A reader that is right or wrong from run to run is the argument for a second reading.
- Where readings differ the player is asked; where they agree and the sums verify, the row is registered. Rows noted only for a par difference between the readings are registered.
- Santander scores 28% on `TOTAL` because the truth also lists GIR, fairway and running-total cells the reader does not return. The strokes and putts are 18/18 each. `eval.py` now prints a separate `STROKES` line.

### Same real photos under the current policy (after the whole-row doubt rule)

Same readings, decisions recomputed with `harness/redecide.sh`, scored with the strict silent-error definition (strokes and printed OUT, IN, TOTAL, HCP, NET). 5 scored photos, 14 rows, 213 of 215 stroke cells right in the merged reading.

| Card | Rows asked | Why |
|---|---|---|
| green-two-rows | 2/2 | the reader doubts all 18 cells of each row |
| santander | 1/1 | the reader doubts all 18 cells |
| us-4-player | 1/4 | two cells where the readings disagree; the other 3 rows are registered with a par note |
| vintage-1960s | 3/3 | row 1: front nine adds to 45, card says 44, plus whole-row doubt; rows 2 and 3: whole-row doubt only |
| vintage-partial | 4/4 | one reading found 18 holes, the other 12 (photo cut at the fold) |
| cloth-angled (not scored) | 2/2 | the readings found 11 and 12 holes |

Totals: ACCEPT 0, ACCEPT_WITH_FLAG 3, ASK 11, silent errors 0, wrong rows asked 2, rows asked although every scored cell was right 9. With 0 failures in 14 rows the 95% upper bound on the silent rate is still 19.3%.

How to read this, honestly:
- On real photos the system accepts nothing automatically. It is safe, it does not yet save the user any work.
- These are 5 low-resolution images from the web, not cards photographed on a course. They were already all `ASK` before the whole-row doubt rule; the rule did not cause this.
- 5 of the 9 needless questions are rows asked only because the reader puts low confidence on the whole row. That looks like a "bad photo" signal, not per-cell doubt (not verified). A structured image-quality field in the reader schema is the proposed next step.
- The rule should not be tuned on these 14 rows: that would repeat the in-sample fit already done on the synthetic seeds. It needs real cards photographed with a phone, at least 10 to 15, before any change.

## Decision policy

`Policy.decide` never changes a number. It registers a row only when every check that applies passed, every
cell is covered by a printed total and the photo was read twice with no disagreement. Otherwise it asks, and the question is built to be answered with one tap:
"holes add up to 60, the card says 59: which one is right?", or "hole 5: 6 or 3?" with the best guess pre-selected.
A row with no printed totals can at most be `ACCEPT_WITH_FLAG`, because nothing can verify it. So can a row read only once
(`minReads = 2` in the CLI): `ACCEPT` means "verified by sums and by two readings", not just by sums.

A passing printed total covers an isolated doubtful cell, but **not a row the reader doubts as a whole**: columns that slide over by
one keep every sum intact. Found on a small blurry synthetic photo where both readings shifted the same way, the reader put 0.5 to 0.7
on all 18 cells and said in its notes that the alignment was uncertain, and the row was still accepted. Now more than 4 cells below the
confidence threshold in one row is one "retake the photo" question, whatever the totals say (across 202 synthetic rows, rows with every
cell doubted were wrong half the time; rows with a handful of doubts, 1 in 155). A par row of one repeated value (the reader's placeholder
when it cannot read the row) is flagged. The 4-cell limit comes from the same sample that exposed the problem; two fresh batches read afterwards (seeds 3 and 4, 60 hard synthetic cards, 171 rows) had no silent error with it.

## Double reading

A sum verifies a nine, not each cell. Two misreads that cancel inside a nine pass every sum check. `extract.py --pair` reads the
photo twice, the second time in a deliberately different order (hole 18 back to 1, one hole at a time), so a slip in one reading
rarely repeats in the other. `Consensus.merge` keeps the first reading's values, puts the other reading's value in `alternatives`,
marks the cell `disputed`, and `Policy` asks the player about it even when the sums pass. A printed total that differs between readings is asked too, and so is a different number of holes or players.
A different **par** is recorded per hole and shown as a note: both readers got the par of a hole or two wrong in the real run, and that must not
stop the strokes from being compared (net, Stableford and marks depend on par; in the product the par should come from the course data).
Many unclear cells in one row are asked once (retake the photo) instead of one question per cell. Nothing is ever chosen automatically.

Limit: a mistake that **both** readings make looks like agreement and cannot be seen. `eval.py --readings` reports how many wrong
cells the two readings share; `run.sh` prints it whenever a truth file is given. That number, measured on real photos, decides
whether two readings are enough.

The printed total is not ground truth. A mismatch can be a misread digit, a misread printed figure, or the player adding wrongly,
so `Diagnoser` returns ranked hypotheses instead of "fixing" the strokes.

## Silent-error simulation

`simulate` corrupts known-good rows with confusable digits (1/7, 4/9, 6/8, 3/5...) and sometimes the printed totals, then
runs the policy. 12 rows from 5 cards, 2000 trials per row (seed 42). "Silent" means a wrong row was registered as ACCEPT.

| cell misread rate | wrong rows registered silently | rows asked | clean rows asked | rows needing no question |
|---|---|---|---|---|
| 1% | 0.3% | 99.7% | 0% | 82% |
| 3% | 0.6% | 99.4% | 0% | 56% |
| 5% | 0.9% | 99.1% | 0% | 38% |
| 10% | 1.0% | 99.0% | 0% | 15% |

Read it as: the checks catch about 99 of every 100 wrong rows, and the rest are errors that cancel out (for example a 1 read as 7 and a 7 as 1 in the same nine).
The cost shows in the last column: the worse the reader, the more questions the player gets.
This noise misreads each cell independently, which real readers do not: the real run above had a cancelling pair at high confidence.
It measures the checks, not any model, and 12 rows is a small base.

Same simulation with two merged readings (no doubt signalled; "repeat" is the chance the second reading repeats the first one's
misread on the same cell, which is unknown and is what a real double-read run measures):

| cell misread rate | repeat 0% | repeat 50% | repeat 90% | rows needing no question (repeat 0%) |
|---|---|---|---|---|
| 1% | 0.00% silent | 0.03% | 0.32% | 68% |
| 3% | 0.00% | 0.13% | 0.35% | 31% |
| 5% | 0.00% | 0.11% | 0.24% | 14% |
| 10% | 0.00% | 0.03% | 0.15% | 2% |

Double reading cuts silent errors by an order of magnitude and costs questions: every disagreement is asked, and each cell now has two
chances to be misread. At a 5% misread rate only about 14% of rows go through untouched. The real readers were wrong on 2% to 3% of stroke cells (4 and 7 of 215),
which this simulation puts at roughly a third of rows untouched; on the real run, 6 of 14 rows were registered and 8 asked. The remedy is a better reader, not fewer checks.

## More photos: synthetic cards

Fourteen rows say little. `harness/synth/make_cards.py` makes as many test cards as you want, with an exact truth file, because the numbers are invented first and the card is drawn from them. It is **not** AI image generation (an AI-drawn card has no reliable truth, so it cannot score anything).

```
pip install pillow numpy
python3 harness/synth/make_cards.py --n 20 --difficulty medium --seed 1   # easy | medium | hard
harness/run_all.sh                                                          # reads every photo twice, prints SUMMARY and AGGREGATE
python3 -m unittest harness/synth/test_make_cards.py                        # deterministic, totals consistent
```

Three layouts (two stacked tables, one wide table, vertical columns as on US cards), 1 to 4 players, optional handicap, net, SI and circle/square marks, handwriting-like digits drawn stroke by stroke with random slant and sloppiness (pen, pencil or blue ink), struck-through corrections on `hard`, then a phone-photo treatment: perspective, rotation, shadow, blur, noise, JPEG. Output goes to `fixtures/` and `truth/` and is git-ignored. Each truth file passes `cli validate`.

`harness/aggregate.py` sums every scored photo and splits real from synthetic: rows, stroke cells right, ACCEPT/FLAG/ASK, silent errors, wrong rows caught by a question, rows asked although correct, and an exact 95% upper bound on the silent rate. Zero failures in 54 rows still allows up to about 5%.

Each photo costs two `claude -p` calls, so a subscription's usage limit can stop a long batch half way. `SKIP_DONE=1 harness/run_all.sh 'synth-hard-3-*'` resumes it: photos that already have `out/<name>.decisions.json` are skipped (they still count in the summary and aggregate). After a policy change, `harness/redecide.sh` re-runs only the decision step over the readings already in `out/` (no model calls), so the aggregate never mixes old and new decisions.

The reader also returns `imageQuality` for the photo as a whole (`legibility` GOOD, FAIR or POOR, and `issues` such as BLUR or LOW_RESOLUTION), separate from its per-cell confidence. The core records it and `Consensus.merge` keeps the worse of the two readings; the policy does **not** use it yet. `harness/quality_report.py` (printed by `run_all.sh` after the aggregate) shows, per legibility, how many rows were wrong and how many rows asked only for whole-row doubt were right: that is the evidence needed before any rule reads the field. Readings made before the field existed show as `none`.

First measurement of `imageQuality` (20 fresh hard cards, seed 4, 53 rows, read with the new prompt):

| Legibility | Photos | Rows | Wrong rows | ACCEPT | ASK | Asked only for whole-row doubt: wrong / right |
|---|---|---|---|---|---|---|
| GOOD | 1 | 2 | 0 | 2 | 0 | 0 / 0 |
| FAIR | 13 | 36 | 1 | 28 | 8 | 1 / 7 |
| POOR | 6 | 15 | 4 | 1 | 14 | 0 / 8 |

- No silent error. The same 20 photos read with the previous prompt gave the same picture (20 rows asked and 6 wrong, against 22 and 5): adding the field did not change how the reader behaves beyond run-to-run noise.
- The judgement does separate photos: 4 of 15 rows wrong on POOR photos, 1 of 36 on FAIR ones.
- It does not justify relaxing the whole-row doubt rule: the one wrong row on a FAIR photo was asked **only** because of that rule. Relaxed outside POOR photos, it would have been a silent error. The policy therefore still ignores the field.
- Where it helps is in the app: on a POOR photo, offer a retake before any question (14 of those 15 rows were asked anyway).
- 53 rows are enough to drop the idea, not to tune anything.

What this measures: layout, light, geometry and the decision layer on volume. What it does **not** measure: real handwriting. The digit shapes are mine, so a reader tuned on them proves little. Keep the real photos as the number that counts and report the groups separately.

## What was NOT measured

- Handwriting from real players at volume: synthetic cards test everything except that. Double reading on more than the five real cards above: 215 cells and 14 rows is a small base, and the photos are mostly stock images, not cards photographed on a course by players.
- The transcriptions in `truth/` are my own reading of low-resolution photos. They are a baseline, not ground truth. Check them against the cards.
- Only the JVM target was built and tested.
- Two readings that make the same mistake, and a wrong digit on a card with no printed totals, stay invisible to the checks.
- Team formats (foursomes, greensomes, scramble) are modelled as allowances only; per-team handicaps are not implemented.
- Rules and allowances are as I read them from the WHS pages in `docs/FORMATOS.md`. Verify against the current edition.
