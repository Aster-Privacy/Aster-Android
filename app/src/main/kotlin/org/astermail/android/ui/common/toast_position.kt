// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

import kotlin.math.abs
import kotlin.math.roundToInt

enum class ToastEdge { top, bottom }

const val toast_position_top = "top"
const val toast_position_bottom = "bottom-center"
const val default_toast_position = toast_position_bottom

val toast_position_choices: List<String> = listOf(toast_position_top, toast_position_bottom)

internal const val toast_gravity_top = 0x30
internal const val toast_gravity_bottom = 0x50
internal const val toast_gravity_start = 0x00800003

fun toast_edge_for(value: String?): ToastEdge {
    val trimmed = value?.trim().orEmpty()
    return if (trimmed.startsWith("top")) ToastEdge.top else ToastEdge.bottom
}

fun toast_position_choice_for(value: String?): String =
    if (toast_edge_for(value) == ToastEdge.top) toast_position_top else toast_position_bottom

fun toast_position_after_pick(stored: String?, picked: String): String? {
    if (picked !in toast_position_choices) return stored
    if (stored != null && toast_position_choice_for(stored) == picked) return stored
    return picked
}

internal fun toast_window_gravity(edge: ToastEdge): Int =
    (if (edge == ToastEdge.top) toast_gravity_top else toast_gravity_bottom) or toast_gravity_start

internal fun toast_enter_sign(edge: ToastEdge): Float = if (edge == ToastEdge.top) -1f else 1f

internal data class toast_window_spec(
    val edge: ToastEdge,
    val height_px: Int,
    val offset_px: Int,
    val secure: Boolean,
    val clearance_px: Int = 0,
)

internal fun toast_clearance_above(
    minimum_px: Int,
    tallest_bar_px: Int,
    navigation_px: Int,
    bottom_inset_px: Int,
): Int {
    if (tallest_bar_px <= 0) return minimum_px
    return maxOf(minimum_px, navigation_px + tallest_bar_px - bottom_inset_px)
}

internal fun toast_window_spec_for(
    edge: ToastEdge,
    status_top_px: Int,
    bottom_inset_px: Int,
    clearance_px: Int,
    band_px: Int,
): toast_window_spec = if (edge == ToastEdge.top) {
    toast_window_spec(edge, status_top_px + band_px, status_top_px, secure = false)
} else {
    toast_window_spec(
        edge,
        bottom_inset_px + clearance_px + band_px,
        bottom_inset_px,
        secure = false,
        clearance_px = clearance_px,
    )
}

internal fun toast_hidden_offset(edge: ToastEdge, card_height_px: Float, margin_px: Float): Float =
    toast_enter_sign(edge) * (card_height_px + margin_px)

internal fun toast_swipe_dismisses(edge: ToastEdge, offset_px: Float, velocity_px: Float, distance_px: Float, speed_px: Float): Boolean {
    val sign = toast_enter_sign(edge)
    val speed = velocity_px * sign
    if (speed < -speed_px) return false
    return offset_px * sign > distance_px || speed > speed_px
}

internal fun toast_drag_translation(edge: ToastEdge, offset_px: Float, resistance: Float): Float {
    val toward_edge = offset_px * toast_enter_sign(edge) > 0f
    return if (toward_edge) offset_px else offset_px * resistance
}

internal const val toast_swipe_exit_min_ms = 90
internal const val toast_swipe_exit_max_ms = 160

internal fun toast_swipe_exit_distance(offset_px: Float, card_height_px: Float, margin_px: Float): Float =
    (card_height_px + margin_px - abs(offset_px)).coerceAtLeast(card_height_px * 0.6f)

internal fun toast_swipe_exit_ms(distance_px: Float, velocity_px: Float): Int {
    val speed = abs(velocity_px)
    if (speed < 1f) return toast_swipe_exit_max_ms
    return (distance_px / speed * 1000f)
        .coerceIn(toast_swipe_exit_min_ms.toFloat(), toast_swipe_exit_max_ms.toFloat())
        .roundToInt()
}
