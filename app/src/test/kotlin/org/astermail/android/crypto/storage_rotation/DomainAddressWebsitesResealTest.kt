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

package org.astermail.android.crypto.storage_rotation

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.astermail.android.auth.STORAGE_REKEY_PENDING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainAddressWebsitesResealTest {

    private fun key(seed: Int): ByteArray = ByteArray(32) { (seed + it).toByte() }

    private val old_key = key(10)
    private val fresh_key = key(130)
    private val websites_json = "[\"https://shop.example.com\",\"https://news.example.org\"]"

    private fun view(): VaultKeyView = VaultKeyView(
        data_kek = encode_b64(fresh_key),
        data_kek_random = true,
        storage_rekey_state = STORAGE_REKEY_PENDING,
        prior_keys = listOf(encode_b64(old_key)),
        legacy_keks = emptyList(),
    )

    private class DomainServer(private val address: JsonObject) : ResealApi {
        val rekey_bodies = mutableListOf<JsonObject>()

        override suspend fun get(path: String): ApiReply = when (path) {
            "/addresses/v1/domains" -> ApiReply(
                200,
                json_object("domains" to JsonArray(listOf(json_object("id" to "d1", "domain_name" to "example.com")))),
            )
            "/addresses/v1/domains/d1/addresses" -> ApiReply(200, json_object("addresses" to JsonArray(listOf(address))))
            else -> ApiReply(404)
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            if (path == USER_REKEY_PATH) rekey_bodies.add(body as JsonObject)
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(200, json_object("ok" to true))
    }

    private fun current_address(websites_key: ByteArray?): JsonObject {
        val local = gcm_seal(fresh_key, "shop".toByteArray(Charsets.UTF_8))
        val hash = sign_with(derive_hmac_key(fresh_key, DOMAIN_ADDRESS_HMAC_INFO), "shop@example.com")
        val pairs = mutableListOf<Pair<String, Any?>>(
            "id" to "a1",
            "encrypted_local_part" to local.ciphertext,
            "local_part_nonce" to local.nonce,
            "local_part_hash" to hash,
        )
        if (websites_key != null) {
            val sealed = gcm_seal(websites_key, websites_json.toByteArray(Charsets.UTF_8))
            pairs.add("encrypted_websites" to sealed.ciphertext)
            pairs.add("websites_nonce" to sealed.nonce)
        }
        return json_object(*pairs.toTypedArray())
    }

    private fun run(server: DomainServer) = runBlocking {
        run_storage_reseal(
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(domain_addresses_step),
        )
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private val account_key = key(170)

    private fun with_local(base: JsonObject, local_key: ByteArray): JsonObject {
        val local = gcm_seal(local_key, "shop".toByteArray(Charsets.UTF_8))
        return JsonObject(
            base + mapOf(
                "encrypted_local_part" to JsonPrimitive(local.ciphertext),
                "local_part_nonce" to JsonPrimitive(local.nonce),
            ),
        )
    }

    private fun rekey_entries(server: DomainServer): List<JsonElement> =
        server.rekey_bodies.flatMap { (it["re_encrypted_domain_addresses"] as JsonArray).toList() }

    @Test
    fun verify_counts_an_account_key_field_as_readable_and_leaves_the_row_alone() = runBlocking {
        val server = DomainServer(current_address(account_key))
        val result = run_public_constant_verify(
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            use_pending = { false },
            use_seq = { 0L },
            clear_use = {},
            retire = { true },
            still_current = { true },
            sleep = {},
            steps = listOf(domain_addresses_step),
            held_old_keys = listOf(account_key),
        )

        assertEquals(ResealRunStatus.DONE, result.status)
        assertEquals(0, result.blocked_total)
        assertTrue(rekey_entries(server).isEmpty())
    }

    private fun fresh_hash(): String = sign_with(derive_hmac_key(fresh_key, DOMAIN_ADDRESS_HMAC_INFO), "shop@example.com")

    private fun opens_to(entry: JsonObject, ct: String, nonce: String, key: ByteArray, expected: String) {
        val opened = gcm_open(key, decode_b64(entry.text(ct))!!, decode_b64(entry.text(nonce))!!)
        assertNotNull(opened)
        assertEquals(expected, String(opened!!, Charsets.UTF_8))
    }

    private fun with_display(base: JsonObject, display_key: ByteArray): JsonObject {
        val display = gcm_seal(display_key, "Shop".toByteArray(Charsets.UTF_8))
        return JsonObject(
            base + mapOf(
                "encrypted_display_name" to JsonPrimitive(display.ciphertext),
                "display_name_nonce" to JsonPrimitive(display.nonce),
            ),
        )
    }

    private fun with_hash(base: JsonObject, hash: String): JsonObject =
        JsonObject(base + mapOf("local_part_hash" to JsonPrimitive(hash)))

    private fun held_run(server: DomainServer) = runBlocking {
        run_storage_reseal(
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(domain_addresses_step),
            held_old_keys = listOf(account_key),
        )
    }

    @Test
    fun a_row_with_an_account_key_field_reseals_its_stale_local_part_and_keeps_the_held_field() {
        val server = DomainServer(with_local(current_address(account_key), old_key))
        held_run(server)

        val entry = rekey_entries(server).single() as JsonObject
        opens_to(entry, "encrypted_local_part", "local_part_nonce", fresh_key, "shop")
        assertEquals(fresh_hash(), entry.text("local_part_hash"))
        assertNull(entry["encrypted_websites"])
        assertNull(entry["websites_nonce"])
    }

    @Test
    fun a_held_display_name_is_sent_back_byte_identical_beside_a_resealed_local_part() {
        val address = with_display(with_local(current_address(null), old_key), account_key)
        val server = DomainServer(address)
        held_run(server)

        val entry = rekey_entries(server).single() as JsonObject
        opens_to(entry, "encrypted_local_part", "local_part_nonce", fresh_key, "shop")
        assertEquals(address.text("encrypted_display_name"), entry.text("encrypted_display_name"))
        assertEquals(address.text("display_name_nonce"), entry.text("display_name_nonce"))
    }

    @Test
    fun a_held_local_part_keeps_its_bytes_and_hash_while_stale_websites_reseal() {
        val address = with_local(current_address(old_key), account_key)
        val server = DomainServer(address)
        val result = held_run(server)

        val entry = rekey_entries(server).single() as JsonObject
        assertEquals(address.text("encrypted_local_part"), entry.text("encrypted_local_part"))
        assertEquals(address.text("local_part_nonce"), entry.text("local_part_nonce"))
        assertEquals(address.text("local_part_hash"), entry.text("local_part_hash"))
        opens_to(entry, "encrypted_websites", "websites_nonce", fresh_key, websites_json)
        assertEquals(0, result.counts.unreadable)
    }

    @Test
    fun a_held_local_part_whose_hash_rests_on_an_old_key_is_resigned_without_touching_its_bytes() {
        val old_hash = sign_with(derive_hmac_key(old_key, DOMAIN_ADDRESS_HMAC_INFO), "shop@example.com")
        val address = with_hash(with_local(current_address(null), account_key), old_hash)
        val server = DomainServer(address)
        held_run(server)

        val entry = rekey_entries(server).single() as JsonObject
        assertEquals(address.text("encrypted_local_part"), entry.text("encrypted_local_part"))
        assertEquals(address.text("local_part_nonce"), entry.text("local_part_nonce"))
        assertEquals(fresh_hash(), entry.text("local_part_hash"))
    }

    @Test
    fun a_display_name_without_a_nonce_skips_the_row_instead_of_clearing_it() {
        val base = with_local(current_address(null), old_key)
        val address = JsonObject(base + mapOf("encrypted_display_name" to JsonPrimitive(encode_b64(ByteArray(24) { 3 }))))
        val server = DomainServer(address)
        val result = held_run(server)

        assertTrue(rekey_entries(server).isEmpty())
        assertEquals(1, result.counts.skipped)
    }

    @Test
    fun a_row_with_a_display_name_that_cannot_be_read_keeps_the_key() = runBlocking {
        val legacy_key = key(50)
        val address = JsonObject(
            current_address(null) + mapOf("encrypted_display_name" to JsonPrimitive(encode_b64(ByteArray(24) { 3 }))),
        )
        val server = DomainServer(address)
        var retired = false
        val result = run_legacy_key_sweep(
            set_aside = { true },
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            held_moves = MemoryProgressStore(),
            legacy_keys = listOf(legacy_key),
            retire = {
                retired = true
                true
            },
            still_current = { true },
            sleep = {},
            steps = listOf(domain_addresses_step),
            held_old_keys = listOf(account_key),
        )

        assertFalse(retired)
        assertEquals(LEGACY_KEY_ROWS_UNREADABLE, result.reason)
        assertEquals(1, result.counts.unreadable)
        assertTrue(rekey_entries(server).isEmpty())
    }

    @Test
    fun the_legacy_sweep_reseals_a_mixed_row_before_it_retires_the_key() = runBlocking {
        val legacy_key = key(50)
        val server = DomainServer(with_local(current_address(account_key), legacy_key))
        var written_at_retire = -1
        val result = run_legacy_key_sweep(
            set_aside = { true },
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            held_moves = MemoryProgressStore(),
            legacy_keys = listOf(legacy_key),
            retire = {
                written_at_retire = rekey_entries(server).size
                true
            },
            still_current = { true },
            sleep = {},
            steps = listOf(domain_addresses_step),
            held_old_keys = listOf(account_key),
        )

        assertEquals(ResealRunStatus.DONE, result.status)
        assertEquals(1, written_at_retire)
        val entry = rekey_entries(server).single() as JsonObject
        opens_to(entry, "encrypted_local_part", "local_part_nonce", fresh_key, "shop")
        assertNull(entry["encrypted_websites"])
    }

    @Test
    fun a_local_part_readable_only_through_an_account_key_with_current_fields_is_not_rewritten() = runBlocking {
        val server = DomainServer(with_local(current_address(null), account_key))
        val result = run_storage_reseal(
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(domain_addresses_step),
            held_old_keys = listOf(account_key),
        )

        assertTrue(rekey_entries(server).isEmpty())
        assertEquals(0, result.counts.unreadable)
    }

    @Test
    fun stale_websites_are_resealed_under_the_new_key() {
        val server = DomainServer(current_address(old_key))
        run(server)
        val entries = server.rekey_bodies.flatMap { (it["re_encrypted_domain_addresses"] as JsonArray).map { e -> e as JsonObject } }
        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals("a1", entry.text("id"))
        val ct = decode_b64(entry.text("encrypted_websites"))
        val iv = decode_b64(entry.text("websites_nonce"))
        assertNotNull(ct)
        assertNotNull(iv)
        val opened = gcm_open(fresh_key, ct!!, iv!!)
        assertNotNull(opened)
        assertEquals(websites_json, String(opened!!, Charsets.UTF_8))
    }

    @Test
    fun current_websites_need_no_rekey_entry() {
        val server = DomainServer(current_address(fresh_key))
        run(server)
        val entries = server.rekey_bodies.flatMap { (it["re_encrypted_domain_addresses"] as JsonArray).toList() }
        assertTrue(entries.isEmpty())
    }

    @Test
    fun address_without_websites_sends_no_websites_fields() {
        val stale_local = gcm_seal(old_key, "shop".toByteArray(Charsets.UTF_8))
        val base = current_address(null)
        val address = JsonObject(
            base + mapOf(
                "encrypted_local_part" to JsonPrimitive(stale_local.ciphertext),
                "local_part_nonce" to JsonPrimitive(stale_local.nonce),
            ),
        )
        val server = DomainServer(address)
        run(server)
        val entry = server.rekey_bodies
            .flatMap { (it["re_encrypted_domain_addresses"] as JsonArray).map { e -> e as JsonObject } }
            .single()
        assertNull(entry["encrypted_websites"])
        assertNull(entry["websites_nonce"])
    }
}
