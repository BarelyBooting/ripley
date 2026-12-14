# Changelog

## 0.9.1 (version code 90199)

A privacy update. Nothing else changed.

- Deleting a saved BBS now also removes the most recent connection record (host, port, protocol, graphics setting and SSH username) when it is for that board. Before, the record stayed on the phone until app storage was cleared. ([#19](https://github.com/BarelyBooting/ripley/issues/19))
- About has a new **Clear connection data** action. It removes the most recent connection record and, only if you tick the box, all trusted SSH host keys. ([#19](https://github.com/BarelyBooting/ripley/issues/19))
- The AndroidX emoji font initializer is removed from the app. It could ask Google Play services to download an emoji font, a network request you did not choose. RIPley draws BBS text with its own fonts, so text looks the same. ([#20](https://github.com/BarelyBooting/ripley/issues/20))
- About has a **Privacy policy** link. It opens <https://barelybooting.com/ripley/privacy/> in your browser, only when you tap it. ([#21](https://github.com/BarelyBooting/ripley/issues/21))

Official 0.9.1 builds use the same release key as 0.9.0, so they install over 0.9.0 and keep your saved boards and trusted keys.

## 0.9.0 (version code 90099)

First public beta. See the [v0.9.0 release](https://github.com/BarelyBooting/ripley/releases/tag/v0.9.0).
