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

package org.astermail.android.subscriptions

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.astermail.android.api.subscriptions.MailingListSubscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionCacheEntriesTest {
    private val now = "2026-12-20T00:00:00Z"

    private fun parse(value: String): JsonObject = Json.parseToJsonElement(value).jsonObject

    private fun found(
        email: String = "news@shop.example",
        count: Int = 2,
        received: String = "2026-12-10T00:00:00Z",
    ) = DiscoveredSubscription(
        sender_email = email,
        sender_name = "Shop",
        domain = "shop.example",
        email_count = count,
        last_received = received,
        unsubscribe_link = "https://shop.example/u",
        list_unsubscribe_header = "<https://shop.example/u>",
        category = "newsletter",
    )

    private fun record(
        status: String = "active",
        has_header: Boolean = false,
    ) = MailingListSubscription(
        id = "s1",
        sender_email = "News@Shop.example",
        sender_name = "Shop",
        domain = "shop.example",
        email_count = 4,
        last_received = "2026-12-10T00:00:00Z",
        has_list_unsubscribe = has_header,
        category = "newsletter",
        status = status,
    )

    @Test
    fun a_scan_adds_senders_to_an_empty_cache() {
        val entry = cache_entries(with_scanned_senders(null, listOf(found()), is_full_scan = true)).single()
        assertEquals("news@shop.example", entry.sender_email)
        assertEquals(2, entry.email_count)
        assertEquals("<https://shop.example/u>", entry.list_unsubscribe_header)
        assertFalse(entry.is_unsubscribed)
    }

    @Test
    fun a_scan_keeps_the_status_and_unknown_fields() {
        val cache = parse(
            """{"subscriptions":[{"sender_email":"news@shop.example","last_received":"2026-12-01T00:00:00Z",
                "email_count":5,"status":"unsubscribed","extra":"kept"}],"last_scan_ts":"7","version":4}""",
        )
        val updated = with_scanned_senders(cache, listOf(found()), is_full_scan = true)
        val stored = updated["subscriptions"]!!.jsonArray.single().jsonObject
        assertEquals("unsubscribed", stored["status"]!!.jsonPrimitive.content)
        assertEquals("kept", stored["extra"]!!.jsonPrimitive.content)
        assertEquals("5", stored["email_count"]!!.jsonPrimitive.content)
        assertEquals("2026-12-10T00:00:00Z", stored["last_received"]!!.jsonPrimitive.content)
        assertEquals(cache["last_scan_ts"], updated["last_scan_ts"])
        assertEquals(cache["version"], updated["version"])
    }

    @Test
    fun a_partial_scan_adds_new_mail_to_the_count() {
        val cache = with_scanned_senders(null, listOf(found(count = 5, received = "2026-12-01T00:00:00Z")), true)
        assertEquals(7, cache_entries(with_scanned_senders(cache, listOf(found()), false)).single().email_count)
    }

    @Test
    fun a_scan_does_not_bring_back_a_deleted_sender() {
        val cache = parse(
            """{"subscriptions":[],"deleted":[{"sender_email":"news@shop.example","deleted_at":"2026-12-15T00:00:00Z"}]}""",
        )
        assertTrue(cache_entries(with_scanned_senders(cache, listOf(found()), true)).isEmpty())
        val newer = found(received = "2026-12-16T00:00:00Z")
        assertEquals(1, cache_entries(with_scanned_senders(cache, listOf(newer), true)).size)
    }

    @Test
    fun the_status_changes_both_ways() {
        val cache = with_scanned_senders(null, listOf(found()), true)
        val stopped = with_sender_status(cache, "News@Shop.example", true, null, now)!!
        assertTrue(cache_entries(stopped).single().is_unsubscribed)
        assertNull(with_sender_status(stopped, "news@shop.example", true, null, now))
        val active = with_sender_status(stopped, "news@shop.example", false, null, now)!!
        assertFalse(cache_entries(active).single().is_unsubscribed)
    }

    @Test
    fun server_records_move_with_their_status() {
        val moved = with_server_records(null, listOf(record(status = "unsubscribed")), { null }, now)
        assertEquals(setOf("news@shop.example"), moved.senders)
        val entry = cache_entries(moved.cache).single()
        assertTrue(entry.is_unsubscribed)
        assertEquals(4, entry.email_count)
    }

    @Test
    fun a_record_waits_until_its_unsubscribe_header_is_known() {
        val records = listOf(record(has_header = true))
        val waiting = with_server_records(null, records, { null }, now)
        assertTrue(waiting.senders.isEmpty())
        assertNull(waiting.cache)
        val moved = with_server_records(null, records, { "<https://shop.example/u>" }, now)
        assertEquals("<https://shop.example/u>", cache_entries(moved.cache).single().list_unsubscribe_header)
    }

    @Test
    fun the_list_shows_server_records_and_scanned_senders_once_each() {
        val entries = cache_entries(
            with_scanned_senders(null, listOf(found(), found(email = "other@shop.example")), true),
        )
        val merged = merge_subscription_list(listOf(record()), entries, emptyMap())
        assertEquals(setOf("s1", "scan:other@shop.example"), merged.map { it.id }.toSet())
        assertEquals(2, merged.size)
    }

    @Test
    fun scans_and_the_list_screen_send_no_senders_to_the_server() {
        val dir = File("src/main/kotlin/org/astermail/android/subscriptions")
        val files = dir.listFiles { file -> file.extension == "kt" }.orEmpty()
        assertTrue(files.isNotEmpty())
        for (file in files) {
            assertFalse(file.name, ".track_subscription(" in file.readText())
        }
    }
}
