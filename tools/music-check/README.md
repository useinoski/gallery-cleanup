# Music check

`score.py` runs the app's bundled music model (YAMNet) on audio or video files
on a computer, with the same clip plan (`AudioClips`), windows and summary
(`MusicMath`) as the phone, so cutoffs can be checked before a build.

```
pip install numpy ai-edge-litert   # plus ffmpeg on PATH
python3 -I tools/music-check/score.py clip1.mp4 recitation.mp3 ...
```

ffmpeg resamples here; the phone uses `MusicMath.resample`. On the librosa
test tracks the two give music scores within 0.02 of each other.

## Instruments, not voices (2026-12-31)

In Tahir, music means instruments. Voices alone (a nasheed without
instruments, recitation, the adhan, a cappella singing) are not music. A daff
or other drum is an instrument.

YAMNet cannot decide this by itself: its Music score is high for voice-only
nasheeds, and its instrument classes stay near zero on many full songs. So
`music_instrument_head.bin` adds one logistic head on all 521 scores. A window
counts as music when Music is 0.5 or more, Chant and Mantra are under 0.10,
and the head hears instruments. The head can only take windows away.

### How it was trained

```
pip install numpy scikit-learn ai-edge-litert   # plus ffmpeg on PATH
python3 -I tools/music-check/train_head.py CACHE_DIR OUT_FILE
```

`training_sources.tsv` lists all 195 recordings: 61 voices alone, 82
instruments alone, 31 songs and 21 LibriVox readings, marked CC0, public
domain or CC BY on archive.org. The script also makes voices with echo and
extra singers, quiet copies, instruments 0 to 20 dB under singing and speech,
and speech over voice-only nasheeds.

After a new run, put the printed SHA-256 in `MusicInstrumentHead`, update the
reference values in `MusicInstrumentHeadTest`, and bump
`MusicDetector.MODEL_VERSION`, `FlagPolicy.MUSIC_RULES_VERSION` and
`FlagPolicy.AUDIO_RULE`.

### Results

Recordings the head was not trained on; share of files listed as music
(30% of windows or more). The songs are MUSDB18 7-second clips, used for
testing only because their licence is academic. The cutoff was picked by
looking at these numbers, so expect slightly worse on other files. In the
speech rows the readers are from the training set; what plays behind them is
not.

| | Files | Before | After |
|---|---|---|---|
| Full songs | 144 | 100% | 100% |
| Songs without the singing | 144 | 100% | 100% |
| Drums alone | 144 | 99% | 99% |
| Singing alone, from those songs | 144 | 24% | 1% |
| Nasheeds labelled as voices only | 58 | 78% | 19% |
| Nasheeds with instruments, oud solos | 19 | 89% | 47% |
| Recitation / adhan | 10 / 5 | 0% | 0% |
| Voice-only nasheed as loud as the speech over it | 126 | 83% | 8% |
| Voice-only nasheed 10 dB under speech | 126 | 48% | 2% |
| Music 5 dB under speech | 126 | 94% | 84% |
| Music 10 dB under speech | 126 | 83% | 55% |
| Music 15 dB under speech | 126 | 54% | 14% |

- Labels come from the uploaders. Two of the "voices only" nasheeds still
  listed have a steady beat, so they probably do have a drum. The nasheeds
  "with instruments" that are missed have only a light drum, or were labelled
  by their title alone. Every real oud solo is still listed.
- Wrong the most: voices processed to sound like instruments, and very quiet
  instruments under loud voices.
- Opus at 24 kbit/s, AAC at 64 kbit/s and the phone's own resampler move the
  results by a few points at most.
