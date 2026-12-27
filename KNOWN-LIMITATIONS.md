# Known limitations

This is RIPley 0.9.1, a public beta. 0.9.1 adds privacy and safety features (see [CHANGELOG.md](CHANGELOG.md)); the test results below are from 0.9.0 unless they say otherwise. These are the things we know about. If you hit something that is not here, please [open an issue](https://github.com/BarelyBooting/ripley/issues).

## Features that are not there yet

- **File transfers are ZMODEM only.** No XMODEM or YMODEM, no resume, one file per upload, and a 1 GB limit. Keep RIPley open during a transfer; if Android closes it, an incomplete file can remain.
- **One SSH key, Ed25519 only.** It cannot be exported or backed up, and using it does not ask for a fingerprint or PIN, so anyone with your unlocked phone can use it.
- **Password managers can fill the connect form only,** not the password dialog for saved boards.
- **Fixed 80x25 terminal.** The text grid does not resize, also after a rotation. Scrollback keeps the last 1,000 lines of the current session and is gone when the session ends. There is no session logging.
- **No sound.** Sound and music commands in RIP content are ignored.
- **64-bit only.** Builds are made for `arm64-v8a` (phones) and `x86_64` (emulators). There is no 32-bit ARM build. Android 10 (API 29) or newer is required. The release is one universal APK with both.
- **The APK is not minified** (R8 is off), so it is larger than it needs to be.

## Graphics

- **Fonts and icons are stand-ins.** The historical Borland BGI fonts and TeleGrafix icons cannot be redistributed, so RIPley uses freely licensed replacement fonts. Their sizes were tuned against measurements of RIPterm 1.54, but text in RIP pictures will not look exactly like RIPterm. Pictures that rely on RIPterm's built-in icons draw no icon.
- **No full reference comparison.** Rendering is checked against stored hashes from our own test renders, plus spot comparisons with RIPterm 1.54 for fonts, line patterns and a few other features. Some sample pictures still show visible differences from RIPterm, mostly in text drawn with stroke fonts.
- **RIP 2.0 is experimental.** Support is based on a draft 2.0 text ("ALPHA 4") and has not been checked against a shipping 2.0 terminal.
- **Coordinate sizes.** Streams that change the RIP coordinate size are converted to the default size. Commands that cannot be represented are dropped, not clamped: values above 1295, poly-bezier layouts, commands outside the RIP 2.0 table and base-64 numbers that are not coordinates. Such a picture draws without those commands, so it may be missing parts.
- **No mouse hover.** RIP buttons and clickable areas respond to taps only.

## Security and connections

- **Telnet is unencrypted.** Anything you type on a Telnet session, including passwords, can be read by anyone on the network path. RIPley warns before each Telnet connection. Prefer SSH.
- **Password prompts are not always detected.** The hidden **Password** entry is there for you to use; RIPley cannot recognize every board's password prompt on its own.
- **Trusted SSH host keys.** The list cannot show the host name of a hashed entry, and does not list revoked or certificate-authority lines.
- **Blocking works by host name only.** A blocked board can still be reached under another name or its IP address. RIPley cannot filter what a board sends or block people inside a board.
- **Saved data is not encrypted at rest.** Saved BBS entries, the most recent connection record and trusted host keys sit in the app's private storage, which Android protects from other apps, but RIPley does not encrypt them further. No passwords are stored.
- **Dependency signatures are only partly checked.** The build verifies a SHA-256 checksum for every downloaded dependency. Gradle's PGP signature verification is not turned on yet. See [docs/BUILD.md](docs/BUILD.md).

## Issues seen in testing

- **One responsiveness test failure is still unexplained.** This test connects to a board that draws expensive RIP graphics without a pause, and checks that a tap shows its result, and that the Disconnect question appears, within 3 seconds each. In the final qualification rounds of 0.9.0 (release build, API 36 emulators) it passed on the wide emulator (tap 415 ms, question 1086 ms). On the narrow emulator it failed once: the Disconnect question took 6.2 seconds, while the app's main thread was never blocked for more than 122 ms. That run was not traced, so its cause is open.
  - Two more runs on the same build and emulator were traced. One passed. The other failed on the tap step (4.2 seconds), and its trace shows why: the app handled the tap at once and kept drawing frames every 20 to 60 ms. The time went into the test framework waiting for the screen to go idle, which never happens while a board keeps drawing. That is a delay in the test, not in the app. The owner accepted this trace as qualifying evidence for 0.9.0.
  - What you see on the phone is the frame timing, which was on time in every traced run. A better test, timed from the raw tap to the first frame that shows the result, is planned (see the issue tracker).

- **Hardware keyboard typing on the wide emulator: open, not reproduced since RC7.** In RC7 testing the hardware-keyboard test failed 2 of 10 times inside longer runs on the wide (448 dp) emulator, and the build before failed it 2 of 8 times. Keyboard focus was on the terminal in every logged run, so the cause is unknown. On the 0.9.0 code it passed 15 of 15 runs on its own on each emulator and in every full test run, including both final rounds. It has not been seen on a phone. If it happens to you, a report with your keyboard and Android version would help.
- **One masked-password check failure: open, not reproduced since RC7.** The test that checks a masked entry never reaches the history, the composer, the saved profiles or the log failed once in 7 RC7 runs and passed every time after, including every full test run on the 0.9.0 code and both final rounds. No cause was found.

Fixed in 0.9.0: a tap in the hostile-stream test sometimes landed on the wrong control (1 of 4 RC7 runs), because the session controls moved when a RIP scene reset. The controls now stay in place.

## Physical device testing

- **Android 10 to 15 are untested.** RIPley installs on Android 10 (API 29) and later, but this build was qualified only on Android emulators running API 36. It may work on older versions; we have not checked.
- **No phone test of this exact build.** The owner tested the previous release candidate on a physical Android phone (RC7 build): SSH connection and login, RIPscrip graphics, menu navigation and an ANSI door game. 0.9.0 itself has been tested on emulators only. TalkBack, physical keyboards and other devices have not been tested by hand.

## Distribution

- RIPley is distributed through GitHub Releases, and through Google Play to closed-test members.
- Private pre-release builds were signed with a different key. Android will not install this release over them, so you must uninstall them first; an in-place update is refused and the old build stays installed. Uninstalling RIPley deletes your saved BBS list and the SSH host keys you trusted. RIPley never stores passwords, so none are lost. After reinstalling, each SSH board asks you to verify its key again. There is no migration. Later releases signed with the same key will update 0.9.0 in place and keep your BBS list and trusted keys.
- Signed release builds are not claimed to be byte-for-byte reproducible. See [docs/BUILD.md](docs/BUILD.md).
