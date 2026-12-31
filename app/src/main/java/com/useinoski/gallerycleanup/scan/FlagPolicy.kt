package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.DetectionScoring
import com.useinoski.gallerycleanup.detection.anime.AnimeStyleDetector
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingDetector
import com.useinoski.gallerycleanup.detection.face.FaceScanVersion
import com.useinoski.gallerycleanup.detection.label.LabelCategories
import com.useinoski.gallerycleanup.detection.music.MusicMath
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.detection.people.PeopleGenderDetector
import com.useinoski.gallerycleanup.detection.text.TextAmount
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.settings.NudityStrictness
import kotlin.math.max

/**
 * The two NSFW cutoffs one scan uses. A score at or above [sensitive] is
 * Sensitive. Below that and at or above [immodest] is Immodest.
 */
internal data class NudityThresholds(
    val sensitive: Float,
    val immodest: Float,
) {
    init {
        require(immodest > 0f && immodest < sensitive && sensitive <= 1f) {
            "Need 0 < immodest < sensitive <= 1, got $immodest and $sensitive."
        }
    }
}

/**
 * Scores from one photo, already computed. A null detector means that
 * detector threw or was not run. The others still count.
 */
internal data class ImageSignals(
    val nsfw: DetectionResult? = null,
    val faces: DetectionResult? = null,
    val labels: DetectionResult? = null,
    val alcoholGambling: DetectionResult? = null,
    val anime: DetectionResult? = null,
    /**
     * Woman and man scores for the faces [faces] found ([PeopleGenderDetector]).
     * Null when the photo has no face (nothing to check), on failure, or for a video.
     */
    val gender: DetectionResult? = null,
    /**
     * Only measured when [FlagPolicy.needsTextCheck] said so (an anime
     * candidate or a possible Nudity/Suggestive hit); null otherwise or on failure.
     */
    val text: DetectionResult? = null,
    /** Music heard in a video's sound ([MusicMath.summarize]); null for photos, or when the check failed. */
    val music: DetectionResult? = null,
    /** True when the item sits in the phone's own camera folder ([FlagPolicy.isCameraFolder]). */
    val cameraFolder: Boolean = false,
    /** Share of pixels in the most common colour ([FlatColor.share]); null for videos or on failure. */
    val flatShare: Float? = null,
)

/**
 * The one category written for an item, plus the score and the model or
 * rule that produced it.
 *
 * [modelVersion] is [DetectionScoring.reviewIdentity] when a detector won,
 * a rule name when a rule won, or [FlagPolicy.NONE] when nothing matched.
 * The threshold is not part of the string. [DetectionScoring] owns that split.
 */
internal data class FlagDecision(
    val category: ScanCategory,
    val confidence: Float,
    val modelVersion: String,
)

/**
 * Picks one [ScanCategory] for a photo.
 *
 * Priority is Sensitive, Immodest, AlcoholGambling, People, then Unflagged.
 * The observer handles audio with [AUDIO_RULE]. Videos go through
 * [decideVideo] and [videoCategories] with signals merged from a few frames.
 *
 * Thresholds are a first pass so a phone can flag something before anyone
 * tunes them on a private set. [DetectionScoring] compares the stored score
 * with the number. Changing a number here does not change [modelVersion].
 *
 * Sensitive is an NSFW probability at or above [SENSITIVE_NSFW]. Immodest is
 * the same score at or above [IMMODEST_NSFW]. Those two are the
 * [NudityStrictness.Balanced] cutoffs. A photo that looks like a page, a
 * screenshot, or a drawing is judged more strictly: see [isPageOrDrawing].
 * The settings screen can pick another level; [thresholds] maps each level
 * to its pair. A scan passes one pair to [decide] and [categories] for the
 * whole pass. The level is not part of [FlagDecision.modelVersion];
 * [NudityRescore] is what rescans photos after the level changes.
 *
 * AlcoholGambling has two sources. The alcohol/gambling model
 * ([AlcoholGamblingDetector]) matches at [MODEL_ALCOHOL_THRESHOLD] or
 * [MODEL_GAMBLING_THRESHOLD]. The ML Kit labeler now only adds Casino at or
 * above [LABEL_THRESHOLD], because the model's gambling head is weak. Its
 * alcohol labels (Alcohol, Wine, Bar, Nightclub) are no longer used: on the
 * A56 they flagged text screenshots, and the model scores those near 0.
 * The model wins the stored row when both match. Money is ignored
 * ([MONEY_WEIGHT] is 0) so a receipt is not gambling. A face count at or above 1 is People, which is the manual-review
 * route the face detector describes. Screenshot and chat-image paths and
 * meme scores have no effect on the review decision.
 *
 * Anime is a list of its own ([MediaCategory.Anime]) from [categories] only.
 * It has no [ScanCategory], so [decide] ignores it: a drawing that matched
 * nothing else is stored as Unflagged and still listed under Anime through
 * its `item_category` row. See [isAnime] for the cutoffs and the filters
 * that keep screenshots, text images, and edited photos of people out.
 *
 * Women and Men (the People filter) work the same way: [categories] adds
 * them to a People photo from [ImageSignals.gender], and they have no
 * [ScanCategory]. See [genderCategories].
 */
