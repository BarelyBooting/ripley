# Known limitations

These are the things we know about in RIPley 1.0.13. If you hit something that is not here, please [open an issue](https://github.com/BarelyBooting/ripley/issues).

## Features that are not there yet

- **File transfers.** Only ZMODEM downloads can be continued, and only if the board can confirm the kept part. There is no YMODEM-g. XMODEM may leave filler at the end of a file. The limit is 1 GB per file. Keep RIPley open during a transfer; if Android closes it, an incomplete file can remain.
- **One SSH key, Ed25519 only.** It cannot be exported or backed up, and using it does not ask for a fingerprint or PIN, so anyone with your unlocked phone can use it.
- **Password managers can fill the connect form only,** not the password dialog for saved boards.
- **The screen size is fixed while connected,** and RIP sessions are always 80x25. Blinking text does not blink. Right-to-left scripts are not shaped.
- **Scrollback** keeps the last 1,000 lines of the current session, is gone when the session ends, and uses the phone's font.
- **Session files leave out text around password entry,** usually including the login greeting. RIPley cannot recognize every password question; use the **Password** button. Session and backup files are not encrypted.
- **Sound commands inside RIP content are ignored.** ANSI music always plays in the background, so the screen does not wait for it.
- **64-bit only.** Builds are made for `arm64-v8a` (phones) and `x86_64` (emulators). There is no 32-bit ARM build. Android 10 (API 29) or newer is required. The release is one universal APK with both.
- **The APK is not minified** (R8 is off), so it is larger than it needs to be.

## Graphics

- **Fonts and icons are stand-ins.** The historical Borland BGI fonts and TeleGrafix icons cannot be redistributed, so RIPley uses freely licensed replacement fonts. The letter shapes differ from RIPterm 1.54, and some fonts come out a few percent wider or narrower. If you have the original files, you can add them in About, under your RIP fonts and icons.
- **Icons.** Of the original icons only the three WORLD pieces have a stand-in, a world map of our own that looks different from the original. Other icons you have not added show as an empty box. Your fonts are not used in RIP 2.0.
- **No full reference comparison.** Rendering is checked against stored hashes from our own test renders, plus spot comparisons with RIPterm 1.54 for fonts, line patterns and a few other features. A few fills still leak, and Script capitals have other shapes than in RIPterm. RIPley does not show the pressed picture of an icon button.
- **RIP 2.0 is incomplete.** It is based on a draft 2.0 text ("ALPHA 4") and on measured pictures of RIPterm 2.30. Outline fonts are drawn with our stroke fonts. Because the fonts are our own, a line of text in some of them, most of all fonts 8 and 9, is longer or shorter than in RIPterm. A button label can still be a pixel or two away from its place in RIPterm. Also, JPEG and BMP pictures and sound files are not supported.
- **The RIP 2.0 extras are unofficial.** The rotated ovals, the polygon with holes and the point are RIPscrip 3.0 commands reconstructed by others from demo files, and have not been compared with the original program. Gradient, see-through fill and saved states come from RIPlib. Gradients show bands in the standard palette. See [RIP compatibility](docs/RIP-COMPATIBILITY.md).
- **Coordinate sizes in RIP 1.54.** Streams that change the RIP coordinate size are converted to the default size. Commands that cannot be represented are dropped, not clamped: values above 1295, poly-bezier layouts, commands outside the RIP 2.0 table and base-64 numbers that are not coordinates. Such a picture draws without those commands, so it may be missing parts.
- **Sixel pictures** are not kept in scrollback or in session copies, and a screen reader does not describe them. Pictures wider than the screen are cut off.
- **No mouse hover.** RIP buttons and clickable areas respond to taps only.

## Security and connections

- **Telnet is unencrypted.** Anything you type on a Telnet session, including passwords, can be read by anyone on the network path. RIPley says so once for each Telnet board, before the first call. Prefer SSH.
- **Password prompts are not always detected.** The hidden **Password** entry is there for you to use; RIPley cannot recognize every board's password prompt on its own.
- **Trusted SSH host keys.** The list cannot show the host name of a hashed entry, and does not list revoked or certificate-authority lines.
- **Blocking works by host name only.** A blocked board can still be reached under another name or its IP address. RIPley cannot filter what a board sends or block people inside a board.
- **Saved data is not encrypted at rest.** Saved BBS entries, the most recent connection record and trusted host keys sit in the app's private storage, which Android protects from other apps, but RIPley does not encrypt them further. No passwords are stored.
- **Dependency signatures are only partly checked.** The build verifies a SHA-256 checksum for every downloaded dependency. It also checks the signatures of Google's AndroidX and Android libraries and of Apache MINA. Other signatures, such as Kotlin's, are not checked, because we have not confirmed those keys with their publishers. See [docs/BUILD.md](docs/BUILD.md).

## Issues seen in testing

- **Hardware keyboard and rotation.** A key typed on a hardware keyboard while the screen is rotating can be lost or arrive out of order. This was seen on Android 12 emulators.
- **Hardware keyboard and input methods.** In Instant mode the terminal takes keys from a hardware keyboard itself, so an input method cannot compose text from them. Use Compose mode for that.
- **Very long board lists.** With about 90 saved boards the home screen is slow to open.
- **One masked-password check failure from the 0.9.0 tests was never fully explained.** The likely cause is the test: in a later run on Android 12 its tap missed the **Password** button because the on-screen keyboard was moving the controls, so nothing was typed. The test now waits for the controls to stand still. No run has shown a password where it should not be. ([#2](https://github.com/BarelyBooting/ripley/issues/2))

## Physical device testing

- **Tested on emulators.** 1.0.0 was tested on emulators with Android 10 and Android 16. Its new features have not been tested by hand on a phone. TalkBack and physical keyboards have not been tested by hand either.

## Distribution

- RIPley is distributed through GitHub Releases, and through Google Play to closed-test members.
- Private pre-release builds were signed with a different key. Android will not install this release over them, so you must uninstall them first; an in-place update is refused and the old build stays installed. Uninstalling RIPley deletes your saved BBS list and the SSH host keys you trusted. RIPley never stores passwords, so none are lost. After reinstalling, each SSH board asks you to verify its key again. There is no migration. Later releases signed with the same key will update 0.9.0 in place and keep your BBS list and trusted keys.
- Signed release builds are not claimed to be byte-for-byte reproducible. See [docs/BUILD.md](docs/BUILD.md).
