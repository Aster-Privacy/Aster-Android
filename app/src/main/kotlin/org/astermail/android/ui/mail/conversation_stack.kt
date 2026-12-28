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

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.astermail.android.design.AsterSemanticColors
import org.astermail.android.design.acrylic_backdrop

object conversation_stack_pref {
    private const val prefs_name = "aster_conversation_stack"
    private const val key_enabled = "enabled"

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    @Volatile
    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(prefs_name, Context.MODE_PRIVATE)

    fun load(context: Context) {
        _enabled.value = prefs(context).getBoolean(key_enabled, false)
        loaded = true
    }

    fun ensure_loaded(context: Context) {
        if (!loaded) load(context)
    }

    fun set(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(key_enabled, value).apply()
        _enabled.value = value
        loaded = true
    }
}

@Composable
fun show_conversation_stack(): Boolean {
    val context = LocalContext.current
    remember(context) { conversation_stack_pref.ensure_loaded(context) }
    val enabled by conversation_stack_pref.enabled.collectAsState()
    return enabled
}

private const val conversation_stack_max_depth = 2
private val conversation_stack_step = 9.dp
private val conversation_stack_gap = 3.dp
private val conversation_stack_headroom = 2.dp
private val conversation_stack_inset = 12.dp
private val conversation_stack_corner = 10.dp

internal fun conversation_stack_depth(message_count: Int, enabled: Boolean): Int =
    if (enabled) (message_count - 1).coerceIn(0, conversation_stack_max_depth) else 0

internal fun conversation_stack_height(message_count: Int, enabled: Boolean): Dp =
    conversation_stack_top(conversation_stack_depth(message_count, enabled))

private fun conversation_stack_top(depth: Int): Dp =
    if (depth == 0) 0.dp else conversation_stack_headroom + conversation_stack_step * depth

private class ConversationStackPaths(val cards: List<Path>, val silhouette: Path)

private fun conversation_stack_paths(
    size: Size,
    layout_direction: LayoutDirection,
    density: Density,
    depth: Int,
    row_shape: Shape,
): ConversationStackPaths = with(density) {
    val step = conversation_stack_step.toPx()
    val gap = conversation_stack_gap.toPx()
    val inset = conversation_stack_inset.toPx()
    val corner = CornerRadius(conversation_stack_corner.toPx())
    val row_top = conversation_stack_top(depth).toPx()
    val front = Path().apply {
        addOutline(row_shape.createOutline(Size(size.width, size.height - row_top), layout_direction, density))
        translate(Offset(0f, row_top))
    }
    val silhouette = Path().apply { addPath(front) }
    var covered = with_gap_above(front, gap)
    val cards = (1..depth).map { level ->
        val outline = Path().apply {
            addRoundRect(
                RoundRect(
                    left = inset * level,
                    top = row_top - step * level,
                    right = size.width - inset * level,
                    bottom = row_top + corner.y * 2,
                    topLeftCornerRadius = corner,
                    topRightCornerRadius = corner,
                ),
            )
        }
        val visible = Path.combine(PathOperation.Difference, outline, covered)
        covered = Path.combine(PathOperation.Union, covered, with_gap_above(outline, gap))
        silhouette.addPath(visible)
        visible
    }
    ConversationStackPaths(cards, silhouette)
}

private fun with_gap_above(path: Path, gap: Float): Path {
    val raised = Path().apply {
        addPath(path)
        translate(Offset(0f, -gap))
    }
    return Path.combine(PathOperation.Union, path, raised)
}

private class ConversationStackShape(
    private val depth: Int,
    private val row_shape: Shape,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(conversation_stack_paths(size, layoutDirection, density, depth, row_shape).silhouette)
}

@Composable
internal fun Modifier.conversation_stack(
    depth: Int,
    row_shape: Shape,
    colors: AsterSemanticColors,
    row_color: () -> Color,
): Modifier {
    if (depth == 0) return this.clip(row_shape).acrylic_backdrop(colors)
    val backdrop = if (colors.is_translucent) {
        val silhouette = remember(depth, row_shape) { ConversationStackShape(depth, row_shape) }
        this.clip(silhouette).acrylic_backdrop(colors)
    } else {
        this
    }
    return backdrop
        .drawWithCache {
            val paths = conversation_stack_paths(size, layoutDirection, this, depth, row_shape)
            onDrawBehind {
                val row = row_color()
                paths.cards.forEach { drawPath(it, row) }
            }
        }
        .padding(top = conversation_stack_top(depth))
        .clip(row_shape)
}
