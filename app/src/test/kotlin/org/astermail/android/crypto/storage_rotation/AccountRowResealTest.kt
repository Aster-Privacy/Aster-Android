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
import org.astermail.android.crypto.AccountField
import org.astermail.android.crypto.AccountFieldRead
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val OWNER = "owner"
private const val CONTACT = "{\"first_name\":\"Jane\",\"last_name\":\"Doe\",\"emails\":[\"jane@example.com\"]}"

class AccountRowResealTest {

    private val old_key = ByteArray(32) { (10 + it).toByte() }
    private val fresh_key = ByteArray(32) { (130 + it).toByte() }

    private class PageServer(private val pages: Map<String, JsonObject>) : ResealApi {
        val posts = mutableListOf<JsonObject>()

        override suspend fun get(path: String): ApiReply {
            val page = pages.entries.firstOrNull { path.startsWith(it.key) } ?: return ApiReply(404)
            return ApiReply(200, page.value)
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            posts.add(body as JsonObject)
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(200, json_object("ok" to true))

        fun rows(field: String): List<JsonObject> = posts
            .flatMap { (it[field] as? JsonArray).orEmpty() }
            .map { it as JsonObject }
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun binding(field: AccountField, id: String): ByteArray = AccountFieldRead.binding(field, OWNER, id)!!

    private fun open_new(row: JsonObject, ciphertext: String, nonce: String, aad: ByteArray?): ByteArray? =
        gcm_open(fresh_key, decode_b64(row.text(ciphertext))!!, decode_b64(row.text(nonce))!!, aad)

    private fun reseal(server: PageServer, step: ResealStep, owner_id: String? = OWNER): ResealRunResult = runBlocking {
        run_storage_reseal(
            view = VaultKeyView(
                data_kek = encode_b64(fresh_key),
                data_kek_random = true,
                storage_rekey_state = STORAGE_REKEY_PENDING,
                prior_keys = listOf(encode_b64(old_key)),
                legacy_keks = emptyList(),
            ),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(step),
            owner_id = owner_id,
        )
    }

    private fun alias_server(local: SealedValue, display: SealedValue): PageServer {
        val alias = json_object(
            "id" to "al1",
            "domain" to "aster.cx",
            "encrypted_local_part" to local.ciphertext,
            "local_part_nonce" to local.nonce,
            "encrypted_display_name" to display.ciphertext,
            "display_name_nonce" to display.nonce,
            "alias_address_hash" to sign_with(derive_hmac_key(old_key, ALIAS_HMAC_INFO), "jane@aster.cx"),
        )
        val empty = json_object("aliases" to JsonArray(emptyList()), "has_more" to false)
        return PageServer(
            mapOf(
                "/addresses/v1/aliases?" to json_object("aliases" to JsonArray(listOf(alias)), "has_more" to false),
                "/addresses/v1/aliases/deleted" to empty,
                "/addresses/v1/aliases/ghost" to empty,
                "/addresses/v1/domains" to json_object("domains" to JsonArray(emptyList())),
            ),
        )
    }

    private fun contact_server(data: SealedValue): PageServer {
        val contact = json_object("id" to "c1", "encrypted_data" to data.ciphertext, "data_nonce" to data.nonce)
        return PageServer(
            mapOf("/contacts/v1?" to json_object("items" to JsonArray(listOf(contact)), "has_more" to false)),
        )
    }

    @Test
    fun a_bound_alias_stays_bound_to_its_row_under_the_new_key() {
        val local_aad = binding(AccountField.LOCAL_PART, "al1")
        val display_aad = binding(AccountField.DISPLAY_NAME, "al1")
        val server = alias_server(
            gcm_seal(old_key, "jane".toByteArray(), local_aad),
            gcm_seal(old_key, "Jane".toByteArray(), display_aad),
        )

        val result = reseal(server, aliases_step)

        val row = server.rows("re_encrypted_aliases").single()
        assertArrayEquals("jane".toByteArray(), open_new(row, "encrypted_local_part", "local_part_nonce", local_aad))
        assertArrayEquals("Jane".toByteArray(), open_new(row, "encrypted_display_name", "display_name_nonce", display_aad))
        assertNull(open_new(row, "encrypted_local_part", "local_part_nonce", null))
        assertEquals(0, result.counts.unreadable)
    }

    @Test
    fun a_plain_alias_stays_plain() {
        val server = alias_server(gcm_seal(old_key, "jane".toByteArray()), gcm_seal(old_key, "Jane".toByteArray()))

        reseal(server, aliases_step)

        val row = server.rows("re_encrypted_aliases").single()
        assertArrayEquals("jane".toByteArray(), open_new(row, "encrypted_local_part", "local_part_nonce", null))
        assertArrayEquals("Jane".toByteArray(), open_new(row, "encrypted_display_name", "display_name_nonce", null))
    }

    @Test
    fun a_bound_contact_stays_bound_to_its_row_under_the_new_key() {
        val aad = binding(AccountField.DATA, "c1")
        val server = contact_server(gcm_seal(old_key, CONTACT.toByteArray(), aad))

        reseal(server, contacts_step)

        val row = server.rows("contacts").single()
        assertArrayEquals(CONTACT.toByteArray(), open_new(row, "encrypted_contact_data", "contact_nonce", aad))
        assertNull(open_new(row, "encrypted_contact_data", "contact_nonce", null))
    }

    @Test
    fun a_contact_bound_to_another_row_is_counted_and_left_alone() {
        val server = contact_server(gcm_seal(old_key, CONTACT.toByteArray(), binding(AccountField.DATA, "c2")))

        val result = reseal(server, contacts_step)

        assertTrue(server.rows("contacts").isEmpty())
        assertEquals(1, result.counts.unreadable)
    }

    @Test
    fun a_bound_contact_already_under_the_new_key_needs_no_work() {
        val server = contact_server(gcm_seal(fresh_key, CONTACT.toByteArray(), binding(AccountField.DATA, "c1")))

        val result = reseal(server, contacts_step)

        assertTrue(server.rows("contacts").isEmpty())
        assertEquals(0, result.counts.unreadable)
    }
}
