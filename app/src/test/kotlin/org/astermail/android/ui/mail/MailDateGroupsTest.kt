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

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.util.Calendar

class MailDateGroupsTest {

    private val lisbon = ZoneId.of("Europe/Lisbon")
    private val monday = DayOfWeek.MONDAY

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private val now = ms("2026-12-16T15:00:00Z")

    private fun key(iso: String, at: Long = now, zone: ZoneId = lisbon, first: DayOfWeek = monday) =
        mail_date_group_key(ms(iso), at, zone, first)

    private fun groups(times: List<String>, oldest_first: Boolean = false, at: Long = now) =
        group_by_mail_date(times.map(::ms), at, lisbon, monday, oldest_first)
            ?.map { it.key to it.count }

    private fun row(id: String, iso: String, pinned: Boolean = false) = ThreadRow(
        thread_id = id,
        newest = Email(
            id = id,
            sender_name = "Sender $id",
            sender_email = "$id@example.com",
            subject = "Subject $id",
            preview = "Preview $id",
            received_at = ms(iso),
            is_read = true,
            is_starred = false,
            has_attachment = false,
            thread_id = id,
            is_pinned = pinned,
        ),
        message_count = 1,
        has_unread = false,
        has_encrypted = false,
        total_trackers = 0,
        has_attachment = false,
        is_starred = false,
        is_pinned = pinned,
        label_colors = emptyList<Color>(),
    )

    @Test
    fun keys_follow_the_calendar_boundaries() {
        assertEquals(MailDateGroupKey.today, key("2026-12-17T09:00:00Z"))
        assertEquals(MailDateGroupKey.today, key("2026-12-16T00:30:00Z"))
        assertEquals(MailDateGroupKey.yesterday, key("2026-12-15T23:59:00Z"))
        assertEquals(MailDateGroupKey.yesterday, key("2026-12-15T00:00:00Z"))
        assertEquals(MailDateGroupKey.this_week, key("2026-12-14T10:00:00Z"))
        assertEquals(MailDateGroupKey.last_week, key("2026-12-13T23:59:00Z"))
        assertEquals(MailDateGroupKey.last_week, key("2026-12-07T00:00:00Z"))
        assertEquals(MailDateGroupKey.this_month, key("2026-12-06T23:59:00Z"))
        assertEquals(MailDateGroupKey.this_month, key("2026-12-01T00:00:00Z"))
        assertEquals(MailDateGroupKey.last_month, key("2026-11-30T23:59:00Z"))
        assertEquals(MailDateGroupKey.last_month, key("2026-11-01T00:00:00Z"))
        assertEquals(MailDateGroupKey.older, key("2026-10-31T23:59:00Z"))
    }

    @Test
    fun yesterday_wins_over_last_week_on_a_monday() {
        val monday_morning = ms("2026-12-14T09:00:00Z")
        assertEquals(MailDateGroupKey.yesterday, key("2026-12-13T12:00:00Z", monday_morning))
        assertEquals(MailDateGroupKey.last_week, key("2026-12-12T12:00:00Z", monday_morning))
    }

    @Test
    fun week_groups_cross_the_month_boundary() {
        val early_december = ms("2026-12-02T12:00:00Z")
        assertEquals(MailDateGroupKey.this_week, key("2026-11-30T12:00:00Z", early_december))
        assertEquals(MailDateGroupKey.last_week, key("2026-11-25T12:00:00Z", early_december))
        assertEquals(MailDateGroupKey.last_month, key("2026-11-20T12:00:00Z", early_december))
    }

    @Test
    fun week_start_follows_the_configured_first_day() {
        assertEquals(MailDateGroupKey.last_week, key("2026-12-13T12:00:00Z"))
        assertEquals(
            MailDateGroupKey.this_week,
            key("2026-12-13T12:00:00Z", first = DayOfWeek.SUNDAY),
        )
    }

    @Test
    fun calendar_week_days_map_to_java_time() {
        assertEquals(DayOfWeek.SUNDAY, calendar_day_to_day_of_week(Calendar.SUNDAY))
        assertEquals(DayOfWeek.MONDAY, calendar_day_to_day_of_week(Calendar.MONDAY))
        assertEquals(DayOfWeek.SATURDAY, calendar_day_to_day_of_week(Calendar.SATURDAY))
    }

