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


package org.astermail.android.mail.invite

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class invite_storage_test {
    private class memory_storage : invite_answer_storage {
        val map = HashMap<String, String>()
        override fun get(key: String): String? = map[key]
        override fun set(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun keys(): Set<String> = map.keys.toSet()
    }

    @Test
    fun format_and_revision_floors_survive_reopening() {
        val storage = org.astermail.android.storage.InMemoryPrefs()
        val first = invite_calendar_ledger(storage)
        first.record("event", calendar_format_v3)
        first.observe_revision("event", 6L)
        val second = invite_calendar_ledger(storage)
        second.record("event", 2)
        second.observe_revision("event", 1L)
        assertTrue(second.rejects("event", 2))
        assertFalse(second.rejects("other", 2))
        assertEquals(6L, second.known_revision("event"))
    }

    @Test
    fun answers_are_keyed_by_account_uid_and_occurrence() {
        val storage = memory_storage()
        val answers = invite_answers(storage) { 10L }
        val series = invite_answer_target("acct", "uid-1", null)
        val instance = invite_answer_target("acct", "uid-1", "2026-12-17T15:00:00.000Z")
        answers.write(series, attendee_response.accepted, 2)
        assertEquals(invite_answer(attendee_response.accepted, 2, 10L), answers.read(series))
        assertNull(answers.read(instance))
        assertNull(answers.read(invite_answer_target("other", "uid-1", null)))
        assertTrue(answer_is_current(answers.read(series), attendee_response.accepted, 2))
        assertFalse(answer_is_current(answers.read(series), attendee_response.accepted, 3))
        answers.forget(series)
        assertNull(answers.read(series))
        answers.write(invite_answer_target("acct", null, null), attendee_response.accepted, 0)
        assertTrue(storage.map.isEmpty())
    }

    @Test
    fun corrupt_answers_are_ignored_and_the_store_is_capped() {
        assertNull(parse_invite_answer("{"))
        assertNull(parse_invite_answer("{\"response\":\"maybe\",\"sequence\":1,\"at\":1}"))
        assertNull(parse_invite_answer("{\"response\":\"accepted\",\"at\":1}"))
        val storage = memory_storage()
        var clock = 0L
        val answers = invite_answers(storage) { clock++ }
        repeat(max_invite_answers + 20) {
            answers.write(invite_answer_target("acct", "uid-$it", null), attendee_response.accepted, 0)
        }
        assertEquals(max_invite_answers, storage.map.size)
        assertNotNull(answers.read(invite_answer_target("acct", "uid-${max_invite_answers + 19}", null)))
        assertNull(answers.read(invite_answer_target("acct", "uid-0", null)))
    }

    @Test
    fun event_blob_round_trips_in_the_web_schema() {
        val blob = invite_test_data.stored(responded_at = "2026-12-08T09:00:00.000Z").blob.copy(
            recurrence = recurrence_rule(recurrence_frequency.weekly, 2, listOf(1, 3), count = 10, time_zone = "America/New_York"),
            recurrence_exceptions = listOf("2026-12-24T15:00:00.000Z"),
        )
        val json = encode_event_blob(blob)
        assertEquals(blob, decode_event_blob(json))
        val keys = Json.parseToJsonElement(json).jsonObject
        for (key in listOf("title", "starts_at", "ends_at", "attendees", "uid", "sequence", "organizer_email", "recurrence_exceptions")) {
            assertTrue(key, key in keys)
        }
        assertFalse("reminders" in keys)
        val needs_action = keys["attendees"].toString()
        assertTrue(needs_action.contains("\"response\":\"needs_action\""))
        val web = "{\"title\":\"T\",\"starts_at\":\"2026-12-10T15:00:00.000Z\",\"ends_at\":\"2026-12-10T16:00:00.000Z\"," +
            "\"attendees\":[{\"email\":\"a@b.c\",\"response\":\"tentative\",\"is_organizer\":false}],\"unknown_field\":1}"
        assertEquals(attendee_response.tentative, decode_event_blob(web).attendees.single().response)
    }

    @Test
    fun encrypted_blob_round_trips_and_is_bound_to_its_record() {
        val key = derive_calendar_key("identity-key")
        val keys = calendar_keys(key, listOf(key), key)
        val json = encode_event_blob(invite_test_data.stored().blob)
        val binding = calendar_binding("cal-1", "evt-1")
        val payload = keys.encrypt(json, binding)
        assertTrue(is_v2_blob(payload.encrypted_blob))
        assertEquals(json, keys.decrypt(payload.encrypted_blob, payload.blob_nonce, binding))
        assertThrows(Exception::class.java) {
            keys.decrypt(payload.encrypted_blob, payload.blob_nonce, calendar_binding("cal-1", "evt-2"))
        }
        val nonce = ByteArray(calendar_nonce_size) { it.toByte() }
        val fixed = encrypt_calendar_payload_v2(key, json, binding, nonce)
        assertArrayEquals(nonce, java.util.Base64.getDecoder().decode(fixed.blob_nonce))
    }

    @Test
    fun malformed_calendar_text_is_rejected() {
        assertNull(parse_itip_message("BEGIN:VCALENDAR\r\nMETHOD:REQUEST\r\nEND:VCALENDAR"))
        assertNull(parse_itip_message("garbage"))
        assertNull(parse_itip_message(null))
    }

    @Test
    fun itip_attachments_are_recognized() {
        assertFalse(is_itip_attachment("invite.ics", "application/octet-stream"))
        assertTrue(is_itip_attachment(null, "text/calendar; method=REQUEST"))
        assertTrue(is_itip_attachment("x", "application/ics"))
        assertFalse(is_itip_attachment("photo.png", "image/png"))
        assertEquals("text/calendar; method=REPLY", itip_mime_type(itip_method.reply))
    }

    @Test
    fun meeting_links_only_accept_http() {
        assertEquals("https://meet.example.org/abc", find_meeting_link("", "Join at https://meet.example.org/abc.", null))
        assertNull(find_meeting_link("javascript:alert(1)", "file:///etc/passwd", null))
    }

    @Test
    fun identity_lists_primary_first_and_skips_unusable_addresses() {
        val identity = build_invite_identity(
            " Me@Astermail.org ",
            "Me",
            listOf(
                invite_identity_address("alias@astermail.org", invite_sender_type.alias, true, "h1", " "),
                invite_identity_address("@mydomain.org", invite_sender_type.domain, true, null, null),
                invite_identity_address("broken", invite_sender_type.alias, true, null, null),
            ),
            listOf("mydomain.org"),
            true,
        )
        assertEquals("me@astermail.org", identity.self_email)
        assertEquals(listOf("me@astermail.org", "alias@astermail.org"), identity.options.map { it.email })
        assertEquals(invite_sender_type.primary, identity.options[0].type)
        assertNull(identity.options[1].display_name)
        assertTrue(identity.own.is_own("alias@astermail.org", identity.self_email))
        assertTrue(identity.own.is_own("x@mydomain.org", identity.self_email))
        assertFalse(identity.own.is_own("x@other.org", identity.self_email))
    }
}
