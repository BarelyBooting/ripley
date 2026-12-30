#!/usr/bin/env python3
"""Make app/src/main/assets/sounds/dial-*.ul from recorded calls (README.md says how the calls were made).

usage: make_dial.py <folder with v22.wav v32.wav v34.wav> [folder for WAV copies to listen to]

Every modem sound is the recording: the digits and the whole handshake. The dial tone and the ring belong to the
telephone exchange, which the recording leaves out, so they are made here from the standard US pairs of tones.
Output: 8000 Hz mono mu-law, no header.
"""
import os
import sys
import wave

import numpy as np

RATE = 8000
DIGITS = (1.55, 3.0)  # seconds, in every recording
ANSWER = 9.6
# file name: end of the part that is played
CALLS = {"v22": 15.2, "v32": 16.9, "v34": 19.6}
OWN = 0.5  # a modem's speaker has its own signal lower than the far end's


def tone(sec, *hz):
    t = np.arange(int(sec * RATE)) / RATE
    return ramp(sum(np.sin(2 * np.pi * f * t) for f in hz) / len(hz))


def ramp(x, sec=0.006):
    n = int(sec * RATE)
    x = x.copy()
    x[:n] *= np.linspace(0, 1, n)
    x[-n:] *= np.linspace(1, 0, n)
    return x


def ulaw(x):
    s = np.clip(np.round(x), -32635, 32635).astype(int)
    m = np.abs(s) + 132
    e = np.floor(np.log2(m)).astype(int) - 7
    return (~(np.where(s < 0, 0x80, 0) | e << 4 | (m >> (e + 3) & 15)) & 0xFF).astype(np.uint8)


def main():
    src, listen = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else None
    out = os.path.join(os.path.dirname(__file__), "..", "..", "app", "src", "main", "assets", "sounds")
    for name, end in CALLS.items():
        with wave.open(os.path.join(src, name + ".wav")) as w:
            assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (RATE, 2, 2)
            a = np.frombuffer(w.readframes(w.getnframes()), "<i2").reshape(-1, 2).astype(float)

        def cut(start, stop, gain_own=OWN):
            p = a[int(start * RATE):int(stop * RATE)]
            return ramp(gain_own * p[:, 0] + p[:, 1])

        def quiet(sec):
            return np.zeros(int(sec * RATE))

        talk = cut(ANSWER, end)
        talk *= 2400 / np.sqrt((talk[np.abs(talk) > 0] ** 2).mean())
        digits = cut(*DIGITS, 1.0)
        digits *= 5000 / np.abs(digits).max()
        x = np.concatenate([2600 * tone(0.9, 350, 440), quiet(0.1), digits, quiet(0.5), 2600 * tone(1.3, 440, 480),
                            quiet(0.4), np.clip(talk, -9000, 9000)])
        ulaw(x).tofile(os.path.join(out, f"dial-{name}.ul"))
        print(name, f"{len(x) / RATE:.2f} s, peak {np.abs(x).max():.0f}, clipped {np.mean(np.abs(talk) > 9000):.5f}")
        if listen:
            with wave.open(os.path.join(listen, f"dial-{name}.wav"), "wb") as w:
                w.setparams((1, 2, RATE, 0, "NONE", ""))
                w.writeframes(np.round(x * 2.5).clip(-32000, 32000).astype("<i2").tobytes())


main()