    @Test
    fun groups_use_the_display_time_zone() {
        val noon = ms("2026-12-16T12:00:00Z")
        assertEquals(MailDateGroupKey.yesterday, key("2026-12-15T20:00:00Z", noon))
        assertEquals(
            MailDateGroupKey.today,
            key("2026-12-15T20:00:00Z", noon, zone = ZoneId.of("Asia/Tokyo")),
        )
    }

    @Test
    fun day_boundaries_respect_daylight_saving() {
        val after_change = ms("2026-10-26T12:00:00Z")
        assertEquals(MailDateGroupKey.yesterday, key("2026-10-24T23:30:00Z", after_change))
        assertEquals(MailDateGroupKey.last_week, key("2026-10-24T22:30:00Z", after_change))
    }

    @Test
    fun newest_first_rows_form_consecutive_groups() {
        assertEquals(
            listOf(
                MailDateGroupKey.today to 2,
                MailDateGroupKey.yesterday to 1,
                MailDateGroupKey.last_month to 1,
            ),
            groups(listOf("2026-12-16T10:00:00Z", "2026-12-16T08:00:00Z", "2026-12-15T10:00:00Z", "2026-11-02T10:00:00Z")),
        )
    }

    @Test
    fun oldest_first_rows_reverse_the_group_order() {
        assertEquals(
            listOf(
                MailDateGroupKey.last_month to 1,
                MailDateGroupKey.yesterday to 1,
                MailDateGroupKey.today to 2,
            ),
            groups(
                listOf("2026-11-02T10:00:00Z", "2026-12-15T10:00:00Z", "2026-12-16T08:00:00Z", "2026-12-16T10:00:00Z"),
                oldest_first = true,
            ),
        )
    }

    @Test
    fun an_isolated_stray_row_joins_its_neighbors() {
        assertEquals(
            listOf(MailDateGroupKey.today to 3, MailDateGroupKey.yesterday to 1),
            groups(listOf("2026-12-16T10:00:00Z", "2026-11-02T09:00:00Z", "2026-12-16T08:00:00Z", "2026-12-15T10:00:00Z")),
        )
    }

    @Test
    fun a_stray_first_row_joins_the_group_below_it() {
        assertEquals(
            listOf(
                MailDateGroupKey.today to 3,
                MailDateGroupKey.yesterday to 1,
                MailDateGroupKey.last_month to 1,
            ),
            groups(
                listOf(
                    "2026-11-02T09:00:00Z",
                    "2026-12-16T10:00:00Z",
                    "2026-12-16T08:00:00Z",
                    "2026-12-15T10:00:00Z",
                    "2026-11-02T10:00:00Z",
                ),
            ),
        )
    }

    @Test
    fun a_stray_row_joins_its_neighbors_when_oldest_first() {
        assertEquals(
            listOf(
                MailDateGroupKey.last_month to 2,
                MailDateGroupKey.yesterday to 1,
                MailDateGroupKey.today to 2,
            ),
            groups(
                listOf(
                    "2026-11-02T10:00:00Z",
                    "2026-12-16T09:00:00Z",
                    "2026-12-15T10:00:00Z",
                    "2026-12-16T08:00:00Z",
                    "2026-12-16T10:00:00Z",
                ),
                oldest_first = true,
            ),
        )
    }

    @Test
    fun trusts_the_sort_over_a_stray_first_row() {
        assertEquals(
            listOf(
                MailDateGroupKey.today to 3,
                MailDateGroupKey.yesterday to 1,
                MailDateGroupKey.last_week to 1,
            ),
            groups(
                listOf(
                    "2026-11-02T10:00:00Z",
                    "2026-12-16T10:00:00Z",
                    "2026-12-16T08:00:00Z",
                    "2026-12-15T10:00:00Z",
                    "2026-12-09T10:00:00Z",
                ),
            ),
        )
    }

    @Test
    fun more_than_a_stray_row_out_of_order_shows_no_headers() {
        assertNull(
            groups(
                listOf(
                    "2026-12-16T10:00:00Z",
                    "2026-12-16T09:00:00Z",
                    "2026-11-02T10:00:00Z",
                    "2026-11-03T10:00:00Z",
                    "2026-12-15T10:00:00Z",
                    "2026-12-15T09:00:00Z",
                    "2026-12-14T10:00:00Z",
                ),
            ),
        )
    }

    @Test
    fun an_empty_list_has_no_groups() {
        assertEquals(emptyList<Pair<MailDateGroupKey, Int>>(), groups(emptyList()))
    }

