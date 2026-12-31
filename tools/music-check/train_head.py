"""Trains detection/src/main/assets/music_instrument_head.bin ("are there instruments?").

Usage: python3 -I train_head.py CACHE_DIR OUT_FILE
Needs ffmpeg, numpy, scikit-learn, ai-edge-litert. About 2 GB of memory and
2 minutes, plus the first download (400 MB into CACHE_DIR).

Every recording is listed in training_sources.tsv with its licence (CC0,
public domain or CC BY, as marked on archive.org). See README.md.
"""
import csv
import hashlib
import pathlib
import pickle
import subprocess
import sys
import urllib.parse
import urllib.request
import zlib
from concurrent.futures import ProcessPoolExecutor, ThreadPoolExecutor

import numpy as np

HERE = pathlib.Path(__file__).resolve().parent
MODEL = HERE.parents[1] / "detection/src/main/assets/yamnet_float32_mediapipe_v1.tflite"
RATE, N = 16_000, 15_600
MUSIC = 132
CLIP = 1e-5      # MusicInstrumentHead.CLIP
CUTOFF = 0.60    # taken off the bias, so the app compares with 0
STRENGTH = 0.02  # scikit-learn's C

# How much one window of each kind counts in training.
WEIGHTS = {
    "voice": 2, "voice_echo": 1.5, "voice_layered": 1.5, "voice_layered_echo": 1.5, "voice_quiet": 1.2,
    "speech": 2, "speech_voice": 1,
    "instrument": 1.5, "instrument_quiet": 1, "song": 3, "song_quiet": 1.5,
    "mix0": 1, "mix4": 1, "mix8": .7, "mix12": .4, "mix_quiet": .8,
    "speech_instrument5": 1.2, "speech_instrument10": 1.2, "speech_instrument15": .8, "speech_instrument20": .2,
}
NO_INSTRUMENTS = {"voice", "voice_echo", "voice_layered", "voice_layered_echo", "voice_quiet", "speech", "speech_voice"}


def sources():
    with open(HERE / "training_sources.tsv", encoding="utf-8") as f:
        return [(r["kind"], r["archive.org item"], r["file"], r["bytes"]) for r in csv.DictReader(f, delimiter="\t")]


def cached(cache, row):
    return pathlib.Path(cache) / (hashlib.sha1("|".join(row).encode()).hexdigest()[:16] + ".mp3")


def download(task):
    cache, row = task
    path = cached(cache, row)
    if path.exists():
        return
    url = f"https://archive.org/download/{row[1]}/{urllib.parse.quote(row[2])}"
    request = urllib.request.Request(url, headers={"Range": f"bytes={row[3]}", "User-Agent": "audio-test/1.0"})
    data = urllib.request.urlopen(request, timeout=60).read()
    path.write_bytes(data)


def decode(path):
    raw = subprocess.run(["ffmpeg", "-v", "quiet", "-i", str(path), "-ac", "1", "-ar", str(RATE), "-f", "f32le", "-"],
                         capture_output=True).stdout
    return np.frombuffer(raw, np.float32)


def rms(x):
    return float(np.sqrt(np.mean(x * x)) + 1e-9)


def spread(a, count):
    """[count] whole windows spread over the file, without near-silent ones, as one array."""
    whole = len(a) // N
    at = sorted({int(i) for i in np.linspace(0, max(whole - 1, 0), count)})
    keep = [a[i * N:(i + 1) * N] for i in at]
    keep = [w for w in keep if len(w) == N and rms(w) > .004]
    return np.concatenate(keep) if keep else np.zeros(0, np.float32)


def level(x):
    return (x / max(1, np.abs(x).max())).astype(np.float32)


def quiet(x, r):
    return level(x) * np.float32(10 ** (-r.uniform(8, 28) / 20))


def echo(x, r):
    n = int(RATE * r.uniform(.8, 3.5))
    ir = np.convolve(r.standard_normal(n) * np.exp(-6.9 * np.arange(n) / n), np.ones(3) / 3, "same")
    size = 1 << int(np.ceil(np.log2(len(x) + n)))
    wet = np.fft.irfft(np.fft.rfft(x, size) * np.fft.rfft(ir, size), size)[:len(x)]
    return x + wet * r.uniform(.3, 1.2) * rms(x) / rms(wet)


def layered(x, r):
    """Extra singers: the same voice at other pitches, a little late."""
    y = x.copy()
    for pitch in r.choice([.5, .667, .75, 1.0, 1.25, 1.5], 2, replace=False):
        other = np.interp(np.arange(len(x)) * pitch % len(x), np.arange(len(x)), x)
        y = y + np.roll(other, int(r.integers(200, 4000))) * r.uniform(.3, .8)
    return y


