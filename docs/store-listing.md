# Play store listing

Week 9 of the plan. Everything Play Console asks for under **Grow users > Store presence > Main store listing**, ready to paste. The Play Console answers for App content (data safety, permissions declaration, content rating, target audience) are in [play-release.md](play-release.md).

The wording below has not had the planned imam review yet. If that review changes category names or the onboarding text, change the same words here.

The app is being renamed to **Tahir**, and the locked folder is coming out of v1. This listing already uses the new name and does not mention a locked folder. The screenshots and graphics wait for the new interface and logo.

## Text

Limits are Play's. The counts are for the text as written.

### App name (30 characters max)

```
Tahir
```

5 characters. Keep it the same as `app_name` once the in-app rename lands, so the listing and the launcher label agree. A name this short says nothing about what the app does in search results. If you want that, `Tahir: Gallery Cleanup` (22 characters) is allowed; the launcher label can stay `Tahir`. Play's metadata policy forbids words like "best", "#1", "free" or "new" in the name, emoji, and all-caps words.

### Short description (80 characters max)

```
Review unwanted photos, videos and audio on your phone. Nothing is uploaded.
```

76 characters. The draft in play-release.md (80 characters) said "clear", which sounds like the app deletes on its own. This one says "review", which is what the app does.

### Full description (4000 characters max)

```
Tahir looks through the photos, videos and audio on your phone and sorts out the ones you may want to remove. You go through each list and decide: keep it, or send it to the system trash.

Everything happens on your phone. Tahir has no account, no ads and no analytics, and it does not have permission to use the internet, so it cannot upload anything.

WHAT IT FINDS
• Nudity: photos with explicit nudity, found by an on-device image model. Thumbnails are blurred until you choose to look.
• Suggestive: photos that are revealing but not explicit, in a separate, softer list. Also blurred.
• People: photos with faces in them, so you can go through photos of people in one place.
• Videos: all your videos in one list, since they take the most space.
• Music, and voice notes and other audio, if you turn audio scanning on.
• Experimental: photos that may show alcohol or gambling. This list is a guess and will miss things, and the app says so.

Detection makes mistakes in both directions. Nothing is ever removed without you seeing it and confirming.

YOU STAY IN CONTROL
• Keep and Trash work on one item or many at once, and Keep can be undone.
• Trash uses Android's own trash, so you can restore items from your gallery app for 30 days.
• Settings lets you turn off any list you do not want, and choose how strict the nudity filter is: Relaxed, Balanced or Strict.
• Allow your whole library, or only the photos you select. The app scans what you allow and nothing more.

PRIVACY
• No internet permission. Your photos never leave your phone.
• No account, no sign-in, no ads, no analytics.
• Scan results stay on your phone and are not included in Google backups.
• Uninstalling the app removes everything it stored.

Tahir works on Android 11 and newer.
```

About 1,750 characters. Before pasting, check two facts against the build you upload:

- **Android 11 and newer** matches `minSdk` today (API 30). Change the line if that moves.
- **30 days** is Android's trash period on Android 11 and newer. Samsung Gallery has its own trash too; it was not checked whether the system trash shows there for the same time (the A56 check "restore from Samsung Gallery's trash" in the plan is still open). If that check fails, change the line to "you can restore items from the trash".

Words the listing avoids on purpose: accuracy numbers (recall on real nudity is not measured yet), "halal", "haram" or other religious terms until the wording review, and "delete" for Trash.

### Release notes for the first closed test (500 characters max)

```
First test version. Please run a full scan, open each list, and try Keep and Trash. Tell us about anything flagged wrongly, anything missed, or anything that crashes. Nothing is uploaded, so we only see what you send us.
```

## Graphics

Waiting for the new Tahir logo. Play's sizes for when it is ready:

| Asset | Play's rule |
| --- | --- |
| App icon | 512 × 512, 32-bit PNG, 1 MB max. A full square: Play rounds the corners itself. |
| Feature graphic | 1024 × 500, JPEG or 24-bit PNG with no transparency. Shown above the screenshots; a logo, the name and one line such as "Your photos stay on your phone" is enough. |

Keep the icon the same as the launcher icon, and keep the feature graphic free of ranking or price claims ("best", "free", "top"), which the metadata policy forbids on graphics too.

## Phone screenshots

Play needs 2 to 8 phone screenshots. Each side must be at least 320 px, and the long side can be at most twice the short side. For the app to be eligible for larger placements on Play, give at least 4 that are 1080 px or more on the short side.

The A56 takes 1080 × 2340 screenshots, which is more than 2:1, so Play refuses them as they are. Crop 90 px off the top (status bar) and bottom (gesture bar) to get exactly 1080 × 2160:

```bash
mkdir -p cropped
for f in Screenshot_*.png Screenshot_*.jpg; do
  [ -e "$f" ] || continue
  convert "$f" -gravity center -crop 1080x2160+0+0 +repage "cropped/${f%.*}.png"
done
```

`convert` is ImageMagick (`sudo apt install imagemagick` if missing). Screenshots are in `/sdcard/DCIM/Screenshots` on the phone; `adb pull /sdcard/DCIM/Screenshots` copies them.

### What to shoot, in this order

Take these after the new interface is in. Use the release build (`./gradlew :app:installRelease`) and a library of test photos, not your own. Set the phone to light mode, full battery, and no notifications in the status bar.

1. **Privacy promise**: the first screen after a fresh install, with "No account", "No uploads", "No analytics".
2. **Home after a scan**: the counts and the Flagged tiles filled in.
3. **A review list with blurred thumbnails**: Suggestive or Nudity, with two or three items selected so Keep and Trash show. Leave every thumbnail blurred. Play rejects listings with sexual content in screenshots, and a blurred tile of a harmless test photo is enough to show the idea. If no test photo lands in either list, use Strict in Settings and swimwear photos, or use the People list instead.
4. **Android's trash confirmation** after tapping Trash, to show that Android asks first.
5. **Settings**: the list switches and the Relaxed / Balanced / Strict choice.

Optional: a sixth of the "Select more / Allow all" banner from a Selected photos grant, which shows that limited access works.

Screenshots without text added on top are fine. If you add captions later, keep them to what the screen shows.

## Where each item goes in Play Console

1. **Grow users > Store presence > Main store listing**: app name, short description, full description, app icon, feature graphic, phone screenshots. Tablet screenshots are only required if you mark the app as made for tablets; leave that off for v1.
2. **Grow users > Store presence > Store settings**: category **Tools**, contact email (required, shown publicly; consider a separate address for the app), website (optional), and the privacy policy URL.
3. **Testing > Closed testing > the release**: the release notes above.

The listing can be saved as a draft before the account's verification finishes and before any bundle is uploaded.
