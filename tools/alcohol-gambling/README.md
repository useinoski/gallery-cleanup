# Alcohol and gambling model

How `detection/src/main/assets/alcohol_gambling_*` were made. Run on a Linux
machine with Python 3 (`pip install ai-edge-litert numpy pillow scikit-learn tflite flatbuffers opencv-python-headless`).
The scripts use `/tmp/...` working paths; nothing here runs in the app build.

1. **Feature model.** MediaPipe `image_classifier/efficientnet_lite2/int8`
   (Apache-2.0, SHA-256 `7fc3a7db…ed5ad`) from
   `storage.googleapis.com/mediapipe-models`. `patch.py` points the subgraph
   output at tensor 211 (`head/Squeeze1`, 1280 pooled features, int8) instead
   of the softmax and checks the features match the original model bit for bit.
2. **Photos.** Open Images V7 human-verified image labels (validation, test,
   and the matching rows of train). `select2.py` and `select3.py` pick:
   2,600 alcohol photos (Beer, Wine, Cocktail, Whisky, Alcoholic beverage, …),
   268 gambling photos (Playing card, Slot machine, Casino, Poker, Card game),
   5,400 look-alikes with no alcohol label (coffee, juice, soda, water, bottles,
   cups, restaurants, parties, food, money, board games, dice) and 8,400
   unrelated photos. `dl.py` downloads them at 640 px.
3. **Features and heads.** `feats.py eff8` squashes each photo to 260 x 260
   (no crop, uint8 RGB) and saves the features. `final.py` trains two
   logistic regressions (C = 0.03, balanced classes), reports 5-fold
   cross-validated results, and writes `alcohol_gambling_heads.bin`.
4. **Resize check.** `robust.py` re-scores 3,000 photos with plain bilinear
   halving (what Android's `createScaledBitmap` does) instead of PIL's
   antialiased resize: 99.2% of alcohol decisions are unchanged.

## Results (5-fold cross-validation)

| Head | Cutoff | Caught | Unrelated photos flagged | Unrelated photos with people | Look-alikes flagged |
|---|---|---|---|---|---|
| Alcohol | 0.80 | 88.6% of 2,600 | 0.7% | 2.3% | 3.2% |
| Gambling | 0.95 | 37.3% of 268 | 0.4% | 0.6% | 0.2% |

By drink (at 0.85): beer 88%, wine 87%, cocktails 87%. Looking at
the "unrelated" photos that were flagged, many really do show wine glasses or
cocktails that Open Images did not label, so the true false-alarm rate is lower.

The two photos from the A56 that the ML Kit labeler missed score 0.99
(whisky pour) and 0.83 to 0.90 (bottle line-up, depending on resize).

Gambling has few training photos, so its cutoff is strict and it misses most
card and casino photos. The ML Kit Casino label still runs alongside it.

## Text screenshots

On the A56, ML Kit's alcohol labels flagged two text pictures. 300 synthetic
chat screenshots, text cards and documents all scored below 0.15 on the
alcohol head (cutoff 0.80) and below 0.02 on gambling, so the app no longer
uses ML Kit's alcohol labels. Its Casino label still counts.
