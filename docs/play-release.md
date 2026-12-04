# Play Console release

Week 7 of the plan: build a bundle Play accepts, and have every Play Console form answered before the developer account is ready. Nothing in this file needs the account except the last section.

## 1. Make an upload key (once)

Run this on your computer, outside the repository folder, and keep the file and the passwords in your password manager. If the key is lost, Play support can reset it, but that takes days.

```bash
keytool -genkeypair -v -keystore ~/keys/gallery-cleanup-upload.jks \
  -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

Then create `keystore.properties` in the repository root (it is in `.gitignore`, as are `*.jks` and `*.keystore`):

```properties
storeFile=/home/YOU/keys/gallery-cleanup-upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

`storeFile` may be absolute or relative to the repository root.

This is the upload key, not the app signing key. Turn on Play App Signing when you create the app (it is the default), and Google keeps the key that signs what users install.

## 2. Build

```bash
./gradlew :app:bundleRelease
```

The bundle is `app/build/outputs/bundle/release/app-release.aab`. R8's mapping file is `app/build/outputs/mapping/release/mapping.txt`: upload it with each release (Play Console > the release > App bundle explorer > Downloads > ReTrace mapping file) so crash traces are readable.

Without `keystore.properties` the release build is signed with the debug key and the build prints a warning. Play refuses such a bundle, so it cannot be uploaded by mistake.

Raise `versionCode` in `app/build.gradle.kts` by one before every upload.

## 3. Test the shrunk build on the A56

The release build runs R8, which removes and renames code. Debug builds do not, so a release build can crash where debug does not. Before the first upload:

```bash
./gradlew :app:installRelease
```

Uninstall the debug build first if Android refuses the install: the debug key and your upload key are different signatures for the same app id. Then check, on the phone:

1. Onboarding, the permission screen, and Selected photos (Android 14+) work.
2. A full scan finishes. This is the LiteRT model and ML Kit faces, the parts most likely to break under R8.
3. The review lists open, thumbnails blur, Keep and Trash work.
4. Settings opens and a strictness change sticks after closing the app.
5. Settings > **Open-source notices** shows the notices text (the model licence and ML Kit terms).
6. Lock two items from a review list, open **Locked folder** on Home, unlock, open one, then **Move out** one of them.

If something crashes, copy the stack trace from Logcat into the thread. The fix is usually one `-keep` line in `app/proguard-rules.pro`.

## 4. Play Console answers

These are ready to paste. They match what the app does today; change them if the app starts doing more.

### App details

- App name: Gallery Cleanup
- Default language: English (United States)
- App or game: App. Free.
- Category: Tools
- Contains ads: No
- App access: All functionality is available without special access (no login).

### Privacy policy

Play needs a public URL. The text is in [privacy-policy.md](privacy-policy.md). The repository is private, so publish the text somewhere public, for example a public GitHub Gist or a one-page Google Site, and paste that URL. Use the same text everywhere.

### Data safety

- Does your app collect or share any of the required user data types? **No.**
- Reason: photos, videos and audio are read and analysed on the phone only. Play's definition of "collect" is data sent off the device. The app has no `INTERNET` permission, and the build fails if a library adds one.
- Is all user data encrypted in transit? Not applicable (nothing is transmitted). If the form forces an answer, the "no data collected" path skips it.
- Do you provide a way for users to request that their data is deleted? Not applicable. Uninstalling removes everything the app stored, including the locked folder; the policy says this.
- The locked folder uses `USE_BIOMETRIC` to show the phone's own unlock sheet. It is a normal permission with no declaration form, and the app never receives biometric data, only Android's yes or no.

### Photo and video permissions declaration

The app declares `READ_MEDIA_IMAGES` and `READ_MEDIA_VIDEO`, so the declaration form appears when the first bundle is uploaded. Policy: [Details on Google Play's Photo and Video Permissions policy](https://support.google.com/googleplay/android-developer/answer/14115180).

- Core use case: **Gallery / photo management** (the app's main purpose is to find and remove unwanted items across the whole library).
- Why the photo picker is not enough (paste):

  > Gallery Cleanup scans the user's whole photo and video library on the device to find items they may want to remove, such as old files and photos flagged as nudity or immodest, and shows them for review. The user then keeps each item, sends it to the system trash, or moves it to a private locked folder inside the app, each through Android's own confirmation dialog. This needs persistent access to the full library: the photo picker returns a one-time selection chosen by the user and cannot list or re-scan the library, so the app could not find anything the user did not already know about. Everything is processed on the device; the app has no internet permission and uploads nothing. If the user grants access to selected photos only, the app scans just those and offers "Select more" and "Allow all".

- Demo video (unlisted YouTube link, 30 to 60 seconds, recorded on the A56 with the screen recorder):
  1. Open the app from a fresh install. Show the privacy promise screen.
  2. Tap **Allow photos and videos**; show the system dialog; choose **Allow all**.
  3. Start a scan; show progress and the home tiles filling in.
  4. Open a review list; show blurred thumbnails; select two items; tap **Trash**; show Android's own trash confirmation.
  5. Optional, 10 seconds: Settings, switching a list off.

  Use test photos for the video, not your own library.

`READ_MEDIA_AUDIO` is covered by the music and voice-notes cleanup and has no separate declaration today.

### Content rating (IARC questionnaire)

- Category: Utility, productivity, communication, or other.
- Violence, sexuality, language, controlled substances, gambling: **No** to each. The app shows the user's own photos blurred and does not supply sexual content. Answer the "user-generated content / sharing" questions **No**: nothing is shared between users.
- Expect an Everyone / PEGI 3 rating.

### Target audience

- Choose **18 and over** only. The app's purpose includes detecting nudity, which keeps it out of the Families policy and its extra review.

### Store listing (draft, edit freely)

- Short description (80 characters max): `Find and clear unwanted photos, videos and audio. Private, on-device, no upload.`
- Full description: written in week 9 with the screenshots, after the wording review.

## 5. When the developer account is ready

1. A new personal account must run a **closed test with at least 12 testers for 14 days in a row** before it can apply for production ([Play help](https://support.google.com/googleplay/android-developer/answer/14151465)). This fits week 10's closed beta: start it as early as possible. Organization accounts are exempt.
2. Create the app, accept Play App Signing, and fill the sections above under **App content**.
3. Upload `app-release.aab` to **Testing > Closed testing**, fill the photo and video declaration it asks for, and add the testers' email list.
4. Upload the mapping file.
