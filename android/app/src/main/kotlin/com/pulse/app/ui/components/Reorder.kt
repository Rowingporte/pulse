package com.pulse.app.ui.components

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex

/**
 * Drag-to-reorder for a LazyColumn whose reorderable rows are contiguous. A long press on a row's handle starts the
 * drag; [onMove] is called once, on drop, with the data indices captured at drag start. The drop is ignored when the
 * list size changed meanwhile (radio top-up, sync).
 */
@Stable
class ReorderState internal constructor(
    val listState: LazyListState,
    private val itemCount: () -> Int,
    private val onMove: (from: Int, to: Int) -> Unit,
) {
    var draggingKey by mutableStateOf<Any?>(null)
        private set
    var targetIndex by mutableIntStateOf(-1)
        private set
    private var offset by mutableFloatStateOf(0f)
    private var fromIndex = -1
    private var fromLazyIndex = -1
    private var fromOffset = 0
    private var fromSize = 0
    private var bounds = IntRange.EMPTY
    private var countAtStart = -1

    val isDragging get() = draggingKey != null

    fun start(key: Any, index: Int, range: IntRange) {
        val info = itemInfo(key) ?: return
        draggingKey = key
        fromIndex = index
        targetIndex = index
        fromLazyIndex = info.index
        fromOffset = info.offset
        fromSize = info.size
        bounds = range
        countAtStart = itemCount()
        offset = 0f
    }

    fun dragBy(dy: Float) {
        if (!isDragging) return
        offset += dy
        val center = fromOffset + fromSize / 2f + offset
        val over = listState.layoutInfo.visibleItemsInfo.firstOrNull { center >= it.offset && center < it.offset + it.size } ?: return
        targetIndex = (fromIndex + over.index - fromLazyIndex).coerceIn(bounds.first, bounds.last)
    }

    fun drop() {
        val from = fromIndex
        val to = targetIndex
        val unchanged = countAtStart == itemCount()
        reset()
        if (unchanged && from >= 0 && to >= 0 && from != to) onMove(from, to)
    }

    fun cancel() = reset()

    /** Vertical shift of the row with [key] while a drag is in progress (the dragged row follows the finger). */
    fun translationOf(key: Any): Float {
        val dragging = draggingKey ?: return 0f
        if (key == dragging) return offset
        val info = itemInfo(key) ?: return 0f
        val lazyTarget = fromLazyIndex + (targetIndex - fromIndex)
        return when {
            info.index in (fromLazyIndex + 1)..lazyTarget -> -fromSize.toFloat()
            info.index in lazyTarget until fromLazyIndex -> fromSize.toFloat()
            else -> 0f
        }
    }

    private fun itemInfo(key: Any): LazyListItemInfo? = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    private fun reset() {
        draggingKey = null
        targetIndex = -1
        fromIndex = -1
        offset = 0f
        countAtStart = -1
    }
}

@Composable
fun rememberReorderState(listState: LazyListState, itemCount: Int, onMove: (from: Int, to: Int) -> Unit): ReorderState {
    val count by rememberUpdatedState(itemCount)
    val move by rememberUpdatedState(onMove)
    return remember(listState) { ReorderState(listState, { count }, { from, to -> move(from, to) }) }
}

/** Put on the ≡ handle of a row: [index] is the row's data index, [range] the indices it may move to. */
fun Modifier.reorderHandle(state: ReorderState, key: Any, index: Int, range: IntRange): Modifier =
    pointerInput(state, key, index, range) {
        detectDragGesturesAfterLongPress(
            onDragStart = { state.start(key, index, range) },
            onDragEnd = { state.drop() },
            onDragCancel = { state.cancel() },
        ) { change, amount ->
            change.consume()
            state.dragBy(amount.y)
        }
    }

/** Put on the row itself (the LazyColumn item root): follows the finger or makes room, without recomposing. */
fun Modifier.reorderItem(state: ReorderState, key: Any): Modifier =
    zIndex(if (state.draggingKey == key) 1f else 0f).graphicsLayer { translationY = state.translationOf(key) }
