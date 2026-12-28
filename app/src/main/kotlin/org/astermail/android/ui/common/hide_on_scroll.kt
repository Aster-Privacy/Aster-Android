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

package org.astermail.android.ui.common

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

class ChromeScrollTracker(
    private val hide_after_px: Int,
    private val show_after_px: Int,
) {
    var visible: Boolean = true
        private set
    private var last_index = 0
    private var last_offset = 0
    private var travelled = 0
    private var seeded = false

    fun observe(index: Int, offset: Int, scroll_in_progress: Boolean): Boolean {
        if (!seeded) {
            last_index = index
            last_offset = offset
            seeded = true
        }
        val delta = when {
            index > last_index -> hide_after_px
            index < last_index -> -show_after_px
            else -> offset - last_offset
        }
        last_index = index
        last_offset = offset
        if (index == 0 && offset <= 0) {
            travelled = 0
            visible = true
            return visible
        }
        if (!scroll_in_progress || delta == 0) return visible
        travelled = if (travelled == 0 || (delta > 0) == (travelled > 0)) travelled + delta else delta
        if (travelled >= hide_after_px) {
            visible = false
        } else if (travelled <= -show_after_px) {
            visible = true
        }
        return visible
    }
}

@Composable
fun remember_chrome_visible_on_scroll(
    state: LazyListState,
    keep_visible: Boolean,
): State<Boolean> {
    val density = LocalDensity.current
    val tracker = remember(state, density) {
        ChromeScrollTracker(
            hide_after_px = with(density) { 32.dp.roundToPx() },
            show_after_px = with(density) { 16.dp.roundToPx() },
        )
    }
    val scrolled_visible = remember(tracker) { mutableStateOf(true) }
    LaunchedEffect(tracker, state) {
        snapshotFlow {
            Triple(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, state.isScrollInProgress)
        }.collect { (index, offset, in_progress) ->
            scrolled_visible.value = tracker.observe(index, offset, in_progress)
        }
    }
    val keep = rememberUpdatedState(keep_visible)
    return remember(scrolled_visible) { derivedStateOf { keep.value || scrolled_visible.value } }
}
