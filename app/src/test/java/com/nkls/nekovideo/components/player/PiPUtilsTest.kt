package com.nkls.nekovideo.components.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiPUtilsTest {

    @Test
    fun computeClampedAspectRatioPair_defaultsAndClampsToAndroidLimits() {
        assertEquals(16 to 9, PiPUtils.computeClampedAspectRatioPair(0, 0))
        assertEquals(16 to 9, PiPUtils.computeClampedAspectRatioPair(-1920, 1080))
        assertEquals(1920 to 1080, PiPUtils.computeClampedAspectRatioPair(1920, 1080))
        assertEquals(1080 to 1920, PiPUtils.computeClampedAspectRatioPair(1080, 1920))
        assertEquals(238 to 100, PiPUtils.computeClampedAspectRatioPair(3000, 1000))
        assertEquals(42 to 100, PiPUtils.computeClampedAspectRatioPair(1000, 3000))
    }

    @Test
    fun computeFittedSourceRect_centersLetterboxedAndPillarboxedVideo() {
        val portraitContainer = PiPUtils.PiPRect(0, 0, 1080, 2400)
        val letterboxed = PiPUtils.computeFittedSourceRect(portraitContainer, 1920, 1080)
        assertNotNull(letterboxed)
        assertEquals(0, letterboxed!!.left)
        assertEquals(1080, letterboxed.right)
        assertEquals(608, letterboxed.bottom - letterboxed.top)
        assertTrue(letterboxed.top > 0)

        val landscapeContainer = PiPUtils.PiPRect(0, 0, 2400, 1080)
        val pillarboxed = PiPUtils.computeFittedSourceRect(landscapeContainer, 1080, 1920)
        assertNotNull(pillarboxed)
        assertEquals(0, pillarboxed!!.top)
        assertEquals(1080, pillarboxed.bottom)
        assertEquals(608, pillarboxed.right - pillarboxed.left)
        assertTrue(pillarboxed.left > 0)

        assertNull(PiPUtils.computeFittedSourceRect(PiPUtils.PiPRect(0, 0, 0, 100), 16, 9))
    }
}
