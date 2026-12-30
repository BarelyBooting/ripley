# RIPley

A modern Android terminal for classic bulletin board systems.

RIPley: Retro BBS Terminal connects to BBSes over SSH or Telnet. It shows ANSI text, plays ANSI music and draws RIPscrip graphics, the 640x400 vector pictures with clickable buttons that some boards sent in the 1990s. Plenty of boards still run today, many of them reachable over the internet. RIPley is meant to be a decent native Android client for them, RIP graphics included.

It is free software. RIPley's own code is under the MIT License.

**Status: 1.0.10 is in closed testing on Google Play.** The latest download on GitHub is the public beta 0.9.1. [CHANGELOG.md](CHANGELOG.md) lists what is new since then, and the user guide and known limitations describe 1.0.10. Read [KNOWN-LIMITATIONS.md](KNOWN-LIMITATIONS.md) before you rely on it.

| | |
|---|---|
| ![Home screen](docs/images/home.png) | ![Add BBS form](docs/images/add-bbs.png) |
| ![Offline graphics demo with the session controls](docs/images/terminal.png) | ![SSH host-key check on first connection](docs/images/hostkey.png) |

The screenshots were taken on an Android emulator with made-up example boards and a local test server. They are examples, not proof that every board works.

## Install

RIPley is distributed as an APK on the [GitHub Releases](https://github.com/BarelyBooting/ripley/releases) page. It is not yet listed publicly on Google Play, but a closed test is open there: see [Help test RIPley on Google Play](https://github.com/BarelyBooting/ripley/issues/30) if you would like to join.

You need:

- Android 10 or newer (API 29).
- A 64-bit ARM phone (`arm64-v8a`). The release is one universal APK that also includes `x86_64` code for emulators. 32-bit ARM devices are not supported.

Steps:

1. Download `RIPley-0.9.1.apk` and `SHA256SUMS` from the release.
2. Check the file. On Linux or macOS run `sha256sum -c SHA256SUMS` (on Windows, `certutil -hashfile <file> SHA256` and compare by eye).
3. Optionally, check the signature with the Android SDK's `apksigner verify --print-certs <file>`. The certificate SHA-256 digest must be `ef663a9d32cfba3711d0bfe97fefbf4e64b98b720acb1bdae196688a94856be6` (in colon form, `EF:66:3A:9D:32:CF:BA:37:11:D0:BF:E9:7F:EF:BF:4E:64:B9:8B:72:0A:CB:1B:DA:E1:96:68:8A:94:85:6B:E6`), from the certificate "CN=RIPley release signing key, O=RIPley".
4. Copy the APK to the phone, open it from Files, and allow "Install unknown apps" for that app when Android asks. You can turn that permission off again afterwards.

If you ran a private pre-release build, read the upgrade note in the release notes first. Since v0.9.0, releases are signed with a new, dedicated release key, so Android will not install them over those builds: you must uninstall the test build first, then install the release. 0.9.1 installs over 0.9.0 and keeps your data. Uninstalling RIPley deletes your saved BBS list and the SSH host keys you trusted. RIPley never stores passwords, so none are lost. After reinstalling, each SSH board asks you to verify its key again. Android backup does not bring the data back, so write down your BBS list before you uninstall.

## First connection

1. Open RIPley, read the short terms of use and tap **I agree**. Then tap **Add BBS**.
2. Leave **Telnet (unencrypted)** selected, or pick **SSH (encrypted)** if the board offers it. The port follows the protocol (23 or 22) unless you typed your own.
3. Enter the host name or IP address. For SSH, also enter the SSH username.
4. Leave **Graphics compatibility** on RIP 1.54 unless you have a reason to change it.
5. Tap **Connect**, or **Save** to keep the entry for later.

For SSH, RIPley asks for the SSH password when you connect. It is used for that one connection and never saved. Most boards then show their own login screen in the terminal, where you log in with your BBS handle and password as usual.

There is also an **Offline graphics demo** on the home screen that draws a built-in RIP picture without touching the network.

The [user guide](docs/USER-GUIDE.md) covers the terminal screen, the key bar and the input modes in more detail.

## SSH, Telnet and host keys

SSH is encrypted. Telnet is not: everything you type on a Telnet session, including your BBS password, crosses the network in clear text. RIPley tells you so before your first call to a Telnet board. Use SSH when the board offers it.

SSH host keys are checked strictly:

- The first time you connect to a host, RIPley shows the server's key fingerprint and asks whether to trust it. No password is sent before you accept, and not answering within 60 seconds counts as a refusal.
- If a host you trusted later presents a different key, RIPley refuses the connection and shows both fingerprints. A changed key can mean the board moved to a new server, or that someone is intercepting the connection. Ask the sysop through some other channel. Replacing the saved key takes a separate, explicit confirmation.

SSH login is by password (or keyboard-interactive). Public-key login is not supported yet.

## Graphics

Each saved BBS has a graphics setting:

- **RIP 1.54** (default). The RIPscrip version most boards expect.
- **RIP 2.0.** Based on the draft 2.0 text and on measured pictures of RIPterm 2.30. Incomplete. Use it if a board offers RIP 2.0.
- **RIP 2.0 with extras (unofficial).** RIP 2.0 plus gradients, see-through fills, rotated ovals and a few more commands. Not part of any RIP standard, and only useful on boards that were made for it.
- **ANSI with Sixel pictures.** Text with pictures in it, for boards that send Sixel. RIP is not offered.
- **ANSI only.** No RIP probe is sent. Use this if a board's graphics look wrong.

During a session you can switch between the RIP picture and the plain ANSI text view of the same session. RIPley never recolors or stretches the board's artwork.

Text inside RIP pictures is drawn with freely licensed stand-in fonts, because the original Borland and TeleGrafix font files cannot be redistributed. It will not look exactly like RIPterm did. The original RIP icons are not included for the same reason. For the world map that many MajorBBS and Worldgroup boards use, RIPley has one of its own.

## Typing

There are two typing modes:

- **Instant**: each key goes to the board as you press it. This suits menus, door games and anything that reacts to single keys.
- **Compose**: you type a line in a box and press **Send**. This suits messages and chat.

A key strip above the keyboard gives you Esc, Tab, Ctrl and the four arrow keys. Swipe it sideways for Enter, Backspace, and the navigation and function keys. Hardware and Bluetooth keyboards also work. When a board asks for a password, the **Password** button lets you type it hidden. Hidden entries are sent to the board and then forgotten. They are not shown, kept in history or saved.

## Privacy

RIPley has no telemetry, analytics, advertising, crash reporting or accounts, and no server of its own. It asks for Internet access, and for Android's permission to keep an open session running while you use another app. It connects only to the hosts you enter. The only other web request it can cause is opening the privacy policy in your browser, and only when you tap **Privacy policy** under About. The full policy is at <https://barelybooting.com/ripley/privacy/>.

Stored on the phone, in the app's private storage:

- your saved BBS entries (name, host, port, protocol, graphics setting, SSH username, the optional BBS handle reminder, favorite flag and the time of your last connection);
- a record of your most recent connection (host, port, protocol, graphics setting and SSH username);
- the SSH host keys you chose to trust;
- that you accepted the terms of use, and the hosts you blocked.

Not stored: passwords and session contents. Cloud backup and device-to-device transfer are turned off for all of the app's data.

Deleting a board also removes the most recent connection record when it is for that board. **Clear connection data** under About removes that record and, only if you tick the box, all trusted SSH host keys; each SSH board then asks you to verify its key again. To erase everything, clear the app's storage in Android settings or uninstall it.

**Report this board** (in a board's menu or on the session screen) opens an email draft to hello@barelybooting.com in your own email app, holding only the board's host name and port. RIPley sends nothing itself; you decide whether to send it. RIPley cannot filter what a board sends, block people inside a board, or take a board down; the board's operator is the first contact. A blocked host stays blocked until you unblock it under About.

Since 0.9.1, RIPley removes the AndroidX emoji font initializer, which could otherwise ask Google Play services to download an emoji font. RIPley draws BBS text with its own fonts.

## Reporting problems

- Bugs, compatibility reports and feature ideas: [GitHub Issues](https://github.com/BarelyBooting/ripley/issues). Please do not post passwords, private host names or unredacted logs.
- Security problems: report them privately, as described in [SECURITY.md](SECURITY.md).
- Contributing code or docs: see [CONTRIBUTING.md](CONTRIBUTING.md).

## Building from source

See [docs/BUILD.md](docs/BUILD.md). The build produces an unsigned APK. Release APKs on GitHub are signed by the maintainer.

## License

RIPley's own source code is licensed under the MIT License, Copyright (c) 2026 Tony Atkins. See [LICENSE](LICENSE).

Third-party parts keep their own licenses: the RIPlib renderer (MIT), the Dominus font (SIL Open Font License 1.1), the Hershey stroke fonts (Hershey use notice), the DosWorld dwbgi PO fonts in the source tree (CC0 1.0), AndroidX and Kotlin libraries (Apache 2.0), JSch (BSD and ISC) and others. See [NOTICE](NOTICE) and [THIRD_PARTY.md](THIRD_PARTY.md). The app shows the same license texts under About.

## RIPscrip and TeleGrafix

This product uses RIPscrip, a graphics protocol language published by TeleGrafix Communications, Inc. as the RIPscrip Graphics Protocol Specification, Revision 1.54 (1993). RIPscrip, RIPaint, RIPdraw, and RIPterm are trademarks of TeleGrafix Communications, Inc.

RIPley is an independent implementation and is not affiliated with or endorsed by TeleGrafix Communications, Inc. RIPley claims no current ownership of RIPscrip, RIPaint, RIPdraw, RIPterm, or any other TeleGrafix mark.

Thank you to the contributors to the [Remote Imaging Protocol project](https://github.com/bbs-land/remote-imaging-protocol), who gathered and organized the old RIPscrip documents. Their copies of the 1.54 and 2.0 texts were references for RIPley's graphics.

## The dialing sound

The modem sounds were recorded from two [D-Modem](https://github.com/D-Modem/D-Modem) software modems calling each other. Thank you to its authors. None of its code is in RIPley. [tools/dialsound/README.md](tools/dialsound/README.md) says how the recordings were made.

## How it was made

RIPley was built with AI coding agents working under a human owner who makes the decisions and approves releases. [AI-DEVELOPMENT.md](AI-DEVELOPMENT.md) explains how.
