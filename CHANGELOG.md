# Changelog

## 0.9.2 (in development)

- ZMODEM file transfers. When a board starts a download or upload, RIPley asks first, and you choose the file or where to save it. No storage permission is needed. ([#9](https://github.com/BarelyBooting/ripley/issues/9))
- Sessions stay connected while you use another app. Android 15 and later used to cut the connection a few seconds after you left RIPley. A small notification service runs while a session is open and stops when it ends.
- Scrollback: read the last 1,000 lines of the session in larger text, and select text to copy it. Hidden entries are never in it unless the board prints them.
- Paste text from the clipboard into the terminal, after a preview. At a password prompt the preview is hidden.
- Log in to SSH boards with an Ed25519 key you create in RIPley or import. ([#11](https://github.com/BarelyBooting/ripley/issues/11))
- Password managers can fill the SSH username and password. ([#11](https://github.com/BarelyBooting/ripley/issues/11))
- Review and remove trusted SSH host keys one by one, from About. ([#16](https://github.com/BarelyBooting/ripley/issues/16))
- Telnet sends each message in one write instead of byte by byte. ([#15](https://github.com/BarelyBooting/ripley/issues/15))

## 0.9.1 (version code 90199)

A privacy and safety update.

- Deleting a saved BBS now also removes the most recent connection record (host, port, protocol, graphics setting and SSH username) when it is for that board. Before, the record stayed on the phone until app storage was cleared. ([#19](https://github.com/BarelyBooting/ripley/issues/19))
- About has a new **Clear connection data** action. It removes the most recent connection record and, only if you tick the box, all trusted SSH host keys. ([#19](https://github.com/BarelyBooting/ripley/issues/19))
- The AndroidX emoji font initializer is removed from the app. It could ask Google Play services to download an emoji font, a network request you did not choose. RIPley draws BBS text with its own fonts, so text looks the same. ([#20](https://github.com/BarelyBooting/ripley/issues/20))
- Before the first connection, RIPley shows short terms of use that must be accepted. They stay readable under About. ([#22](https://github.com/BarelyBooting/ripley/issues/22))
- **Report this board**, from a board's menu or the session screen, opens an email draft to hello@barelybooting.com in your own email app with only the board's host name and port, and links to INHOPE's list of hotlines for illegal content. RIPley sends nothing itself. ([#22](https://github.com/BarelyBooting/ripley/issues/22))
- You can block a board. RIPley will not connect to a blocked host until you unblock it under About. The block list stays on the phone. ([#22](https://github.com/BarelyBooting/ripley/issues/22))
- About has a **Privacy policy** link. It opens <https://barelybooting.com/ripley/privacy/> in your browser, only when you tap it. ([#21](https://github.com/BarelyBooting/ripley/issues/21))

Official 0.9.1 builds use the same release key as 0.9.0, so they install over 0.9.0 and keep your saved boards and trusted keys.

## 0.9.0 (version code 90099)

First public beta. See the [v0.9.0 release](https://github.com/BarelyBooting/ripley/releases/tag/v0.9.0).
