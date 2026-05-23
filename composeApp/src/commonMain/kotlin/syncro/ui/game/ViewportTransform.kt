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
}
