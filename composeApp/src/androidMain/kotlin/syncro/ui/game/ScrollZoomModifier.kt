package syncro.ui.game

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset

actual fun Modifier.scrollZoom(onZoom: (scrollDeltaY: Float, position: Offset) -> Unit): Modifier = this