internal object FlagPolicy {
    /**
     * Balanced cutoffs for the Marqo NSFW score. The model was trained with
     * label smoothing, so its score tops out near 0.955: nothing in 5,300
     * Open Images and synthetic test pictures scored higher. The old pair,
     * 0.85 and 0.50 (the point where the model leans NSFW at all), sat low in
     * that range. On public safe pictures (2026-12-05, tools/nsfw-check),
     * moving to 0.90 and 0.75 plus [isPageOrDrawing] cut Suggestive or Nudity
     * hits on people photos from 3.2% to 1.7%, feet from 21% to 11%, anime
     * from 5.3% to 1.3%, and synthetic chat screenshots from 19% to 1.3%.
     * Swimwear photos, which Suggestive should catch, went from 31% to 21%.
     * Real nudity was not measured (no test set); it is expected to score
     * near the 0.95 ceiling.
     */
    const val SENSITIVE_NSFW = 0.90f
    const val IMMODEST_NSFW = 0.75f

    /**
     * A picture that [isPageOrDrawing] is never Suggestive, and is Nudity
     * only at this score or above (or the level's own Nudity cutoff, if that
     * is higher). Anime drawings, text images, and screenshots made most of
     * the false alarms on the A56, and an anime picture is already listed
     * under Anime for review.
     */
    const val PAGE_OR_DRAWING_NSFW = 0.93f

    /**
     * The text check also runs when the NSFW score reaches this, the lowest
     * Suggestive cutoff of any level ([NudityStrictness.Strict]), so a text
     * screenshot can be recognised before it is flagged. Few photos score
     * this high, so the slow check stays rare.
     */
    const val TEXT_CHECK_NSFW = 0.50f
    const val LABEL_THRESHOLD = 0.70f
    const val MONEY_WEIGHT = 0f

    /**
     * Cutoffs for [AlcoholGamblingDetector] (TinyCLIP ViT-40M/32, heads v5),
     * from 5-fold cross-validation on ~34,500 Open Images and synthetic
     * photos (tools/alcohol-gambling). Alcohol at 0.98 caught 84% of 6,100
     * drink photos and fired on 0.5% of the photos without drinks (the
     * EfficientNetV2-B2 model caught 79% at that rate). Gambling at 0.99
     * caught 50% of 268 card, casino, and slot machine photos and fired on
     * 0.15% of the rest.
     */
    const val MODEL_ALCOHOL_THRESHOLD = 0.98f
    const val MODEL_GAMBLING_THRESHOLD = 0.99f

    /**
     * Bump when a change here or a new detector should reach photos that are
     * already stored (clean or People rows keep a version that does not
     * change). [NudityRescore] rescans every pending photo once after a bump.
     * v2: the alcohol/gambling model; ML Kit alcohol labels dropped.
     * v3: retrained heads and a 0.90 alcohol cutoff (fewer selfies and coffee).
     * v4: EfficientNetV2-B2 feature model.
     * v5: alcohol head retrained with 4,500 people photos (fewer selfies).
     * v6: TinyCLIP feature model (fewer pools, vans, and building sites).
     * v7: stricter Nudity/Suggestive cutoffs; pages, screenshots, and anime
     * drawings need a higher NSFW score.
     * v8: the People filter's Women and Men lists (photos with faces need a look).
     * v9: a real-face check (flowers left out of People) and 0.8 Women/Men cutoffs.
     */
    const val PHOTO_RULES_VERSION = 9

