# Lab scenario runner and test plan

Run a scenario against the app with `python tools/lab/lab.py --scenario <name> [--param k=v ...]` (or press its menu key), then
read the log through the control port (`NEXT` before the action, `LOG <n>` after) or `.lab-state/lab.jsonl`. "Expected" is the
behaviour the app should show; "Assert" is what the server log can prove. Everything below is **not yet run against the app**
(see internal engineering record, not published); where the expected behaviour is a judgement rather than a spec rule it says **observe**.

Common to all: `accept` then (telnet) `telnet_offer` and `telnet_offered_summary`, `rip_detect` with the client's exact reply
bytes, then the scenario. Assert on every telnet run: summary `will` contains TTYPE and NAWS, `naws` equals the app's view size.

| Scenario (menu) | Deterministic content | App should | Assert from the log |
|---|---|---|---|
| `a.ansi` (A) | ANSI page: clear, colour bars, double and single boxes, block and shade chars, cursor moves, save/restore, 80-column line, 0xFF x3, 60 scrolling lines. Hash in `stream` | Draw CP437 box and shade glyphs, honour cursor addressing, scroll, wrap at the edge | `stream.sha256` constant for 80x25 (page depends on rows/cols), `tx` complete, no `eof` before `scenario end` |
| `a.resize` | Border frame fitted to the current size, redrawn on every resize for `resize_secs` (60) | Report the new size after rotation or window resize | `naws` (telnet) or `window_change` (ssh) with the new cols/rows, followed by `resize_redraw` with the same numbers |
| `b.rip` (B 1) | RIP scene with 6 mouse regions (two overlap) and one RIP_BUTTON; `rip_layout` lists coordinates in RIP pixels; watches `watch_secs` (120) | Render the scene; a tap inside a region sends that region's text | `rx` records right after a tap carry the region text (`RGN-A`, `RGN-B`, `RGN-C^M`, `OVL-1` or `OVL-2` in the overlap, `RGN-EDGE`, `BTN-HOST`). A tap outside every region: **no** `rx`. Compare tap coordinates with `rip_layout` for hit-test accuracy. **Observe:** which overlap region wins, and what `^M` becomes |
| `b.synthetic`, `b.ripterm-ref` (B 2, 3) | Every `.rip` in `tests/native-host/synthetic` / `tests/ripterm-ref/docs`, `!|*` between, pause `file_gap` (1 s) | Render each; no crash; compare to golden images by hand | `file_list`, per-file `stream` hash; `rx_after_file` shows what the client replied to each (palette or file queries) |
| `c.mixed` (C) | ANSI and RIP in one write: RIP mid-line after text, ANSI right after RIP, `!` alone, empty `!|`, ESC sequence split by a RIP line | Spec: RIP lines start at column 1, so the mid-line RIP is **observe** (text vs command); the rest of the stream must still render and the ANSI after it must apply | `stream` hash; `rx_after` empty except probes |
| `d.frag-1byte`, `d.frag-random` (seed, `lo`, `hi`), `d.frag-4096/8191/8192/8193`, `d.slow-30cps`, `d.slow-300cps` (D) | Same `all` stream (ANSI page, mixed stream, text/shapes/mixed-ansi/pixels-4097/pixels-8193) cut into the planned writes; params `stream` (`ansi`, `mixed`, `all`, or a repo `.rip` file name), `seed`, `delay`, `cps` | Final screen identical to the unfragmented one, whatever the cut | `frag_plan` (`plan_sha`, `writes`, `sha256`, delays), `frag_done.seconds` consistent with the delay, last line `FRAG-DONE <hash16>`. Compare the app's screenshot of a fragmented run with a run of `c.mixed`/`a.ansi` or a 4096 run |
| `e.close-mid-rip`, `e.close-mid-esc` (E 1, 2) | Partial command, then FIN | Show the session ended; no crash; partial command discarded without drawing garbage | `server_close`, `conn_end` |
| `e.rst-mid-rip` (E 3), `e.rst` (E 7 or `--scenario e.rst`) | RST after partial bytes / at accept | Report a connection error, stay usable, allow reconnect | `server_reset`; for `--scenario e.rst` no `tx` at all |
| `e.half-open` (E 4) | Silence, socket stays open, `secs` (3600) | Keep the session open; the app's own idle/keepalive behaviour is **observe** | `watch_end`; any `rx` the app sends on its own (keepalive) |
| `e.idle-timeout` (E 5), `idle` (30) | Closes after `idle` s without input | Show session end after the server closes | `idle_timeout_fired` at about `idle` s after the last `rx` |
| `e.disconnect-after` (E 6), `secs` (10) | Dot per second, then close | Same as above | `disconnect_after_fired`, `server_close` |
| `f.long` (F), `hours` (1), `period` (10), `hb` (60) | One tick line per `period`; heartbeat record per `hb` | Stay connected and keep drawing across screen-off, backgrounding and rotation (lifecycle tests); no memory growth is measured on the device side | `heartbeat` records continue through the run; `eof` or `session_gone` marks when the app dropped, compare with the device event time. `rx_total` in the heartbeat shows the app is not sending traffic of its own |
| `g.door` (G), `secs` (600) | Cursor-addressed field, `@` moved by arrows, key names echoed | Send the right bytes for arrows, F-keys, Tab, Esc, Ctrl+C | `key` records: `UP/DOWN/LEFT/RIGHT` (`1b5b41`.. or `1b4f41`..: both are accepted; the log shows which the app sends), `F1`..`F12`, `TAB`, `ESC`, `CTRL-C`, `ENTER` (`0d`, then NUL or LF is ignored), `DEL/BACKSPACE`. `q` leaves. A lone ESC is told apart from a sequence by a 150 ms quiet gap, so type it alone |
| `h.1`..`h.9`, `h.all` (H), `seed` (1), `scale` (1.0), `chunk` (4096), `quiet`, `maxwait` | Generators, see below | Never crash, hang or leave the UI unusable; stay responsive; no reply to anything that must not be answered | per case `hostile_case.reply_hex`; after each case `hostile_probe.answered` (the app still answers `ESC[!` with `RIPSCRIP...`); `hostile_done.probes_answered == probes` |

