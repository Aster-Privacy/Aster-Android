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

const val thread_visible_tail_count = 2
const val thread_body_wait_ms = 700L
const val thread_min_hidden_run = 2
const val thread_max_unfolded_count = 8
const val thread_max_auto_expanded_unread = 10

data class ThreadOpenLayout(
    val known_ids: Set<String>,
    val hidden_ids: Set<String>,
    val expanded_ids: Set<String>,
)

fun thread_is_complete(
    loaded_count: Int,
    expected_count: Int,
    settled: Boolean,
    any_body_pending: Boolean,
): Boolean {
    if (loaded_count <= 0) return false
    if (settled) return true
    return loaded_count >= expected_count && !any_body_pending
}

fun initial_thread_layout(
    message_ids: List<String>,
    opened_id: String,
    tail_count: Int = thread_visible_tail_count,
    unread_ids: Set<String> = emptySet(),
): ThreadOpenLayout {
    val known = message_ids.toSet()
    if (message_ids.size <= 1) {
        return ThreadOpenLayout(known_ids = known, hidden_ids = emptySet(), expanded_ids = known)
    }
    val last_id = message_ids.last()
    val opened_index = message_ids.indexOf(opened_id)
    val unread = message_ids.filter { it in unread_ids }
        .takeLast(thread_max_auto_expanded_unread)
        .toSet()
    val hidden = if (message_ids.size <= thread_max_unfolded_count) {
        emptySet()
    } else {
        val range = 1 until message_ids.size - tail_count
        range.filter { it != opened_index && message_ids[it] !in unread }
            .fold(mutableListOf<MutableList<Int>>()) { runs, index ->
                val current = runs.lastOrNull()
                if (current != null && current.last() == index - 1) current.add(index)
                else runs.add(mutableListOf(index))
                runs
            }
            .filter { it.size >= thread_min_hidden_run }
            .flatten()
            .map { message_ids[it] }
            .toSet()
    }
    val opened = if (opened_index >= 0) setOf(last_id, opened_id) else setOf(last_id)
    val expanded = opened + unread
    return ThreadOpenLayout(known_ids = known, hidden_ids = hidden, expanded_ids = expanded)
}

fun initial_thread_scroll_index(
    message_ids: List<String>,
    opened_id: String,
    header_item_count: Int,
    tail_count: Int = thread_visible_tail_count,
): Int? {
    if (message_ids.size <= tail_count) return null
    val opened_index = message_ids.indexOf(opened_id)
    val target = if (opened_index >= 0) opened_index else message_ids.lastIndex
    if (target <= 0) return null
    return header_item_count + target
}

fun thread_open_anchor_id(
    message_ids: List<String>,
    own_sent_ids: Set<String>,
    opened_id: String,
): String {
    val opened_index = message_ids.indexOf(opened_id)
    if (opened_index < 0 || opened_index == message_ids.lastIndex) return opened_id
    val after = message_ids.subList(opened_index + 1, message_ids.size)
    return if (after.all { it in own_sent_ids }) message_ids.last() else opened_id
}

fun should_follow_tail(
    user_dragged: Boolean,
    tail_id: String?,
    followed_tail_id: String?,
    tail_is_own: Boolean,
): Boolean = !user_dragged && tail_is_own && tail_id != null && tail_id != followed_tail_id

fun thread_layout_needs_refresh(
    layout_ids: Set<String>,
    display_ids: List<String>,
    own_sent_ids: Set<String>,
): Boolean = display_ids.any { it !in layout_ids && it in own_sent_ids }

fun absorb_late_thread_messages(
    layout: ThreadOpenLayout,
    message_ids: List<String>,
    opened_id: String,
): ThreadOpenLayout {
    val settled_ids = message_ids.dropLast(1)
    if (settled_ids.all { it in layout.known_ids }) return layout
    val hidden = layout.hidden_ids.toMutableSet()
    message_ids.forEachIndexed { index, id ->
        if (id in layout.known_ids || id == opened_id) return@forEachIndexed
        if (index == 0 || index == message_ids.lastIndex) return@forEachIndexed
        val before_hidden = message_ids[index - 1] in hidden
        val after_hidden = message_ids[index + 1] in layout.hidden_ids
        if (before_hidden || after_hidden) hidden.add(id)
    }
    return layout.copy(known_ids = layout.known_ids + settled_ids, hidden_ids = hidden)
}

fun thread_message_is_expanded(
    message_id: String,
    is_last: Boolean,
    total_messages: Int,
    expanded_ids: Set<String>,
    known_ids: Set<String>,
): Boolean = total_messages <= 1 ||
    expanded_ids.contains(message_id) ||
    (is_last && message_id !in known_ids)

fun thread_reveal_ready(
    complete: Boolean,
    expanded_ids: Set<String>,
    hidden_ids: Set<String>,
    ready_body_ids: Set<String>,
    body_wait_expired: Boolean,
    held_ids: Set<String> = emptySet(),
    hold_expired: Boolean = false,
): Boolean {
    if (!complete) return false
    val waiting = expanded_ids.filter { it !in hidden_ids && it !in ready_body_ids }
    if (waiting.isEmpty()) return true
    if (!body_wait_expired) return false
    return hold_expired || waiting.none { it in held_ids }
}

const val thread_anchor_hold_ms = 10_000L
const val thread_header_item_key = "subject_header"

data class ThreadAnchorProbe(
    val index: Int?,
    val desired_offset: Int,
    val item_offset: Int?,
    val can_scroll_forward: Boolean,
    val target_id: String?,
    val revealed: Boolean,
    val released: Boolean,
)

fun thread_anchor_needs_scroll(
    item_offset: Int?,
    desired_offset: Int,
    can_scroll_forward: Boolean,
    tolerance_px: Int = 1,
): Boolean {
    if (item_offset == null) return true
    val drift = item_offset - desired_offset
    return when {
        drift < -tolerance_px -> true
        drift > tolerance_px -> can_scroll_forward
        else -> false
    }
}

fun thread_item_index_for_key(
    item_keys: List<String>,
    key: String,
    header_item_count: Int,
): Int? {
    if (key == thread_header_item_key) return 0
    val index = item_keys.indexOf(key)
    return if (index < 0) null else header_item_count + index
}

fun thread_open_target_index(
    message_ids: List<String>,
    own_sent_ids: Set<String>,
    opened_id: String,
    header_item_count: Int,
): Int? = initial_thread_scroll_index(
    message_ids = message_ids,
    opened_id = thread_open_anchor_id(message_ids, own_sent_ids, opened_id),
    header_item_count = header_item_count,
)

fun thread_replied_since_saved(
    tail_key: String?,
    tail_is_own: Boolean,
    saved_tail_key: String?,
): Boolean = tail_is_own && tail_key != null && saved_tail_key != null && tail_key != saved_tail_key
