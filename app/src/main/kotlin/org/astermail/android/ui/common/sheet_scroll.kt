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

package org.astermail.android.ui.common

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity

fun sheet_bottom_overscroll_connection(effect: OverscrollEffect?): NestedScrollConnection =
    object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (effect == null || available.y <= 0f || !effect.isInProgress) return Offset.Zero
            var left_for_scroll = available
            effect.applyToScroll(available, source) { remaining ->
                left_for_scroll = remaining
                remaining
            }
            return available - left_for_scroll
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (available.y >= 0f) return Offset.Zero
            val upward = Offset(0f, available.y)
            effect?.applyToScroll(upward, source) { Offset.Zero }
            return upward
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (available.y > 0f) return Velocity.Zero
            val upward = Velocity(0f, available.y)
            effect?.applyToFling(upward) { Velocity.Zero }
            return upward
        }
    }

@Composable
fun Modifier.sheet_scroll_with_indicator(state: ScrollState = rememberScrollState()): Modifier {
    val effect = rememberOverscrollEffect()
    val connection = remember(effect) { sheet_bottom_overscroll_connection(effect) }
    return nestedScroll(connection)
        .vertical_scroll_indicator(state)
        .overscroll(effect)
        .verticalScroll(state, overscrollEffect = null)
}

private val sheet_pass_through_fling = object : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float = initialVelocity
}

@Composable
fun Modifier.sheet_block_upward_drag(): Modifier {
    val scroll_state = rememberScrollableState { 0f }
    val connection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset = if (available.y < 0f) Offset(0f, available.y) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity =
                if (available.y < 0f) Velocity(0f, available.y) else Velocity.Zero

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity = if (available.y < 0f) Velocity(0f, available.y) else Velocity.Zero
        }
    }
    return nestedScroll(connection).scrollable(
        state = scroll_state,
        orientation = Orientation.Vertical,
        flingBehavior = sheet_pass_through_fling,
    )
}
