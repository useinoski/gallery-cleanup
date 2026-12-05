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
