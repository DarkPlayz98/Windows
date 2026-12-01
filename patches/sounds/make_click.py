#!/usr/bin/env python3
"""Generates NovaLauncher's ORIGINAL button click: patches/sounds/nova_click.ogg.

A short, chunky, lo-fi click built from scratch (no samples): a fast-decaying
square-ish thump plus a tiny noise transient, bit-crushed to 6 bits and sample-
rate-reduced for a retro feel. Deterministic (fixed seed), so re-running it gives
the same audio. Needs python3 and ffmpeg (libvorbis).

    python3 patches/sounds/make_click.py
"""
import math
import os
import random
import struct
import subprocess
import tempfile
import wave

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "nova_click.ogg")
RATE = 44100
LENGTH_S = 0.075


def synth():
    rnd = random.Random(26_3)
    n = int(RATE * LENGTH_S)
    out = []
    hold, held = 0, 0.0
    for i in range(n):
        t = i / RATE
        # Body: square-ish wave sliding 900 -> 380 Hz, fast exponential decay.
        f = 380 + 520 * math.exp(-t * 90)
        body = math.tanh(3.0 * math.sin(2 * math.pi * f * t)) * math.exp(-t * 70)
        # Transient: 2 ms of noise at the attack.
        click = (rnd.random() * 2 - 1) * math.exp(-t * 1400)
        s = 0.55 * body + 0.45 * click
        # Lo-fi: hold every 4th sample (~11 kHz) and crush to 6 bits.
        if hold == 0:
            held = round(s * 31) / 31
        hold = (hold + 1) % 4
        out.append(held)
    # 3 ms fade-out to avoid a pop at the end.
    fade = int(RATE * 0.003)
    for k in range(fade):
        out[n - fade + k] *= 1 - (k + 1) / fade
    peak = max(abs(x) for x in out) or 1.0
    return [x / peak * 0.85 for x in out]


def main():
    samples = synth()
    with tempfile.TemporaryDirectory() as d:
        wav = os.path.join(d, "click.wav")
        with wave.open(wav, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(RATE)
            w.writeframes(b"".join(struct.pack("<h", int(x * 32767)) for x in samples))
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", wav,
                        "-c:a", "libvorbis", "-q:a", "4", "-map_metadata", "-1",
                        "-fflags", "+bitexact", "-flags:a", "+bitexact", OUT], check=True)
    print(f"wrote {OUT} ({os.path.getsize(OUT)} bytes)")


if __name__ == "__main__":
    main()
