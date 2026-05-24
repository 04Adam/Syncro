package syncro.ui.game

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset

expect fun Modifier.scrollZoom(onZoom: (scrollDeltaY: Float, position: Offset) -> Unit): Modifier
