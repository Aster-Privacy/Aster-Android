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

val InboxItem.is_moved_out_of_sent: Boolean
    get() = raw_item.item_type == "sent" && raw_item.moved_from_sent && labels.isNotEmpty()

fun InboxItem.with_moved_from_sent(moved_from_sent: Boolean): InboxItem =
    if (raw_item.moved_from_sent == moved_from_sent) this
    else copy(raw_item = raw_item.copy(moved_from_sent = moved_from_sent))

fun InboxItem.with_folder_membership(next_labels: List<String>, moved_from_sent: Boolean?): InboxItem {
    val next_moved = raw_item.item_type == "sent" &&
        (moved_from_sent ?: (raw_item.moved_from_sent && labels.isNotEmpty()))
    val next = if (next_labels == labels) this else copy(labels = next_labels)
    return next.with_moved_from_sent(next_moved)
}

data class folder_restore(val label_token: String, val moved_from_sent: Boolean?, val ids: List<String>)

fun folder_move_undo_restores(
    ids: List<String>,
    before: List<InboxItem>,
    from_label: String?,
    tracks_sent_moves: Boolean,
    from_sent_view: Boolean,
): List<folder_restore> {
    val known = before.associateBy { it.id }
    return ids.mapNotNull { id ->
        val item = known[id]
        val is_sent = tracks_sent_moves && item?.raw_item?.item_type == "sent"
        val previous_folder = if (is_sent && from_sent_view) item?.labels?.firstOrNull() else null
        val label_token = previous_folder ?: from_label ?: return@mapNotNull null
        val moved_from_sent = when {
            previous_folder != null -> false
            is_sent && item?.is_moved_out_of_sent == true -> true
            else -> null
        }
        Triple(label_token, moved_from_sent, id)
    }.groupBy({ it.first to it.second }, { it.third })
        .map { (key, group) -> folder_restore(key.first, key.second, group) }
}

data class folder_restore_step(
    val label_token: String,
    val moved_from_sent: Boolean?,
    val include_thread: Boolean?,
    val ids: List<String>,
)

fun folder_restore_steps(restores: List<folder_restore>): List<folder_restore_step> {
    if (restores.none { it.moved_from_sent == true }) {
        return restores.map { folder_restore_step(it.label_token, it.moved_from_sent, null, it.ids) }
    }
    val thread_steps = restores.groupBy { it.label_token }
        .map { (label_token, group) -> folder_restore_step(label_token, null, null, group.flatMap { it.ids }) }
    val message_steps = restores.filter { it.moved_from_sent != null }
        .map { folder_restore_step(it.label_token, it.moved_from_sent, false, it.ids) }
    return thread_steps + message_steps
}

fun is_sent_view_reader(email_id: String, current_folder: String, listed: List<InboxItem>, from_search: Boolean): Boolean =
    !from_search && current_folder == "sent" && listed.any { it.id == email_id }
