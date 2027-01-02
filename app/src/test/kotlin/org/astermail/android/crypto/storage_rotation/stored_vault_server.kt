//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//
package org.astermail.android.crypto.storage_rotation

import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject

internal class PlainVaultCodec : StorageVaultCodec {
    override fun decrypt(encrypted_vault: String, vault_nonce: String): JSONObject? =
        decode_b64(encrypted_vault)?.let { JSONObject(String(it, Charsets.UTF_8)) }
    override fun encrypt(vault: JSONObject): SealedVault =
        SealedVault(encode_b64(vault.toString().toByteArray(Charsets.UTF_8)), "bm9uY2U=")
    override fun password_keys(vault: JSONObject): List<ByteArray> = emptyList()
    override fun generate_key(): ByteArray = ByteArray(32) { 3 }
    override fun fingerprints(vault: JSONObject): List<String> = emptyList()
}

internal class StoredVaultServer(@Volatile var vault: JSONObject) : ResealApi {
    @Volatile var puts = 0

    private fun sealed(): String = PlainVaultCodec().encrypt(vault).encrypted_vault

    private fun digest(): String =
        MessageDigest.getInstance("SHA-256").digest(sealed().toByteArray()).joinToString("") { "%02x".format(it) }

    override suspend fun get(path: String): ApiReply = ApiReply(
        200,
        json_object("encrypted_vault" to sealed(), "vault_nonce" to "bm9uY2U=", "vault_sha256" to digest()),
    )

    override suspend fun post(path: String, body: JsonElement): ApiReply = ApiReply(404)

    override suspend fun put(path: String, body: JsonElement): ApiReply {
        val sent = body as JsonObject
        if (sent.str("expected_vault_sha256") != digest()) return ApiReply(409, null, VAULT_CHANGED_CODE)
        puts += 1
        vault = checkNotNull(PlainVaultCodec().decrypt(checkNotNull(sent.str("encrypted_vault")), "bm9uY2U="))
        return ApiReply(200, json_object("ok" to true))
    }

    fun updater(user_id: String): VaultUpdater = VaultUpdater(
        api = this,
        codec = PlainVaultCodec(),
        user_id = { user_id },
        lock = Mutex(),
        on_vault_changed = { _, _ -> },
    )
}

internal fun large_key_sets(name: String, count: Int): JSONArray = JSONArray().also { sets ->
    repeat(count) { at ->
        sets.put(
            JSONObject()
                .put("ratchet_identity_key", "${name}_$at".padEnd(5500, '.'))
                .put("ratchet_identity_public", "${name}_$at"),
        )
    }
}

internal fun saved_set_names(vault: JSONObject): List<String> {
    val sets = vault.optJSONArray("ratchet_previous_keys") ?: return emptyList()
    return (0 until sets.length()).map { sets.getJSONObject(it).optString("ratchet_identity_public") }
}

internal fun key_set_names(name: String, count: Int): List<String> = (0 until count).map { "${name}_$it" }
