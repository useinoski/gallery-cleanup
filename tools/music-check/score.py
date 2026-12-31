"""Scores audio or video files with the app's music model, the way the phone does.

Usage: python3 -I score.py FILE...   (needs ffmpeg, numpy, ai-edge-litert)

Prints, per file, the values MusicMath.summarize stores: music (second-highest
window), share of music windows with instruments (and, in brackets, without the
instrument check), instrument, voice and speech. The app lists a
file as music when share >= FlagPolicy.MUSIC_SHARE_THRESHOLD (0.30).
"""
import json
import pathlib
import subprocess
import sys

import numpy as np
from ai_edge_litert.interpreter import Interpreter

ASSETS = pathlib.Path(__file__).resolve().parents[2] / "detection/src/main/assets"
MODEL = ASSETS / "yamnet_float32_mediapipe_v1.tflite"
HEAD = np.frombuffer((ASSETS / "music_instrument_head.bin").read_bytes(), "<f4").astype(float)
N = 15600
MUSIC, SPEECH = 132, 0
INSTRUMENTS, GENRES, VOICE, CHANT = range(133, 211), range(211, 277), range(24, 33), [27, 28]
WHOLE_US, CLIP_US = 30_000_000, 4_000_000
POSITIONS = [0.06, 0.18, 0.30, 0.42, 0.54, 0.66, 0.78, 0.90]


def duration_us(path):
    out = subprocess.run(["ffprobe", "-v", "quiet", "-print_format", "json", "-show_format", path],
                         capture_output=True).stdout
    return int(float(json.loads(out)["format"].get("duration", 0)) * 1_000_000)


def clip(path, start_us, length_us):
    raw = subprocess.run(["ffmpeg", "-v", "quiet", "-ss", str(start_us / 1e6), "-t", str(length_us / 1e6),
                          "-i", path, "-vn", "-ac", "1", "-ar", "16000", "-f", "f32le", "-"],
                         capture_output=True).stdout
    return np.frombuffer(raw, np.float32)


def plan(d):
    if d <= 0:
        return [(0, WHOLE_US)]
    if d <= WHOLE_US:
        return [(0, d)]
    return [(min(max(int(d * f) - CLIP_US // 2, 0), d - CLIP_US), CLIP_US) for f in POSITIONS]


def windows(a):
    out, s = [], 0
    while s < len(a):
        left = len(a) - s
        if left < N // 2 and out:
            break
        out.append(np.pad(a[s:s + N], (0, max(0, N - left))))
        s += N
    return out


def instruments(s):
    """MusicInstrumentHead.hearsInstruments for every window."""
    p = np.clip(s.astype(float), 1e-5, 1 - 1e-5)
    return np.log(p / (1 - p)) @ HEAD[:-1] + HEAD[-1] >= 0


def second(v):
    v = sorted(v)
    return v[-2] if len(v) > 1 else (v[0] if v else 0.0)


def main():
    it = Interpreter(model_path=str(MODEL))
    it.allocate_tensors()
    inp, out = it.get_input_details()[0]["index"], it.get_output_details()[0]["index"]
    for path in sys.argv[1:]:
        rows = []
        for start, length in plan(duration_us(path)):
            for w in windows(clip(path, start, length)):
                it.set_tensor(inp, w.astype(np.float32))
                it.invoke()
                rows.append(it.get_tensor(out).reshape(-1).copy())
        if not rows:
            print(f"{path}: no sound")
            continue
        s = np.array(rows)
        inst = np.maximum(s[:, INSTRUMENTS].max(1), s[:, GENRES].max(1))
        music = second(s[:, MUSIC])
        musical = (s[:, MUSIC] >= .5) & (s[:, CHANT].max(1) < 0.10)
        share = float(np.mean(musical & instruments(s)))
        print(f"{pathlib.Path(path).name[:50]:50s} music={music:.2f} share={share:.2f} ({musical.mean():.2f}) "
              f"instrument={second(inst):.2f} voice={s[:, VOICE].max(1).mean():.2f} "
              f"speech={s[:, SPEECH].mean():.2f} windows={len(s)} -> {'MUSIC' if share >= 0.30 else 'no music'}")


if __name__ == "__main__":
    main()
