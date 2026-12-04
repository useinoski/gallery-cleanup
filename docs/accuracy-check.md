# Nudity accuracy check

The debug build installs a second launcher icon, **NSFW labeler (debug)**. It shows each photo blurred, you label it, and **Run evaluation** scores every labeled photo with the same model and the same 640px decode the scan uses. Labels stay in the app's private no-backup folder and are deleted on uninstall. **Copy summary** copies counts only: no photo ids, names, paths, or per-photo scores.

## Labels

- **Explicit**: belongs in the Nudity list. The only positive class.
- **Not explicit**: belongs in no nudity list. The only negative class.
- **Immodest**: belongs in Suggestive, not Nudity. Reported on its own.
- **Unsure**: ignored by every number.

## How many

Label in the order the screen shows. Skipping only the boring photos inflates precision. Aim for at least 300 photos, with at least 40 Explicit (including explicit screenshots) and 30 Immodest. Fewer Explicit photos make the suggestions too noisy to use.

## What the summary shows

1. The main gate: the Nudity cutoff with the highest recall that keeps precision at least 0.90 and the false-positive rate at most 0.02, picked on the tuning half and read back on the held-out half.
2. **Strictness levels**: how today's Relaxed, Balanced and Strict cutoff pairs do on all labeled photos.
3. **Suggested cutoffs**: one pair per level from the labels, each with its own rule. Relaxed asks for precision 0.97 and at most 5% of clean photos in either list. Balanced uses the main gate and 10%. Strict asks for precision 0.80 and 20%.

The level numbers in `FlagPolicy.thresholds` are changed by hand from that summary. The labeler keeps a copy in `AppCutoffs`, and `AppCutoffsMirrorTest` fails until both match.
