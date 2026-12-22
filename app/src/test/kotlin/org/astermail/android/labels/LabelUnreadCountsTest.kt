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

package org.astermail.android.labels

import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.tags.TagCountItem
import org.junit.Assert.assertEquals
import org.junit.Test

class LabelUnreadCountsTest {

    private fun label(unread: Long?) = LabelItem(id = "l1", label_token = "l1", unread_count = unread)

    @Test
    fun only_reported_unread_counts_above_zero_are_kept() {
        val counts = unread_counts_by_tag(
            listOf(
                TagCountItem("work", count = 9, unread_count = 4),
                TagCountItem("read", count = 5, unread_count = 0),
                TagCountItem("older_server", count = 30),
            ),
        )
        assertEquals(mapOf("work" to 4), counts)
    }

    @Test
    fun a_tag_shows_its_count_only_while_the_setting_is_on() {
        val counts = mapOf("work" to 4)
        assertEquals(4, tag_unread_badge(true, counts, "work"))
        assertEquals(0, tag_unread_badge(false, counts, "work"))
        assertEquals(0, tag_unread_badge(true, counts, "missing"))
    }

    @Test
    fun folder_counts_follow_pending_changes_and_hide_while_locked() {
        assertEquals(3, folder_unread_badge(label(5), mapOf("l1" to -2), locked = false))
        assertEquals(0, folder_unread_badge(label(1), mapOf("l1" to -2), locked = false))
        assertEquals(0, folder_unread_badge(label(null), emptyMap(), locked = false))
        assertEquals(0, folder_unread_badge(label(5), emptyMap(), locked = true))
    }
}
