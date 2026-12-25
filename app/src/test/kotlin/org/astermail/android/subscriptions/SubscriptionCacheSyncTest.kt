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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.astermail.android.api.ApiError
import org.astermail.android.api.subscriptions.DeleteSubscriptionsRequest
import org.astermail.android.api.subscriptions.DeleteSubscriptionsResult
import org.astermail.android.api.subscriptions.EncryptedSubscriptionCache
import org.astermail.android.api.subscriptions.MailingListSubscription
import org.astermail.android.api.subscriptions.SaveEncryptedSubscriptionCacheRequest
import org.astermail.android.api.subscriptions.SaveEncryptedSubscriptionCacheResult
import org.astermail.android.api.subscriptions.SubscriptionsApi
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionCacheSyncTest {
    private val web_identity_key = "web-identity-key"
    private val web_ciphertext =
        "mTzHL2WgKkzRWu66haSVWxZ31xnYCU+0osQAe4WicMKh6xN4pX6Kpi5NjhlmVHXN50LvbQYDCc3Qo/7TMsy/+/IsIvHVMGlKavgotCChg7/6Au" +
            "cXn+g9O7zBp5tirVs93sFK8yliVHgoLSX9LghAceEL9lpWQzieKLIeu6MAh/eqGNn2ADrKPbnewYCeWT7vMpziF3zMYU612xB64ulZJD9oh+V" +
            "wvFu67MOYrzBRWrA3f3LiIQeroysk5CCPxUgBdFl3ON43of6c+j63jleWQojw3u1H9Xgx2mApAfhvSyZ12F/ZDpUmC7An3NXAg6AGQd2T/D5j" +
            "75X6Z7J0j58JIh0Y/QLaMb45TwOrOeYqWRfoRqbjj7Pd0xrpSFw="
    private val web_nonce = "AQIDBAUGBwgJCgsM"

    private fun parse(value: String): JsonObject = Json.parseToJsonElement(value).jsonObject

    private fun senders(cache: JsonObject): List<String> =
        (cache["subscriptions"] as JsonArray).map { it.jsonObject["sender_email"]!!.jsonPrimitive.content }

    @Test
    fun merge_keeps_the_latest_deletion_and_normalizes_senders() {
        val merged = merge_tombstones(
            mapOf("News@Shop.example " to "2026-11-01T10:00:00.000Z"),
            mapOf("news@shop.example" to "2026-11-02T10:00:00.000Z", "broken" to "2026-11-02T10:00:00.000Z"),
            mapOf("other@shop.example" to "not a date"),
        )
        assertEquals(mapOf("news@shop.example" to "2026-11-02T10:00:00.000Z"), merged)
    }

    @Test
    fun merge_caps_the_list_and_keeps_the_newest() {
        val merged = merge_tombstones(
            mapOf(
                "a@x.example" to "2026-11-01T00:00:00Z",
                "b@x.example" to "2026-11-03T00:00:00Z",
                "c@x.example" to "2026-11-02T00:00:00Z",
            ),
            max_entries = 2,
        )
        assertEquals(listOf("b@x.example", "c@x.example"), merged.keys.toList())
    }

    @Test
    fun apply_hides_deleted_senders_and_keeps_every_other_field() {
        val cache = parse(
            """{"subscriptions":[
                {"sender_email":"news@shop.example","last_received":"2026-11-01T10:00:00.000Z","status":"active"},
                {"sender_email":"keep@shop.example","last_received":"2026-11-01T10:00:00.000Z"}
            ],"last_scan_ts":42,"scan_progress":{"cursor":"abc"},"version":4}""",
        )
        val updated = apply_tombstones_to_cache(cache, mapOf("news@shop.example" to "2026-11-02T00:00:00.000Z"))
        assertEquals(listOf("keep@shop.example"), senders(updated))
        assertEquals(cache["last_scan_ts"], updated["last_scan_ts"])
        assertEquals(cache["scan_progress"], updated["scan_progress"])
        assertEquals(cache["version"], updated["version"])
        val deleted = updated["deleted"]!!.jsonArray.single().jsonObject
        assertEquals("news@shop.example", deleted["sender_email"]!!.jsonPrimitive.content)
        assertEquals("2026-11-02T00:00:00.000Z", deleted["deleted_at"]!!.jsonPrimitive.content)
        assertTrue(cache_needs_upload(cache, updated))
    }

    @Test
    fun apply_keeps_a_sender_with_mail_newer_than_the_deletion() {
        val cache = parse(
            """{"subscriptions":[{"sender_email":"news@shop.example","last_received":"2026-11-05T10:00:00.000Z"}],
               "deleted":[{"sender_email":"news@shop.example","deleted_at":"2026-11-02T00:00:00.000Z"}]}""",
        )
        val updated = apply_tombstones_to_cache(cache, emptyMap())
        assertEquals(listOf("news@shop.example"), senders(updated))
        assertFalse(cache_needs_upload(cache, updated))
    }

    @Test
    fun reads_tombstones_written_by_web() {
        val cache = parse(
            """{"subscriptions":[],"deleted":[
                {"sender_email":"promo@web.example","deleted_at":"2026-11-17T09:30:00.000Z"},
                {"sender_email":"bad"},
                {"deleted_at":"2026-11-17T09:30:00.000Z"}
            ]}""",
        )
        assertEquals(mapOf("promo@web.example" to "2026-11-17T09:30:00.000Z"), cache_tombstones(cache))
    }

    @Test
    fun opens_a_cache_encrypted_by_web() {
        val plaintext = open_subscription_cache(web_ciphertext, web_nonce, listOf(web_identity_key), emptyList())
        assertNotNull(plaintext)
        val cache = parse(String(plaintext!!, Charsets.UTF_8))
        assertEquals(listOf("news@shop.example"), senders(cache))
        assertEquals(mapOf("promo@web.example" to "2026-11-17T09:30:00.000Z"), cache_tombstones(cache))
    }

    @Test
    fun opens_with_a_previous_key_or_a_context_key_and_rejects_a_wrong_key() {
        assertNotNull(open_subscription_cache(web_ciphertext, web_nonce, listOf("new-key", web_identity_key), emptyList()))
        val context_key = derive_subscriptions_key(web_identity_key)
        val kek = java.util.Base64.getEncoder().encodeToString(context_key)
        assertNotNull(open_subscription_cache(web_ciphertext, web_nonce, listOf("new-key"), listOf(kek)))
        assertNull(open_subscription_cache(web_ciphertext, web_nonce, listOf("new-key"), emptyList()))
    }

    @Test
    fun sealed_cache_round_trips_with_the_identity_key() {
        val payload = """{"subscriptions":[]}""".toByteArray(Charsets.UTF_8)
        val (sealed, nonce) = seal_subscription_cache(payload.copyOf(), "android-identity-key")
        val opened = open_subscription_cache(sealed, nonce, listOf("android-identity-key"), emptyList())
        assertArrayEquals(payload, opened)
    }

    @Test
    fun sync_merges_both_directions_and_uploads_the_android_deletion() = runTest {
        val api = mockk<SubscriptionsApi>()
        val keys = mockk<SessionKeyStore>()
        val store = mockk<DeletedSubscriptionsStore>(relaxed = true)
        every { keys.get_identity_key() } returns web_identity_key
        every { keys.get_previous_keys() } returns null
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.public_constants_retired() } returns false
        every { store.tombstones() } returns mapOf("news@shop.example" to "2026-11-18T08:00:00.000Z")
        coEvery { api.get_encrypted_cache() } returns EncryptedSubscriptionCache(web_ciphertext, web_nonce)
        val saved = slot<SaveEncryptedSubscriptionCacheRequest>()
        coEvery { api.save_encrypted_cache(capture(saved)) } returns SaveEncryptedSubscriptionCacheResult(true)

        val result = SubscriptionCacheSync(api, keys, store).sync_tombstones()

        val expected = mapOf(
            "news@shop.example" to "2026-11-18T08:00:00.000Z",
            "promo@web.example" to "2026-11-17T09:30:00.000Z",
        )
        assertEquals(expected, result)
        verify { store.replace_all(expected) }
        val uploaded = open_subscription_cache(
            saved.captured.encrypted_subscriptions,
            saved.captured.subscriptions_nonce,
            listOf(web_identity_key),
            emptyList(),
        )
        val cache = parse(String(uploaded!!, Charsets.UTF_8))
        assertEquals(emptyList<String>(), senders(cache))
        assertEquals(expected, cache_tombstones(cache))
        assertEquals(4, cache["version"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun sync_does_not_upload_when_nothing_changed() = runTest {
        val api = mockk<SubscriptionsApi>()
        val keys = mockk<SessionKeyStore>()
        val store = mockk<DeletedSubscriptionsStore>(relaxed = true)
        every { keys.get_identity_key() } returns web_identity_key
        every { keys.get_previous_keys() } returns null
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.public_constants_retired() } returns false
        every { store.tombstones() } returns mapOf("promo@web.example" to "2026-11-17T09:30:00.000Z")
        coEvery { api.get_encrypted_cache() } returns EncryptedSubscriptionCache(web_ciphertext, web_nonce)

        SubscriptionCacheSync(api, keys, store).sync_tombstones()

        coVerify(exactly = 0) { api.save_encrypted_cache(any()) }
        verify(exactly = 0) { store.replace_all(any()) }
    }

    @Test
    fun a_placeholder_sealed_cache_stays_closed_once_constants_are_retired() {
        val payload = """{"version":4,"subscriptions":[],"deleted":[]}""".toByteArray(Charsets.UTF_8)
        for (placeholder in listOf("undefined", "null", "Undefined")) {
            val (sealed, nonce) = seal_with(derive_subscriptions_key(placeholder), payload)
            val before = open_subscription_cache_noting(sealed, nonce, listOf("real-key", placeholder), emptyList(), false)
            assertNotNull(before)
            assertTrue(before!!.under_constant)
            assertNull(open_subscription_cache(sealed, nonce, listOf("real-key", placeholder), emptyList(), true))
        }
        for (placeholder in listOf("undefined", "null")) {
            val (sealed, nonce) = seal_with(derive_subscriptions_key(placeholder), payload)
            val public_kek = java.util.Base64.getEncoder().encodeToString(derive_subscriptions_key(placeholder))
            assertNotNull(open_subscription_cache(sealed, nonce, listOf("real-key"), listOf(public_kek), false))
            assertNull(open_subscription_cache(sealed, nonce, listOf("real-key"), listOf(public_kek), true))
        }
    }

    @Test
    fun a_placeholder_identity_key_never_seals_the_cache() = runTest {
        val api = mockk<SubscriptionsApi>()
        val keys = mockk<SessionKeyStore>()
        val store = mockk<DeletedSubscriptionsStore>(relaxed = true)
        val local = mapOf("news@shop.example" to "2026-11-18T08:00:00.000Z")
        every { keys.get_identity_key() } returns "undefined"
        every { keys.get_previous_keys() } returns null
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.public_constants_retired() } returns false
        every { keys.note_public_constant_use() } returns Unit
        every { store.tombstones() } returns local
        val (sealed, nonce) = seal_with(
            derive_subscriptions_key("undefined"),
            """{"version":4,"subscriptions":[],"deleted":[]}""".toByteArray(Charsets.UTF_8),
        )
        coEvery { api.get_encrypted_cache() } returns EncryptedSubscriptionCache(sealed, nonce)
        coEvery { api.save_encrypted_cache(any()) } returns SaveEncryptedSubscriptionCacheResult(true)

        assertEquals(local, SubscriptionCacheSync(api, keys, store).sync_tombstones())

        coVerify(exactly = 0) { api.save_encrypted_cache(any()) }
    }

    @Test
    fun a_cache_sealed_under_a_placeholder_is_resealed_under_the_identity_key() = runTest {
        val api = mockk<SubscriptionsApi>()
        val keys = mockk<SessionKeyStore>()
        val store = mockk<DeletedSubscriptionsStore>(relaxed = true)
        val tombstones = mapOf("promo@web.example" to "2026-11-17T09:30:00.000Z")
        val cache = """{"version":4,"subscriptions":[],"deleted":[{"sender_email":"promo@web.example","deleted_at":"2026-11-17T09:30:00.000Z"}]}"""
        val (sealed, nonce) = seal_with(derive_subscriptions_key("undefined"), cache.toByteArray(Charsets.UTF_8))
        every { keys.get_identity_key() } returns web_identity_key
        every { keys.get_previous_keys() } returns listOf("undefined")
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.public_constants_retired() } returns false
        every { keys.note_public_constant_use() } returns Unit
        every { store.tombstones() } returns tombstones
        coEvery { api.get_encrypted_cache() } returns EncryptedSubscriptionCache(sealed, nonce)
        val saved = slot<SaveEncryptedSubscriptionCacheRequest>()
        coEvery { api.save_encrypted_cache(capture(saved)) } returns SaveEncryptedSubscriptionCacheResult(true)

        assertEquals(tombstones, SubscriptionCacheSync(api, keys, store).sync_tombstones())

        verify { keys.note_public_constant_use() }
        val resealed = open_subscription_cache_noting(
            saved.captured.encrypted_subscriptions,
            saved.captured.subscriptions_nonce,
            listOf(web_identity_key),
            emptyList(),
            true,
        )
        assertNotNull(resealed)
        assertFalse(resealed!!.under_constant)
    }

    @Test
    fun a_placeholder_identity_key_still_merges_server_tombstones_before_retirement() = runTest {
        val api = mockk<SubscriptionsApi>()
        val keys = mockk<SessionKeyStore>()
        val store = mockk<DeletedSubscriptionsStore>(relaxed = true)
        every { keys.get_identity_key() } returns "undefined"
        every { keys.get_previous_keys() } returns listOf(web_identity_key)
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.public_constants_retired() } returns false
        every { keys.note_public_constant_use() } returns Unit
        every { store.tombstones() } returns mapOf("news@shop.example" to "2026-11-18T08:00:00.000Z")
        coEvery { api.get_encrypted_cache() } returns EncryptedSubscriptionCache(web_ciphertext, web_nonce)
        coEvery { api.save_encrypted_cache(any()) } returns SaveEncryptedSubscriptionCacheResult(true)

        val result = SubscriptionCacheSync(api, keys, store).sync_tombstones()

        val expected = mapOf(
            "news@shop.example" to "2026-11-18T08:00:00.000Z",
            "promo@web.example" to "2026-11-17T09:30:00.000Z",
        )
        assertEquals(expected, result)
        verify { store.replace_all(expected) }
        coVerify(exactly = 0) { api.save_encrypted_cache(any()) }
    }

    @Test
    fun a_placeholder_identity_key_reads_nothing_once_constants_are_retired() = runTest {
        val api = mockk<SubscriptionsApi>()
        val keys = mockk<SessionKeyStore>()
        val store = mockk<DeletedSubscriptionsStore>(relaxed = true)
        val local = mapOf("news@shop.example" to "2026-11-18T08:00:00.000Z")
        every { keys.get_identity_key() } returns "undefined"
        every { keys.get_previous_keys() } returns listOf(web_identity_key)
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.public_constants_retired() } returns true
        every { store.tombstones() } returns local
        coEvery { api.get_encrypted_cache() } returns EncryptedSubscriptionCache(web_ciphertext, web_nonce)

        assertEquals(local, SubscriptionCacheSync(api, keys, store).sync_tombstones())

        coVerify(exactly = 0) { api.get_encrypted_cache() }
        verify(exactly = 0) { store.replace_all(any()) }
    }

    private fun seal_with(key: ByteArray, payload: ByteArray): Pair<String, String> {
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val ciphertext = org.astermail.android.crypto.AesGcm.encrypt(key, nonce, payload)
        val encoder = java.util.Base64.getEncoder()
        return encoder.encodeToString(ciphertext) to encoder.encodeToString(nonce)
    }

    @Test
    fun sync_keeps_local_deletions_when_no_cache_exists_or_the_server_fails() = runTest {
        val api = mockk<SubscriptionsApi>()
        val keys = mockk<SessionKeyStore>()
        val store = mockk<DeletedSubscriptionsStore>(relaxed = true)
        val local = mapOf("news@shop.example" to "2026-11-18T08:00:00.000Z")
        every { keys.get_identity_key() } returns web_identity_key
        every { store.tombstones() } returns local
        coEvery { api.get_encrypted_cache() } returns EncryptedSubscriptionCache()
        assertEquals(local, SubscriptionCacheSync(api, keys, store).sync_tombstones())
        coEvery { api.get_encrypted_cache() } throws IllegalStateException("offline")
        assertEquals(local, SubscriptionCacheSync(api, keys, store).sync_tombstones())
        coVerify(exactly = 0) { api.save_encrypted_cache(any()) }
    }

    private val scanned = DiscoveredSubscription(
        sender_email = "scan@shop.example",
        sender_name = "Shop",
        domain = "shop.example",
        email_count = 3,
        last_received = "2026-12-10T00:00:00Z",
        unsubscribe_link = "https://shop.example/u",
        list_unsubscribe_header = null,
        category = "newsletter",
    )
    private val server_record = MailingListSubscription(
        id = "s1",
        sender_email = "server@shop.example",
        last_received = "2026-12-10T00:00:00Z",
    )

    private fun readable_keys(identity_key: String = web_identity_key): SessionKeyStore {
        val keys = mockk<SessionKeyStore>()
        every { keys.get_identity_key() } returns identity_key
        every { keys.get_previous_keys() } returns null
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.public_constants_retired() } returns false
        return keys
    }

    private fun empty_deletions(): DeletedSubscriptionsStore {
        val store = mockk<DeletedSubscriptionsStore>(relaxed = true)
        every { store.tombstones() } returns emptyMap()
        return store
    }

    private fun sealed_cache(value: String): EncryptedSubscriptionCache {
        val (cipher, nonce) = seal_subscription_cache(value.toByteArray(), web_identity_key)
        return EncryptedSubscriptionCache(cipher, nonce)
    }

    private fun opened_senders(request: SaveEncryptedSubscriptionCacheRequest): List<String> {
        val plaintext = open_subscription_cache(
            request.encrypted_subscriptions,
            request.subscriptions_nonce,
            listOf(web_identity_key),
            emptyList(),
        )
        return senders(parse(String(plaintext!!)))
    }

    @Test
    fun scan_results_are_saved_only_in_the_encrypted_cache() = runTest {
        val api = mockk<SubscriptionsApi>()
        val remote = sealed_cache("""{"subscriptions":[{"sender_email":"keep@shop.example"}]}""")
        val saved = slot<SaveEncryptedSubscriptionCacheRequest>()
        coEvery { api.get_encrypted_cache() } returns remote
        coEvery { api.save_encrypted_cache(capture(saved)) } returns SaveEncryptedSubscriptionCacheResult(true)
        val result = SubscriptionCacheSync(api, readable_keys(), empty_deletions())
            .store_scan_results(listOf(scanned), is_full_scan = true)
        assertEquals(SubscriptionCacheSave.saved, result.save)
        assertEquals(setOf("scan@shop.example"), result.new_senders)
        assertEquals(listOf("keep@shop.example", "scan@shop.example"), opened_senders(saved.captured))
        assertEquals(remote.subscriptions_nonce, saved.captured.expected_nonce)
        coVerify(exactly = 0) { api.track_subscription(any()) }
    }

    @Test
    fun a_newer_copy_from_another_device_is_merged() = runTest {
        val api = mockk<SubscriptionsApi>()
        val requests = mutableListOf<SaveEncryptedSubscriptionCacheRequest>()
        coEvery { api.get_encrypted_cache() } returnsMany listOf(
            sealed_cache("""{"subscriptions":[]}"""),
            sealed_cache("""{"subscriptions":[{"sender_email":"late@shop.example"}]}"""),
        )
        coEvery { api.save_encrypted_cache(capture(requests)) } throws ApiError.Conflict("changed") andThen
            SaveEncryptedSubscriptionCacheResult(true)
        val result = SubscriptionCacheSync(api, readable_keys(), empty_deletions())
            .store_scan_results(listOf(scanned), is_full_scan = true)
        assertEquals(SubscriptionCacheSave.saved, result.save)
        assertEquals(listOf("late@shop.example", "scan@shop.example"), opened_senders(requests.last()))
    }

    @Test
    fun an_unreadable_cache_is_not_replaced() = runTest {
        val api = mockk<SubscriptionsApi>()
        coEvery { api.get_encrypted_cache() } returns sealed_cache("""{"subscriptions":[]}""")
        val result = SubscriptionCacheSync(api, readable_keys("another-key"), empty_deletions())
            .store_scan_results(listOf(scanned), is_full_scan = true)
        assertEquals(SubscriptionCacheSave.failed, result.save)
        coVerify(exactly = 0) { api.save_encrypted_cache(any()) }
    }

    @Test
    fun server_records_are_removed_after_they_are_saved() = runTest {
        val api = mockk<SubscriptionsApi>()
        val removed = slot<DeleteSubscriptionsRequest>()
        coEvery { api.get_encrypted_cache() } returns EncryptedSubscriptionCache()
        coEvery { api.save_encrypted_cache(any()) } returns SaveEncryptedSubscriptionCacheResult(true)
        coEvery { api.delete_senders(capture(removed)) } returns DeleteSubscriptionsResult(success = true, deleted = 1L)
        val moved = SubscriptionCacheSync(api, readable_keys(), empty_deletions())
            .move_server_records(listOf(server_record)) { null }
        assertEquals(setOf("server@shop.example"), moved)
        assertEquals(listOf("server@shop.example"), removed.captured.sender_emails)
    }

    @Test
    fun server_records_stay_when_the_save_does_not_succeed() = runTest {
        val api = mockk<SubscriptionsApi>()
        coEvery { api.get_encrypted_cache() } returns EncryptedSubscriptionCache()
        coEvery { api.save_encrypted_cache(any()) } throws IllegalStateException("offline")
        val moved = runCatching {
            SubscriptionCacheSync(api, readable_keys(), empty_deletions())
                .move_server_records(listOf(server_record)) { null }
        }.getOrDefault(emptySet())
        assertTrue(moved.isEmpty())
        coVerify(exactly = 0) { api.delete_senders(any()) }
    }
}