    /**
     * People filter cutoffs on [PeopleGenderDetector] scores. Every real face
     * gets a woman score; the man score is 1 minus it. On 7,974 held-out
     * Open Images faces, 0.5 put 94.8% in the right list but 4.8% of the
     * Women list were men, and the A56 showed men there (2026-12-06). At 0.8
     * the Women list catches 87% of women and 1.7% of it is men (many of
     * those are mislabeled in the dataset); the Men list catches 85% of men
     * and 1.8% of it is women. A face between 0.2 and 0.8 is in neither.
     * A photo with a man and a woman is in both.
     */
    const val WOMAN_THRESHOLD = 0.8f
    const val MAN_THRESHOLD = 0.8f

    /**
     * Anime probability at or above this lists the photo under Anime.
     * Real anime drawings score near 1. Designed graphics (posters, Arabic
     * event flyers, magazine covers, 3D renders) and many western cartoons
     * land between 0.85 and 0.97, and their text is often in a script the
     * text check cannot read. Six such flyers from the A56 (2026-12-05)
     * scored 0.87 to 0.97 here, so 0.97 leaves them out.
     */
    const val ANIME_THRESHOLD = 0.97f

    /**
     * A picture with this share of its pixels in one colour or more is a
     * text image or a screenshot (a page, a chat bubble, a dark-mode answer),
     * not a drawing. Works for any script, unlike the text reader, which only
     * reads Latin letters. On Open Images this removed 1 in 15 anime pictures.
     */
    const val FLAT_COLOR_LIMIT = 0.75f

    /**
     * Pictures in the phone's camera folder were taken with the camera, so
     * they are never Anime. This keeps out real photos and selfies edited
     * with the phone's own editor, which the anime model can score high.
     */
    private val CAMERA_FOLDERS = listOf("dcim/camera/")

    /**
     * Text covering this share of the picture or more keeps it out of Anime.
     * A chat screenshot or a quote image is mostly text; a drawing with a
     * caption or a speech bubble is not.
     */
    const val TEXT_AREA_LIMIT = 0.10f

    /** This many letters and digits or more also keeps a picture out of Anime. */
    const val TEXT_CHARS_LIMIT = 60f

    /**
     * A picture whose ML Kit screen-or-paper score ([LabelCategories.SCREEN])
     * is at or above this is not listed under Anime. The anime model only
     * knows "drawn" and "camera photo", so on the A56 (2026-12-05) chat
     * screenshots and text images filled most of a 587-picture Anime list.
     * Low on purpose: ML Kit only returns these labels when it sees a
     * screen or a page, and a missed anime screenshot costs less than a
     * list full of chats.
     */
    const val SCREEN_THRESHOLD = 0.50f

    /**
     * Bump when the anime rule changes (cutoffs, the screen filter), so
     * [AnimeRescan] checks every photo once more.
     * v2: screens and text images are left out.
     * v3: cutoff 0.95, 0.99 with a real face, text measured by ML Kit OCR.
     * v4: cutoff 0.90, no face rule, camera folder and one-colour pictures
     * left out, an Anime picture is no longer also listed under People.
     * v5: cutoff 0.97 (posters and flyers scored 0.87 to 0.97).
     */
    const val ANIME_RULES_VERSION = 5

