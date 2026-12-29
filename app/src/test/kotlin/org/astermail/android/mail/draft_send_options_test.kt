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

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class draft_send_options_test {
    private val web_draft = """{"subject":"a","message_expires_at":"2099-01-02T03:04:05.000Z","message_password":"correct horse","draft_options":{"force_pgp":true}}"""

    @Test
    fun web_send_options_round_trip() {
        val read = read_draft_send_options(JSONObject(web_draft))
        assertFalse(read.needs_review(0L))
        val written = JSONObject()
        read.resolved_with(read.message_expires_at, read.message_password).write_to(written)
        assertEquals("2099-01-02T03:04:05.000Z", written.getString("message_expires_at"))
        assertEquals("correct horse", written.getString("message_password"))
        assertTrue(written.getJSONObject("draft_options").getBoolean("force_pgp"))
    }

    @Test
    fun unresolved_or_unusable_options_need_review() {
        assertTrue(read_draft_send_options(JSONObject("""{"draft_options":{"unresolved":["password_missing"]}}""")).needs_review(0L))
        assertTrue(read_draft_send_options(JSONObject("""{"message_expires_at":"soon"}""")).needs_review(0L))
        assertTrue(read_draft_send_options(JSONObject("""{"message_password":7}""")).needs_review(0L))
        assertFalse(read_draft_send_options(JSONObject("""{"subject":"old"}""")).needs_review(0L))
    }

    @Test
    fun fields_this_app_does_not_know_survive_a_save() {
        val read = read_draft_send_options(JSONObject("""{"subject":"old","message":"body","later_field":{"a":1}}"""))
        val written = JSONObject().put("subject", "new")
        read.resolved_with(null, null).write_to(written)
        assertEquals(1, written.getJSONObject("later_field").getInt("a"))
        assertEquals("new", written.getString("subject"))
        assertFalse(written.has("message"))
    }

    @Test
    fun forced_pgp_survives_resolving() {
        val forced = DraftSendOptions().resolved_with(null, null, true)
        assertTrue(forced.forces_pgp())
        assertTrue(forced.resolved_with(null, "secret").forces_pgp())
        assertFalse(forced.resolved_with(null, null, false).forces_pgp())
    }
}
