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

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal const val REVALIDATION_MAX_EXTRA_PAGES = 10
internal const val REVALIDATION_WALK_TIMEOUT_MS = 15_000L

internal fun revalidation_walks_shown_rows(
    replacing: Boolean,
    replace_keeps_depth: Boolean,
    same_folder: Boolean,
): Boolean = same_folder && (!replacing || replace_keeps_depth)

internal fun list_timestamp_ms(value: String): Long = runCatching {
    java.time.Instant.parse(value).toEpochMilli()
}.getOrElse {
    runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrDefault(0L)
}

internal fun snooze_keeps_row(folder: String): Boolean = folder == "snoozed"

internal fun is_still_snoozed(item: InboxItem?, now_ms: Long): Boolean {
    val until = item?.raw_item?.snoozed_until ?: item?.raw_item?.metadata?.snoozed_until ?: return false
    return list_timestamp_ms(until) > now_ms
}

internal fun revalidation_boundary_ms(items: List<InboxItem>, ascending: Boolean): Long? {
    val stamps = items
        .filter { it.raw_item.metadata?.is_pinned != true }
        .map { list_timestamp_ms(it.timestamp) }
        .filter { it > 0L }
    return if (ascending) stamps.maxOrNull() else stamps.minOrNull()
}

internal fun is_beyond_boundary(item: InboxItem, boundary: Long?, ascending: Boolean): Boolean {
    if (boundary == null) return true
    val stamp = list_timestamp_ms(item.timestamp)
    return if (ascending) stamp >= boundary else stamp <= boundary
}

internal fun has_unchecked_rows(page: InboxPage, shown: List<InboxItem>, ascending: Boolean): Boolean {
    if (!page.has_more) return false
    val returned = HashSet(page.raw_ids)
    page.items.forEach { returned.add(it.id) }
    val boundary = revalidation_boundary_ms(page.items, ascending)
    return shown.any { it.id !in returned && is_beyond_boundary(it, boundary, ascending) }
}

private fun InboxPage.followed_by(next: InboxPage): InboxPage = copy(
    items = (items + next.items).distinctBy { it.id },
    has_more = next.has_more,
    next_cursor = next.next_cursor,
    total = total ?: next.total,
    raw_ids = raw_ids + next.raw_ids,
)

internal suspend fun collect_revalidation_pages(
    first: InboxPage,
    shown: List<InboxItem>,
    ascending: Boolean,
    fetch_next: suspend (String) -> Result<InboxPage>,
): InboxPage {
    var collected = first
    var extra_pages = 0
    withTimeoutOrNull(REVALIDATION_WALK_TIMEOUT_MS) {
        while (has_unchecked_rows(collected, shown, ascending)) {
            val cursor = collected.next_cursor ?: break
            if (extra_pages >= REVALIDATION_MAX_EXTRA_PAGES) {
                collected = collected.copy(drop_unverified = true)
                break
            }
            extra_pages++
            val next = fetch_next(cursor).getOrNull()
            currentCoroutineContext().ensureActive()
            if (next == null || (next.has_more && next.next_cursor == cursor)) break
            collected = collected.followed_by(next)
        }
    }
    return collected
}
