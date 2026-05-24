package syncro.ui.game

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent

@OptIn(ExperimentalComposeUiApi::class)
actual fun Modifier.scrollZoom(onZoom: (scrollDeltaY: Float, position: Offset) -> Unit): Modifier =
    onPointerEvent(PointerEventType.Scroll) { event ->
        val pointer = event.changes.firstOrNull() ?: return@onPointerEvent
        val scrollY = pointer.scrollDelta.y
        if (scrollY != 0f) onZoom(scrollY, pointer.position)
    }
