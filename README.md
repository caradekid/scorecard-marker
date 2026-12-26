# Scorecard Marker

Reads a photo of a golf scorecard and tells you which scores to trust. In golf, the marker is the person who checks your card.

A vision model only transcribes the card. A Kotlin layer then decides, for each player:

| Decision | Meaning |
|---|---|
| `ACCEPT` | Every applicable total adds up and two readings agree |
| `ACCEPT_WITH_FLAG` | Nothing contradicts the card, but something could not be verified |
| `ASK` | A check failed, a cell is unreadable or the readings disagree. The player is asked |

It never changes a number by itself.

**Status: experimental.** On 5 real photos (14 rows) nothing wrong was accepted, but nothing was accepted automatically either. Testing with more real cards is still pending.
See [Measurements](docs/MEASUREMENTS.md) before relying on it.

## Read a photo

On macOS or Linux. You need Java 17+, Python 3.9+ and one of these:

- [Claude Code](https://claude.com/claude-code), logged in with a Claude subscription.
- An Anthropic API key: `export ANTHROPIC_API_KEY=...` and `pip install anthropic`. Billed per use.

```
git clone https://github.com/caradekid/scorecard-marker && cd scorecard-marker
python3 harness/decide.py ~/Downloads/card.jpg
```

You get one decision per player, with the questions to ask:

```
Ana: ACCEPT
Ben: ASK
  ask: hole 9: Two independent readings of the photo disagree on this cell. Options: 4 or 5
```

Add `--json` for the full response (see [Integration](docs/INTEGRATION.md)). The first run downloads the build tools. Each photo is read
twice, so it costs two model calls. The photo is sent to Anthropic, and it may show other players' names.

To score the reading against a hand transcription: `harness/run.sh fixtures/card.jpg truth/card.json` (see `truth/` for the format).

## Use the decision layer

It works on JSON and calls no network, so you can bring any reader.

```
./gradlew :core:jvmTest
./gradlew :core:cli --args="validate truth/vintage-partial.json"
./gradlew :core:serviceJar && java -jar core/build/libs/scorecard-service.jar serve 8080
```

Only the JVM target is built and tested.

## Documentation

- [Integration](docs/INTEGRATION.md): use it from your app.
- [How it works](docs/FOUNDATIONS.md): architecture, decisions and known gaps.
- [Measurements](docs/MEASUREMENTS.md): what was tested and what was not.
- [Game formats](docs/FORMATOS.md): handicap and scoring rules (World Handicap System).
- [Contributing](CONTRIBUTING.md)

## License

Copyright (C) 2026 Eloy Rodríguez Sánchez.

[AGPL-3.0](LICENSE). If you distribute it or offer it over a network, you must publish your source under the same license.
For a commercial license, open an issue.

Dependencies: Kotlin, kotlinx.serialization and Gradle (Apache-2.0), NumPy (BSD), Pillow (MIT-CMU), anthropic (MIT).

This project is not affiliated with or endorsed by any golf federation or governing body.
