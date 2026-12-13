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

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.astermail.android.R
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

enum class MailDateGroupKey(@StringRes val label_res: Int) {
    today(R.string.date_group_today),
    yesterday(R.string.date_group_yesterday),
    this_week(R.string.date_group_this_week),
    last_week(R.string.date_group_last_week),
    this_month(R.string.date_group_this_month),
    last_month(R.string.date_group_last_month),
    older(R.string.date_group_older),
}

data class MailDateGroup(val key: MailDateGroupKey, val start: Int, val count: Int) {
    val end: Int get() = start + count
}

fun calendar_day_to_day_of_week(calendar_day: Int): DayOfWeek =
    DayOfWeek.SUNDAY.plus(((calendar_day - 1) % 7 + 7).toLong() % 7)

private fun mail_date_group_starts(now_ms: Long, zone: ZoneId, first_day: DayOfWeek): LongArray {
    val now = Instant.ofEpochMilli(now_ms).atZone(zone)
    val today = now.toLocalDate()
    val days_into_week = (today.dayOfWeek.value - first_day.value + 7) % 7
    val week = today.minusDays(days_into_week.toLong())
    val month = today.withDayOfMonth(1)
    fun start_of(date: java.time.LocalDate): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()
    return longArrayOf(
        start_of(today),
        start_of(today.minusDays(1)),
        start_of(week),
        start_of(week.minusDays(7)),
        start_of(month),
        start_of(month.minusMonths(1)),
    )
}

private fun mail_date_group_rank(time_ms: Long, starts: LongArray): Int {
    for (index in starts.indices) {
        if (time_ms >= starts[index]) return index
    }
    return MailDateGroupKey.older.ordinal
}

fun mail_date_group_key(
    time_ms: Long,
    now_ms: Long,
    zone: ZoneId,
    first_day: DayOfWeek,
): MailDateGroupKey = MailDateGroupKey.entries[mail_date_group_rank(time_ms, mail_date_group_starts(now_ms, zone, first_day))]

internal fun smooth_mail_date_ranks(raw: IntArray, direction: Int): IntArray? {
    val last = raw.size - 1
    fun step(to: Int, from: Int): Int = (to - from) * direction
    val ranks = raw.copyOf()
    if (last > 0 && step(raw[1], raw[0]) < 0) ranks[0] = raw[1]
    for (i in 1..last) {
        val previous = ranks[i - 1]
        if (step(raw[i], previous) >= 0) {
            val isolated = i < last &&
                step(raw[i + 1], raw[i]) < 0 &&
                step(raw[i + 1], previous) >= 0 &&
                (i + 1 == last || step(raw[i + 2], raw[i + 1]) >= 0)
            if (isolated) ranks[i] = previous
            continue
        }
        val stray_last = i == last && (i < 2 || step(raw[i - 1], ranks[i - 2]) >= 0)
        if (!stray_last) return null
        ranks[i] = previous
    }
    return ranks
}

fun group_by_mail_date(
    times: List<Long>,
    now_ms: Long,
    zone: ZoneId,
    first_day: DayOfWeek,
    oldest_first: Boolean,
): List<MailDateGroup>? {
    if (times.isEmpty()) return emptyList()
    val starts = mail_date_group_starts(now_ms, zone, first_day)
    val raw = IntArray(times.size)
    for (index in times.indices) {
        val time = times[index]
        if (time <= 0L) return null
        raw[index] = mail_date_group_rank(time, starts)
    }
    val ranks = smooth_mail_date_ranks(raw, if (oldest_first) -1 else 1) ?: return null
    val groups = ArrayList<MailDateGroup>()
    var start = 0
    for (index in 1..ranks.size) {
        if (index == ranks.size || ranks[index] != ranks[start]) {
            groups.add(MailDateGroup(MailDateGroupKey.entries[ranks[start]], start, index - start))
            start = index
        }
    }
    return groups
}

private val date_header_folders_excluded = setOf("drafts", "scheduled", "snoozed")

fun inbox_date_headers_apply(
    enabled: Boolean,
    folder: String,
    sort_mode: InboxSortMode,
): Boolean = enabled &&
    folder !in date_header_folders_excluded &&
    (sort_mode == InboxSortMode.newest || sort_mode == InboxSortMode.oldest)

data class InboxDateLayout(
    val pinned_count: Int,
    val groups: List<MailDateGroup>,
)

fun inbox_date_layout(
    rows: List<ThreadRow>,
    now_ms: Long,
    zone: ZoneId,
    first_day: DayOfWeek,
    oldest_first: Boolean,
): InboxDateLayout? {
    var pinned_count = 0
    while (pinned_count < rows.size && rows[pinned_count].is_pinned) pinned_count++
    val dated = rows.subList(pinned_count, rows.size)
    if (dated.any { it.is_pinned }) return null
    val groups = group_by_mail_date(
        dated.map { it.newest.received_at },
        now_ms,
        zone,
        first_day,
        oldest_first,
    ) ?: return null
    return InboxDateLayout(
        pinned_count = pinned_count,
        groups = groups.map { it.copy(start = it.start + pinned_count) },
    )
}

sealed interface InboxListEntry {
    val key: String

    data class Header(val group: MailDateGroup, val collapsed: Boolean) : InboxListEntry {
        override val key: String get() = "_date_group_${group.key.name}"
    }

    data class Row(
        val thread: ThreadRow,
        val row_index: Int,
        val is_first: Boolean,
        val is_last: Boolean,
    ) : InboxListEntry {
        override val key: String get() = thread.thread_id
    }
}

data class InboxDateView(
    val entries: List<InboxListEntry>,
    val visible: List<ThreadRow>,
)

fun inbox_date_view(
    rows: List<ThreadRow>,
    layout: InboxDateLayout,
    collapsed: Set<MailDateGroupKey>,
): InboxDateView {
    val entries = ArrayList<InboxListEntry>(rows.size + layout.groups.size)
    val visible = ArrayList<ThreadRow>(rows.size)
    fun add_rows(from: Int, until: Int) {
        for (index in from until until) {
            entries.add(
                InboxListEntry.Row(
                    thread = rows[index],
                    row_index = visible.size,
                    is_first = index == from,
                    is_last = index == until - 1,
                ),
            )
            visible.add(rows[index])
        }
    }
    add_rows(0, layout.pinned_count)
    for (group in layout.groups) {
        val is_collapsed = group.key in collapsed
        entries.add(InboxListEntry.Header(group, is_collapsed))
        if (!is_collapsed) add_rows(group.start, group.end)
    }
    return InboxDateView(entries, visible)
}

@Stable
class MailDateGroupCollapse {
    private var state by mutableStateOf(Pair("", emptySet<MailDateGroupKey>()))

    fun collapsed(scope: String): Set<MailDateGroupKey> {
        val current = state
        return if (current.first == scope) current.second else emptySet()
    }

    fun toggle(scope: String, key: MailDateGroupKey) {
        val base = collapsed(scope)
        state = scope to if (key in base) base - key else base + key
    }
}

fun date_group_deselect_ids(
    group: MailDateGroup,
    rows: List<ThreadRow>,
    collapsing: Boolean,
    folder_scope_selected: Boolean,
): Set<String> {
    if (!collapsing || folder_scope_selected) return emptySet()
    return rows.subList(group.start, group.end).mapTo(HashSet()) { it.thread_id }
}
