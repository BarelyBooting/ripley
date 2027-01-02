# Changelog

## 1.0.13 (version code 1001399, closed test on Google Play)

- BBS list: **Sort** by name, location, software, nodes or last updated, in either direction.
- BBS list: tap the star to add a board to your favorites. Search also looks at the address, and **Telnet** is a filter next to **SSH**. Filters that do nothing for the open list are hidden.
- **Check this board** shows Sixel as found when the board asks about it.

## 1.0.12 (version code 1001299, closed test on Google Play)

- **Check this board**, in the board's form: RIPley calls the address for a few seconds without logging in, shows which display modes it saw, and picks one for you.
- **BBS list**, on the home screen: opens a BBS list file you have downloaded (.zip, .txt, .csv or SyncTERM .lst). Search it, filter it by software, country and topic, and add a board with one tap.
- The address field takes a pasted `host:port`, `telnet://` or `ssh://` address.

## 1.0.11 (version code 1001199, closed test on Google Play)

- SSH boards: RIPley connects first and asks for an SSH password only if the server wants one. A wrong password is asked for again.
- The SSH password field in the board's form is now under **Advanced**.
- SSH servers that ask for the password as a question of their own (keyboard-interactive) now work.

## 1.0.10 (version code 1001099, closed test on Google Play)

- The keyboard closes when you leave the session screen.
- During the dialing sound the status is no longer shown as an error, and the button reads Cancel.
- Hanging up right after Connect no longer leaves the dialing sound playing.
- A quick text tapped during the dialing sound skips the sound and says it was not sent.
- RIP 2.0: a tap can no longer leave the rest of the screen waiting.
- Sixel: a picture that is cut off no longer loses the text after it in a saved file.
- File transfers on Telnet use a larger buffer when a modem speed is set.

## 1.0.9 (version code 1000999, closed test on Google Play)

- **Dialing sound** is a real modem call: two software modems, recorded. It matches the **Modem speed** setting, and Enter skips it.

## 1.0.8 (version code 1000899, closed test on Google Play)

- New graphics choice for a board: **ANSI with Sixel pictures**. Pictures appear in the text screen and scroll with it. Boards that ask are told that RIPley shows Sixel.
- The first screen is shorter. The full terms are one tap away and under About.

## 1.0.7 (version code 1000799, closed test on Google Play)

- The classic PC font is the default for terminal text. The phone's own font is still in Settings.
- Add BBS starts on Telnet with a name and an address. SSH is one tap away.
- RIPley says that Telnet is not encrypted once for each board, not before every call.
- New Settings: **Modem speed**, from 2400 to 28,800 bps, and **Dialing sound**. Both are off to begin with.
- The offline demo is a full RIP 1.54 scene.
- The name on the home screen is in ANSI block letters.
- Back closes the extra controls before it offers to disconnect.
- The keyboard's Enter key moves through the Add BBS form and connects.
- The first RIP picture on an upright phone comes with a hint to turn it sideways.

## 1.0.6 (version code 1000699, closed test on Google Play)

- New icon: an ANSI letter R with a cursor.

## 1.0.5 (version code 1000599, closed test on Google Play)

- After switching to ANSI and back to RIP, text under a drawn picture shows again.
- When Save finds a wrong field, the board form says "Not saved", not "Not connected".
- RIP 1.54: a button sends what its command says, as RIPterm does. Enter goes along only where the command has it; RIPley added one to every command without it.

## 1.0.4 (version code 1000499, closed test on Google Play)

- Typing ahead in RIP 2.0 no longer leaves a menu without its prompt.
- After switching a board to ANSI and back to RIP, its plain text screens show again.
- RIP pages in small type keep their first lines.
- A RIP button whose command already ends in Enter sends it once, not twice.
- Coming back to the app leaves a lowered keyboard down.
- A line dropped at a password prompt says "Remote disconnected".
- The result of a backup or restore is scrolled into view, and deleting a Telnet board no longer mentions an SSH host key.

## 1.0.3 (version code 1000399, closed test on Google Play)

