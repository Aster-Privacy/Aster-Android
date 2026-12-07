//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.ui.mail

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.flow.distinctUntilChanged

internal class inbox_header_scroll(
    private val offset: MutableFloatState,
    private val limit_px: () -> Float,
    private val held: () -> Boolean,
    private val on_scrolled: (next: Float, limit: Float) -> Unit,
) : NestedScrollConnection {
    var list_attached = false

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!list_attached || held()) return Offset.Zero
        val limit = limit_px()
        if (limit == 0f || consumed.y == 0f) return Offset.Zero
        val next = (offset.floatValue + consumed.y).coerceIn(-limit, 0f)
        offset.floatValue = next
        on_scrolled(next, limit)
        return Offset.Zero
    }
}

@Composable
internal fun inbox_header_list_binding(header: inbox_header_scroll, on_detach: () -> Unit) {
    val latest_detach = rememberUpdatedState(on_detach)
    DisposableEffect(header) {
        header.list_attached = true
        onDispose {
            header.list_attached = false
            latest_detach.value()
        }
    }
}

@Composable
internal fun inbox_header_reveal_effects(
    list_state: LazyListState,
    offset: MutableFloatState,
    select_mode: Boolean,
    on_reveal: () -> Unit,
) {
    val latest_reveal = rememberUpdatedState(on_reveal)
    LaunchedEffect(select_mode) {
        if (select_mode) latest_reveal.value()
    }
    LaunchedEffect(list_state) {
        snapshotFlow {
            !list_state.canScrollForward && !list_state.canScrollBackward
        }.distinctUntilChanged().collect { not_scrollable ->
            if (not_scrollable && !list_state.isScrollInProgress) latest_reveal.value()
        }
    }
    LaunchedEffect(list_state) {
        snapshotFlow {
            list_state.firstVisibleItemIndex == 0 &&
                list_state.firstVisibleItemScrollOffset == 0 &&
                offset.floatValue != 0f
        }.distinctUntilChanged().collect { at_top ->
            if (at_top) latest_reveal.value()
        }
    }
}

internal fun collapsing_header_offset(
    offset: Float,
    available_y: Float,
    limit: Float,
    list_scrollable: Boolean,
): Float {
    if (limit == 0f) return offset
    if (!list_scrollable && available_y < 0f) return offset
    return (offset + available_y).coerceIn(-limit, 0f)
}
