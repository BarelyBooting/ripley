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
  warning. Use any BBS you already call, or one you've wanted to try. RIPley isn't tied to any particular board.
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
- **Upgrading from GitHub.** If you already have a GitHub version installed, see the next section.

## If you already have RIPley from GitHub

The GitHub releases and the Play build are signed with the same key, so Android treats them as one app. Google Play only
offers an update when its build has a higher version code than the one on your phone, and only if your account and
device are eligible for the test (Play signed in with the account that joined the test, on a supported phone).
Android itself is less strict: it will also accept a reinstall of the same version over the top.

| Installed from GitHub | Version code | Play test build 0.9.1 (version code 90199) |
|---|---|---|
| 0.9.0 | 90099 | Higher version on Play, so Play may offer **Update**. This is the upgrade we'd like reports on. |
| 0.9.1 | 90199 | Same version, so Play shows **Open**, not Update. That's expected; nothing is wrong. |

If you have GitHub 0.9.0 and Play offers **Update**, tap it. Afterwards, check that About shows 0.9.1 and that your saved
boards, favourites and trusted host keys are still there. Tell us what happened either way.

If you have GitHub 0.9.0 and Play doesn't offer Update, please report that too. Include:

- what Play's RIPley page shows instead (Install, Open, "not available", or something else);
- whether the testing page says you're a tester, and that the Play Store is signed in with that same account;
- the version on RIPley's About screen, your phone model and Android version.

If you have GitHub 0.9.1, keep it. It's the same build as the Play test, and you can test everything else in this guide
with it. Later Play releases will have higher version codes, so Play should offer them as updates. You don't need to
uninstall or go back to an older version for the test.

We haven't confirmed the GitHub-to-Play update on a real phone yet. That's one of the things this test is for.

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
