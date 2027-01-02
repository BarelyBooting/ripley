# RIPley user guide

This guide covers RIPley 1.0.13. It describes the app's screens as they are in the source; if a label in the app differs, the app is right and this file is out of date.

## Terms of use

The first time you open RIPley it shows short terms of use: what RIPley is, who it is for, what is not acceptable and how to report. **Read the full terms** opens the long version. You tap **I agree** before you can reach the board list. RIPley remembers the answer on the phone. **Terms of use** under About shows them again.

## The home screen

The home screen lists your saved BBSes. Favorites are pinned at the top, then boards you connected to recently, then the rest. Tap a board to connect.

From the home screen you can also:

- tap **Add BBS** to create a new entry;
- open the **BBS list** (below) to find boards in a list file;
- open a board's menu (⋮) to edit or delete it, and tap the star to pin or unpin it;
- open the **Offline graphics demo**, which draws a built-in RIP 1.54 picture with no network use;
- open **Settings** (below);
- open **About and licenses**, which shows the RIPscrip attribution, a **Privacy policy** link, **Clear connection data** and every bundled license text.

Deleting a saved board also deletes RIPley's record of your most recent connection if it was to that board. It does not delete the board's trusted SSH host key. If you add the same board again later, RIPley still checks that it presents the same key.

## BBS list

RIPley can search a BBS list file that you have downloaded. It comes with no list and downloads none. Tap **Open list file** and choose the file. A long text list, a CSV table, a SyncTERM phone book (.lst) and a ZIP file holding any of these work.

- **Search** looks for every word you type in the name, address, location, software and description.
- **Sort** orders the list by name, location (country first), software, number of nodes or last updated. The same menu turns the order around. Boards without the value, or with a number or date RIPley cannot read for certain, come last.
- **Software**, **Country**, **Region**, **Telnet** and **SSH** filter by the list's own fields. **Region** appears after you choose a country that has regions in the list.
- **Games**, **TradeWars**, **LORD**, **Files**, **Message networks**, **Amiga**, **Commodore**, **Atari** and **RIP** look for those words in an entry. A board that does not mention them is left out, even if it has them.

RIPley shows only the filters and sort choices that are of use for the open list. They work together with **Search**, and **Clear** removes the search and the filters.

Tap a board for its details. **Add** saves it to your boards, and **Add and edit** opens the form first. Neither connects. If the list has both Telnet and SSH for a board, choose one. SSH needs a username, so **Add** is off when the list does not give one.

Tap the star, in the list or in the details, to pin a board to **Favorites** on the home screen. This adds the board if you do not have it yet. If it has both Telnet and SSH, the star in the list uses Telnet, and the star in the details uses the one you chose. Tap the star again to unpin it; the board stays saved. For an SSH board without a username, the star in the list opens the details, where **Add and edit** lets you enter one.

RIPley keeps one list. Opening another file replaces it, and **Remove list** deletes it. Boards you added stay. Entries without a usable address are skipped and counted, and passwords in a file are not read.

## Settings

- **Sound** turns sound and music from boards on or off.
- **Dialing sound** plays a real modem dialing and connecting before each call, 10 to 15 seconds. The handshake matches **Modem speed**: V.22bis at 2400, V.32bis at 9600 and 14,400, and V.34 above that. Press Enter to skip it. It is off to begin with, and needs **Sound** on.
- **Modem speed** draws screens as slowly as a modem did, from 2400 to 28,800 bps. It starts at full speed. File transfers are never slowed down.
- **App theme**: Standard, Green phosphor or Amber phosphor. It colors RIPley's own screens. ANSI and RIP content keeps the board's colors, and warnings stay red.
- **Terminal font**: a classic 8x16 PC font that has every CP437 character (the default), or the phone's monospace font. Characters it does not have, and Scrollback, use the phone's font.
- **Edit quick texts**: see "Quick texts" below.
- **Back up and restore**: see the next section.

### Backing up your board list

**Back up to a file** saves your boards, favorites, quick texts and settings to a text file where you choose. The file does not contain passwords (RIPley never stores them), your SSH private key or the SSH host keys you trust. It also leaves out when you last connected and which boards use your SSH key. The file is not encrypted, and it shows which boards you use and your user names there.

**Restore from a file** first shows what the file would add and update. Nothing changes until you tap **Restore**. Restoring never deletes a board. A board is updated only when host, port, protocol and username all match; anything else is added as a new entry, so an SSH board cannot turn into a Telnet one. If the file has a Telnet entry for a host you saved with SSH, the preview points it out. RIPley refuses a file that is damaged or was edited incorrectly.

