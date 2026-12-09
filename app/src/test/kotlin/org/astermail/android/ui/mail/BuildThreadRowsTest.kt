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

import org.astermail.android.mail.CATEGORY_TABS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildThreadRowsTest {

    private fun email(
        id: String,
        received_at: Long,
        category: String = "primary",
        is_pinned: Boolean = false,
        is_read: Boolean = true,
    ) = Email(
        id = id,
        sender_name = "Sender $id",
        sender_email = "$id@example.com",
        subject = "Subject $id",
        preview = "Preview $id",
        received_at = received_at,
        is_read = is_read,
        is_starred = false,
        has_attachment = false,
        thread_id = id,
        is_pinned = is_pinned,
        category = category,
    )

    private fun build(
        emails: List<Email>,
        categories_enabled: Boolean = false,
        active_category: String = "primary",
        sort_mode: InboxSortMode = InboxSortMode.newest,
        sticky: Map<String, List<Pair<String, String>>> = emptyMap(),
        grouping_enabled: Boolean = true,
    ) = build_thread_rows(
        emails = emails,
        categories_enabled = categories_enabled,
        active_category = active_category,
        active_tabs = CATEGORY_TABS,
        sort_mode = sort_mode,
        sticky_participants = sticky,
        grouping_enabled = grouping_enabled,
    )

    private fun threaded(id: String, thread: String, received_at: Long) =
        email(id, received_at).copy(thread_id = thread)

    @Test
    fun grouping_disabled_keeps_one_row_per_message() {
        val emails = listOf(
            threaded("a", "t1", 300),
            threaded("b", "t1", 200),
            threaded("c", "t2", 100),
        )

        val grouped = build(emails).rows
        assertEquals(listOf("t1", "t2"), grouped.map { it.thread_id })
        assertEquals(2, grouped.first().message_count)

        val flat = build(emails, grouping_enabled = false).rows
        assertEquals(listOf("a", "b", "c"), flat.map { it.thread_id })
        assertTrue(flat.all { it.message_count == 1 })
        assertEquals(listOf("a", "b", "c"), flat.map { thread_open_target_id(it) })
    }

    @Test
    fun an_unseen_reaction_marks_the_grouped_and_the_flat_row() {
        val emails = listOf(
            threaded("a", "t1", 300),
            threaded("b", "t1", 200).copy(has_unseen_reaction = true),
            threaded("c", "t2", 100),
        )

        val grouped = build(emails).rows
        assertEquals(listOf(true, false), grouped.map { it.has_unseen_reaction })

        val flat = build(emails, grouping_enabled = false).rows
        assertEquals(listOf(false, true, false), flat.map { it.has_unseen_reaction })
    }

    @Test
    fun newest_first_keeps_pinned_threads_on_top() {
        val result = build(
            listOf(
                email("old", 100),
                email("new", 300),
                email("pinned", 200, is_pinned = true),
            ),
        )

        assertEquals(listOf("pinned", "new", "old"), result.rows.map { it.thread_id })
    }

    @Test
    fun oldest_first_reverses_only_the_unpinned_tail() {
        val result = build(
            listOf(
                email("old", 100),
                email("new", 300),
                email("pinned", 200, is_pinned = true),
            ),
            sort_mode = InboxSortMode.oldest,
        )

        assertEquals(listOf("pinned", "old", "new"), result.rows.map { it.thread_id })
    }

    @Test
    fun unread_first_lifts_unread_threads_above_read_ones() {
        val result = build(
            listOf(
                email("read_new", 300),
                email("unread_old", 100, is_read = false),
            ),
            sort_mode = InboxSortMode.unread_first,
        )

        assertEquals(listOf("unread_old", "read_new"), result.rows.map { it.thread_id })
    }

    @Test
    fun categories_filter_the_source_only_when_enabled() {
        val emails = listOf(
            email("primary_one", 300, category = "primary"),
            email("promo_one", 200, category = "promotions"),
        )

        val filtered = build(emails, categories_enabled = true, active_category = "primary")
        assertEquals(listOf("primary_one"), filtered.rows.map { it.thread_id })

        val unfiltered = build(emails, categories_enabled = false)
        assertEquals(setOf("primary_one", "promo_one"), unfiltered.rows.map { it.thread_id }.toSet())
    }

    @Test
    fun the_richest_participant_list_wins_and_is_reported_back() {
        val sticky = mapOf("a" to listOf("One" to "one@x.com", "Two" to "two@x.com"))

        val result = build(listOf(email("a", 100)), sticky = sticky)

        assertEquals(sticky["a"], result.rows.single().participants)
        assertEquals(sticky["a"], result.participants["a"])
    }

    @Test
    fun a_sender_seen_while_the_row_was_loading_does_not_outlive_the_refresh() {
        val loading = email("a", 100).copy(sender_name = "Loading...", sender_email = "", is_placeholder = true)
        val decrypted = email("a", 100).copy(sender_name = "Contact", sender_email = "contact@example.com")

        val during_refresh = build(listOf(loading))
        val after_refresh = build(listOf(decrypted), sticky = during_refresh.participants)

        assertEquals(listOf("Contact" to "contact@example.com"), after_refresh.rows.single().participants)
        assertEquals(listOf("Contact" to "contact@example.com"), after_refresh.participants["a"])
    }

    @Test
    fun a_remembered_loading_sender_loses_to_the_decrypted_sender() {
        val decrypted = email("a", 100).copy(sender_name = "Contact", sender_email = "contact@example.com")

        val result = build(listOf(decrypted), sticky = mapOf("a" to listOf("Loading..." to "")))

        assertEquals(listOf("Contact" to "contact@example.com"), result.rows.single().participants)
    }

    @Test
    fun a_row_that_turns_into_a_loading_row_keeps_its_known_sender() {
        val loading = email("a", 100).copy(sender_name = "Loading...", sender_email = "", is_placeholder = true)

        val result = build(listOf(loading), sticky = mapOf("a" to listOf("Contact" to "contact@example.com")))

        assertEquals(listOf("Contact" to "contact@example.com"), result.rows.single().participants)
    }

    private fun conversation_row_avatars(emails: List<Email>, sticky: Map<String, List<Pair<String, String>>>) =
        build(emails, sticky = sticky).let { result ->
            val row = result.rows.single()
            val shown = vetted_participants(
                participants = row.participants,
                newest_name = row.newest.sender_name,
                newest_email = row.newest.sender_email,
                single_sender = false,
                newest_vetted = false,
            )
            shown to result.participants
        }

    @Test
    fun inbox_row_avatars_stay_the_same_after_the_thread_is_opened() {
        val inbox = listOf(
            threaded("r1", "t1", 100).copy(sender_name = "Contact", sender_email = "contact@example.com"),
            threaded("r2", "t1", 300).copy(sender_name = "Contact", sender_email = "contact@example.com"),
        )

        val (before, carried) = conversation_row_avatars(inbox, emptyMap())
        val (after, _) = conversation_row_avatars(inbox, carried)

        assertEquals(listOf("Contact" to "contact@example.com"), before)
        assertEquals(before, after)
    }

    @Test
    fun a_list_that_holds_both_sides_stacks_both_avatars_from_the_first_build() {
        val all_mail = listOf(
            threaded("r1", "t1", 100).copy(sender_name = "Contact", sender_email = "contact@example.com"),
            threaded("s1", "t1", 200).copy(sender_name = "Me", sender_email = "me@example.com"),
            threaded("r2", "t1", 300).copy(sender_name = "Contact", sender_email = "contact@example.com"),
        )

        val (before, carried) = conversation_row_avatars(all_mail, emptyMap())
        val (after, _) = conversation_row_avatars(all_mail, carried)

        assertEquals(listOf("Contact" to "contact@example.com", "Me" to "me@example.com"), before)
        assertEquals(before, after)
    }

    @Test
    fun participants_of_threads_that_disappeared_are_not_carried_forward() {
        val sticky = mapOf(
            "gone" to listOf("Ghost" to "ghost@x.com"),
            "here" to listOf("Here" to "here@x.com"),
        )

        val result = build(listOf(email("here", 100)), sticky = sticky)

        assertEquals(setOf("here"), result.participants.keys)
        assertTrue("a vanished thread must not keep a participant entry", "gone" !in result.participants)
    }

    @Test
    fun a_thread_moved_to_primary_leaves_the_deals_tab_whole() {
        val emails = listOf(
            threaded("old", "t1", 100).copy(category = "primary", category_pinned = true),
            threaded("new", "t1", 200).copy(category = "promotions"),
            threaded("other", "t2", 150).copy(category = "promotions"),
        )

        val primary = emails_in_category_tab(emails, "primary", CATEGORY_TABS, grouping_enabled = true)
        assertEquals(setOf("old", "new"), primary.map { it.id }.toSet())
        val deals = emails_in_category_tab(emails, "promotions", CATEGORY_TABS, grouping_enabled = true)
        assertEquals(listOf("other"), deals.map { it.id })

        val rows = build(emails, categories_enabled = true, active_category = "primary").rows
        assertEquals(listOf("t1"), rows.map { it.thread_id })
        assertEquals(2, rows.single().message_count)

        val flat = emails_in_category_tab(emails, "promotions", CATEGORY_TABS, grouping_enabled = false)
        assertEquals(setOf("new", "other"), flat.map { it.id }.toSet())
    }
}