def under(voice, other, db, r):
    """[other] mixed [db] decibels below [voice]."""
    x = np.resize(np.roll(other, -int(r.integers(len(other)))), len(voice))
    return voice + x * rms(voice) / rms(x) * 10 ** (-db / 20)


_interpreter = None
_pools = None


def score(a):
    global _interpreter
    if _interpreter is None:
        from ai_edge_litert.interpreter import Interpreter
        _interpreter = Interpreter(model_path=str(MODEL), num_threads=1)
        _interpreter.allocate_tensors()
    inp, out = _interpreter.get_input_details()[0]["index"], _interpreter.get_output_details()[0]["index"]
    rows = []
    for i in range(0, len(a) - N + 1, N):
        _interpreter.set_tensor(inp, a[i:i + N].astype(np.float32))
        _interpreter.invoke()
        rows.append(_interpreter.get_tensor(out).reshape(-1).copy())
    return np.array(rows, np.float32).reshape(-1, 521)


def material(task):
    cache, row = task
    return row[0], spread(decode(cached(cache, row)), {"voice": 40, "speech": 32}.get(row[0], 120))


def examples(task):
    """Every (kind, window scores) made from one recording."""
    global _pools
    cache, row = task
    if _pools is None:
        with open(pathlib.Path(cache) / "pools.pkl", "rb") as f:
            _pools = pickle.load(f)
    voices, instruments = _pools["voice"], _pools["instrument"]
    r = np.random.default_rng(zlib.crc32("|".join(row).encode()))
    any_of = lambda pool: pool[r.integers(len(pool))]
    kind = row[0]
    v = spread(decode(cached(cache, row)), 32 if kind == "speech" else 40)
    if not len(v):
        return []
    made = [(kind, level(v))]
    if kind in ("instrument", "song"):
        made += [(kind + "_quiet", quiet(v, r)) for _ in range(2)]
    elif kind == "voice":
        both = echo(layered(v, r), r)
        wet = echo(v, r)
        made += [("voice_echo", level(wet)), ("voice_layered", level(layered(v, r))), ("voice_layered_echo", level(both))]
        made += [("voice_quiet", quiet(x, r)) for x in (v, layered(v, r), both)]
        for db, base in ((0, v), (4, both), (8, v), (8, wet), (12, v)):
            made.append((f"mix{db}", level(under(base, any_of(instruments), db, r))))
        made += [("mix_quiet", quiet(under(v, any_of(instruments), db, r), r)) for db in (0, 4, 8)]
    else:
        for db in (5, 10, 15, 20):
            made += [(f"speech_instrument{db}", level(under(v, any_of(instruments), db, r))) for _ in range(3)]
        for db in (0, 5, 10, 15):
            for i in range(5):
                x = any_of(voices)
                made.append(("speech_voice", level(under(v, echo(layered(x, r), r) if i % 2 else x, db, r))))
    return [(k, score(x)) for k, x in made]


def main():
    from sklearn.linear_model import LogisticRegression
    cache, out = pathlib.Path(sys.argv[1]).resolve(), pathlib.Path(sys.argv[2])
    cache.mkdir(parents=True, exist_ok=True)
    tasks = [(str(cache), row) for row in sources()]
    with ThreadPoolExecutor(5) as pool:
        list(pool.map(download, tasks))
    with ProcessPoolExecutor(12) as pool:
        found = [m for m in pool.map(material, tasks, chunksize=2) if len(m[1])]
        with open(cache / "pools.pkl", "wb") as f:
            pickle.dump({k: [a for kind, a in found if kind == k] for k in ("voice", "instrument")}, f)
        made = [e for some in pool.map(examples, tasks, chunksize=2) for e in some]
    x, y, w = [], [], []
    for kind, s in made:
        heard = s[:, MUSIC] >= .15  # windows that never pass the app's Music rule teach nothing
        p = np.clip(s[heard], CLIP, 1 - CLIP)
        x.append(np.log(p / (1 - p)))
        y += [kind not in NO_INSTRUMENTS] * int(heard.sum())
        w += [WEIGHTS[kind]] * int(heard.sum())
    x, y, w = np.concatenate(x), np.array(y), np.array(w, float)
    w[y] *= w[~y].sum() / w[y].sum()
    mean, sd = x.mean(0), x.std(0) + .5
    fit = LogisticRegression(C=STRENGTH, max_iter=500).fit((x - mean) / sd, y, sample_weight=w)
    weights = fit.coef_[0] / sd
    bias = fit.intercept_[0] - (weights * mean).sum() - CUTOFF
    blob = np.concatenate([weights, [bias]]).astype("<f4").tobytes()
    out.write_bytes(blob)
    print(len(y), "windows,", len(blob), "bytes, sha256", hashlib.sha256(blob).hexdigest())


if __name__ == "__main__":
    main()
