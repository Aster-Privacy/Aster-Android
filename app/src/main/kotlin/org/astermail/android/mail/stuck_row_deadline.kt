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

import kotlinx.coroutines.delay

const val stuck_row_give_up_ms = 45_000L
const val stuck_row_tracked_cap = 4_000

fun is_stuck_row(item: InboxItem): Boolean = item.is_envelope_missing || is_envelope_pending_row(item)

class StuckRowDeadlines(private val give_up_after_ms: Long = stuck_row_give_up_ms) {
    private val first_seen = LinkedHashMap<String, Long>()
    private val given_up = HashSet<String>()

    @Synchronized
    fun observe(items: List<InboxItem>, now_ms: Long): Set<String> {
        items.forEach { item ->
            if (is_stuck_row(item)) {
                first_seen.putIfAbsent(item.id, now_ms)
            } else {
                first_seen.remove(item.id)
                given_up.remove(item.id)
            }
        }
        while (first_seen.size > stuck_row_tracked_cap) {
            val oldest = first_seen.keys.first()
            first_seen.remove(oldest)
            given_up.remove(oldest)
        }
        first_seen.forEach { (id, seen) -> if (now_ms - seen >= give_up_after_ms) given_up.add(id) }
        return given_up.toSet()
    }

    @Synchronized
    fun next_deadline_in(items: List<InboxItem>, now_ms: Long): Long? =
        items.asSequence()
            .filter { is_stuck_row(it) && it.id !in given_up }
            .mapNotNull { first_seen[it.id] }
            .minOrNull()
            ?.let { (it + give_up_after_ms - now_ms).coerceAtLeast(0L) }

    @Synchronized
    fun reset() {
        first_seen.clear()
        given_up.clear()
    }
}

fun rows_to_mark_unavailable(items: List<InboxItem>, given_up: Set<String>, subject_label: String): Set<String> =
    items.filter { it.id in given_up && is_stuck_row(it) && it.subject != subject_label }.map { it.id }.toSet()

fun settle_stuck_row_labels(
    items: List<InboxItem>,
    deadlines: StuckRowDeadlines,
    now_ms: Long,
    sender_label: String,
    subject_label: String,
): List<InboxItem> {
    val ids = rows_to_mark_unavailable(items, deadlines.observe(items, now_ms), subject_label)
    return if (ids.isEmpty()) items else mark_rows_unavailable(items, ids, sender_label, subject_label)
}

class DelayAwareClock(private val wall_ms: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private var skew_ms = 0L

    @Synchronized
    fun now(): Long = wall_ms() + skew_ms

    suspend fun sleep(ms: Long) {
        val before = now()
        delay(ms)
        synchronized(this) {
            val advanced = now() - before
            if (advanced < ms) skew_ms += ms - advanced
        }
    }
}