    @Test
    fun a_row_without_a_timestamp_shows_no_headers() {
        assertNull(group_by_mail_date(listOf(now, 0L), now, lisbon, monday, oldest_first = false))
    }

    @Test
    fun headers_apply_only_to_date_sorted_mail_folders() {
        assertFalse(inbox_date_headers_apply(false, "inbox", InboxSortMode.newest))
        assertTrue(inbox_date_headers_apply(true, "inbox", InboxSortMode.newest))
        assertTrue(inbox_date_headers_apply(true, "archive", InboxSortMode.oldest))
        assertFalse(inbox_date_headers_apply(true, "drafts", InboxSortMode.newest))
        assertFalse(inbox_date_headers_apply(true, "scheduled", InboxSortMode.newest))
        assertFalse(inbox_date_headers_apply(true, "snoozed", InboxSortMode.newest))
        assertFalse(inbox_date_headers_apply(true, "inbox", InboxSortMode.unread_first))
        assertFalse(inbox_date_headers_apply(true, "inbox", InboxSortMode.starred_first))
    }

    @Test
    fun pinned_rows_stay_above_and_outside_the_groups() {
        val rows = listOf(
            row("pin", "2026-11-02T10:00:00Z", pinned = true),
            row("a", "2026-12-16T10:00:00Z"),
            row("b", "2026-12-15T10:00:00Z"),
        )
        val layout = inbox_date_layout(rows, now, lisbon, monday, oldest_first = false)!!
        assertEquals(1, layout.pinned_count)
        assertEquals(
            listOf(MailDateGroup(MailDateGroupKey.today, 1, 1), MailDateGroup(MailDateGroupKey.yesterday, 2, 1)),
            layout.groups,
        )
        val view = inbox_date_view(rows, layout, emptySet())
        assertEquals(listOf("pin", "_date_group_today", "a", "_date_group_yesterday", "b"), view.entries.map { it.key })
        assertEquals(listOf("pin", "a", "b"), view.visible.map { it.thread_id })
    }

    @Test
    fun collapsed_groups_keep_their_header_and_hide_their_rows() {
        val rows = listOf(
            row("a", "2026-12-16T10:00:00Z"),
            row("b", "2026-12-16T09:00:00Z"),
            row("c", "2026-12-15T10:00:00Z"),
        )
        val layout = inbox_date_layout(rows, now, lisbon, monday, oldest_first = false)!!
        val view = inbox_date_view(rows, layout, setOf(MailDateGroupKey.today))
        assertEquals(listOf("_date_group_today", "_date_group_yesterday", "c"), view.entries.map { it.key })
        assertEquals(listOf("c"), view.visible.map { it.thread_id })
        val header = view.entries.first() as InboxListEntry.Header
        assertTrue(header.collapsed)
        val shown = view.entries.last() as InboxListEntry.Row
        assertEquals(0, shown.row_index)
        assertTrue(shown.is_first && shown.is_last)
    }

    @Test
    fun each_group_rounds_its_own_first_and_last_row() {
        val rows = listOf(
            row("a", "2026-12-16T10:00:00Z"),
            row("b", "2026-12-16T09:00:00Z"),
            row("c", "2026-12-15T10:00:00Z"),
        )
        val layout = inbox_date_layout(rows, now, lisbon, monday, oldest_first = false)!!
        val entries = inbox_date_view(rows, layout, emptySet()).entries.filterIsInstance<InboxListEntry.Row>()
        assertEquals(listOf(true, false, true), entries.map { it.is_first })
        assertEquals(listOf(false, true, true), entries.map { it.is_last })
    }

    @Test
    fun collapse_state_resets_when_the_scope_changes() {
        val collapse = MailDateGroupCollapse()
        collapse.toggle("inbox|primary", MailDateGroupKey.today)
        assertEquals(setOf(MailDateGroupKey.today), collapse.collapsed("inbox|primary"))
        assertEquals(emptySet<MailDateGroupKey>(), collapse.collapsed("inbox|updates"))
        assertEquals(emptySet<MailDateGroupKey>(), collapse.collapsed("archive|"))
        collapse.toggle("archive|", MailDateGroupKey.older)
        assertEquals(setOf(MailDateGroupKey.older), collapse.collapsed("archive|"))
        assertEquals(emptySet<MailDateGroupKey>(), collapse.collapsed("inbox|primary"))
        collapse.toggle("archive|", MailDateGroupKey.older)
        assertEquals(emptySet<MailDateGroupKey>(), collapse.collapsed("archive|"))
    }

