#!/usr/bin/env python3
"""Makes voice's four sounds into app/src/main/res/raw/ (16-bit mono WAV, 48 kHz).

  voice_join.wav         you join voice, or move to another channel: two notes rising
  voice_leave.wav        you leave, or voice ends for you: the same two notes falling
  voice_other_join.wav   somebody comes into your channel: one soft high note
  voice_other_leave.wav  somebody leaves your channel: one soft lower note

Each note is a sine with a little of its octave, a smooth rise of a few milliseconds and a
bell-like decay that fades to exact silence, so nothing clicks. Every file peaks at -12 dBFS
and lasts under 400 ms. Pure Python (the standard library only) and the same bytes every time:
the sounds are made here, and are the project's own, under its licence (see LICENSE).

  python3 tools/sounds/make-voice-sounds.py [--out DIR]
"""
import argparse
import math
import os
import struct
import wave

RATE = 48_000
PEAK_DBFS = -12.0

# Equal-tempered pitches (A4 = 440 Hz).
E5 = 659.255
A5 = 880.000
B5 = 987.767
FS5 = 739.989


def note(freq, length_ms, decay_ms):
    """One soft note: a raised-cosine rise, an exponential decay, and a raised-cosine fade to 0."""
    n = int(RATE * length_ms / 1000)
    rise = int(RATE * 0.008)
    fade = int(RATE * 0.045)
    out = []
    for i in range(n):
        t = i / RATE
        # A sine and a little of its octave, which dies away faster: soft, not a beep.
        tone = math.sin(2 * math.pi * freq * t) + 0.18 * math.exp(-t / 0.03) * math.sin(4 * math.pi * freq * t)
        env = math.exp(-t * 1000 / decay_ms)
        if i < rise:
            env *= 0.5 - 0.5 * math.cos(math.pi * i / rise)
        left = n - 1 - i
        if left < fade:
            env *= 0.5 - 0.5 * math.cos(math.pi * left / fade)
        out.append(tone * env)
    return out


def mix(parts, total_ms):
    """Notes laid down at their start times (ms) over one silence of [total_ms]."""
    buf = [0.0] * int(RATE * total_ms / 1000)
    for start_ms, samples in parts:
        at = int(RATE * start_ms / 1000)
        for i, v in enumerate(samples):
            if at + i < len(buf):
                buf[at + i] += v
    return buf


def to_pcm(samples):
    """Scaled so the loudest sample is at [PEAK_DBFS], as 16-bit little-endian."""
    peak = max(abs(v) for v in samples)
    target = 32768 * 10 ** (PEAK_DBFS / 20)
    k = target / peak
    return b"".join(struct.pack("<h", int(round(v * k))) for v in samples)


def two_notes(first, second):
    # The second note starts as the first fades: 110 ms apart, 340 ms in all.
    return mix([(0, note(first, 200, 90)), (110, note(second, 230, 95))], 340)


SOUNDS = {
    "voice_join": lambda: two_notes(E5, A5),
    "voice_leave": lambda: two_notes(A5, E5),
    "voice_other_join": lambda: mix([(0, note(B5, 240, 80))], 240),
    "voice_other_leave": lambda: mix([(0, note(FS5, 240, 80))], 240),
}


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser(description="Makes voice's four sounds.")
    ap.add_argument("--out", default=os.path.join(here, "..", "..", "app", "src", "main", "res", "raw"))
    out = os.path.normpath(ap.parse_args().out)
    os.makedirs(out, exist_ok=True)
    for name, make in SOUNDS.items():
        pcm = to_pcm(make())
        path = os.path.join(out, name + ".wav")
        with wave.open(path, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(RATE)
            w.writeframes(pcm)
        frames = len(pcm) // 2
        print(f"{path}: {frames * 1000 // RATE} ms")


if __name__ == "__main__":
    main()