## Hostile cases (generated from `seed`, lab only)

| Case | Content | Expected client reply (assert) |
|---|---|---|
| h1 | Oversized and wrong-width RIP coordinates, six-digit coordinates, a full-screen-huge region | none |
| h2 | Seeded random malformed RIP lines, random truncation and continuation | none |
| h3 | Truncated RIP commands, each cut at every length | none |
| h4 | 20000 repeated commands, one line of 10000 commands, a 100 KB unterminated line (`scale` multiplies) | none; the per-feed CPU cap (M6 F2) may drop input, which is fine, but the app must stay responsive |
| h5 | Cursor injection (`ESC[1;1H`, `ESC[999;999H`), terminal queries (DSR, DA, XTWINOPS title and size reports, ENQ, DECRQSS, XTGETTCAP), mode switches, RIS, huge numeric parameter | **A terminal that answers these queries is an injection channel; the app is expected to answer none.** Any bytes in `reply_hex` are a finding to triage, **except** one 15-byte `RIPSCRIP...` reply: h5 contains `ESC[!p` (DECSTR), whose first three bytes are the RIP probe, so a detector may answer it (the self-test client does, once) |
| h6 | OSC titles, hyperlink, clipboard set and query, colour queries, 70 KB OSC, unterminated OSC | none |
| h7 | BEL, `$BEEP$`/`$BLIP$`/`$ALARM$`/`$PHASER$`/`$MUSIC$`, unset `$APPn$` queries, RIP_PLAY_AUDIO / MIDI, text-input form commands (M6 finding F1) | **none** (M6 F1: markers are dropped) |
| h8 | RIP_FILE_QUERY, READ_SCENE, icon load with traversal, drive-letter, device and format-string names; random `$VAR$` queries | file queries answer with the protocol reply (`0\r` for absent, M6 doc); anything else is a finding. Compare against `tests/fuzz/regress/m6-keep-file-query.rip` |
| h9 | Thousands of bare `ESC[!` (plus `ESC[1!`, `ESC[2!`) | one 15-byte `RIPSCRIP...` reply per probe the app accepts; a cap is acceptable, a crash is not |

Same `seed` and `scale` give the same bytes (`sent_sha256` in the log).

## Trust and auth plan (SSH, both ports)

1. Fresh install, connect to 2222 with the lab key: trust dialog shows `fp_a` (from `lab_start`/`ssh_hostkey_offered`). Assert before the user
   answers: **no `auth_attempt`** for that `conn`. After "Trust": one `auth_attempt` `ok=true`.
2. Refuse or dismiss the dialog: `conn_end` has `auth_attempts: 0`, no `auth_attempt` record for the conn.
3. Same host, other port 2223: first-use dialog again (known_hosts is keyed by host and port), same fingerprint.
4. Restart the lab with `--rotate-key` on the same ports: the app must show the changed-key refusal with `fp_a` saved and `fp_rotated` new;
   assert zero `auth_attempt` for that conn (`ssh_negotiation_failed` or `conn_end` with zero attempts).
5. Wrong password: `auth_attempt ok=false` then app error; lab never logs the password text.

## Device tests

`app/src/androidTest/java/com/barelybooting/rip/device/lab/` drives the app against the lab through instrumentation arguments
`labHost` (default `10.0.2.2`), `labTelnetPort` (2323), `labSshPort` (2222), `labSshPort2` (2223), `labControlPort` (2300), `labUser`,
`labPassword`, `labFpA`, `labFpRotated`. They are source only; the owner runs them (internal engineering record, not published).