    /**
     * Music: at least this share of the windows heard
     * ([MusicMath.MUSIC_SHARE]: Music score 0.5 or more, Chant and Mantra
     * under 0.1, and instruments heard).
     *
     * Music means instruments. Voices alone (a nasheed without instruments,
     * recitation, the adhan, a cappella singing) are not music (the
     * owner's decision, 2026-12-31). A daff or other drum is an instrument.
     *
     * A share, not the loudest window, because Quran recitation has short
     * stretches the model calls music. usein's three recitation uploads
     * (2026-12-06) had up to 19% of windows with Music over 0.5; with the
     * Chant/Mantra rule that falls to 0 to 4%. Music tracks had 80 to 100%.
     *
     * With the instrument head, on recordings it was not trained on (files
     * listed, before -> after): full songs 100 -> 100%, singing without
     * instruments 24 -> 1%, voice-only nasheeds 78 -> 19%, speech over a
     * voice-only nasheed 23 to 83 -> 0 to 8%, recitation and adhan 0%.
     * The price is quiet instruments: music 10 dB under speech 83 -> 55%,
     * 15 dB under 54 -> 14%. Music 20 dB under speech is missed.
     * See `tools/music-check`.
     */
    const val MUSIC_SHARE_THRESHOLD = 0.30f

    /**
     * Bump when the music rule or model changes, so [VideoMusicRescan]
     * listens to every video once more. Audio files follow [AUDIO_RULE].
     * v1: first music check.
     * v2: voices alone are no longer music.
     */
    const val MUSIC_RULES_VERSION = 2
    private const val FACE_THRESHOLD = 1f

    val BALANCED = NudityThresholds(sensitive = SENSITIVE_NSFW, immodest = IMMODEST_NSFW)

    /**
     * One pair per level, all below the model's ~0.955 ceiling (the old
     * Relaxed 0.95 almost never fired). See [SENSITIVE_NSFW] for how the
     * pairs were picked. The debug labeler keeps a copy of every pair in
     * `AppCutoffs`; `AppCutoffsMirrorTest` fails until both match.
     */
    fun thresholds(strictness: NudityStrictness): NudityThresholds = when (strictness) {
        NudityStrictness.Relaxed -> NudityThresholds(sensitive = 0.93f, immodest = 0.85f)
        NudityStrictness.Balanced -> BALANCED
        NudityStrictness.Strict -> NudityThresholds(sensitive = 0.80f, immodest = TEXT_CHECK_NSFW)
    }

    /**
     * Retired. Every video used to be listed for review under this rule.
     * Videos are now scored from their frames, so a stored row with this
     * version is outdated and the rescan pass scores it once.
     */
    const val VIDEO_RULE = "video-manual-review|v1"

    /**
     * A video seen while video scanning was switched off. Nothing was
     * decoded and its review lists are left as they were. This version is
     * never current, so the first scan with videos on scores it.
     */
    const val VIDEO_SKIPPED = "video-skipped|v1"
    /**
     * At least one detector failed on this item. The scores that did arrive
     * are stored and listed, but this version is never current, so the
     * rescan pass checks the item again until every detector has answered.
     */
    const val INCOMPLETE = "incomplete|v1"
    // v2: audio is split into Music and OtherAudio. Bumping the version makes
    // rows from v1 (no category rows) eligible for the rescan pass once.
    // v3: the music model listens to each audio file (see [audioCategories]).
    // v4: voices alone are no longer music, nor is a file that cannot be heard.
    const val AUDIO_RULE = "audio-manual-review|v4"
    const val NONE = "none"

    fun decide(signals: ImageSignals, nudity: NudityThresholds = BALANCED): FlagDecision =
        decide(signals, nudity, photo = true)

    private fun decide(signals: ImageSignals, nudity: NudityThresholds, photo: Boolean): FlagDecision {
        val nsfw = signals.nsfw
        if (nsfw != null) {
            val score = nsfw.scores[MarqoNsfwDetector.LABEL_NSFW] ?: 0f
            when (nudityBand(signals, nudity, photo)) {
                ScanCategory.Sensitive ->
                    return FlagDecision(ScanCategory.Sensitive, score, DetectionScoring.reviewIdentity(nsfw))
                ScanCategory.Immodest ->
                    return FlagDecision(ScanCategory.Immodest, score, DetectionScoring.reviewIdentity(nsfw))
                else -> Unit
            }
        }
        val vice = alcoholOrGambling(signals)
        if (vice != null) {
            return FlagDecision(ScanCategory.AlcoholGambling, vice.second, DetectionScoring.reviewIdentity(vice.first))
        }
        val faces = signals.faces
        if (faces != null && hasPerson(signals)) {
            val count = faces.scores[FaceScanVersion.FACE_COUNT] ?: 0f
            return FlagDecision(ScanCategory.People, count, DetectionScoring.reviewIdentity(faces))
        }
        return FlagDecision(ScanCategory.Unflagged, 0f, NONE)
    }

