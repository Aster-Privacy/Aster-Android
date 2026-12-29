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

package org.astermail.android.mail

internal const val WAKE_SYNC_FRESH_MS = 30_000L
internal const val WAKE_SYNC_MIN_GAP_MS = 5_000L
internal val WAKE_SYNC_RETRY_DELAYS_MS = longArrayOf(3_000L, 10_000L, 30_000L)

internal fun wake_sync_due(list_loaded_at: Long, last_wake_at: Long, now: Long): Boolean {
    if (list_loaded_at > 0L && now - list_loaded_at in 0L until WAKE_SYNC_FRESH_MS) return false
    if (last_wake_at > 0L && now - last_wake_at in 0L until WAKE_SYNC_MIN_GAP_MS) return false
    return true
}

internal const val RECONNECT_SYNC_COOLDOWN_MS = 30 * 60_000L
internal const val RETURN_SYNC_MAX_ROWS = 300

internal fun open_sync_window_ms(reconnect: Boolean, rows: Int): Long =
    if (reconnect || rows > RETURN_SYNC_MAX_ROWS) RECONNECT_SYNC_COOLDOWN_MS else WAKE_SYNC_FRESH_MS

internal fun open_sync_due(
    list_loaded_at: Long,
    announced: Boolean,
    has_items: Boolean,
    has_error: Boolean,
    now: Long,
    window_ms: Long,
): Boolean = announced || !has_items || has_error || list_loaded_at <= 0L ||
    now - list_loaded_at !in 0L until window_ms

internal enum class resume_thread_action { keep, merge, reload }

internal fun resume_thread_action_for(
    is_loading: Boolean,
    messages: List<ThreadMessageDecrypted>,
    can_merge: Boolean,
): resume_thread_action {
    if (is_loading) return resume_thread_action.keep
    if (can_merge) return resume_thread_action.merge
    if (messages.isNotEmpty() && messages.all { it.has_readable_body() }) return resume_thread_action.keep
    return resume_thread_action.reload
}
