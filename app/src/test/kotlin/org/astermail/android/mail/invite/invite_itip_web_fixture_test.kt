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

import java.time.ZoneId
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class invite_itip_web_fixture_test {
    private val zone: ZoneId = ZoneId.of("America/New_York")

    private fun fixtures(): List<JsonObject> {
        val stream = javaClass.classLoader?.getResourceAsStream("itip_web_fixtures.json")
        assertNotNull(stream)
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        return Json.parseToJsonElement(text).jsonArray.map { it.jsonObject }
    }

    private fun JsonObject.text(key: String): String? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull

    private fun party(value: JsonElement?): itip_party {
        val obj = value?.jsonObject ?: JsonObject(emptyMap())
        return itip_party(obj.text("email") ?: "", obj.text("display_name"))
    }

    private fun event(obj: JsonObject): itip_event {
        val recurrence = obj["recurrence"]?.takeIf { it !is JsonNull }?.let {
            calendar_json.decodeFromJsonElement(recurrence_rule.serializer(), it)
        }
        val attendees = calendar_json.decodeFromJsonElement(
            ListSerializer(calendar_attendee.serializer()),
            obj["attendees"] ?: JsonNull,
        )
        return itip_event(
            id = obj.text("id") ?: "",
            title = obj.text("title") ?: "",
            description = obj.text("description") ?: "",
            location = obj.text("location") ?: "",
            starts_at = obj.text("starts_at") ?: "",
            ends_at = obj.text("ends_at") ?: "",
            is_all_day = obj["is_all_day"]?.jsonPrimitive?.booleanOrNull ?: false,
            status = obj.text("status") ?: event_status.confirmed,
            availability = obj.text("availability") ?: event_availability.busy,
            visibility = obj.text("visibility") ?: event_visibility.default,
            conference_url = obj.text("conference_url") ?: "",
            reminder_minutes = obj["reminder_minutes"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull,
            attendees = attendees,
            recurrence = recurrence,
            recurrence_exceptions = obj["recurrence_exceptions"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
            uid = obj.text("uid"),
            recurrence_id = obj.text("recurrence_id"),
        )
    }

    private fun build(fixture: JsonObject): String? {
        val generated_at = itip_iso(fixture["generated_at_ms"]?.jsonPrimitive?.longOrNull ?: 0L)
        val event = event(fixture["event"]?.jsonObject ?: JsonObject(emptyMap()))
        val organizer = party(fixture["organizer"])
        val sequence = fixture["sequence"]?.jsonPrimitive?.intOrNull ?: 0
        return when (fixture.text("kind")) {
            "reply" -> build_itip_reply(
                event,
                organizer,
                party(fixture["attendee"]),
                fixture.text("response") ?: "",
                sequence,
                generated_at,
                zone,
            )
            "request" -> build_itip_request(event, organizer, sequence, generated_at, local_zone = zone)
            "cancel" -> build_itip_cancel(event, organizer, sequence, generated_at, local_zone = zone)
            else -> null
        }
    }

    @Test
    fun every_builder_matches_the_web_output_byte_for_byte() {
        val all = fixtures()
        assertEquals(20, all.size)
        for (fixture in all) {
            assertEquals(fixture.text("name"), fixture.text("ics"), build(fixture))
        }
    }

    @Test
    fun built_replies_parse_back_with_the_chosen_partstat() {
        for (fixture in fixtures().filter { it.text("kind") == "reply" }) {
            val ics = build(fixture) ?: ""
            val parsed = parse_itip_message(ics, zone)
            assertNotNull(fixture.text("name"), parsed)
            parsed ?: continue
            assertEquals(itip_method.reply, parsed.method)
            assertEquals(1, parsed.attendees.size)
            assertEquals(fixture.text("response"), parsed.attendees[0].response)
            assertEquals("boss@example.org", parsed.organizer?.email)
            assertEquals(fixture["event"]?.jsonObject?.text("recurrence_id"), parsed.recurrence_id)
        }
    }

    @Test
    fun web_requests_and_cancels_parse_into_messages() {
        for (fixture in fixtures().filter { it.text("kind") != "reply" }) {
            val parsed = parse_itip_message(fixture.text("ics"), zone)
            assertNotNull(fixture.text("name"), parsed)
            parsed ?: continue
            val expected = if (fixture.text("kind") == "request") itip_method.request else itip_method.cancel
            assertEquals(expected, parsed.method)
            assertEquals("uid-1@astermail.org", parsed.uid)
            assertEquals(fixture["sequence"]?.jsonPrimitive?.intOrNull, parsed.sequence)
            assertEquals(fixture["event"]?.jsonObject?.text("starts_at"), parsed.event.starts_at)
            assertTrue(parsed.attendees.isNotEmpty())
        }
    }

    @Test
    fun weekly_zoned_request_keeps_its_rule_and_exception() {
        val fixture = fixtures().first { it.text("name") == "weekly_zoned_request" }
        val parsed = parse_itip_message(fixture.text("ics"), zone)
        val rule = parsed?.event?.recurrence
        assertEquals(recurrence_frequency.weekly, rule?.frequency)
        assertEquals(2, rule?.interval)
        assertEquals(listOf(1, 3), rule?.by_weekday)
        assertEquals(10, rule?.count)
        assertEquals(listOf("2026-12-24T15:00:00.000Z"), parsed?.event?.recurrence_exceptions)
    }
}
