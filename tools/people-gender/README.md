# People filter head (women / men)

How `detection/src/main/assets/people_heads.bin` was made (2026-12-05, v2 2026-12-06).
Run on Linux with Python 3 (`pip install ai-edge-litert numpy pillow scikit-learn pandas`).
Scripts use `/tmp/g`, `/tmp/gs` and `/tmp/gimgs`; nothing here runs in the app build.

No new model is shipped. The head sits on the TinyCLIP ViT-40M/32 image
model the alcohol check already uses (`alcohol_gambling_tinyclip_vit40m_dynint8.tflite`).

1. **Face boxes.** Open Images bounding boxes (validation, test, and the v6
   train CSV, all from `storage.googleapis.com/openimages`). A `Human face`
   box (not a group, not a drawing, at least 10% of the photo wide) gets a
   label when every `Man`/`Boy` or `Woman`/`Girl` box around its centre
   agrees. `select.py` (validation + test: 7,974 faces, 52% women) and
   `select_train.py` (train: 224,280 faces) do this; a random 14,000 women
   and 14,000 men from train (at most 2 per photo) are the training set.
2. **Photos.** `dl.py faces.json` / `dl.py faces_train.json` download each
   photo from `s3.amazonaws.com/open-images-dataset` at 640 px, the size the
   app decodes to.
3. **Crops and features.** `feat.py <faces.json> 1.6 <out.npy>` crops a
   square 1.6 times the face box's longer side, centred, shifted to stay
   inside the photo (same maths as `PeopleGenderMath.cropRect`), squashes it
   to 224 x 224 and runs the shipped TinyCLIP LiteRT file. Crop scales 1.0
   and 2.2 were 1.4 and 0.5 points worse.
4. **Woman head.** `train2.py` trains a logistic regression on the train
   faces and tests on the 7,974 validation/test faces.
5. **Real-face head (v2).** On the A56, ML Kit found "faces" in flower
   photos and the woman head put 42% of flower crops in Women. `select_neg.py`
   picks 16,000 face-sized crops of flowers, plants, animals, food, toys and
   street scenes from photos with no person boxed; `face_head.py` trains a
   face vs not-face head (C = 1, balanced) and tests on held-out crops.
6. `cut.py` prints the Women/Men list trade-off per cutoff. `final.py` refits
   both heads on everything and writes the asset (face head first).

## Results (train faces -> validation/test faces, cutoff 0.5)

| | Right |
|---|---|
| All faces | 94.8% |
| Adults | 95.2% |
| Children | 94.3% |
| Women caught | 94.5% |
| Men caught | 95.0% |

Four times more training faces (28,000 instead of 6,400) did not move the
number, and many of the most confident "mistakes" are Open Images labels
that are plainly wrong (a woman boxed as `Man` and the other way round), so
the real rate is a little higher. 92% of faces score below 0.3 or above 0.7,
and those are 97.5% right. Faces turned sideways or upside down, babies,
masks and very dark photos are the usual misses.

## v2 (2026-12-06): real-face check and stricter cutoffs

The A56 showed men in the Women list and flowers in Women.

Real-face head at 0.5 (held-out): keeps 99.4% of real faces, lets through
0.2% of the non-face crops (0 of the flower crops, 0.7% of animals). A
photo whose checked "faces" all fail it is not People at all.

Woman/man cutoff (train faces -> held-out faces):

| Cutoff | Women caught | Men in Women list | Men caught | Women in Men list |
|---|---|---|---|---|
| 0.5 (v1) | 94.5% | 4.8% | 95.0% | 5.8% |
| 0.7 | 90.7% | 2.5% | 89.5% | 2.6% |
| 0.8 (v2) | 87.1% | 1.7% | 85.0% | 1.8% |
| 0.9 | 79.9% | 0.8% | 77.4% | 1.0% |