## Reporting and blocking a board

**Report this board…** is in each board's menu (⋮), and **Report** is on the session screen while you are connected. The report screen:

- reminds you that the board's operator (sysop) runs the board and is the first person to contact;
- **Email a report** opens a draft to hello@barelybooting.com in your own email app. It contains only the board's host name and port. You add what you saw and send it yourself; RIPley sends nothing. Do not attach illegal material. The person who makes RIPley also runs Barely Booting BBS, so a report about that board goes to that same person;
- **Find a hotline (inhope.org)** opens INHOPE's page for finding the hotline in your country, for child sexual abuse material. Report other illegal content to the police;
- **Block this board** stops RIPley from connecting to that host. Blocking during a session ends the session.

Blocked boards are listed under **Blocked boards** in About, each with an **Unblock** button. RIPley can't filter what a board sends, block people inside a board, or take a board down.

## Clearing connection data

**Clear connection data** under About removes the record of your most recent connection (host, port, protocol, graphics setting and SSH username). Your saved BBS list stays as it is.

In the confirmation dialog you can also tick **Also remove all trusted SSH host keys**. Then every SSH board shows its key fingerprint again the next time you connect, and you need to verify it before you log in. Leave the box unticked to keep your trusted keys.

The **Privacy policy** link opens <https://barelybooting.com/ripley/privacy/> in your browser. RIPley does not load it until you tap the link.

## Adding or editing a BBS

The form has these fields:

- **Name** (optional). Shown in the list. If you leave it empty, the host name is shown instead.
- **Connection protocol**: Telnet (unencrypted), which most boards use, or SSH (encrypted).
- **BBS host or IP** and **Port**. The port switches between 22 and 23 when you change protocol, unless you typed a different port yourself. You can paste `host:port`, `telnet://host:port` or `ssh://host:port` into the host field.
- **Check this board**. Calls the address for a few seconds, without logging in or typing anything, and lists the display modes with the ones it saw marked **Found**. One is already picked for you: the best one found, or RIP 1.54 when only ANSI was seen, because it shows ANSI too. Pick another if you like. **Not seen** does not mean the board lacks a mode: many boards offer more after login. For SSH, RIPley only checks that an SSH server answers.
- **SSH username** (SSH only). This is the name for the SSH server, which is often different from your BBS handle. The board's sysop usually says what to use.
- **Log in with my SSH key** (SSH only) and **Manage SSH key**. See "Logging in with an SSH key" below.
- **BBS handle** (optional). A reminder of your login name on the board. RIPley shows it to you; it never types it for you.
- **Graphics compatibility**: RIP 1.54 (the default), RIP 2.0, RIP 2.0 with extras (unofficial), ANSI with Sixel pictures, or ANSI only. See below.
- **Screen size**: 80 x 25 (the default), 80 x 50, 132 x 25 or 132 x 50. The board is told the size when you connect. The larger sizes need one of the two ANSI choices, because RIP screens are made for 80 x 25. Pinch to zoom if the text is too small.
- **Text encoding**: Classic BBS (CP437, the default) or UTF-8. Choose UTF-8 if accents or line drawings show as odd letters.
- **Pin to Favorites**.

**Save** keeps the entry. **Connect** connects straight away; RIPley remembers the board so you can reconnect with one tap, and it reuses an existing entry with the same host, port, protocol and username instead of adding a copy.

### Logging in

SSH boards usually have two logins:

1. The SSH login. Many boards let everyone through this step. If the server wants a password, RIPley asks for it when you connect, uses it for that connection only and never saves it.
2. The BBS's own login, which the board asks for in the terminal once you are connected.

You can also type the SSH password before you connect, under **Advanced** in the board's form. A password manager can fill the SSH username and password there. You still press **Connect** yourself. RIPley does not offer the terminal or the hidden-entry dialogs to password managers.

Telnet has no separate SSH step. You log in at the board's prompt, and everything you type, password included, is sent unencrypted. RIPley asks you to confirm before your first call to a Telnet board, and again if you change its host or port.

### Logging in with an SSH key

RIPley can keep one Ed25519 key and use it instead of the SSH password. Open **Manage SSH key** in the form of any SSH board, then either:

- **Create a key**; or
- **Import a key file**: an Ed25519 private key file made by ssh-keygen, with or without a passphrase. RIPley asks for the passphrase once and does not save it. The file you picked is not changed or deleted.

