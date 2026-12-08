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

package org.astermail.android.notifications

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadElsewherePushTest {

    private fun payload(vararg ids: String): JSONObject = JSONObject()
        .put("type", MAIL_READ_PUSH_TYPE)
        .put("item_ids", JSONArray(ids.toList()))

    @Test
    fun read_push_type_matches_backend() {
        assertEquals("mail_read", MAIL_READ_PUSH_TYPE)
    }

    @Test
    fun item_ids_are_parsed_in_order() {
        val ids = read_elsewhere_item_ids(payload("a1", "b2", "c3"))
        assertEquals(listOf("a1", "b2", "c3"), ids)
    }

    @Test
    fun invalid_and_duplicate_ids_are_dropped() {
        val ids = read_elsewhere_item_ids(payload("a1", "../etc", "", "a1", "b2"))
        assertEquals(listOf("a1", "b2"), ids)
    }

    @Test
    fun missing_item_ids_yields_empty_list() {
        assertTrue(read_elsewhere_item_ids(JSONObject().put("type", MAIL_READ_PUSH_TYPE)).isEmpty())
    }

    @Test
    fun item_ids_are_capped() {
        val many = (0 until MAX_READ_PUSH_ITEM_IDS + 50).map { "id$it" }.toTypedArray()
        assertEquals(MAX_READ_PUSH_ITEM_IDS, read_elsewhere_item_ids(payload(*many)).size)
    }

    @Test
    fun only_shown_notifications_are_targeted() {
        val shown = mapOf("a1" to 2001, "b2" to 2002, "c3" to 2003)
        val targets = read_elsewhere_notification_ids(listOf("b2", "zz", "c3"), shown)
        assertEquals(setOf(2002, 2003), targets)
    }

    @Test
    fun nothing_targeted_when_none_shown() {
        assertTrue(read_elsewhere_notification_ids(listOf("a1"), emptyMap()).isEmpty())
    }
}
