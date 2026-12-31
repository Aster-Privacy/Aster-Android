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

package org.astermail.android.ui.mail

import org.astermail.android.api.mail.MailItem
import org.astermail.android.mail.InboxItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryMoveSelectionTest {

    private val tabs = listOf("primary", "social", "promotions", "updates")

    private fun mail(
        id: String,
        category: String = "promotions",
        item_type: String? = "received",
        labels: List<String> = emptyList(),
        is_archived: Boolean = false,
        is_trashed: Boolean = false,
        is_spam: Boolean = false,
    ) = InboxItem(
        id = id,
        thread_token = "thread-$id",
        thread_message_count = 1,
        sender_name = "Example",
        sender_email = "sender@example.test",
        subject = "Subject",
        preview = "Preview",
        timestamp = "2026-12-01T08:00:00Z",
        is_read = false,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = is_trashed,
        is_archived = is_archived,
        is_spam = is_spam,
        labels = labels,
        category = category,
        raw_item = MailItem(id = id, item_type = item_type),
    )

    @Test
    fun `alias views offer the move only while categories are on`() {
        assertTrue(offers_category_move("inbox", true))
        assertTrue(offers_category_move("routing:alias-token", true))
        assertEquals(false, offers_category_move("routing:alias-token", false))
        assertEquals(false, offers_category_move("inbox", false))
        assertEquals(false, offers_category_move("sent", true))
        assertEquals(false, offers_category_move("trash", true))
    }

    @Test
    fun `only received inbox mail is eligible`() {
        val selection = category_move_selection(
            listOf(
                mail("inbox"),
                mail("sent", item_type = "sent"),
                mail("draft", item_type = "draft"),
                mail("archived", is_archived = true),
                mail("trashed", is_trashed = true),
                mail("spam", is_spam = true),
                mail("foldered", labels = listOf("folder-token")),
            ),
            tabs,
        )

        assertEquals(listOf("inbox"), selection.ids)
    }

    @Test
    fun `a shared category is marked and a mixed selection marks none`() {
        assertEquals(
            "social",
            category_move_selection(listOf(mail("a", "social"), mail("b", "social")), tabs).shared_category,
        )
        assertNull(category_move_selection(listOf(mail("a", "social"), mail("b", "updates")), tabs).shared_category)
    }

    @Test
    fun `uncategorized mail counts as primary`() {
        val selection = category_move_selection(listOf(mail("a", ""), mail("b", "primary")), tabs)

        assertEquals("primary", selection.shared_category)
    }

    @Test
    fun `ineligible mail does not change the shared category`() {
        val selection = category_move_selection(
            listOf(mail("a", "social"), mail("b", "updates", item_type = "sent")),
            tabs,
        )

        assertEquals(listOf("a"), selection.ids)
        assertEquals("social", selection.shared_category)
    }

    @Test
    fun `duplicate ids are written once`() {
        val selection = category_move_selection(listOf(mail("a"), mail("a")), tabs)

        assertEquals(listOf("a"), selection.ids)
    }

    @Test
    fun `an empty selection has nothing to move`() {
        val selection = category_move_selection(emptyList(), tabs)

        assertTrue(selection.ids.isEmpty())
        assertNull(selection.shared_category)
    }

    @Test
    fun `only categories in the enabled list are accepted`() {
        assertEquals("social", validated_category_pick("social", tabs))
        assertNull(validated_category_pick("travel", tabs))
        assertNull(validated_category_pick("", tabs))
        assertNull(validated_category_pick(" ", tabs))
        assertNull(validated_category_pick("social", emptyList()))
    }
}