Then use **Share public key** to send the public key line to the sysop, or add it to your account on the server, and tick **Log in with my SSH key** for that board. From then on one tap on the board connects without asking for a password. If the server wants the key and a password, edit the board, type the password under **Advanced** and press **Connect**.

The key is offered only after you trust the server's host key, only to boards where you ticked the box, and never over Telnet. Boards that get the same key can tell that it is the same person.

The private key is stored encrypted on this phone. RIPley never shows, copies or exports it, so it is lost if you uninstall the app, clear its storage or change phones; create a new one then. Anyone who can use your unlocked phone can log in to those boards. If you lose the phone, ask the sysops to remove the key. **Delete key** removes it from RIPley after asking you to confirm.

## Trusting an SSH host key

The first time you connect to an SSH host, RIPley shows the server's key fingerprint. Compare it with the one the sysop publishes, if they publish one. Choose **Trust and continue** to save it and connect, or **Reject**. **Copy fingerprint** copies the fingerprint so you can paste it into a message or a search; RIPley itself puts nothing else on the clipboard. Text you select in Scrollback is copied by Android's own Copy. Pressing Back, dismissing the dialog, or waiting 60 seconds all count as Reject. No password is sent, and your own SSH key is not offered, before the host key is trusted.

If a board you already trust presents a different key, RIPley refuses to connect and shows both fingerprints. That can be a server move or an attack, and the app cannot tell which. If the sysop confirms the new key, choose **Replace trusted key…** and confirm a second time. Otherwise keep refusing, which keeps the saved key and sends nothing.

Host keys are tied to host and port. A saved board entry never overrides them.

**Trusted SSH host keys** under About lists every key you trust, with its host, port, type and fingerprint. **Remove** deletes one after asking you to confirm, and the next connection to that server shows its fingerprint again.

## The terminal screen

The board's screen is at the top. RIP pictures keep their 4:3 shape and are never stretched. The controls are two slim rows at the bottom, right above the on-screen keyboard when it is up.

The upper row is the session bar. From left to right:

- **The keyboard button** shows or hides the on-screen keyboard. RIPley also raises and lowers it on its own (down for a RIP menu, up for a text screen), and one tap overrides that.
- **The board's name** and how you are connected, or the reason a connection ended. Tap it to see the whole message.
- **The cross** ends the session after asking "Disconnect?". Choose **Stay connected** to go back. If the connection has already dropped, it reads **Close** and returns to the list without asking.
- **The grid button** opens the other controls: **RIP | ANSI**, **Typing**, **Scrollback**, **Transfer**, **Save session**, **Quick texts** and **Report**.

**RIP | ANSI** switches between the RIP picture and the plain text view of the same session. ANSI view helps when a picture hides text. **Typing** switches the typing mode (below).

The lower row is the key strip (below).

With the phone on its side, the same controls are in a panel beside the picture. **Hide controls** gives the picture the whole screen.

### Leaving the app during a session

The session stays connected while you use another app, for example to look up a password. RIPley shows Android's notice that a session is open, without the board's name. It stops when the session ends. Swiping RIPley away from the recent apps list ends the session. A [one-minute video](media/stay-connected.mp4) shows it, recorded on an emulator with a made-up board.

### Typing modes

In **Instant** mode each key is sent to the board as you press it. Use it for menus, door games and full-screen editors.

In **Compose** mode you type a line in a text box and press **Send**, which sends the line and Enter. Lines you sent can be recalled from the history button.

### The key strip

The key strip sends terminal keys that a phone keyboard lacks. Swipe it sideways for more. It starts with **Password** (a padlock), **Esc**, **Ctrl**, **Tab** and the four arrows, which are on screen without scrolling. After them come **Paste** (a clipboard), **Enter**, **^C** (Ctrl-C), **PgUp**, **PgDn**, **Home**, **End**, **Bksp** (Backspace), **Space**, F1 to F12, **Ins** and **Del**. When a board asks for a password, the padlock lights up and says **Password**.

Tap **Ctrl** and then a letter to send a control code. While it is armed, the key is filled in and reads **CTRL ON**.

### Scrollback

**Scrollback** opens the last 1,000 lines of the session in a list you can read in larger text. Press and hold to select text, then use Android's **Copy**. The lines are kept in memory only and are gone when the session ends.

### Saving a session to a file