- Old BBS text wraps as soon as the last column is written, as BBS terminals do. Lines of exactly 80 characters, and menus built from them, line up. UTF-8 boards keep the modern behaviour.
- RIP 1.54: a filled slice whose start angle is larger than its end angle is drawn as RIPterm 1.54 draws it. The wrong half was drawn, and the fills next to it could flood the screen.
- RIP 1.54: a fill bounded by black no longer runs out over parts of the screen where nothing has been drawn yet, and those parts change when a board changes colour 0.
- RIP 1.54: fills go where RIPterm 1.54's fills go. Dotted and black fills could get through gaps that stop them in RIPterm, and then the screen filled up with one colour.
- RIP 1.54: curves, circles and ovals match RIPterm's pixel for pixel. They were a pixel off in places, and fills leaked there. Very flat ovals are drawn; they were missing.
- RIP 1.54: polygons with more than 192 points are drawn. Many converted pictures have black outlines made of them; the outlines were missing and one colour ran over the whole screen.
- RIP 1.54: small files with nine or more fills of the whole screen are drawn to the end.
- RIP 1.54: bars and rectangles whose corners are given in the other order are drawn. They were missing.
- RIP 1.54: empty lines in a picture file no longer push the lower part of the picture up too far.
- RIP 2.0: button labels stand where RIPterm 2.30 puts them. They were 2 to 4 pixels too low.
- RIP 2.0: the plain 8x8 graphics font has upright strokes two pixels wide, like RIPterm's. The letters are still our own.

## 1.0.2 (version code 1000299, closed test on Google Play)

- Text no longer jumps to the left after a line that fills the whole screen width. Legend of the Red Dragon's menus showed it.
- Hearts, diamonds, arrows and the other old DOS symbols are drawn; they were left out, and the rest of the line moved left.
- Text a board marks as hidden stays hidden.

## 1.0.1 (version code 1000199, closed test on Google Play)

- ANSI art no longer shows thin dark lines where its rows and columns meet, zoomed or not.

## 1.0.0 (version code 1000099, closed test on Google Play)

The same app as the test build 1.0.0-rc2 (1000002). From here on, every build has a plain version number.

- RIP 2.0 has a renderer of its own, made from the draft 2.0 text and from pictures of RIPterm 2.30, with drawing ports, palettes and 2.0 buttons. RIP 1.54 stays the default.
- A new graphics choice, **RIP 2.0 with extras (unofficial)**: gradients, see-through fills and saved drawing states (unofficial, from RIPlib), and rotated ovals, polygons with holes and points (RIPscrip 3.0, reconstructed). The [table](docs/RIP-COMPATIBILITY.md) lists them.
- RIP 1.54 buttons are drawn as RIPterm 1.54 draws them: size, bevels, chisel, shadow and label place. The board's name on many MajorBBS and Worldgroup login screens is now in its box at the top; before, it was cut off in the corner.
- RIP 1.54 now accepts a colour, fill style, pixel, circle or fill whose last number is one digit short, as RIPterm does. One login screen was missing its planet because of it.
- Icons you added in About now also show in RIP 2.0 pictures and on RIP 2.0 buttons.
- Many MajorBBS and Worldgroup boards open with a world map that was missing. RIPley now draws one of its own, made from Natural Earth data. If you added the original files, those are used.
- RIP 2.0 boards can ask what RIPley supports (`$IFS$`) and get an answer. A weather door from 1995 waited for it and never went on.

### Also in 1.0.0, first in the test build 1.0.0-rc1 (1000001)

Everything listed under 0.9.2-rc1 below, and:

- Sound: the terminal bell and ANSI music. Sound can be turned off in Settings and is silent while RIPley is off screen.
- Choose the screen size (80x25, 80x50, 132x25, 132x50) and text encoding (classic CP437 or UTF-8) for each board.
- 256 colors, true color, scroll regions and line editing sequences now work. A full-width line followed by a color change no longer loses its last character.
- Continue a broken ZMODEM download, send or receive several files at once, and use XMODEM, XMODEM-1K and YMODEM from the new **Transfer** button.
- RIP screens are drawn much closer to RIPterm 1.54: fills, colors, circles, buttons and most text widths. You can add your own RIP fonts and icons in About. A [table](docs/RIP-COMPATIBILITY.md) lists how each RIPscrip command is handled. ([#3](https://github.com/BarelyBooting/ripley/issues/3), [#4](https://github.com/BarelyBooting/ripley/issues/4), [#5](https://github.com/BarelyBooting/ripley/issues/5), [#6](https://github.com/BarelyBooting/ripley/issues/6), [#7](https://github.com/BarelyBooting/ripley/issues/7))
- Settings screen with sound, green and amber themes and a classic PC font. ([#10](https://github.com/BarelyBooting/ripley/issues/10))
- Save a session to a file as text or ANSI, without password entry.
- Quick texts: short texts you send with a tap.
- Back up your board list to a file and restore it.
- New controls: two slim rows above the keyboard, one of them a strip of keys you swipe sideways. The rest of the screen belongs to the board.
- Keys from a hardware keyboard no longer arrive late or go missing while the on-screen keyboard is starting. ([#1](https://github.com/BarelyBooting/ripley/issues/1))

## 0.9.2-rc1 (version code 90201, closed test only)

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
