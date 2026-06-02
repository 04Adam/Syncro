package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform

@Composable
fun VignetteLayer() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        // Scale the draw space so a unit circle at (W/2, H/2) maps to an ellipse
        // with semi-axes W/2 and H/2 in screen space, matching the aspect ratio.
        // The drawRect covers the 2×2 unit square that fills the full screen after scaling.
        withTransform({
            scale(
                scaleX = size.width / 1.8f,
                scaleY = size.height / 1.8f,
                pivot = center,
            )
        }) {
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.5f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.20f),
                    ),
                    center = center,
                    radius = 1.5f,
                ),
                topLeft = Offset(center.x - 1f, center.y - 1f),
                size = Size(2f, 2f),
            )
        }
    }
}
