## Linked issue

Closes #

Substantive changes start from an issue the maintainer has accepted. Small fixes such as typos can skip this.

## Summary

What changed, and why.

## Tests

List what you ran and how each one ended. Use PASS, FAIL, SKIP (with the reason) or COULD NOT RUN (with what was missing). A test that could not run is not a pass, so please do not count it as one.

- [ ] `./gradlew :app:testDebugUnitTest`:
- [ ] `./gradlew :app:lintDebug`:
- [ ] `./gradlew :app:assembleDebug`:
- [ ] Device or emulator tests, if the change touches UI, input or connections:
- [ ] Manual check on a real device (say which device and Android version):

## Security and privacy

Does this change touch host-key checks, credentials or password input, logging, network handling, parsing of data from a BBS, permissions or stored data? If so, describe the impact. If not, write "None".

## New files and licensing

If you added a font, image, icon, fixture or other asset, or a new dependency, give its source and license. Only add material you have the right to contribute. RIPley's own code is MIT licensed; see LICENSE and THIRD_PARTY.md.

- [ ] I have not included passwords, private host details, real session captures or personal information in the code, tests or this description.
