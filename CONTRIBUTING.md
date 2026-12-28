# Contributing to RIPley

Thanks for your interest. RIPley is a small hobby project with one maintainer, so the process is light, and a few things matter a lot.

## Start with an issue

Every substantial change starts as a [GitHub issue](https://github.com/BarelyBooting/ripley/issues/new/choose). There are forms for:

- **Bug reports**: something broken or wrong.
- **Compatibility reports**: a board, graphics mode or keyboard that works or doesn't.
- **Feature requests**: a problem you want solved.

The maintainer decides which issues are accepted and in what order. Please wait for an issue to be accepted before you spend time on a large pull request. Small fixes such as typos and broken links can go straight to a pull request.

## Keep private things out of public issues

Issues, comments and pull requests are public. Do not post:

- passwords, SSH keys or other credentials;
- private host names, IP addresses or ports;
- unredacted session logs or screenshots that show handles, messages or private details;
- details of a security problem. Report those privately instead; see [SECURITY.md](SECURITY.md).

## Writing a good bug report

- RIPley version (shown under About) and how you installed it.
- Phone model and Android version.
- SSH or Telnet, graphics setting (RIP 1.54, RIP 2.0, RIP 2.0 with extras or ANSI only), typing mode (Instant or Compose), and keyboard (on-screen, USB or Bluetooth).
- Steps to reproduce, starting from the home screen.
- What you expected and what happened.
- Sanitized evidence: a screenshot with private details blurred, or a small RIP file that shows the problem, if you have the right to share it.

If the problem only happens on one board, say which BBS software it runs if you know.

## Pull requests

- Link the issue the pull request addresses.
- Keep each pull request to one change.
- Describe what you changed and how you tested it. Say whether you ran the unit tests, lint, and the device tests, and on which emulator or phone.
- If the change touches SSH, host keys, input handling, storage or the native renderer, say what the security or privacy impact is.
- Add or update tests for behavior you change. A test for a bug should fail before the fix and pass after it.
- Never weaken a test or a check to make it pass. A test that cannot run because something it needs is missing must report that, not pass.
- Do not add analytics, telemetry, advertising, accounts, or new Android permissions.
- Only add files you have the right to contribute. Third-party code, fonts and artwork need a license compatible with redistribution, and their notices go in `THIRD_PARTY.md`. Do not add RIP files, screenshots or captures from other people's boards without permission.

Build and test instructions are in [docs/BUILD.md](docs/BUILD.md).

A green CI check does not mean everything passed. CI runs the JVM unit tests, lint and the build, but not the device or lab suites, and two unit tests skip there because they need private files (a historical RIP corpus and a live-board capture). A skipped test did not run; it is not a pass. If your change touches the terminal, RIP drawing, input or connections, say in the pull request which device tests you ran and where. The section "What CI does not test" in [docs/BUILD.md](docs/BUILD.md#what-ci-does-not-test) has the details.

CI runs on every pull request. A maintainer reviews and merges. Workflows from forks run without access to any secrets, and release signing never happens in CI for pull requests.

## License of contributions

RIPley's own code is under the MIT License (see [LICENSE](LICENSE)). By submitting a contribution, you agree that it is licensed under the same terms, unless you clearly mark it otherwise and the maintainer agrees.

## AI-assisted contributions

RIPley itself was developed with AI coding agents (see [AI-DEVELOPMENT.md](AI-DEVELOPMENT.md)), so AI-assisted contributions are fine. You are still responsible for what you submit: understand it, test it, and make sure you have the right to contribute it.
