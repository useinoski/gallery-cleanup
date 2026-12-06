package com.useinoski.gallerycleanup.scan

import com.useinoski.gallerycleanup.data.ScanCategory
import com.useinoski.gallerycleanup.detection.DetectionResult
import com.useinoski.gallerycleanup.detection.DetectionScoring
import com.useinoski.gallerycleanup.detection.drink.AlcoholGamblingDetector
import com.useinoski.gallerycleanup.detection.face.FaceScanVersion
import com.useinoski.gallerycleanup.detection.label.LabelCategories
import com.useinoski.gallerycleanup.detection.nsfw.MarqoNsfwDetector
import com.useinoski.gallerycleanup.detection.people.PeopleGenderDetector
import com.useinoski.gallerycleanup.detection.text.TextAmount
import com.useinoski.gallerycleanup.model.MediaCategory
import com.useinoski.gallerycleanup.settings.NudityStrictness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlagPolicyTest {
    @Test
    fun thePeopleFilterSortsAPeoplePhotoIntoWomenOrMen() {
        val woman = ImageSignals(faces = faces(1f), gender = gender(woman = 0.9f, man = 0.1f))
        assertEquals(setOf(MediaCategory.People, MediaCategory.Women), FlagPolicy.categories(woman))

        // Unsure faces go in neither list, only People.
        val unsure = ImageSignals(faces = faces(1f), gender = gender(woman = 0.6f, man = 0.4f))
        assertEquals(setOf(MediaCategory.People), FlagPolicy.categories(unsure))

        val man = ImageSignals(faces = faces(1f), gender = gender(woman = 0.1f, man = 0.9f))
        assertEquals(setOf(MediaCategory.People, MediaCategory.Men), FlagPolicy.categories(man))

        // A couple: one face is very woman-like, the other very man-like.
        val couple = ImageSignals(faces = faces(2f), gender = gender(woman = 0.95f, man = 0.9f))
        assertEquals(
            setOf(MediaCategory.People, MediaCategory.Women, MediaCategory.Men),
            FlagPolicy.categories(couple),
        )

        // The cutoff is inclusive.
        val atCutoff = ImageSignals(
            faces = faces(1f),
            gender = gender(woman = FlagPolicy.WOMAN_THRESHOLD, man = Math.nextDown(FlagPolicy.MAN_THRESHOLD)),
        )
        assertEquals(setOf(MediaCategory.People, MediaCategory.Women), FlagPolicy.categories(atCutoff))
    }

    @Test
    fun thePeopleFilterNeedsAPeoplePhotoAndDoesNotChangeTheStoredRow() {
        // No face counted: the gender scores are ignored.
        val noFace = ImageSignals(faces = faces(0f), gender = gender(woman = 0.9f, man = 0.1f))
        assertTrue(FlagPolicy.categories(noFace).isEmpty())

        // An anime drawing is not a person, so it is not in Women either.
        val drawing = ImageSignals(anime = anime(0.99f), faces = faces(1f), gender = gender(woman = 0.9f, man = 0.1f))
        assertEquals(setOf(MediaCategory.Anime), FlagPolicy.categories(drawing))

        // ML Kit's "face" in a flower failed the real-face check: not People at all.
        val flower = ImageSignals(faces = faces(1f), gender = gender(woman = 0.9f, man = 0.1f, realFaces = 0f))
        assertTrue(FlagPolicy.categories(flower).isEmpty())
        assertEquals(ScanCategory.Unflagged, FlagPolicy.decide(flower).category)

        // The detector failed: still People, just not sorted.
        val failed = ImageSignals(faces = faces(1f), gender = null)
        assertEquals(setOf(MediaCategory.People), FlagPolicy.categories(failed))

        val woman = ImageSignals(faces = faces(1f), gender = gender(woman = 0.9f, man = 0.1f))
        assertEquals(ScanCategory.People, FlagPolicy.decide(woman).category)
        // A video's frames have no faces checked, so no Women or Men list.
        assertTrue(FlagPolicy.videoCategories(woman).isEmpty())
    }

    @Test
    fun theAlcoholModelFlagsADrinkTheLabelerMissed() {
        val signals = ImageSignals(
            labels = labels(alcohol = 0.3f),
            faces = faces(1f),
            alcoholGambling = model(alcohol = 0.995f),
        )
        val decision = FlagPolicy.decide(signals)
        assertEquals(ScanCategory.AlcoholGambling, decision.category)
        assertEquals(0.995f, decision.confidence, 0.0001f)
        assertEquals(DetectionScoring.reviewIdentity(model(alcohol = 0.995f)), decision.modelVersion)
        assertEquals(setOf(MediaCategory.Experimental, MediaCategory.People), FlagPolicy.categories(signals))
    }

    @Test
    fun theModelCutoffsAreInclusiveAndSeparate() {
        val atAlcohol = ImageSignals(alcoholGambling = model(alcohol = FlagPolicy.MODEL_ALCOHOL_THRESHOLD))
        assertEquals(ScanCategory.AlcoholGambling, FlagPolicy.decide(atAlcohol).category)

        val belowAlcohol = ImageSignals(
            alcoholGambling = model(alcohol = Math.nextDown(FlagPolicy.MODEL_ALCOHOL_THRESHOLD)),
        )
        assertEquals(ScanCategory.Unflagged, FlagPolicy.decide(belowAlcohol).category)

        // A high alcohol-free gambling score just under its own cutoff does not flag.
        val weakGambling = ImageSignals(
            alcoholGambling = model(gambling = Math.nextDown(FlagPolicy.MODEL_GAMBLING_THRESHOLD)),
        )
        assertEquals(ScanCategory.Unflagged, FlagPolicy.decide(weakGambling).category)
        assertTrue(FlagPolicy.categories(weakGambling).isEmpty())

        val gambling = ImageSignals(alcoholGambling = model(gambling = FlagPolicy.MODEL_GAMBLING_THRESHOLD))
        val decision = FlagPolicy.decide(gambling)
        assertEquals(ScanCategory.AlcoholGambling, decision.category)
        assertEquals(FlagPolicy.MODEL_GAMBLING_THRESHOLD, decision.confidence, 0.0001f)
    }

    @Test
    fun theCasinoLabelStillFlagsWhenTheModelDoesNot() {
        val signals = ImageSignals(
            labels = labels(gambling = 0.75f),
            alcoholGambling = model(gambling = 0.2f),
        )
        val decision = FlagPolicy.decide(signals)
        assertEquals(ScanCategory.AlcoholGambling, decision.category)
        assertEquals(DetectionScoring.reviewIdentity(labels(gambling = 0.75f)), decision.modelVersion)
    }

    @Test
    fun mlKitAlcoholLabelsNoLongerFlag() {
        // On the A56 these labels fired on text screenshots.
        val signals = ImageSignals(labels = labels(alcohol = 0.99f), alcoholGambling = model(alcohol = 0.05f))
        assertEquals(ScanCategory.Unflagged, FlagPolicy.decide(signals).category)
        assertTrue(FlagPolicy.categories(signals).isEmpty())
    }

    @Test
    fun nudityStillBeatsTheAlcoholModel() {
        val decision = FlagPolicy.decide(ImageSignals(nsfw = nsfw(0.9f), alcoholGambling = model(alcohol = 0.99f)))
        assertEquals(ScanCategory.Sensitive, decision.category)
    }

    @Test
    fun nudityBeatsAFace() {
        val decision = FlagPolicy.decide(
            ImageSignals(nsfw = nsfw(0.91f), faces = faces(2f)),
        )
        assertEquals(ScanCategory.Sensitive, decision.category)
        assertEquals(0.91f, decision.confidence, 0.0001f)
        assertEquals(DetectionScoring.reviewIdentity(nsfw(0.91f)), decision.modelVersion)
    }

    @Test
    fun aTieWithTheSensitiveThresholdIsNudity() {
        val decision = FlagPolicy.decide(ImageSignals(nsfw = nsfw(FlagPolicy.SENSITIVE_NSFW)))
        assertEquals(ScanCategory.Sensitive, decision.category)
    }

    @Test
    fun suggestiveIsTheLowerNsfwBandAndBeatsPeople() {
        val decision = FlagPolicy.decide(ImageSignals(nsfw = nsfw(FlagPolicy.IMMODEST_NSFW), faces = faces(1f)))
        assertEquals(ScanCategory.Immodest, decision.category)
        assertEquals(FlagPolicy.IMMODEST_NSFW, decision.confidence, 0.0001f)
    }

    @Test
    fun alcoholBeatsPeopleAndMoneyAloneDoesNot() {
        val alcohol = FlagPolicy.decide(
            ImageSignals(alcoholGambling = model(alcohol = FlagPolicy.MODEL_ALCOHOL_THRESHOLD), faces = faces(3f)),
        )
        assertEquals(ScanCategory.AlcoholGambling, alcohol.category)
        assertEquals(FlagPolicy.MODEL_ALCOHOL_THRESHOLD, alcohol.confidence, 0.0001f)

        val receipt = FlagPolicy.decide(ImageSignals(labels = labels(money = 0.99f)))
        assertEquals(ScanCategory.Unflagged, receipt.category)
        assertEquals(FlagPolicy.NONE, receipt.modelVersion)
    }

    @Test
    fun aFaceAndMemeScoreGoToPeople() {
        val decision = FlagPolicy.decide(
            ImageSignals(
                faces = faces(2f),
                labels = labels(meme = 0.95f),
            ),
        )
        assertEquals(ScanCategory.People, decision.category)
        assertEquals(2f, decision.confidence, 0.0001f)
        assertEquals("mlkit-face-count|face-v1", decision.modelVersion)
    }

    @Test
    fun memeScoreAloneIsUnflagged() {
        val signals = ImageSignals(labels = labels(meme = 0.8f))
        val clear = FlagPolicy.decide(signals)
        assertTrue(FlagPolicy.categories(signals).isEmpty())
        assertEquals(ScanCategory.Unflagged, clear.category)
        assertEquals(0f, clear.confidence, 0.0001f)
        assertEquals(FlagPolicy.NONE, clear.modelVersion)
    }

    @Test
    fun aMissingDetectorDoesNotBlockTheOthers() {
        val decision = FlagPolicy.decide(ImageSignals(nsfw = null, faces = faces(1f)))
        assertEquals(ScanCategory.People, decision.category)
    }

    @Test
    fun categoryThresholdsIncludeTiesAndCollectIndependentMatches() {
        val atThresholds = ImageSignals(
            nsfw = nsfw(FlagPolicy.SENSITIVE_NSFW),
            faces = faces(1f),
            labels = labels(gambling = FlagPolicy.LABEL_THRESHOLD, meme = FlagPolicy.LABEL_THRESHOLD),
        )
        assertEquals(
            setOf(MediaCategory.Sensitive, MediaCategory.People, MediaCategory.Experimental),
            FlagPolicy.categories(atThresholds),
        )
        assertEquals(
            setOf(MediaCategory.Immodest),
            FlagPolicy.categories(ImageSignals(nsfw = nsfw(Math.nextDown(FlagPolicy.SENSITIVE_NSFW)))),
        )
        assertEquals(
            setOf(MediaCategory.Immodest, MediaCategory.Experimental),
            FlagPolicy.categories(
                ImageSignals(
                    nsfw = nsfw(FlagPolicy.IMMODEST_NSFW),
                    labels = labels(gambling = FlagPolicy.LABEL_THRESHOLD),
                ),
            ),
        )
        val belowLabel = Math.nextDown(FlagPolicy.LABEL_THRESHOLD)
        val belowThresholds = ImageSignals(
            nsfw = nsfw(Math.nextDown(FlagPolicy.IMMODEST_NSFW)),
            faces = faces(Math.nextDown(1f)),
            labels = labels(alcohol = belowLabel, gambling = belowLabel, meme = belowLabel, money = 0.99f),
        )
        assertTrue(FlagPolicy.categories(belowThresholds).isEmpty())
    }

    @Test
    fun animeIsItsOwnListAndDoesNotChangeTheReviewRow() {
        // ML Kit found a face in the drawing: it is listed under Anime only, not People.
        val drawing = ImageSignals(anime = anime(0.99f), faces = faces(1f))
        assertEquals(setOf(MediaCategory.Anime), FlagPolicy.categories(drawing))
        // Anime has no stored bucket, so the face still decides the row.
        assertEquals(ScanCategory.People, FlagPolicy.decide(drawing).category)

        val alone = ImageSignals(anime = anime(0.99f))
        assertEquals(setOf(MediaCategory.Anime), FlagPolicy.categories(alone))
        assertEquals(ScanCategory.Unflagged, FlagPolicy.decide(alone).category)

        val photo = ImageSignals(anime = anime(Math.nextDown(FlagPolicy.ANIME_THRESHOLD)))
        assertTrue(FlagPolicy.categories(photo).isEmpty())

        val nudeDrawing = ImageSignals(nsfw = nsfw(0.95f), anime = anime(0.99f))
        assertEquals(setOf(MediaCategory.Sensitive, MediaCategory.Anime), FlagPolicy.categories(nudeDrawing))
        assertEquals(ScanCategory.Sensitive, FlagPolicy.decide(nudeDrawing).category)
    }

    @Test
    fun cameraFolderPhotosAreNeverAnime() {
        val selfie = ImageSignals(anime = anime(0.99f), faces = faces(1f), cameraFolder = true)
        assertEquals(setOf(MediaCategory.People), FlagPolicy.categories(selfie))
        val hand = ImageSignals(anime = anime(0.99f), faces = faces(0f), cameraFolder = true)
        assertTrue(FlagPolicy.categories(hand).isEmpty())

        assertTrue(FlagPolicy.isCameraFolder("DCIM/Camera/20261205_120000.jpg"))
        assertTrue(FlagPolicy.isCameraFolder("dcim/camera/x.jpg"))
        assertTrue(!FlagPolicy.isCameraFolder("Pictures/Screenshots/x.jpg"))
        assertTrue(!FlagPolicy.isCameraFolder("Download/DCIM/Camera/x.jpg"))
        assertTrue(!FlagPolicy.isCameraFolder("DCIM/CameraStuff/x.jpg"))
        assertTrue(!FlagPolicy.isCameraFolder(null))
    }

    @Test
    fun oneColourPicturesStayOutOfAnime() {
        val darkText = ImageSignals(anime = anime(0.98f), flatShare = FlagPolicy.FLAT_COLOR_LIMIT)
        assertTrue(FlagPolicy.categories(darkText).isEmpty())
        val drawing = ImageSignals(anime = anime(0.98f), flatShare = Math.nextDown(FlagPolicy.FLAT_COLOR_LIMIT))
        assertEquals(setOf(MediaCategory.Anime), FlagPolicy.categories(drawing))
    }

    @Test
    fun textHeavyPicturesStayOutOfAnime() {
        assertTrue(FlagPolicy.needsTextCheck(anime(FlagPolicy.ANIME_THRESHOLD)))
        assertTrue(!FlagPolicy.needsTextCheck(anime(Math.nextDown(FlagPolicy.ANIME_THRESHOLD))))
        assertTrue(!FlagPolicy.needsTextCheck(null))
        assertTrue(FlagPolicy.needsTextCheck(null, nsfw(FlagPolicy.TEXT_CHECK_NSFW)))
        assertTrue(!FlagPolicy.needsTextCheck(anime(0.1f), nsfw(Math.nextDown(FlagPolicy.TEXT_CHECK_NSFW))))

        val chat = ImageSignals(anime = anime(0.99f), text = text(area = 0.30f, chars = 400f))
        assertTrue(FlagPolicy.categories(chat).isEmpty())
        val quote = ImageSignals(anime = anime(0.99f), text = text(area = 0.05f, chars = FlagPolicy.TEXT_CHARS_LIMIT))
        assertTrue(FlagPolicy.categories(quote).isEmpty())
        val bigTitle = ImageSignals(anime = anime(0.99f), text = text(area = FlagPolicy.TEXT_AREA_LIMIT, chars = 10f))
        assertTrue(FlagPolicy.categories(bigTitle).isEmpty())
        val caption = ImageSignals(anime = anime(0.99f), text = text(area = 0.03f, chars = 12f))
        assertEquals(setOf(MediaCategory.Anime), FlagPolicy.categories(caption))
        // No text result (not run, or the check failed) does not block Anime.
        assertEquals(setOf(MediaCategory.Anime), FlagPolicy.categories(ImageSignals(anime = anime(0.99f))))
    }

    @Test
    fun screenshotsAndTextImagesStayOutOfAnime() {
        val chat = ImageSignals(anime = anime(0.99f), labels = labels(screen = FlagPolicy.SCREEN_THRESHOLD))
        assertTrue(FlagPolicy.categories(chat).isEmpty())
        val drawing = ImageSignals(
            anime = anime(0.99f),
            labels = labels(screen = Math.nextDown(FlagPolicy.SCREEN_THRESHOLD)),
        )
        assertEquals(setOf(MediaCategory.Anime), FlagPolicy.categories(drawing))
    }

    @Test
    fun balancedIsTheOriginalCutoffPair() {
        assertEquals(FlagPolicy.BALANCED, FlagPolicy.thresholds(NudityStrictness.Balanced))
        assertEquals(FlagPolicy.SENSITIVE_NSFW, FlagPolicy.BALANCED.sensitive, 0f)
        assertEquals(FlagPolicy.IMMODEST_NSFW, FlagPolicy.BALANCED.immodest, 0f)
    }

    @Test
    fun strictFlagsMoreAndRelaxedFlagsLess() {
        val strict = FlagPolicy.thresholds(NudityStrictness.Strict)
        val relaxed = FlagPolicy.thresholds(NudityStrictness.Relaxed)
        assertTrue(strict.sensitive < FlagPolicy.BALANCED.sensitive)
        assertTrue(strict.immodest < FlagPolicy.BALANCED.immodest)
        assertTrue(relaxed.sensitive > FlagPolicy.BALANCED.sensitive)
        assertTrue(relaxed.immodest > FlagPolicy.BALANCED.immodest)

        // 0.85 is Immodest at Balanced, Sensitive at Strict, and Immodest at Relaxed.
        val signals = ImageSignals(nsfw = nsfw(0.85f), faces = faces(1f))
        assertEquals(ScanCategory.Immodest, FlagPolicy.decide(signals).category)
        assertEquals(ScanCategory.Sensitive, FlagPolicy.decide(signals, strict).category)
        assertEquals(ScanCategory.Immodest, FlagPolicy.decide(signals, relaxed).category)
        assertEquals(
            setOf(MediaCategory.Sensitive, MediaCategory.People),
            FlagPolicy.categories(signals, strict),
        )

        // 0.60 is clean at Balanced, so the face wins; Strict calls it Immodest.
        val mild = ImageSignals(nsfw = nsfw(0.60f), faces = faces(1f))
        assertEquals(ScanCategory.People, FlagPolicy.decide(mild).category)
        assertEquals(ScanCategory.Immodest, FlagPolicy.decide(mild, strict).category)

        // 0.91 is Sensitive at Balanced; Relaxed only calls it Immodest.
        val strong = ImageSignals(nsfw = nsfw(0.91f))
        assertEquals(ScanCategory.Sensitive, FlagPolicy.decide(strong).category)
        assertEquals(setOf(MediaCategory.Immodest), FlagPolicy.categories(strong, relaxed))
    }

    @Test
    fun everyLevelStaysUnderTheModelCeilingAndRunsTheTextCheck() {
        NudityStrictness.entries.forEach { level ->
            val pair = FlagPolicy.thresholds(level)
            // No level asks more than the page-or-drawing cutoff; the model tops out near 0.955.
            assertTrue(level.id, pair.sensitive <= FlagPolicy.PAGE_OR_DRAWING_NSFW)
            // A picture that could be Suggestive at any level gets the text check first.
            assertTrue(level.id, pair.immodest >= FlagPolicy.TEXT_CHECK_NSFW)
        }
    }

    @Test
    fun anAnimeDrawingIsNeverSuggestiveAndNeedsAHighScoreForNudity() {
        val drawing = ImageSignals(nsfw = nsfw(Math.nextDown(FlagPolicy.PAGE_OR_DRAWING_NSFW)), anime = anime(0.99f))
        assertEquals(setOf(MediaCategory.Anime), FlagPolicy.categories(drawing))
        assertEquals(ScanCategory.Unflagged, FlagPolicy.decide(drawing).category)
        val strict = FlagPolicy.thresholds(NudityStrictness.Strict)
        assertEquals(setOf(MediaCategory.Anime), FlagPolicy.categories(drawing, strict))

        val nude = drawing.copy(nsfw = nsfw(FlagPolicy.PAGE_OR_DRAWING_NSFW))
        assertEquals(setOf(MediaCategory.Sensitive, MediaCategory.Anime), FlagPolicy.categories(nude))
        assertEquals(ScanCategory.Sensitive, FlagPolicy.decide(nude).category)

        // A camera-folder photo is a real photo even when the anime model scores it high.
        val edited = ImageSignals(nsfw = nsfw(FlagPolicy.IMMODEST_NSFW), anime = anime(0.99f), cameraFolder = true)
        assertEquals(ScanCategory.Immodest, FlagPolicy.decide(edited).category)
    }

    @Test
    fun textImagesAndScreenshotsAreNeverSuggestive() {
        val score = nsfw(0.92f)
        val pages = listOf(
            ImageSignals(nsfw = score, flatShare = FlagPolicy.FLAT_COLOR_LIMIT),
            ImageSignals(nsfw = score, labels = labels(screen = FlagPolicy.SCREEN_THRESHOLD)),
            ImageSignals(nsfw = score, text = text(area = FlagPolicy.TEXT_AREA_LIMIT, chars = 5f)),
            ImageSignals(nsfw = score, text = text(area = 0.01f, chars = FlagPolicy.TEXT_CHARS_LIMIT)),
        )
        pages.forEach { page ->
            assertTrue(FlagPolicy.isPageOrDrawing(page))
            assertTrue(FlagPolicy.categories(page).isEmpty())
            assertEquals(ScanCategory.Unflagged, FlagPolicy.decide(page).category)
            assertEquals(
                ScanCategory.Sensitive,
                FlagPolicy.decide(page.copy(nsfw = nsfw(FlagPolicy.PAGE_OR_DRAWING_NSFW))).category,
            )
        }

        val photo = ImageSignals(
            nsfw = score,
            flatShare = Math.nextDown(FlagPolicy.FLAT_COLOR_LIMIT),
            labels = labels(screen = Math.nextDown(FlagPolicy.SCREEN_THRESHOLD)),
            text = text(area = 0.02f, chars = 10f),
        )
        assertTrue(!FlagPolicy.isPageOrDrawing(photo))
        assertEquals(ScanCategory.Sensitive, FlagPolicy.decide(photo).category)
    }

    @Test
    fun videosKeepThePlainCutoffs() {
        // Frames are merged, so an anime frame must not hide another frame's nudity.
        val video = ImageSignals(nsfw = nsfw(FlagPolicy.IMMODEST_NSFW), anime = anime(0.99f))
        assertEquals(ScanCategory.Video, FlagPolicy.decideVideo(video).category)
        assertEquals(
            setOf(MediaCategory.Immodest, MediaCategory.Anime, MediaCategory.Videos),
            FlagPolicy.videoCategories(video),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun thresholdsMustKeepImmodestBelowSensitive() {
        NudityThresholds(sensitive = 0.5f, immodest = 0.5f)
    }

    @Test
    fun downscaleKeepsAspectAndCapsTheLongSide() {
        assertEquals(640 to 480, BitmapDecode.targetSize(3200, 2400, 640))
        assertEquals(480 to 640, BitmapDecode.targetSize(1200, 1600, 640))
        assertEquals(640 to 640, BitmapDecode.targetSize(640, 640, 640))
        assertEquals(100 to 50, BitmapDecode.targetSize(100, 50, 640))
    }

    private fun nsfw(score: Float) = DetectionResult(
        scores = mapOf(
            MarqoNsfwDetector.LABEL_NSFW to score,
            MarqoNsfwDetector.LABEL_SFW to (1f - score),
        ),
        detectorId = "marqo-nsfw-384",
        modelVersion = "marqo-v1",
    )

    private fun anime(score: Float) = animeResult(score)

    private fun text(area: Float, chars: Float) = DetectionResult(
        scores = mapOf(TextAmount.TEXT_AREA to area, TextAmount.TEXT_CHARS to chars),
        detectorId = TextAmount.ID,
        modelVersion = "text-v1",
    )

    private fun gender(woman: Float, man: Float, realFaces: Float = 1f) = DetectionResult(
        scores = mapOf(
            PeopleGenderDetector.WOMAN to woman,
            PeopleGenderDetector.MAN to man,
            PeopleGenderDetector.FACES_CHECKED to 1f,
            PeopleGenderDetector.REAL_FACES to realFaces,
        ),
        detectorId = "tahir-people-gender",
        modelVersion = "gender-v1",
    )

    private fun faces(count: Float) = DetectionResult(
        scores = mapOf(FaceScanVersion.FACE_COUNT to count),
        detectorId = "mlkit-face-count",
        modelVersion = "face-v1",
    )

    private fun labels(
        alcohol: Float = 0f,
        gambling: Float = 0f,
        money: Float = 0f,
        meme: Float = 0f,
        screen: Float = 0f,
    ) = DetectionResult(
        scores = mapOf(
            LabelCategories.ALCOHOL to alcohol,
            LabelCategories.GAMBLING to gambling,
            LabelCategories.MONEY to money,
            LabelCategories.MEME to meme,
            LabelCategories.SCREEN to screen,
        ),
        detectorId = "mlkit-image-labels-v1",
        modelVersion = "labels-v1",
    )

    private fun model(alcohol: Float = 0f, gambling: Float = 0f) = DetectionResult(
        scores = mapOf(
            AlcoholGamblingDetector.ALCOHOL to alcohol,
            AlcoholGamblingDetector.GAMBLING to gambling,
        ),
        detectorId = "tahir-alcohol-gambling",
        modelVersion = "model-v1",
    )
}
