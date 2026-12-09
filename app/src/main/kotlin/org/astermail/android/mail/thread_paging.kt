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

import org.astermail.android.api.mail.ThreadWithMessages

internal const val THREAD_PAGE_SIZE = 50

internal fun thread_page_limit(low_network_limit: Int?): Int =
    low_network_limit?.coerceIn(1, THREAD_PAGE_SIZE) ?: THREAD_PAGE_SIZE

private fun page_timestamp_millis(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    return runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }
        .recoverCatching { java.time.Instant.parse(value).toEpochMilli() }
        .getOrNull()
}

internal fun is_oldest_first_page(page: ThreadWithMessages): Boolean {
    if (!page.has_more || page.messages.isEmpty()) return false
    val latest = page_timestamp_millis(page.thread?.latest_ts) ?: return false
    val stamps = page.messages.mapNotNull { page_timestamp_millis(it.message_ts ?: it.created_at) }
    val newest_in_page = stamps.maxOrNull() ?: return false
    if (newest_in_page >= latest) return false
    val created = page_timestamp_millis(page.thread?.created_at) ?: return true
    val oldest_in_page = stamps.min()
    return oldest_in_page - created < latest - newest_in_page
}

internal class ThreadPageState(
    cursor: String?,
    has_more: Boolean,
    val loads_newer: Boolean,
) {
    private val fetched = HashSet<String>()
    private var in_flight = false

    var cursor: String? = cursor?.takeIf { it.isNotBlank() }
        private set

    var has_more: Boolean = has_more && !cursor.isNullOrBlank()
        private set

    val has_progressed: Boolean
        @Synchronized get() = fetched.isNotEmpty() || in_flight

    @Synchronized
    fun claim(): String? {
        if (in_flight) return null
        val next = cursor
        if (!has_more || next == null || next in fetched) {
            has_more = false
            return null
        }
        fetched += next
        in_flight = true
        return next
    }

    @Synchronized
    fun release(claimed: String) {
        fetched -= claimed
        in_flight = false
    }

    @Synchronized
    fun advance(page: ThreadWithMessages, added: Int) {
        in_flight = false
        val next = page.next_cursor?.takeIf { it.isNotBlank() }
        cursor = next
        has_more = page.has_more && added > 0 && next != null && next !in fetched
    }

    companion object {
        fun from_first_page(page: ThreadWithMessages): ThreadPageState =
            ThreadPageState(page.next_cursor, page.has_more, is_oldest_first_page(page))
    }
}

private fun sort_millis(message: ThreadMessageDecrypted): Long? = page_timestamp_millis(message.timestamp)

private fun in_time_order(messages: List<ThreadMessageDecrypted>): List<ThreadMessageDecrypted> {
    if (messages.any { sort_millis(it) == null }) return messages
    return messages.sortedBy { sort_millis(it) }
}

internal fun merge_paged_messages(
    current: List<ThreadMessageDecrypted>,
    fresh: List<ThreadMessageDecrypted>,
    loads_newer: Boolean,
): List<ThreadMessageDecrypted> {
    val ids = current.mapTo(HashSet()) { it.id }
    val added = fresh.distinctBy { it.id }.filter { it.id !in ids }
    if (added.isEmpty()) return current
    return in_time_order(if (loads_newer) current + added else added + current)
}

internal fun keep_paged_rows(
    current: List<ThreadMessageDecrypted>,
    merged: List<ThreadMessageDecrypted>,
    paged_ids: Set<String>,
    loads_newer: Boolean,
): List<ThreadMessageDecrypted> {
    if (paged_ids.isEmpty()) return merged
    val merged_ids = merged.mapTo(HashSet()) { it.id }
    val stamps = merged.mapNotNull { sort_millis(it) }
    val edge = if (loads_newer) stamps.maxOrNull() else stamps.minOrNull()
    val kept = current.filter { row ->
        if (row.id in merged_ids || is_optimistic_send_id(row.id)) return@filter false
        if (row.id in paged_ids) return@filter true
        val at = sort_millis(row) ?: return@filter false
        edge != null && if (loads_newer) at > edge else at < edge
    }
    if (kept.isEmpty()) return merged
    return in_time_order(if (loads_newer) merged + kept else kept + merged)
}
