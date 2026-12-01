package cl.portaalerta

import cl.portaalerta.data.PhotoCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoCodecTest {
    @Test
    fun smallImagesAreNotSubsampled() {
        assertEquals(1, PhotoCodec.sampleSize(1280, 720, 1280))
        assertEquals(1, PhotoCodec.sampleSize(2000, 1500, 1280))
    }

    @Test
    fun bigImagesAreSubsampledByPowersOfTwo() {
        assertEquals(2, PhotoCodec.sampleSize(4000, 3000, 1280))
        assertEquals(4, PhotoCodec.sampleSize(8000, 6000, 1280))
        assertEquals(8, PhotoCodec.sampleSize(12000, 9000, 1280))
    }

    @Test
    fun subsampledResultNeverFallsBelowTarget() {
        for (w in listOf(1500, 2560, 3000, 4032, 5000, 8160)) {
            val s = PhotoCodec.sampleSize(w, w * 3 / 4, 1280)
            assertTrue("w=$w s=$s", w / s >= 1280 || s == 1)
        }
    }
}
