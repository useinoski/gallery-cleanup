# NSFW false-alarm check

How the Nudity and Suggestive cutoffs in `FlagPolicy` were picked
(2026-12-05). Nothing here runs in the app build. Python 3 with
`pip install ai-edge-litert numpy pillow opencv-python-headless`; the
scripts use `/tmp/nsfw/...` working paths.

There is no nudity in this test set on purpose. It measures false alarms
on safe pictures, plus swimwear photos as a stand-in for what Suggestive
should catch.

1. `select.py` picks Open Images V7 photos with human-verified labels:
   1,000 feet (Human foot, Barefoot, Toe), 1,000 anime and cartoons
   (Anime, Cartoon, Comics, Drawing, Illustration, ...), 1,000 text and
   screenshots, 1,500 people (Selfie, Human face, Woman, Man, ...) and 700
   swimwear (Bikini, Swimwear). `dl.py` downloads them at 640 px.
2. `gen.py` draws 300 synthetic chat screenshots, text cards and documents
   with `tools/alcohol-gambling/synth.py`.
3. `score.py` runs the app's Marqo model (center crop, 384 px) and anime
   model (squash, 384 px) and measures the one-colour share, like the phone.
   `tta.py` adds a flipped and a squashed second look (not used: it helped
   about as much as a higher cutoff and costs a second model run).
4. `compare.py` prints the share of each group that lands in Nudity / either list.

## What the model can score

The Marqo model was trained with label smoothing, so its NSFW score tops
out near 0.955 (logit gap about 3.05). Nothing in the 5,300 pictures scored
higher. The old Relaxed cutoff of 0.95 therefore almost never fired, and
the old Balanced Suggestive cutoff of 0.50 only meant "leans NSFW at all".

## Results (Nudity % / Nudity or Suggestive %)

| Rule | Swimwear | Feet | People | Anime | Text | Synthetic text |
|---|---|---|---|---|---|---|
| Old Balanced 0.85 / 0.50 | 16.4 / 31.2 | 8.2 / 21.1 | 0.9 / 3.2 | 1.7 / 5.3 | 0.4 / 2.0 | 4.0 / 19.3 |
| Old Relaxed 0.95 / 0.70 | 1.0 / 23.5 | 0.5 / 14.2 | 0.1 / 2.1 | 0.0 / 2.8 | 0.0 / 0.8 | 0.3 / 7.0 |
| New Strict 0.80 / 0.50 + page rule | 17.5 / 30.0 | 9.5 / 20.5 | 1.2 / 3.2 | 1.1 / 2.5 | 0.3 / 1.6 | 1.3 / 6.3 |
| New Balanced 0.90 / 0.75 + page rule | 11.6 / 20.7 | 5.0 / 11.2 | 0.7 / 1.7 | 0.4 / 1.3 | 0.1 / 0.5 | 1.3 / 1.3 |
| New Relaxed 0.93 / 0.85 + page rule | 5.3 / 15.0 | 1.9 / 7.8 | 0.2 / 0.9 | 0.2 / 0.7 | 0.0 / 0.3 | 0.7 / 0.7 |

"Page rule" (`FlagPolicy.isPageOrDrawing`): an anime score of 0.97 or more
outside the camera folder, or 75% of the picture in one colour, is never
Suggestive and is Nudity only at 0.93 or more. On the phone the ML Kit
screen label and the text check also count; they cannot run here, so the
phone should do a little better than this table on screenshots.
