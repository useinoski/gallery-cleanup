package com.useinoski.gallerycleanup.detection

import com.useinoski.gallerycleanup.detection.image.PixelRect
import com.useinoski.gallerycleanup.detection.people.FaceBox
import com.useinoski.gallerycleanup.detection.people.PeopleGenderDetector
import com.useinoski.gallerycleanup.detection.people.PeopleGenderHead
import com.useinoski.gallerycleanup.detection.people.PeopleGenderMath
import com.useinoski.gallerycleanup.detection.people.PeopleGenderVersions
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Test

class PeopleGenderTest {
    private val headFile = File("src/main/assets/${PeopleGenderVersions.HEAD_ASSET}")

    @Test
    fun bundledHeadMatchesTheTrainedFile() {
        assertEquals(PeopleGenderHead.BYTE_SIZE.toLong(), headFile.length())
        val hex = MessageDigest.getInstance("SHA-256").digest(headFile.readBytes())
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        assertEquals(PeopleGenderVersions.HEAD_SHA256, hex)
    }

    @Test
    fun headMatchesTheTrainingScript() {
        // Reference values computed in numpy from the same asset.
        val head = PeopleGenderHead.parse(headFile.readBytes())
        assertEquals(0.2085987f, head.womanScore(FloatArray(PeopleGenderVersions.FEATURES)), 1e-5f)
        assertEquals(0.2611288f, head.womanScore(FloatArray(PeopleGenderVersions.FEATURES) { 0.1f }), 1e-4f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aTruncatedHeadIsRejected() {
        PeopleGenderHead.parse(ByteArray(PeopleGenderHead.BYTE_SIZE - 4))
    }

    @Test
    fun theCropIsASquareAroundTheFaceThatStaysInsideThePicture() {
        // A 100 px face in the middle of a 640 x 480 photo: 160 px square, centred.
        assertEquals(
            PixelRect(left = 240, top = 160, side = 160),
            PeopleGenderMath.cropRect(640, 480, FaceBox(270, 190, 370, 290)),
        )
        // Near the top-left corner it is shifted in, not cut.
        assertEquals(
            PixelRect(left = 0, top = 0, side = 160),
            PeopleGenderMath.cropRect(640, 480, FaceBox(0, 0, 100, 100)),
        )
        // Near the bottom-right corner too.
        assertEquals(
            PixelRect(left = 480, top = 320, side = 160),
            PeopleGenderMath.cropRect(640, 480, FaceBox(540, 380, 640, 480)),
        )
        // A face filling the picture: the square is the short side.
        assertEquals(
            PixelRect(left = 80, top = 0, side = 480),
            PeopleGenderMath.cropRect(640, 480, FaceBox(100, 0, 540, 480)),
        )
        // A tall face box uses its longer side.
        assertEquals(160, PeopleGenderMath.cropRect(640, 480, FaceBox(300, 100, 350, 200)).side)
    }

    @Test
    fun onlyTheLargestFacesAreChecked() {
        val faces = listOf(
            FaceBox(0, 0, 10, 10),
            FaceBox(0, 0, 50, 50),
            FaceBox(0, 0, 0, 30),
            FaceBox(0, 0, 30, 30),
            FaceBox(0, 0, 40, 40),
            FaceBox(0, 0, 20, 20),
        )
        assertEquals(
            listOf(50, 40, 30, 20),
            PeopleGenderMath.largest(faces).map { it.width },
        )
    }

    @Test
    fun aPhotoTakesItsMostWomanLikeAndMostManLikeFace() {
        val couple = PeopleGenderMath.photoScores(listOf(0.9f, 0.2f))
        assertEquals(0.9f, couple.getValue(PeopleGenderDetector.WOMAN), 1e-6f)
        assertEquals(0.8f, couple.getValue(PeopleGenderDetector.MAN), 1e-6f)
        assertEquals(2f, couple.getValue(PeopleGenderDetector.FACES_CHECKED))

        val nobody = PeopleGenderMath.photoScores(emptyList())
        assertEquals(0f, nobody.getValue(PeopleGenderDetector.WOMAN))
        assertEquals(0f, nobody.getValue(PeopleGenderDetector.MAN))
    }
}
