# Testing RIPley on Google Play (closed test)

Thanks for helping. Google won't list a new developer's app publicly until it has passed a closed test with real
testers for 14 days, so your time matters. This guide covers how to join and what's worth trying.

Taking part is voluntary and free. Nobody is paid, and we don't trade tests with other developers.

## Joining

You need to be 18 or over, with a 64-bit Android 10 or newer phone and a Google account.

1. Join the **RIPley testers** Google Group with the Google account you use on your phone. The link is in the
   announcement. Group managers can see who has joined; other testers can't.
2. Open the Play testing link with the **same** Google account and tap **Become a tester**.
3. Install RIPley from Google Play through that page.
4. **Stay opted in for at least 14 days in a row.** Google counts only testers who stay in the test for 14 days without a
   break, so leaving early doesn't count towards the requirement. Keep the app installed and use it now and then.

You can leave whenever you want. When the test ends, the group is deleted.

## What to try

Use RIPley the way you'd use any terminal. Real use finds more than a checklist does. If you want ideas, here's what we'd
most like feedback on:

- **Connecting.** SSH and Telnet boards. Check the host-key prompt the first time you connect over SSH, and the Telnet
  warning. Barely Booting BBS is one place to start; its address is on barelybooting.com/bbs/.
- **Text and art.** ANSI colour, CP437 box drawing and block characters, ANSI art and door games. Do characters, colours
  and alignment look right?
- **RIP graphics.** Boards with RIPscrip menus: do the pictures draw, and do the buttons respond when you tap them? Try
  switching between the RIP view and the text view.
- **Typing and touch.** Instant and Compose modes, the key bar (Ctrl, Esc, arrows, function keys), the on-screen keyboard,
  and a hardware or Bluetooth keyboard if you have one.
- **Saved boards.** Add, edit, favourite and delete boards. Check they're still there after closing the app and after an
  update.
- **Dropped connections.** Turn on airplane mode mid-session, switch between Wi-Fi and mobile data, enter a wrong host
  or port. RIPley should say what happened and not hang or crash.
- **Safety features.** The terms screen, "Report this board", blocking and unblocking a board, and "Clear connection
  data" on the About screen.
- **Upgrading from GitHub.** If you already have the GitHub version (0.9.0 or later), install the Play version over it.
  Your saved boards and trusted host keys should still be there. Both versions are signed with the same key, so Android
  treats them as one app.

## Reporting problems

Please report bugs and suggestions on GitHub: https://github.com/BarelyBooting/ripley/issues

Include the RIPley version (About screen), your phone model and Android version, the board's address if it's public,
what you did, what you expected and what happened. A screenshot helps.

Please don't post passwords, private board addresses or anything personal in a public issue. If you can't use GitHub,
email hello@barelybooting.com instead.

To report a security problem, use GitHub's private reporting described in [SECURITY.md](../SECURITY.md), not a public
issue.

## Privacy during the test

RIPley collects nothing; the [privacy policy](https://barelybooting.com/ripley/privacy/) explains what the app keeps on
your phone. Google Play and Google Groups handle the test membership under Google's own terms. Feedback you post on GitHub
is public. Email you send us is used only for the test and deleted when it's done.
