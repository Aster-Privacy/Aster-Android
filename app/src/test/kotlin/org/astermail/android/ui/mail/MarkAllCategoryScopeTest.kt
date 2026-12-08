// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkAllCategoryScopeTest {
    private fun email(id: String, category: String, is_read: Boolean) = Email(
        id = id,
        sender_name = "Sender $id",
        sender_email = "$id@example.com",
        subject = "Subject $id",
        preview = "Preview $id",
        received_at = 0L,
        is_read = is_read,
        is_starred = false,
        has_attachment = false,
        category = category,
    )

    @Test
    fun a_category_tab_marks_only_its_loaded_rows_even_without_a_read_filter() {
        assertTrue(mark_all_uses_loaded_rows(filter_active = false, categories_enabled = true))
        assertTrue(mark_all_uses_loaded_rows(filter_active = true, categories_enabled = false))
        assertFalse(mark_all_uses_loaded_rows(filter_active = false, categories_enabled = false))
    }

    @Test
    fun loaded_ids_are_limited_to_the_shown_category_rows() {
        val emails = listOf(
            email("news_unread", category = "newsletters", is_read = false),
            email("primary_unread", category = "primary", is_read = false),
            email("news_read", category = "newsletters", is_read = true),
        )
        val shown = setOf("news_unread", "news_read")

        assertEquals(
            listOf("news_unread"),
            mark_all_loaded_ids(emails, shown, grouping_enabled = false, target_read = true),
        )
        assertEquals(
            listOf("news_read"),
            mark_all_loaded_ids(emails, shown, grouping_enabled = false, target_read = false),
        )
    }
}
