package com.priceaction.ai.capture

/** Pure geometry helper so clipping behavior can be unit-tested without Android Canvas. */
data class OverlayZoneBounds(val top: Float, val bottom: Float)

fun clampOverlayZone(
    firstY: Float,
    secondY: Float,
    plotTop: Float,
    plotBottom: Float
): OverlayZoneBounds? {
    if (!firstY.isFinite() || !secondY.isFinite() ||
        !plotTop.isFinite() || !plotBottom.isFinite() || plotBottom <= plotTop
    ) return null
    val clippedTop = minOf(firstY, secondY).coerceAtLeast(plotTop)
    val clippedBottom = maxOf(firstY, secondY).coerceAtMost(plotBottom)
    return if (clippedBottom > clippedTop) OverlayZoneBounds(clippedTop, clippedBottom) else null
}