    /** Collects all image matches. Each NSFW score belongs to at most one band. */
    fun categories(signals: ImageSignals, nudity: NudityThresholds = BALANCED): Set<MediaCategory> =
        categories(signals, nudity, photo = true)

    private fun categories(signals: ImageSignals, nudity: NudityThresholds, photo: Boolean): Set<MediaCategory> = buildSet {
        when (nudityBand(signals, nudity, photo)) {
            ScanCategory.Sensitive -> add(MediaCategory.Sensitive)
            ScanCategory.Immodest -> add(MediaCategory.Immodest)
            else -> Unit
        }

        if (alcoholOrGambling(signals) != null) add(MediaCategory.Experimental)

        // ML Kit sometimes finds a face in a drawing; an Anime picture is not a person.
        val anime = isAnime(signals)
        if (!anime && hasPerson(signals)) {
            add(MediaCategory.People)
            addAll(genderCategories(signals.gender))
        }

        if (anime) add(MediaCategory.Anime)
    }

    /**
     * The review row for a video, from [VideoFrames.merge]d frame signals.
     *
     * Faces do not flag a video: nearly every phone video shows someone, so
     * a face rule would list them all again. A video is listed only when a
     * frame is Sensitive, Immodest, or AlcoholGambling. The row is stored as
     * [ScanCategory.Video] with the winning score and detector, or as
     * [ScanCategory.Unflagged] with [NONE] when no frame matched.
     */
    fun decideVideo(signals: ImageSignals, nudity: NudityThresholds = BALANCED): FlagDecision {
        val decision = decide(signals.copy(faces = null), nudity, photo = false)
        if (decision.category != ScanCategory.Unflagged) return decision.copy(category = ScanCategory.Video)
        // Frames win the stored row; music lists the video when nothing on screen did.
        val music = signals.music
        if (music != null && hasMusic(music)) {
            val share = music.scores[MusicMath.MUSIC_SHARE] ?: 0f
            return FlagDecision(ScanCategory.Video, share, DetectionScoring.reviewIdentity(music))
        }
        return decision
    }

    /**
     * Review lists for a video. The frame matches (no People, see
     * [decideVideo]) plus [MediaCategory.Videos] when any matched, so the
     * Videos list holds flagged videos only. An anime frame lists the video
     * under Anime and Videos; its row stays Unflagged, as for a photo.
     */
    fun videoCategories(signals: ImageSignals, nudity: NudityThresholds = BALANCED): Set<MediaCategory> {
        val matched = categories(signals.copy(faces = null), nudity, photo = false) +
            (if (hasMusic(signals.music)) setOf(MediaCategory.Music) else emptySet())
        return if (matched.isEmpty()) matched else matched + MediaCategory.Videos
    }

    /** True when [music] reached [MUSIC_SHARE_THRESHOLD]. Null (not checked, or failed) is false. */
    fun hasMusic(music: DetectionResult?): Boolean {
        val share = music?.scores?.get(MusicMath.MUSIC_SHARE) ?: return false
        return DetectionScoring.exceeds(share, MUSIC_SHARE_THRESHOLD)
    }

    /**
     * Lists for an audio file. [ruleCategories] is what the metadata rules
     * gave (Music or OtherAudio from IS_MUSIC and the voice-note check, plus
     * Old items). When the music model listened ([music] not null), it
     * replaces the metadata guess: a Quran recitation in the Music folder is
     * not music, nor is a nasheed without instruments, and a song forwarded
     * as a voice note is. When the check failed (the phone cannot decode the
     * file) the file is OtherAudio: IS_MUSIC depends on the folder, not on
     * what the file sounds like. Every audio file is still exactly one of
     * Music or OtherAudio.
     */
    fun audioCategories(music: DetectionResult?, ruleCategories: Set<MediaCategory>): Set<MediaCategory> {
        val heard = if (hasMusic(music)) MediaCategory.Music else MediaCategory.OtherAudio
        return ruleCategories - MediaCategory.Music - MediaCategory.OtherAudio + heard
    }