    @Test
    fun collapsing_deselects_the_group_unless_the_whole_folder_is_selected() {
        val rows = listOf(
            row("a", "2026-12-16T10:00:00Z"),
            row("b", "2026-12-16T09:00:00Z"),
            row("c", "2026-12-15T10:00:00Z"),
        )
        val today = MailDateGroup(MailDateGroupKey.today, 0, 2)
        assertEquals(setOf("a", "b"), date_group_deselect_ids(today, rows, collapsing = true, folder_scope_selected = false))
        assertEquals(emptySet<String>(), date_group_deselect_ids(today, rows, collapsing = true, folder_scope_selected = true))
        assertEquals(emptySet<String>(), date_group_deselect_ids(today, rows, collapsing = false, folder_scope_selected = false))
    }

    @Test
    fun select_all_after_collapsing_picks_only_shown_rows() {
        val rows = listOf(
            row("a", "2026-12-16T10:00:00Z"),
            row("b", "2026-12-16T09:00:00Z"),
            row("c", "2026-12-15T10:00:00Z"),
        )
        val collapse = MailDateGroupCollapse()
        collapse.toggle("inbox|", MailDateGroupKey.today)
        val layout = inbox_date_layout(rows, now, lisbon, monday, oldest_first = false)!!
        val view = inbox_date_view(rows, layout, collapse.collapsed("inbox|"))
        val state = InboxDateState(view.visible, view.entries, collapse, "inbox|")
        val selected = state.visible.mapTo(HashSet()) { it.thread_id }
        assertEquals(setOf("c"), selected)
        val yesterday = layout.groups.first { it.key == MailDateGroupKey.yesterday }
        val dropped = state.toggle(yesterday, rows, folder_scope_selected = false)
        selected.removeAll(dropped)
        assertEquals(emptySet<String>(), selected)
    }

    @Test
    fun select_all_reads_engaged_once_every_shown_row_is_selected() {
        val rows = listOf(
            row("a", "2026-12-16T10:00:00Z"),
            row("b", "2026-12-16T09:00:00Z"),
            row("c", "2026-12-15T10:00:00Z"),
        )
        val collapse = MailDateGroupCollapse()
        collapse.toggle("inbox|", MailDateGroupKey.today)
        val layout = inbox_date_layout(rows, now, lisbon, monday, oldest_first = false)!!
        val view = inbox_date_view(rows, layout, collapse.collapsed("inbox|"))
        val state = InboxDateState(view.visible, view.entries, collapse, "inbox|")
        assertFalse(state.select_all_engaged(select_all_active = false, selected_count = 0))
        assertTrue(state.select_all_engaged(select_all_active = false, selected_count = 1))
        assertTrue(state.select_all_engaged(select_all_active = true, selected_count = 0))
    }

    @Test
    fun select_all_stays_off_for_an_empty_list() {
        val state = InboxDateState(emptyList(), emptyList(), MailDateGroupCollapse(), "inbox|")
        assertFalse(state.select_all_engaged(select_all_active = false, selected_count = 0))
    }

    @Test
    fun the_chevron_points_to_the_end_when_collapsed() {
        assertEquals(0f, date_group_chevron_rotation(collapsed = false, rtl = false))
        assertEquals(-90f, date_group_chevron_rotation(collapsed = true, rtl = false))
        assertEquals(90f, date_group_chevron_rotation(collapsed = true, rtl = true))
    }

    @Test
    fun the_chevron_centers_on_the_avatar_and_the_label_meets_the_sender() {
        val metrics = inbox_row_metrics("default")
        val chevron_center = date_group_chevron_start(true, metrics.avatar_size) + date_group_chevron_size / 2
        assertEquals(inbox_card_content_padding + metrics.avatar_size / 2, chevron_center)
        assertEquals(16.dp + 40.dp + 12.dp, date_group_label_start(true, metrics.avatar_size))
        assertEquals(16.dp, date_group_chevron_start(false, metrics.avatar_size))
        assertEquals(16.dp + 14.dp + 8.dp, date_group_label_start(false, metrics.avatar_size))
        assertEquals(36.dp, date_group_header_height)
    }
}
