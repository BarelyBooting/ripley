# How RIPley was developed

RIPley was written almost entirely by AI coding agents. This page explains how that worked and who is responsible for what.

## Who did what

The owner and maintainer is Tony Atkins. He decided what RIPley should be, set the priorities, made every product, licensing and security decision, tested release candidates on his own phone, and approves each release.

The engineering was done by Claude Code, Anthropic's coding agent, running Claude models. The agents wrote the Kotlin app, the native bridge and patch layer around the RIPlib renderer, the tests and test tools, and most of the documentation. Several agent sessions often worked in parallel on separate branches, each with a narrow task, and their work was merged after review and testing.

The project started from an earlier alpha version of RIPley, which the agents rebuilt in Kotlin and Jetpack Compose.

## How decisions were made

Agents did not decide scope, licensing or release questions on their own. When work reached one of those questions, it stopped and the question went to the owner. His rulings were recorded in a decision log with the date, and later work had to follow them. Some examples:

- Historical Borland fonts and TeleGrafix icons whose redistribution rights could not be established are not shipped. The agents researched freely licensed replacements instead.
- The 8x8 font used for RIP text (font 0) was drawn by an AI agent, glyph by glyph, as ASCII art. Codes 00h to 7Fh come from the Atlas 286 project's original font, which was drawn without any font file, ROM or screenshot open and then checked against tables of common PC fonts; glyphs that matched were redrawn. Codes 80h to FFh were drawn for RIPley and checked against the Dominus font. The owner accepted both halves as original work under the MIT license. The method is recorded in `fonts/font0/README.md`.
- SSH host keys are checked strictly. A changed key is refused, and replacing it needs a separate confirmation.
- RIPley's own code is MIT licensed. Third-party parts keep their own licenses.
- There is no telemetry, analytics or advertising.

Routine engineering choices, such as picking a well-maintained library version, were made by the agents and recorded in the same log.

## How the work was checked

The agents were required to show evidence for claims, not just make them:

- Unit tests, Android device tests on emulators, host-side tests of the native renderer, and fuzzing of the renderer with sanitizers.
- Tests for important bugs had to fail on the old code and pass on the fixed code.
- Test results are reported as PASS, FAIL, SKIP or COULD NOT RUN, and a test that could not run is never counted as a pass. This rule exists because of a real mistake: one internal report counted tests that had skipped themselves, because a required test server was not running, as passes. The record was corrected, and the test harness was changed so a missing prerequisite cannot be reported as a pass.
- Emulator results and the owner's manual testing on a real phone are recorded separately, because they are different evidence.

## What this means for you

AI agents can be wrong in confident ways. The checks above catch many mistakes, but not all of them, and RIPley is a beta. If something looks wrong, in the code, the docs or the app, please [open an issue](https://github.com/BarelyBooting/ripley/issues).

From the first public release on, development happens in the open on GitHub. Issues and pull requests drive the work, the maintainer decides what is accepted, and the same testing rules apply to changes from anyone, human or agent.
