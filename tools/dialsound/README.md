# The dialing sound

`app/src/main/assets/sounds/dial-*.ul` are calls between two [D-Modem](https://github.com/D-Modem/D-Modem) software modems
over D-Modem's simulated G.711 telephone line, recorded 2026-12-30 with D-Modem commit
`e379b2d42086421326566e1de42e7709116070dd`. Both ends are D-Modem's own open modem (`half_open8`). The number is 555-0154,
set aside for fiction. No telephone line was used and nobody was called.

| File | Modems | `AT` commands | Connected at |
|---|---|---|---|
| `dial-v22.ul` | V.22bis | `ATX4;AT+MS=122,0,2400,2400` | 2400 |
| `dial-v32.ul` | V.32bis | `ATX4;AT+MS=132,0,14400,14400` | 14,400 |
| `dial-v34.ul` | V.34 | `ATX4;AT+MS=34,0,28800,28800` | 28,800 |

Each was made in a D-Modem build, with `T=build/dsp/test`:

    NETSIM=$T/netsim NET=8000:8000:ulaw NET_RING=us DIAL=T5550154 CONNECT_ONLY=1 MODEM_REALTIME=1 \
      WAV=v34.wav $T/interop_call $T/half_open8 $T/half_open8 "ATX4;AT+MS=34,0,28800,28800"

`make_dial.py <folder>` cuts out the waits, mixes the two ends as a modem's speaker had them, and adds the dial tone and
the ring, which are the telephone exchange's and are not in the recording.

D-Modem is AGPL-3.0. Its license covers a program's output only when the output is itself a covered work. These files are
sound, and no D-Modem code is in RIPley.
