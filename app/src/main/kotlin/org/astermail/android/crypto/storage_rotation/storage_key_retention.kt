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

import java.security.MessageDigest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.api.ApiError
import org.astermail.android.api.StorageKeyIdsBody
import org.json.JSONObject

const val STORAGE_KEY_RETENTION_CODE = "STORAGE_KEY_RETENTION_REQUIRED"
private const val STORAGE_KEY_RETENTION_DOMAIN = "aster-storage-key-id-v1"
private const val MAX_RETAINED_STORAGE_KEY_IDS = 64

fun StorageKeyIdsBody.to_json(): JsonObject = JsonObject(
    mapOf(
        "current" to JsonPrimitive(current),
        "retained" to JsonArray(retained.map { JsonPrimitive(it) }),
    ),
)

fun is_storage_key_retention_conflict(error: Throwable?): Boolean =
    (error as? ApiError.Conflict)?.code == STORAGE_KEY_RETENTION_CODE

fun storage_key_retention_id(raw: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(STORAGE_KEY_RETENTION_DOMAIN.toByteArray(Charsets.UTF_8))
    digest.update(0.toByte())
    digest.update(raw)
    return encode_b64(digest.digest())
}

private fun retention_id_of(encoded: String?): String? {
    val raw = decode_b64(encoded) ?: return null
    return try {
        if (raw.size == RESEAL_KEY_LENGTH) storage_key_retention_id(raw) else null
    } finally {
        raw.fill(0)
    }
}

fun collect_storage_key_ids(vault: JSONObject): StorageKeyIdsBody? {
    val view = VaultKeyView.of(vault)
    val current = retention_id_of(view.data_kek) ?: return null
    val retained = ArrayList<String>()
    for (encoded in view.prior_keys + view.legacy_keks) {
        val id = retention_id_of(encoded) ?: continue
        if (id == current || id in retained) continue
        if (retained.size >= MAX_RETAINED_STORAGE_KEY_IDS - 1) continue
        retained.add(id)
    }
    return StorageKeyIdsBody(current, retained)
}

suspend fun <T> retry_after_storage_key_conflict(write: suspend () -> T): T {
    repeat(MAX_VAULT_CONFLICT_RETRIES) {
        try {
            return write()
        } catch (refused: ApiError.Conflict) {
            if (!is_storage_key_retention_conflict(refused)) throw refused
        }
    }
    return write()
}