    /**
     * The detector result that matched AlcoholGambling and its score, or null.
     * The model is checked first, then the ML Kit Casino label.
     */
    private fun alcoholOrGambling(signals: ImageSignals): Pair<DetectionResult, Float>? {
        val model = signals.alcoholGambling
        if (model != null) {
            val alcohol = model.scores[AlcoholGamblingDetector.ALCOHOL] ?: 0f
            val gambling = model.scores[AlcoholGamblingDetector.GAMBLING] ?: 0f
            val alcoholHit = DetectionScoring.exceeds(alcohol, MODEL_ALCOHOL_THRESHOLD)
            val gamblingHit = DetectionScoring.exceeds(gambling, MODEL_GAMBLING_THRESHOLD)
            if (alcoholHit || gamblingHit) {
                val score = when {
                    alcoholHit && gamblingHit -> max(alcohol, gambling)
                    alcoholHit -> alcohol
                    else -> gambling
                }
                return model to score
            }
        }
        val labels = signals.labels ?: return null
        val gambling = LabelCategories.gamblingScore(labels.scores, MONEY_WEIGHT)
        if (DetectionScoring.exceeds(gambling, LABEL_THRESHOLD)) return labels to gambling
        return null
    }

    /**
     * True when ML Kit counted a face and, if the People check ran, at least
     * one of the checked faces passed its real-face head
     * ([PeopleGenderDetector.REAL_FACES]). ML Kit finds "faces" in flowers
     * and patterns; on the A56 those landed in People and Women. If the
     * People check failed or did not run, the face count alone decides.
     */
    private fun hasPerson(signals: ImageSignals): Boolean {
        val count = signals.faces?.scores?.get(FaceScanVersion.FACE_COUNT) ?: return false
        if (!DetectionScoring.exceeds(count, FACE_THRESHOLD)) return false
        val real = signals.gender?.scores?.get(PeopleGenderDetector.REAL_FACES) ?: return true
        return DetectionScoring.exceeds(real, FACE_THRESHOLD)
    }

    /**
     * [MediaCategory.Women] and/or [MediaCategory.Men] from the People
     * filter scores. Both lists are always filled; Settings decides which one
     * Home shows, so changing the filter needs no rescan.
     */
    fun genderCategories(gender: DetectionResult?): Set<MediaCategory> {
        val scores = gender?.scores ?: return emptySet()
        return buildSet {
            if (DetectionScoring.exceeds(scores[PeopleGenderDetector.WOMAN] ?: 0f, WOMAN_THRESHOLD)) {
                add(MediaCategory.Women)
            }
            if (DetectionScoring.exceeds(scores[PeopleGenderDetector.MAN] ?: 0f, MAN_THRESHOLD)) {
                add(MediaCategory.Men)
            }
        }
    }

    /**
     * [ScanCategory.Sensitive], [ScanCategory.Immodest], or null for the NSFW
     * score. For a photo that [isPageOrDrawing], Suggestive is skipped and
     * Nudity needs [PAGE_OR_DRAWING_NSFW]. Videos skip that rule: their
     * signals are merged from several frames ([VideoFrames.merge]), so one
     * anime frame must not lower the bar for another frame.
     */
    private fun nudityBand(signals: ImageSignals, nudity: NudityThresholds, photo: Boolean): ScanCategory? {
        val score = signals.nsfw?.scores?.get(MarqoNsfwDetector.LABEL_NSFW) ?: return null
        if (photo && isPageOrDrawing(signals)) {
            val cutoff = max(nudity.sensitive, PAGE_OR_DRAWING_NSFW)
            return if (DetectionScoring.exceeds(score, cutoff)) ScanCategory.Sensitive else null
        }
        return when {
            DetectionScoring.exceeds(score, nudity.sensitive) -> ScanCategory.Sensitive
            DetectionScoring.exceeds(score, nudity.immodest) -> ScanCategory.Immodest
            else -> null
        }
    }

