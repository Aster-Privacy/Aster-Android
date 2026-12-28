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

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

class ChromeScrollTracker(
    private val hide_after_px: Float,
    private val show_after_px: Float,
) {
    var visible: Boolean = true
        private set
    private var travelled = 0f

    fun on_scroll(delta_px: Float): Boolean {
        if (delta_px == 0f) return visible
        travelled = if (travelled == 0f || (delta_px > 0f) == (travelled > 0f)) travelled + delta_px else delta_px
        if (travelled >= hide_after_px) {
            visible = false
        } else if (travelled <= -show_after_px) {
            visible = true
        }
        return visible
    }

    fun show(): Boolean {
        travelled = 0f
        visible = true
        return visible
    }
}

class ChromeScroll(
    val visible: State<Boolean>,
    val connection: NestedScrollConnection,
)

@Composable
fun remember_chrome_scroll(
    state: LazyListState,
    keep_visible: Boolean,
): ChromeScroll {
    val density = LocalDensity.current
    val context = LocalContext.current
    val tracker = remember(density) {
        ChromeScrollTracker(
            hide_after_px = with(density) { 32.dp.toPx() },
            show_after_px = with(density) { 16.dp.toPx() },
        )
    }
    val scrolled_visible = remember(tracker) { mutableStateOf(true) }
    val connection = remember(tracker) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    scrolled_visible.value = tracker.on_scroll(-consumed.y)
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(tracker, state) {
        snapshotFlow { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset <= 0 }
            .collect { at_top -> if (at_top) scrolled_visible.value = tracker.show() }
    }
    var touch_exploration by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        touch_exploration = manager?.isTouchExplorationEnabled == true
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { touch_exploration = it }
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    val keep_now = keep_visible || touch_exploration
    LaunchedEffect(tracker, keep_now) {
        if (keep_now) scrolled_visible.value = tracker.show()
    }
    val keep = rememberUpdatedState(keep_now)
    val visible = remember(scrolled_visible) { derivedStateOf { keep.value || scrolled_visible.value } }
    return remember(visible, connection) { ChromeScroll(visible, connection) }
}
