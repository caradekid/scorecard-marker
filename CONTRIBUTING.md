# Contributing

## Rules

- Reliability comes first. A wrong score registered without asking (a silent error) is the failure that matters. Do not trade it for fewer
  questions without a measurement on cards that were not used to design the change.
- Say what was measured and what was not. Results on synthetic cards are not results on handwriting.
- Never commit card photos or anything with a player's name, licence number or signature.

## Tests

```
./gradlew :core:jvmTest
pip install -r requirements.txt
python3 -m unittest harness/test_eval.py harness/test_extract.py harness/test_decide.py harness/test_quality_report.py harness/synth/test_make_cards.py
```

## License of contributions

By sending a pull request you agree that your contribution is licensed under AGPL-3.0, and that Eloy Rodríguez Sánchez may also
license it under other terms, including commercial ones.
