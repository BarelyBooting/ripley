# RIPley interop lab

A controlled BBS for repeating M5 interoperability, adversarial, slow-network and lifecycle tests **without touching any
third-party BBS**. Hostile and malformed content is generated here and sent only to this lab. Python 3 plus paramiko
(and `cryptography`, a paramiko dependency, for the ed25519 key file). No other packages.

    python tools/lab/lab.py                       # telnet 2323, ssh 2222 and 2223, control 2300, all on 127.0.0.1
    python tools/lab/lab.py --scenario d.frag-random --param seed=7 --param delay=0.005
    python tools/lab/lab.py --list                # scenario names
    python tools/lab/selftest.py                  # host-side self-test (about 3 minutes)

State (host keys, `lab.jsonl` log) goes in `.lab-state/` inside the lab folder (git-ignored); `--state-dir` moves it.

## Binding and the emulator (read this before a device run)

- Default bind is **127.0.0.1**. `--bind-all` binds 0.0.0.0 and exposes the lab (and its throwaway credential) to every
  network the PC is on. Use it only when a physical phone needs to reach the PC, and allow the ports in the Windows firewall.
- Android emulator: `10.0.2.2` is documented by Android as the alias for the host's loopback interface, so a server bound to
  127.0.0.1 should be reachable from the emulator without `--bind-all`. **Could-not-run:** this was not tested here (no emulator
  allowed in this job). First device run: `PING` the control port (below) from the app process or `adb shell` to settle it. If it
  fails, start the lab with `--bind-all`.
- Physical Pixel: needs `--bind-all` and the PC's LAN address (or `adb reverse tcp:2323 tcp:2323`, which makes the phone's
  127.0.0.1 reach the PC's loopback; not tested here either).

## Ports

| Port | What |
|---|---|
| 2323 | Telnet lab |
| 2222, 2223 | SSH lab, same host key on both (same host, different port trust tests). `--ssh-ports a,b,c` |
| 2300 | Control: raw line protocol, see below |

Throwaway SSH credential: user `lab`, password `lab-throwaway-NOT-A-REAL-PASSWORD` (printed in the `lab_start` log record;
override with `--user`/`--password`). The lab never logs a typed password value, only its length and whether it matched.
Telnet takes no login.

## Host keys

`--keytype ed25519` (default; `rsa` and `ecdsa` also work). Key "a" is created on first start and reused. `--rotate-key`
presents a second, different key ("rotated", also created once and kept) on **every** SSH port: stop the lab, restart it with
`--rotate-key` on the same ports, and an app that trusted key "a" must refuse. The log records both fingerprints at start
(`fp_a`, `fp_rotated`) and the one offered on each connection (`ssh_hostkey_offered`). The app uses JSch 2.28.8 (mwiede);
**whether it can verify ed25519 on the device is not measured here**, so switch to `--keytype rsa` if an ed25519 connection fails
before any password.

## Control port (for tests that cannot read the host's log file)

Plain TCP, one command per line, reply ends with a line `.END`. Plain sockets are used on purpose: the app's cleartext-HTTP
policy would block an HTTP endpoint.

    PING            -> PONG
    NEXT            -> index the next log record will have (read it before an action, then ask LOG from it)
    LOG <from>      -> JSON lines of records with index >= from
    COUNT <event>   -> number of records with that event name
    MARK <text>     -> writes a `mark` record, returns its index

## Log records

JSON lines. Every record has `i` (index), `ts` (UTC, ms), `ev`; connection records also `conn`, `proto`. Events used by the test
plan: `accept`, `telnet_offer`, `telnet_rx_neg`, `telnet_offered_summary`, `naws`, `ttype`, `window_change`, `pty_request`,
`rip_detect`, `tx`, `rx`, `stream`, `frag_plan`, `rip_layout`, `scenario`, `key`, `auth_attempt`, `ssh_hostkey_offered`,
`ssh_negotiation_failed`, `conn_end`, `heartbeat`, `hostile_case`, `hostile_probe`, `server_close`, `server_reset`, `eof`.
`rx` records keep at most 256 bytes as hex and give the true length.

## Selecting a scenario

Menu: connect and press the key (A..H, sub-menus for B, D, E, H, Q quits). Or fix it for every connection:
`--scenario NAME` (no menu, no key press needed: best for scripted runs). Parameters: `--param name=value`, repeatable.
`--scenario e.rst` resets every connection at accept, before any byte, on both protocols.

Scenario details, expectations and assertions: [TESTPLAN.md](TESTPLAN.md).

## What is not here

- No claim that anything passes on a device: those runs are the owner's and are recorded in internal engineering record, not published.
- Delays are `sleep` based and TCP may coalesce small writes in flight (`TCP_NODELAY` is on); the log records writes issued,
  not segments seen on the wire. Use a packet capture if segment boundaries matter.
- The lab speaks RIP only as a sender. It does not render anything.
