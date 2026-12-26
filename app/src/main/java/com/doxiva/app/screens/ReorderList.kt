package com.doxiva.app.screens

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Track the pointer on the list so the drag survives scrolling the original row off screen. */
@Composable
internal fun Modifier.reorderList(
    state: LazyListState,
    keys: List<String>,
    horizontal: Boolean = false,
    onMove: (Int, Int) -> Unit
): Modifier {
    val latest = rememberUpdatedState(keys)
    val move = rememberUpdatedState(onMove)
    return pointerInput(state, keys.size, horizontal) {
        coroutineScope {
            var active: String? = null
            var position = 0f
            var scrolling: kotlinx.coroutines.Job? = null
            fun atPointer() = state.layoutInfo.visibleItemsInfo.firstOrNull {
                position >= it.offset && position < it.offset + it.size
            }?.key as? String
            fun reorder() {
                val from = latest.value.indexOf(active ?: return)
                val to = latest.value.indexOf(atPointer() ?: return)
                if (from >= 0 && to >= 0 && from != to) move.value(from, to)
            }
            fun stop() {
                active = null
                scrolling?.cancel()
            }
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    position = (if (horizontal) it.x else it.y) - state.layoutInfo.beforeContentPadding
                    active = atPointer()?.takeIf { key -> key in latest.value }
                    scrolling = launch {
                        while (active != null) {
                            val layout = state.layoutInfo
                            val edge = 36 * density
                            val delta = when {
                                position < layout.viewportStartOffset + edge -> -6 * density
                                position > layout.viewportEndOffset - edge -> 6 * density
                                else -> 0f
                            }
                            if (delta != 0f && state.scrollBy(delta) != 0f) reorder()
                            delay(24)
                        }
                    }
                },
                onDragEnd = ::stop,
                onDragCancel = ::stop,
                onDrag = { change, _ ->
                    if (active != null) {
                        change.consume()
                        position = (if (horizontal) change.position.x else change.position.y) - state.layoutInfo.beforeContentPadding
                        reorder()
                    }
                }
            )
        }
    }
}
