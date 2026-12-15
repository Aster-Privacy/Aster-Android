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
import org.junit.Assert.assertTrue
import org.junit.Test

class ResealMarkTest {

    private fun key(seed: Int): ByteArray = ByteArray(32) { (seed + it).toByte() }

    private val old_key = key(10)
    private val fresh_key = key(130)

    private fun view(): VaultKeyView = VaultKeyView(
        data_kek = encode_b64(fresh_key),
        data_kek_random = true,
        storage_rekey_state = STORAGE_REKEY_PENDING,
        prior_keys = listOf(encode_b64(old_key)),
        legacy_keks = emptyList(),
    )

    private class RouteServer(private val route: (String) -> JsonElement?) : ResealApi {
        val posts = mutableListOf<Pair<String, JsonObject>>()

        override suspend fun get(path: String): ApiReply {
            val data = route(path) ?: return ApiReply(404)
            return ApiReply(200, data)
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            posts.add(path to (body as JsonObject))
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(200, json_object("ok" to true))

        fun items(field: String): List<JsonObject> = posts
            .filter { it.first == USER_REKEY_PATH }
            .flatMap { (it.second[field] as? JsonArray)?.map { e -> e as JsonObject } ?: emptyList() }
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun sealed(key: ByteArray, text: String): SealedValue = gcm_seal(key, text.toByteArray(Charsets.UTF_8))

    private fun reseal(server: RouteServer, step: ResealStep) = runBlocking {
        run_storage_reseal(
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(step),
        )
    }

    private fun alias_server(alias: JsonObject) = RouteServer { path ->
        when {
            path.startsWith("/addresses/v1/aliases?") ->
                json_object("aliases" to JsonArray(listOf(alias)), "has_more" to false)
            path.startsWith("/addresses/v1/aliases/") ->
                json_object("aliases" to JsonArray(emptyList()), "has_more" to false)
            path == "/addresses/v1/domains" -> json_object("domains" to JsonArray(emptyList()))
            else -> null
        }
    }

    private fun domain_server(address: JsonObject) = RouteServer { path ->
        when (path) {
            "/addresses/v1/domains" -> json_object(
                "domains" to JsonArray(listOf(json_object("id" to "d1", "domain_name" to "example.com"))),
            )
            "/addresses/v1/domains/d1/addresses" -> json_object("addresses" to JsonArray(listOf(address)))
            else -> null
        }
    }

    private fun carries_mark(entry: JsonObject, ct: String, nonce: String, expected: String): Boolean {
        val raw_nonce = decode_b64(entry.text(nonce))!!
        val opened = gcm_open(fresh_key, decode_b64(entry.text(ct))!!, raw_nonce)
        assertNotNull(opened)
        assertEquals(expected, String(opened!!, Charsets.UTF_8))
        return carries_reseal_mark(derive_reseal_mark_key(fresh_key), opened, raw_nonce)
    }

    @Test
    fun the_mark_matches_the_shared_format() {
        val nonce = marked_nonce_with_salt(
            derive_reseal_mark_key(fresh_key),
            "shop".toByteArray(Charsets.UTF_8),
            byteArrayOf(1, 2, 3, 4, 5, 6),
        )

        assertEquals("c5bf7c60e8f0010203040506", hex(nonce))
    }

    @Test
    fun a_marked_nonce_is_bound_to_its_key_and_plaintext() {
        val plaintext = "jane".toByteArray(Charsets.UTF_8)
        val mark_key = derive_reseal_mark_key(fresh_key)
        val nonce = marked_nonce(mark_key, plaintext)

        assertTrue(carries_reseal_mark(mark_key, plaintext, nonce))
        assertFalse(carries_reseal_mark(derive_reseal_mark_key(old_key), plaintext, nonce))
        assertFalse(carries_reseal_mark(mark_key, "jake".toByteArray(Charsets.UTF_8), nonce))
        assertFalse(carries_reseal_mark(mark_key, plaintext, nonce.copyOf(11)))
    }

    @Test
    fun a_fresh_seal_outside_a_reseal_is_not_marked() {
        val value = sealed(fresh_key, "jane")
        val plaintext = "jane".toByteArray(Charsets.UTF_8)

        assertFalse(carries_reseal_mark(derive_reseal_mark_key(fresh_key), plaintext, decode_b64(value.nonce)!!))
    }

    @Test
    fun a_stale_alias_is_resealed_with_a_marked_local_part_and_display_name() {
        val local = sealed(old_key, "jane")
        val display = sealed(old_key, "Jane")
        val alias = json_object(
            "id" to "al1",
            "domain" to "aster.cx",
            "encrypted_local_part" to local.ciphertext,
            "local_part_nonce" to local.nonce,
            "encrypted_display_name" to display.ciphertext,
            "display_name_nonce" to display.nonce,
            "alias_address_hash" to sign_with(derive_hmac_key(old_key, ALIAS_HMAC_INFO), "jane@aster.cx"),
        )
        val server = alias_server(alias)
        reseal(server, aliases_step)

        val entry = server.items("re_encrypted_aliases").single()
        assertTrue(carries_mark(entry, "encrypted_local_part", "local_part_nonce", "jane"))
        assertTrue(carries_mark(entry, "encrypted_display_name", "display_name_nonce", "Jane"))
        assertEquals(
            sign_with(derive_hmac_key(fresh_key, ALIAS_HMAC_INFO), "jane@aster.cx"),
            entry.text("alias_address_hash"),
        )
    }

    @Test
    fun a_stale_domain_address_is_resealed_with_a_marked_local_part() {
        val local = sealed(old_key, "shop")
        val address = json_object(
            "id" to "a1",
            "encrypted_local_part" to local.ciphertext,
            "local_part_nonce" to local.nonce,
            "local_part_hash" to sign_with(derive_hmac_key(old_key, DOMAIN_ADDRESS_HMAC_INFO), "shop@example.com"),
        )
        val server = domain_server(address)
        reseal(server, domain_addresses_step)

        val entry = server.items("re_encrypted_domain_addresses").single()
        assertTrue(carries_mark(entry, "encrypted_local_part", "local_part_nonce", "shop"))
    }
}
