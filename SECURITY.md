# Security policy

## Reporting a vulnerability

Please report security problems privately through GitHub:

1. Go to the repository's **Security** tab.
2. Choose **Report a vulnerability**.

Direct link: <https://github.com/BarelyBooting/ripley/security/advisories/new>

Please do not open a public issue, discussion or pull request for a security problem until it has been fixed.

Things that count as security problems include:

- a way for a BBS to bypass SSH host-key checking, or to get credentials sent before the key is trusted;
- passwords or hidden entries ending up in logs, history, storage, backups or screenshots RIPley controls;
- crashes, memory corruption, or runaway memory or CPU use caused by RIP or ANSI data from a remote board;
- a remote board making RIPley send data the user did not type or click;
- anything in the release APK or the repository that should not be there, such as keys or credentials.

A useful report says which version you used, what you did, what happened, and what you expected. A small test file or byte sequence that triggers the problem helps a lot. Leave out real passwords and private host names.

## What to expect

RIPley is a hobby project with one maintainer. Reports are handled on a best-effort basis:

- Reports are read and answered as time allows. There is no guaranteed response time.
- Fixes ship in a new version. An advisory may be published once a fixed version is out.
- There is no bug bounty.

If you want credit in the advisory, say so in your report.

## Supported versions

Only the newest version gets security fixes. Right now that is 1.0.10, in the Google Play closed test; the latest download on GitHub, 0.9.1, is older. If you can, check that a problem still happens in the newest version before reporting it. If you only have the GitHub download, report it anyway and say so.

## Scope

RIPley connects only to the hosts you enter. The security of a BBS itself, and what a sysop does with what you send, are outside RIPley's control. Telnet is unencrypted by design. That is documented, so it is not a vulnerability, although a way for RIPley to send something over Telnet without you choosing to would be.
