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
import org.junit.Test

class BlockedSenderResealTest {

    private fun key(seed: Int): ByteArray = ByteArray(32) { (seed + it).toByte() }

    private val old_key = key(20)
    private val fresh_key = key(140)

    private fun view(): VaultKeyView = VaultKeyView(
        data_kek = encode_b64(fresh_key),
        data_kek_random = true,
        storage_rekey_state = STORAGE_REKEY_PENDING,
        prior_keys = listOf(encode_b64(old_key)),
        legacy_keks = emptyList(),
    )

    private class BlockedServer(private val rows: List<JsonObject>) : ResealApi {
        val rekey_bodies = mutableListOf<JsonObject>()

        override suspend fun get(path: String): ApiReply = when (path) {
            "/contacts/v1/blocked_senders" -> ApiReply(
                200,
                json_object("blocked_senders" to JsonArray(rows), "total" to rows.size),
            )
            else -> ApiReply(404)
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            if (path == STORAGE_REKEY_PATH) rekey_bodies.add(body as JsonObject)
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(200, json_object("ok" to true))
    }

    private fun stale_row(id: String, email: String, is_domain: Boolean, mode: String): JsonObject {
        val payload = "{\"email\":\"$email\",\"is_domain\":$is_domain}"
        val sealed = gcm_seal(old_key, payload.toByteArray(Charsets.UTF_8))
        return json_object(
            "id" to id,
            "sender_token" to "old-token-$id",
            "encrypted_sender_data" to sealed.ciphertext,
            "sender_data_nonce" to sealed.nonce,
            "integrity_hash" to "old-integrity",
            "is_domain" to is_domain,
            "action" to "spam",
            "mode" to mode,
        )
    }

    private fun run(server: BlockedServer) = runBlocking {
        run_storage_reseal(
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(blocked_senders_step),
        )
    }

    private fun entries(server: BlockedServer): List<JsonObject> =
        server.rekey_bodies.flatMap { (it["blocked_senders"] as JsonArray).map { e -> e as JsonObject } }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun expected_token(input: String): String =
        sign_with(derive_hmac_key(fresh_key, BLOCKED_SENDERS_INFO), input)

    @Test
    fun reseal_never_sends_a_mode_or_action_so_the_stored_mode_is_kept() {
        val server = BlockedServer(
            listOf(
                stale_row("b1", "spam@example.com", false, "block"),
                stale_row("b2", "example.org", true, "spam"),
            ),
        )
        run(server)
        val sent = entries(server)
        assertEquals(2, sent.size)
        for (entry in sent) {
            assertFalse(entry.containsKey("mode"))
            assertFalse(entry.containsKey("action"))
        }
    }

    @Test
    fun reseal_signs_the_normalized_sender_so_tokens_match_new_blocks() {
        val server = BlockedServer(
            listOf(
                stale_row("b1", "@Example.COM.", false, "block"),
                stale_row("b2", "<Spam+tag@Example.org>", false, "spam"),
            ),
        )
        run(server)
        val sent = entries(server).associateBy { it.text("id") }
        assertEquals(expected_token("domain:example.com"), sent["b1"]?.text("sender_token"))
        assertEquals(expected_token("spam+tag@example.org"), sent["b2"]?.text("sender_token"))
    }
}
