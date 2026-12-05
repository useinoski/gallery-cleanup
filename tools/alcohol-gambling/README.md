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

## Heads v2 (2026-12-05)

On the A56, v1 at 0.80 flagged a selfie, a friend eating in the dark, a
flower, coffee, a friend's photo and a text with a burning-heart emoji.
v2 adds 9,000 Open Images photos of selfies, faces, coffee, tea, flowers,
food, dinners, night scenes, text, hearts and candles (`select4.py`), 3,500
more drink photos (`select5.py`) and 900 synthetic chat screenshots, text
cards and documents with colour emoji (`synthgen.py`). Features now use the
phone's resize (`feats_dev.py`: 640 px, then bilinear halving). The look-alike
photos and synthetic images count 3x (`train3.py 0.03 3`, `final2.py`).

| Head | Cutoff | Caught | Selfie/coffee/flower/food/night set | Unrelated | Synthetic text |
|---|---|---|---|---|---|
| Alcohol v1 | 0.80 | | 1.1% | 0.6% | 0% |
| Alcohol v2 | 0.90 | 87.5% of 6,100 | 0.8% | 0.5% | 0% |
| Gambling v2 | 0.95 | 39.6% of 268 | 0.3% | 0.4% | 0% |

The A56 photos score 0.98 and 0.93 with v2. About a third of the remaining
look-alike hits show real beer, wine or cocktails that the dataset did not
label. A small MLP head was no better than the logistic one: the frozen
ImageNet features are the limit.

## v3: EfficientNetV2-B2 (2026-12-05)

The Lite2 features could not separate a coffee in a glass mug (0.95) or an
espresso under purple light (0.998) from the bottle line-up (0.93). With
`pip install tensorflow-cpu`, `kfeats.py` extracted features from Keras
ImageNet models (weights from storage.googleapis.com/tensorflow/keras-applications)
on the same 30,075 images, and `evalk.py` compared them (standardised
features, C = 0.01, look-alikes 3x). At 0.5% of the look-alike set flagged:

| Base model | Alcohol caught | Coffee mug | Shop photo | Line-up |
|---|---|---|---|---|
| EfficientNet-Lite2 int8 (v2) | 80% | 0.96 | 0.95 | 0.93 |
| EfficientNetV2-B0 | 85% | 0.80 | 0.54 | 0.99 |
| EfficientNetV2-B2 | 88% | 0.32 | 0.03 | 1.00 |

ConvNeXt-Tiny (28 MB) and EfficientNetV2-S (21 MB) were left out on size.
`convert2.py` exports B2 (top removed, average pooling, 260 px, float RGB
0..255 in) to LiteRT with dynamic-range int8 weights: 9.7 MB, cosine 0.997
against Keras. `feats_v2.py` re-extracts features with that exact file and
`final3.py` trains the heads, folding the standardisation into the weights.

| Head | Cutoff | Caught | Look-alikes | Unrelated | People | Synthetic text |
|---|---|---|---|---|---|---|
| Alcohol v3 | 0.94 | 88.1% of 6,100 (beer 90, wine 90, cocktails 88, whisky 87) | 0.5% | 0.4% | 2.5% | 0% |
| Gambling v3 | 0.94 | 45.5% of 268 | 0.2% | 0.4% | 0.4% | 0% |

A56 photos (alcohol score): whisky 1.00, line-up 1.00, coffee mug 0.39,
shop 0.04, window 0.02, friend eating with a bottle 0.76, purple-lit
espresso 1.00 (still flagged).

## Heads v4: more people (2026-12-05)

On the A56, v3 still flagged two outdoor selfies (0.97 and 0.93) and an
espresso in a shot glass. `select6.py` picks 4,500 more Open Images photos
labelled with faces, smiles, men or women and no drink or gambling labels
(`people2`); `dl.py` and `feats_v2.py` fetch and embed them. `final4.py`
trains the alcohol head with them at weight 6 (weights 3 and 10 were also
tried). The gambling head ignores them, because they cost its 268 photos
recall.

| Head | Cutoff | Caught | Look-alikes | Unrelated | People (old / new set) |
|---|---|---|---|---|---|
| Alcohol v4 | 0.94 | 88.3% | 0.5% | 0.4% | 2.0% / 0.5% |
| Gambling v4 | 0.94 | 45.1% | 0.2% | 0.4% | 0.4% / 0.9% |

A56 photos (alcohol score, these photos were not trained on): selfies 0.48
and 0.58, the lesson poster 0.07, the espresso in a shot glass 0.98 and 1.00
(still flagged; it looks like a shot of liquor).

## v5: TinyCLIP (2026-12-05)

The A56 retest of v4 still flagged a pool, a shop shelf of soft drinks, a
builder's van and a worker on the grass (the last two through the gambling
head). An ImageNet classifier's features know objects, not "is this
alcohol", so the heads were tried on CLIP image embeddings instead.
TinyCLIP (Microsoft, MIT licence; checkpoints from GitHub releases at
wkcn/TinyCLIP-model-zoo) was the only small CLIP the cloud could download.
`tinyclip_models.py` loads the checkpoints into open_clip,
`tinyclip_embed.py` embeds all training photos, and `tinyclip_compare.py`
compares heads at the same false-alarm rate on photos without drinks:

| Features | Alcohol caught at 0.5% FA | at 0.9% FA | Gambling caught at 0.5% FA |
|---|---|---|---|
| EfficientNetV2-B2 (v4) | 79% | 88% | 49% |
| TinyCLIP ViT-8M/16 (YFCC) | 81% | 90% | 48% |
| TinyCLIP ViT-40M/32 (LAION-400M) | 84% | 92% | 63% |

`tinyclip_export.py` exports the 40M image encoder (CLIP normalisation and
L2-normalisation inside, NHWC RGB 0..255 in, exact GELU swapped for the tanh
form because Erf needs Flex ops), then
`onnx2tf -i tinyclip_40m.onnx -kat image -tb tf_converter -odrqt` writes a
40.8 MB dynamic-range int8 LiteRT file (cosine to PyTorch: min 0.988, mean
0.995 on the user photos). `feats_clip.py` re-embeds everything with that
file and `final5.py 1 0.98 0.99` trains the heads (people photos weight 6
for alcohol, 1 for gambling).

| Head | Cutoff | Caught | Photos without drinks | Look-alikes | People (old / new set) |
|---|---|---|---|---|---|
| Alcohol v5 | 0.98 | 84.1% (beer 87, wine 86, cocktails 84, whisky 67) | 0.5% | 0.2% | 1.1% / 0.3% |
| Gambling v5 | 0.99 | 50.0% | 0.15% | 0.1% | 0.2% / 0.3% |

On the 17 A56 photos without alcohol that earlier versions flagged, v5
flags 3 (the shop shelf 0.99, a coffee in a glass mug 0.99, one espresso
shot 0.99); v4 flagged 7. Whisky and line-up score 1.00.