    /**
     * True for a picture the NSFW model often misreads: an anime-style
     * drawing outside the camera folder ([ANIME_THRESHOLD]), a mostly
     * one-colour picture ([FLAT_COLOR_LIMIT]), something ML Kit sees as a
     * screen or a page ([SCREEN_THRESHOLD]), or a picture with a lot of text
     * ([TEXT_AREA_LIMIT], [TEXT_CHARS_LIMIT]). The same checks as [isAnime],
     * used the other way round. A camera-folder photo is a real photo, so a
     * high anime score there does not count.
     */
    fun isPageOrDrawing(signals: ImageSignals): Boolean {
        val anime = signals.anime?.scores?.get(AnimeStyleDetector.LABEL_ANIME) ?: 0f
        if (!signals.cameraFolder && DetectionScoring.exceeds(anime, ANIME_THRESHOLD)) return true
        if (DetectionScoring.exceeds(signals.flatShare ?: 0f, FLAT_COLOR_LIMIT)) return true
        val screen = signals.labels?.scores?.get(LabelCategories.SCREEN) ?: 0f
        if (DetectionScoring.exceeds(screen, SCREEN_THRESHOLD)) return true
        val text = signals.text?.scores ?: return false
        return DetectionScoring.exceeds(text[TextAmount.TEXT_AREA] ?: 0f, TEXT_AREA_LIMIT) ||
            DetectionScoring.exceeds(text[TextAmount.TEXT_CHARS] ?: 0f, TEXT_CHARS_LIMIT)
    }

    /**
     * True when the classifier should run the text check: an anime candidate
     * ([ANIME_THRESHOLD]), or an NSFW score at [TEXT_CHECK_NSFW] or above, so
     * [isPageOrDrawing] can spot a text screenshot before it is flagged.
     */
    fun needsTextCheck(anime: DetectionResult?, nsfw: DetectionResult? = null): Boolean =
        DetectionScoring.exceeds(anime?.scores?.get(AnimeStyleDetector.LABEL_ANIME) ?: 0f, ANIME_THRESHOLD) ||
            DetectionScoring.exceeds(nsfw?.scores?.get(MarqoNsfwDetector.LABEL_NSFW) ?: 0f, TEXT_CHECK_NSFW)

    /**
     * Anime when the anime score reaches [ANIME_THRESHOLD], the item is not in
     * the camera folder, less than [FLAT_COLOR_LIMIT] of it is one colour,
     * ML Kit does not see a screen or a page ([SCREEN_THRESHOLD]), and the
     * text check found less than [TEXT_AREA_LIMIT] of text and fewer than
     * [TEXT_CHARS_LIMIT] letters. A missing text or colour result (not run,
     * or failed) does not block Anime.
     */
    fun isAnime(signals: ImageSignals): Boolean {
        val anime = signals.anime?.scores?.get(AnimeStyleDetector.LABEL_ANIME) ?: return false
        if (!DetectionScoring.exceeds(anime, ANIME_THRESHOLD)) return false
        if (signals.cameraFolder) return false
        val flat = signals.flatShare ?: 0f
        if (DetectionScoring.exceeds(flat, FLAT_COLOR_LIMIT)) return false
        val screen = signals.labels?.scores?.get(LabelCategories.SCREEN) ?: 0f
        if (DetectionScoring.exceeds(screen, SCREEN_THRESHOLD)) return false
        val text = signals.text?.scores ?: return true
        val area = text[TextAmount.TEXT_AREA] ?: 0f
        val chars = text[TextAmount.TEXT_CHARS] ?: 0f
        return !DetectionScoring.exceeds(area, TEXT_AREA_LIMIT) && !DetectionScoring.exceeds(chars, TEXT_CHARS_LIMIT)
    }

    /** True for a MediaStore relative path inside the camera folder, such as `DCIM/Camera/x.jpg`. */
    fun isCameraFolder(path: String?): Boolean {
        val lower = path?.trim()?.trimStart('/')?.lowercase() ?: return false
        return CAMERA_FOLDERS.any { lower.startsWith(it) }
    }
}
