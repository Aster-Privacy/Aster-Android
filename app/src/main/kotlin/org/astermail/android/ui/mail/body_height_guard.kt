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

private const val MIN_MEASURABLE_WIDTH_DP = 120f

internal const val BODY_WINDOW_MAX_PX = 200_000
internal const val BODY_TOTAL_MAX_PX = 12_000_000

internal fun body_height_limit_dp(density: Float): Int =
    (BODY_TOTAL_MAX_PX / density.coerceAtLeast(1f)).toInt()

internal fun body_window_px(full_px: Int, max_window_px: Int = BODY_WINDOW_MAX_PX): Int =
    full_px.coerceIn(0, max_window_px.coerceAtLeast(1))

internal fun body_is_windowed(full_px: Int, max_window_px: Int = BODY_WINDOW_MAX_PX): Boolean =
    full_px > max_window_px.coerceAtLeast(1)

internal fun body_window_offset_px(
    full_px: Int,
    window_px: Int,
    visible_top_px: Int,
    viewport_px: Int,
    current_px: Int,
): Int {
    if (window_px <= 0 || full_px <= window_px) return 0
    val max_offset = full_px - window_px
    val current = current_px.coerceIn(0, max_offset)
    val viewport = viewport_px.coerceIn(1, window_px)
    val margin = ((window_px - viewport) / 4).coerceAtLeast(0)
    val need_top = (visible_top_px - margin).coerceAtLeast(0)
    val need_bottom = (visible_top_px + viewport + margin).coerceAtMost(full_px)
    if (need_top >= current && need_bottom <= current + window_px) return current
    return (visible_top_px + viewport / 2 - window_px / 2).coerceIn(0, max_offset)
}

internal fun body_overflows_vertically(content_px: Int, view_px: Int, slack_px: Int): Boolean =
    view_px > 0 && content_px > view_px + slack_px.coerceAtLeast(0)

internal fun body_keeps_vertical_drag(
    overflows: Boolean,
    drag_dy: Float,
    can_scroll_down: Boolean,
    can_scroll_up: Boolean,
    bottom_visible: Boolean,
): Boolean {
    if (!overflows || !bottom_visible) return false
    return (drag_dy < 0f && can_scroll_down) || (drag_dy > 0f && can_scroll_up)
}

internal fun body_claims_horizontal_pan(drag_dx: Float, can_scroll_forward: Boolean, can_scroll_back: Boolean): Boolean =
    (drag_dx < 0f && can_scroll_forward) || (drag_dx > 0f && can_scroll_back)

internal fun body_overflows_sideways(scroll_range: Int, scroll_extent: Int): Boolean =
    scroll_extent > 0 && scroll_range > scroll_extent + 1

internal fun body_width_changed(old_width: Int, new_width: Int): Boolean =
    old_width > 0 && new_width > 0 && old_width != new_width

internal fun body_width_measurable(width_px: Int, density: Float): Boolean =
    width_px >= MIN_MEASURABLE_WIDTH_DP * density.coerceAtLeast(1f)

internal fun keeps_inline_images(
    current: Map<String, String>,
    resolved: Map<String, String>,
    same_html: Boolean,
): Boolean =
    same_html && resolved.size < current.size && current.keys.containsAll(resolved.keys)

internal const val pending_send_phase_queued = 0
internal const val pending_send_phase_sending = 1
internal const val pending_send_phase_sent = 2
internal const val pending_send_phase_failed = 3
internal const val pending_send_phase_waiting = 4

internal fun pending_send_phase(sent: Boolean, send_at_ms: Long?, now_ms: Long): Pair<Int, Int> = when {
    sent -> pending_send_phase_sent to 0
    send_at_ms != null && now_ms < send_at_ms ->
        pending_send_phase_queued to ((send_at_ms - now_ms + 999L) / 1000L).toInt()
    else -> pending_send_phase_sending to 0
}

internal fun pending_send_display_phase(send_status: String?, send_at_ms: Long?, now_ms: Long): Pair<Int, Int> =
    when (send_status) {
        org.astermail.android.mail.OPTIMISTIC_FAILED_STATUS -> pending_send_phase_failed to 0
        org.astermail.android.mail.OPTIMISTIC_WAITING_STATUS -> pending_send_phase_waiting to 0
        else -> pending_send_phase(send_status == org.astermail.android.mail.OPTIMISTIC_SENT_STATUS, send_at_ms, now_ms)
    }

internal fun pending_send_counts_down(send_status: String?): Boolean =
    send_status != org.astermail.android.mail.OPTIMISTIC_SENT_STATUS &&
        send_status != org.astermail.android.mail.OPTIMISTIC_FAILED_STATUS &&
        send_status != org.astermail.android.mail.OPTIMISTIC_WAITING_STATUS

internal fun thread_item_keys(ids: List<String>, aliases: Map<String, String>): List<String> {
    if (aliases.isEmpty()) return ids
    val taken = HashSet<String>(ids)
    return ids.map { id ->
        val alias = aliases[id]
        if (alias != null && taken.add(alias)) alias else id
    }
}
