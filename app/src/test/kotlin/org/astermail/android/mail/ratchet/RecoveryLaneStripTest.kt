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

package org.astermail.android.mail.ratchet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryLaneStripTest {

    private fun envelope(type: String, with_lane: Boolean): String {
        val recovery = if (with_lane) ""","recovery":{"v":2,"epk":"AA","rid":"BB"}""" else ""
        return """{"type":"$type","sender_identity_key":"SIK","recipients":{"r1":{"header":"H"$recovery},"r2":{"header":"H2"}}}"""
    }

    private fun stored(body: String, extra: String = "plain"): JsonObject =
        JsonObject(mapOf("subject" to JsonPrimitive(extra), "body" to JsonPrimitive(body)))

    @Test
    fun `recovery lanes are removed from every recipient`() {
        val stripped = RecoveryLaneStrip.without_recovery_lanes(stored(envelope("double_ratchet_v2", true)))!!
        val body = Json.parseToJsonElement(stripped["body"]!!.jsonPrimitive.content).jsonObject
        val recipients = body["recipients"]!!.jsonObject
        assertFalse(recipients["r1"]!!.jsonObject.containsKey("recovery"))
        assertEquals("H", recipients["r1"]!!.jsonObject["header"]!!.jsonPrimitive.content)
        assertEquals("SIK", body["sender_identity_key"]!!.jsonPrimitive.content)
        assertEquals("plain", stripped["subject"]!!.jsonPrimitive.content)
    }

    @Test
    fun `version one envelopes are stripped too`() {
        assertTrue(RecoveryLaneStrip.without_recovery_lanes(stored(envelope("double_ratchet_v1", true))) != null)
    }

    @Test
    fun `nothing changes without a lane`() {
        assertNull(RecoveryLaneStrip.without_recovery_lanes(stored(envelope("double_ratchet_v2", false))))
    }

    @Test
    fun `other envelope types are left alone`() {
        assertNull(RecoveryLaneStrip.without_recovery_lanes(stored(envelope("pgp", true))))
    }

    @Test
    fun `a field that is not json is left alone`() {
        assertNull(RecoveryLaneStrip.without_recovery_lanes(stored("{not json")))
    }
}
