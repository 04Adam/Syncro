package syncro.ui.game

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

data class ViewportTransform(
    val offsetX: Float,
    val offsetY: Float,
    val scale: Float,
) {
    companion object {
        private const val MARGIN_FRACTION = 0.05f
        private const val PAN_OVERLAP = 0.1f
        private const val MAX_TILE_FRACTION = 3f  // one tile fills at most 1/MAX of shorter dim

        fun fitCity(cityTileBounds: Rect, viewportSize: Size): ViewportTransform {
            if (cityTileBounds.isEmpty || viewportSize.width <= 0f || viewportSize.height <= 0f) {
                return ViewportTransform(0f, 0f, 1f)
            }

            val scaleX = viewportSize.width * (1f - 2f * MARGIN_FRACTION) / cityTileBounds.width
            val scaleY = viewportSize.height * (1f - 2f * MARGIN_FRACTION) / cityTileBounds.height
            val scale = minOf(scaleX, scaleY)

            val scaledCityW = cityTileBounds.width * scale
            val scaledCityH = cityTileBounds.height * scale
            val offsetX = (viewportSize.width - scaledCityW) / 2f - cityTileBounds.left * scale
            val offsetY = (viewportSize.height - scaledCityH) / 2f - cityTileBounds.top * scale

            return ViewportTransform(offsetX, offsetY, scale)
        }
    }

    /**
     * Returns a copy clamped to valid scale and pan ranges.
     * FR-023: scale ∈ [fit-city scale, 1-tile ≤ 1/3 shorter-viewport-dim]
     * FR-024: city box overlaps viewport by ≥ 10 % of city dims in both axes
     */
    fun clamp(viewportSize: Size, cityTileBounds: Rect, tileSizePx: Float): ViewportTransform {
        if (viewportSize.width <= 0f || viewportSize.height <= 0f || cityTileBounds.isEmpty) return this

        // Scale bounds (FR-023)
        val fitX = viewportSize.width  * (1f - 2f * MARGIN_FRACTION) / cityTileBounds.width
        val fitY = viewportSize.height * (1f - 2f * MARGIN_FRACTION) / cityTileBounds.height
        val minScale = minOf(fitX, fitY)
        val maxScale = maxOf(minScale,
            minOf(viewportSize.width, viewportSize.height) / (MAX_TILE_FRACTION * tileSizePx))
        val s = scale.coerceIn(minScale, maxScale)

        // Pan bounds (FR-024): each city edge must stay ≥ PAN_OVERLAP × city-dim inside viewport
        val sw = cityTileBounds.width  * s
        val sh = cityTileBounds.height * s

        val minX = PAN_OVERLAP * sw - cityTileBounds.right  * s
        val maxX = viewportSize.width  - PAN_OVERLAP * sw - cityTileBounds.left * s
        val minY = PAN_OVERLAP * sh - cityTileBounds.bottom * s
        val maxY = viewportSize.height - PAN_OVERLAP * sh - cityTileBounds.top  * s

        // If city wider/taller than (1-2*PAN_OVERLAP) × viewport, min > max → centre it
        val ox = offsetX.coerceIn(minOf(minX, maxX), maxOf(minX, maxX))
        val oy = offsetY.coerceIn(minOf(minY, maxY), maxOf(minY, maxY))

        return ViewportTransform(ox, oy, s)
    }
}
