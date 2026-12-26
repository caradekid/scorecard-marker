# Formats and standards the package encodes

Everything here is implemented in `core/src/commonMain/kotlin/scorecard/`. Sources are the
World Handicap System (WHS) Rules of Handicapping. Check them before shipping: rules get revised.

- USGA Rules of Handicapping, Rule 3.1 and Appendix C: https://www.usga.org/handicapping/roh
- R&A Rules of Handicapping, Rule 3: https://www.randa.org/roh/the-rules-of-handicapping/rule-3
- R&A Appendix C (handicap allowances by format): https://www.randa.org/roh/appendices/appendix-c

## Scoring formats (`GameFormat`, `Scoring`)

| Format | What counts | Allowance (as implemented) |
|---|---|---|
| Stroke play | Total strokes, net = gross minus playing handicap | 95% |
| Stableford | Points per hole: `max(0, 2 - (strokes - received - par))` | 95% |
| Par/Bogey | Hole won/halved/lost against par, net of strokes received | 95% |
| Maximum score | Stroke play with a cap per hole | 95% |
| Four-ball stroke play / Stableford | Better ball of the pair | 85% |
| Four-ball par/bogey | Better ball of the pair | 90% |
| Match play | Hole by hole, difference between handicaps | 100% of the difference |
| Four-ball match play | Better ball, hole by hole | 90% of the difference |
| Foursomes | Alternate shot (team handicap) | 50% of combined |
| Greensomes | Both drive, then alternate (team handicap) | 60% of combined |
| Scramble | Team picks best shot each time | 25% (team) |

Team formats need a per-team calculation that depends on pair composition. `Handicap.playingHandicaps`
throws `UnsupportedOperationException` for them on purpose, instead of returning a wrong number.

## Handicap arithmetic (`Handicap`)

- Course handicap = `round(index * slope / 113 + (courseRating - par))`, with .5 rounded up.
- Strokes received on a hole: `n / holes` plus one extra on holes whose stroke index is `<= n % holes`.
- A plus handicap gives strokes back, from the easiest holes (highest stroke index).
- Net double bogey (max score for handicap purposes): `par + 2 + strokes received`.
- Without a handicap index, the cap for adjustment is `par + 5`.

## Marks on paper cards (`Mark`, `Relation`, `markConvention`)

There is no standard. In the four test cards, one card circles birdies (circle = under par), another
circles bogeys and double-circles double bogey or worse. Each card therefore carries its own
`markConvention`, and the validator checks the marks against the strokes under that convention.

## Cross-checks on a transcribed card (`CardValidator`)

1. Front/back nine sum against the printed OUT/IN. Blank cells are tolerated, but an impossible partial sum is an error.
2. OUT + IN against the printed TOTAL.
3. Total minus handicap against the printed NET.
4. Running total to par against the printed cumulative row.
5. Marks against strokes, under the card's mark convention (warning, not error).
6. Putts never exceed strokes, putts sums against printed sums.
7. Green in regulation: true iff `strokes - putts <= par - 2` (skipped when putts is 0).
8. A fairway mark on a par 3 (warning).

What these cannot do: catch two errors that cancel each other out, or a wrong digit in a card with no printed totals.

## Reconciler

If a nine does not sum to the printed total, `Reconciler` searches the reader's alternative digits (e.g. 6 or 8)
for the combination that makes the sum right with the fewest changes (max 3). One best answer: `FIXED`.
Several equally good: `AMBIGUOUS`, a person decides. None: `UNSOLVABLE`. It never invents digits the reader did not offer,
except for a single blank cell, which it can derive from the total.
