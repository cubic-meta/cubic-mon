package de.cubicmeta.mon.ui

/**
 * Whether every bottom navigation label fits its item. Material 3 puts [ITEM_SPACING_DP]
 * between the items (measured on the emulator) and centres each label without padding, so
 * the spacing alone keeps neighbouring labels apart. With six pages a small phone (360 dp)
 * or a large font fails this, and the bar falls back to icons only (the top bar then names
 * the page).
 */
internal fun navLabelsFit(barWidthDp: Float, itemCount: Int, widestLabelDp: Float): Boolean {
    if (itemCount <= 0) return true
    val itemWidth = (barWidthDp - (itemCount - 1) * ITEM_SPACING_DP) / itemCount
    return widestLabelDp <= itemWidth
}

internal const val ITEM_SPACING_DP = 8f

/** The margin left and right of the bottom bar, so the outer selection pills stay on screen. */
internal const val NAV_EDGE_DP = 8f
