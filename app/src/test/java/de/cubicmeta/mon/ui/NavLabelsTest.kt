package de.cubicmeta.mon.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavLabelsTest {
    // "Bluetooth" in labelMedium at font scale 1.0 is about 56 dp wide.
    private val widest = 56f

    @Test
    fun sixLabelsFitAMediumOrLargePhone() {
        // Medium phone 411 dp: (411 − 5 × 8) / 6 ≈ 61.8 dp per item.
        assertTrue(navLabelsFit(barWidthDp = 411f, itemCount = 6, widestLabelDp = widest))
        // Pixel 8 Pro 448 dp: 68 dp per item.
        assertTrue(navLabelsFit(barWidthDp = 448f, itemCount = 6, widestLabelDp = widest))
    }

    @Test
    fun aSmallPhoneOrALargeFontFallsBack() {
        // Small phone 360 dp: ≈ 53.3 dp per item.
        assertFalse(navLabelsFit(barWidthDp = 360f, itemCount = 6, widestLabelDp = widest))
        assertFalse(navLabelsFit(barWidthDp = 411f, itemCount = 6, widestLabelDp = widest * 1.3f))
    }

    @Test
    fun theBoundaryCounts() {
        assertTrue(navLabelsFit(barWidthDp = 100f, itemCount = 1, widestLabelDp = 100f))
        assertFalse(navLabelsFit(barWidthDp = 100f, itemCount = 1, widestLabelDp = 100.1f))
        assertTrue(navLabelsFit(barWidthDp = 108f, itemCount = 2, widestLabelDp = 50f))
    }
}