**Save session** writes what the board sends from then on to a file you choose, as plain text (easy to read, no colors or RIP pictures) or raw ANSI (the board's own bytes, for an ANSI viewer). While it runs, the button shows a dot and the size; tap it to stop. If the storage fills up or the file goes away, RIPley tells you and the session carries on. A file holds at most 20 MB.

What you type is not written, but most boards send it back to the screen, and that is. To keep passwords out, RIPley writes nothing while the board asks for a password or the **Password** button is in use. After you send a password it stays paused until the board has answered and you press the next key, so the greeting after a login is usually missing. RIPley cannot recognize every password question; use the **Password** button when it shows no hint. File transfers are not included, and the file is not encrypted.

### Quick texts

**Quick texts** are short texts you send with a tap, for example your handle. Each can press Enter for you and can belong to one board or to every board: up to 20 for each, 200 characters long. RIPley never sends one by itself, and not at all while the board asks for a password. Do not store passwords in them.

### Paste

**Paste** reads the clipboard when you tap it and shows what will be sent. Each line break is sent as Enter, so a board may act on every line. RIPley removes control characters first and sends at most 4,000 characters. When the board is asking for a password, the preview shows only how long the text is.

### Passwords inside the terminal

When the board asks for a password, use the **Password** button to type it hidden. A hidden entry is sent to the board and then forgotten: it is not shown, not kept in history and not saved. RIPley cannot recognize every board's password prompt automatically, so use the button whenever you are about to type something private.

### Hardware keyboards

USB and Bluetooth keyboards work in the terminal area: letters, Enter, Backspace, Esc, arrows, function keys and Ctrl combinations. Keys typed while the screen is rotating can be lost.

### Back

- With the keyboard showing, Back hides the keyboard.
- With the keyboard hidden during a live session, Back asks before disconnecting.
- When not connected, Back works as usual.

## File transfers

RIPley receives and sends files with ZMODEM, YMODEM, XMODEM-1K and XMODEM. Use ZMODEM when the board offers it: it starts by itself, is the fastest, and is the only one that can go on with a broken download. Start the download or upload on the board as usual.

- **ZMODEM download:** RIPley asks before it answers the board. For each file it shows the name and size, and you choose where to save it or skip it. When more files follow, **Save all in one folder** answers for all the files the board announced (up to 1 GB together). Android does not let apps use some places as a whole, such as Downloads itself; make a folder there and choose that.
- **ZMODEM upload:** when the board is ready, RIPley asks you to pick one or more files.
- **YMODEM and XMODEM:** start the transfer on the board first, then tap **Transfer**, choose the same protocol, and choose the direction. XMODEM sends one file without a name or size, and fills up its last block. RIPley tells you when a file may end in such filler and leaves it in place.

RIPley adds new files and never writes over one by itself.

**When a download breaks off**, RIPley removes the incomplete file. If it was a ZMODEM download, RIPley offers to keep the part that arrived, in its own private storage. Start the same download on the same board again and choose **Continue**. RIPley first asks the board to confirm the part, and starts from the beginning if the board cannot. Kept parts are deleted after 14 days, when they pass 1 GB together (the oldest first), and by **Clear connection data** under About.

**Cancel** stops a transfer at any time. Keep RIPley open until it finishes. RIPley sees only the files and folders you pick and never opens a finished download. Scan files from boards before you open them.

## RIP graphics

Tap a RIP button or clickable area to use it. RIPley sends the board the reply that the picture defines. There is no mouse hover. If a tap does nothing, the picture may not define a clickable area there.

The terminal bell and ANSI music play unless you turn sound off in Settings. Sound commands inside RIP content are ignored.

Text in RIP pictures uses freely licensed stand-in fonts, so it looks different from the original RIPterm, and the original RIP icons are not included. One picture has a stand-in of our own: the world map that many MajorBBS and Worldgroup boards show behind their welcome screen. If you have original font (.CHR) or icon (.ICN) files, open **Your RIP fonts and icons** in About to add copies. They stay in the app until you remove them.

## What is not there yet

There is no YMODEM-g. [KNOWN-LIMITATIONS.md](../KNOWN-LIMITATIONS.md) has the full list.

## Your data

Saved on the phone: your BBS entries, the SSH host keys you chose to trust and, if you made or imported one, your SSH key (encrypted). Files you download go where you choose to save them; a part of a broken download is kept only if you say so. Settings, quick texts, the BBS list you opened and any RIP fonts and icons you add are saved too. Not saved: passwords, and session contents unless you use **Save session**. Nothing is sent anywhere except to the board you connect to. Cloud backup and device transfer are turned off. To erase everything, clear the app's storage in Android settings, or uninstall.
