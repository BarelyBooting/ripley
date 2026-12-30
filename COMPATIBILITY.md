# Compatibility

What RIPley 1.0.10 is built for, what it has been tested on, and how to tell us about a board that works or doesn't.

## Android

| | |
|---|---|
| Minimum Android version | Android 10 (API 29) |
| Target Android version | API 37 |
| CPU architectures | `arm64-v8a`, `x86_64` |
| Permissions | Internet, and running a foreground service so an open session stays connected while you use another app |

The build is one universal app, 1.0.10 (versionCode 1001099), with native code for both architectures. There is no 32-bit ARM build. Values are from `app/build.gradle.kts` and `app/src/main/AndroidManifest.xml`.

1.0.0 was tested on emulators with Android 10 (API 29) and Android 16 (API 36). Android 11 to 15 were not part of that test.

## Tested on

These counts are from the tests of 0.9.0. Later versions are described in [KNOWN-LIMITATIONS.md](KNOWN-LIMITATIONS.md).

| Where | What |
|---|---|
| JVM (build machine) | 194 unit tests from a clean build: 193 passed, 1 optional test skipped (it needs a private capture), 0 failed |
| Android emulator, API 36, x86_64, 1080x2400 ("narrow") | final round with the signed release APK: 63 device tests passed, 1 failed (the responsiveness timing test, see [#13](https://github.com/BarelyBooting/ripley/issues/13)), 2 optional screenshot tests skipped; font scale 1.3 and 2.0, 8 of 8 each; hardware keys 15 of 15; upgrade and reinstall paths |
| Android emulator, API 36, x86_64, 1344x2992 (448 dp wide) | final round with the signed release APK: 64 passed, 0 failed, 2 optional skipped; font scale 1.3 and 2.0, 8 of 8 each; hardware keys 15 of 15 |
| Android emulator, API 29 | touch and RIP click tests on an earlier development build, not on 0.9.0 |
| A physical Android phone (RC7 build) | manual use of RC7, the previous release candidate, not 0.9.0: SSH connection and login, RIP graphics, menu navigation, an ANSI door game |

Emulator results and manual phone use are different kinds of evidence. Neither shows that every phone or every board works.

## Connections

- **SSH**, with password or keyboard-interactive login. The emulator tests cover RSA, ECDSA P-256 (`ecdsa-sha2-nistp256`) and Ed25519 (`ssh-ed25519`) host keys. On Android versions older than 13, Ed25519 signatures are checked with a bundled Bouncy Castle library. The terminal is requested as type `ansi`, 80 columns by 25 rows.
- **Telnet**, unencrypted.

## Graphics

| Mode | Status |
|---|---|
| ANSI text (80x25, CP437) | supported |
| RIPscrip 1.54 | supported, with the font and icon differences in [KNOWN-LIMITATIONS.md](KNOWN-LIMITATIONS.md) |
| RIPscrip 2.0 | incomplete, based on a draft specification and on RIPterm 2.30's pictures |
| RIP 2.0 with extras | unofficial additions, see [RIP compatibility](docs/RIP-COMPATIBILITY.md) |
| Sixel | pictures up to 1280 x 1024 and 256 colors in the text screen, when chosen for the board; a text cell counts as 8 x 16 |

RIPley does not yet publish a per-command compatibility matrix for RIPscrip. If a picture draws wrongly, a compatibility report is the most useful thing you can send.

## Keyboards

The on-screen keyboard and the app's key bar work everywhere. USB and Bluetooth keyboards have been exercised on emulators only; see [KNOWN-LIMITATIONS.md](KNOWN-LIMITATIONS.md).

## Reporting a board

Use the **Compatibility report** form in [GitHub Issues](https://github.com/BarelyBooting/ripley/issues/new/choose). Reports of boards that work are as welcome as reports of ones that don't. Useful details:

- the RIPley version, phone model and Android version;
- SSH or Telnet, and the graphics setting (RIP 1.54, RIP 2.0, RIP 2.0 with extras, Sixel or ANSI only);
- the BBS software, if you know it;
- what happened and what you expected;
- a screenshot with your handle and any private details blurred.

Only name a board publicly if it is a public board, and ideally with the sysop's blessing. Never post passwords or private host names.
