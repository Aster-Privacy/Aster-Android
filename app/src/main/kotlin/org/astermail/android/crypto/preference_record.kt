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

package org.astermail.android.crypto

import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.mail.is_secret_identity_key
import org.astermail.android.storage.SessionKeyStore

internal class PreferenceRecord(private val store: SessionKeyStore) {
    private val epoch = store.account_session_epoch()
    private val owner = store.get_user_id().orEmpty()

    fun current() = owner == store.get_user_id().orEmpty() && epoch == store.account_session_epoch()

    fun check_session() = check(current())

    fun require_legacy() {
        check_session()
        check(!store.requires_preference_revision())
    }

    fun revision(encoded: String?, version: Int?): Int? {
        check_session()
        if (!encoded.isNullOrBlank()) {
            val data = runCatching { Base64.getMimeDecoder().decode(encoded) }.getOrNull()
            if (data != null && marked(data)) {
                require(owner.isNotBlank() && version != null && version > 0)
                return version
            }
        }
        require_legacy()
        return null
    }

    fun accept(ciphertext: ByteArray, version: Int) {
        check(marked(ciphertext) && ciphertext.size >= marker.size + 16)
        val tag = Base64.getEncoder().encodeToString(ciphertext.copyOfRange(ciphertext.size - 16, ciphertext.size))
        store.remember_preference_revision(owner, epoch, version, tag)
    }

    fun open(ciphertext: ByteArray, nonce: ByteArray, version: Int, identities: List<String>): ByteArray? {
        check_session()
        val context = AccountDataWriter.PREFERENCES_CONTEXT
        fun attempt(key: ByteArray): ByteArray? = try {
            if (StorageWriteKey.is_public_mail_kek(key)) null
            else runCatching { decrypt(key, nonce, ciphertext, owner, version) }.getOrNull()
        } finally {
            key.fill(0)
        }
        for (identity in identities.distinct().filter(::is_secret_identity_key)) {
            val key = MessageDigest.getInstance("SHA-256").digest((identity + context).toByteArray())
            attempt(key)?.let { return it }
        }
        val contexts = AccountKey.DATA_CONTEXTS
        val keys = store.get_account_keks().orEmpty()
        if (keys.isEmpty() || keys.size % contexts.size != 0) return null
        val allowed = store.get_decrypt_keks().toSet()
        for (i in contexts.indexOf(context) until keys.size step contexts.size) {
            if (keys[i] !in allowed) continue
            val key = StorageWriteKey.decode_legacy_key(keys[i]) ?: continue
            attempt(key)?.let { return it }
        }
        return null
    }

    fun next(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, version: Int): ByteArray {
        check_session()
        require(!StorageWriteKey.is_public_mail_kek(key))
        return seal(key, nonce, plaintext, owner, Math.addExact(version, 1))
    }

    companion object {
        private val marker = "ASTERP02".toByteArray()

        fun marked(data: ByteArray): Boolean =
            data.size >= marker.size && marker.indices.all { data[it] == marker[it] }

        private fun aad(owner: String, version: Int, nonce: ByteArray): ByteArray {
            require(owner.isNotBlank() && version > 0 && nonce.size == 12)
            return JsonArray(
                listOf(JsonPrimitive("aster-preferences-v2"), JsonPrimitive(owner), JsonPrimitive(version)),
            ).toString().toByteArray()
        }

        fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, owner: String, version: Int): ByteArray =
            marker + AesGcm.encrypt(key, nonce, plaintext, aad(owner, version, nonce))

        fun decrypt(key: ByteArray, nonce: ByteArray, data: ByteArray, owner: String, version: Int): ByteArray {
            require(marked(data) && data.size >= marker.size + 16)
            val ciphertext = data.copyOfRange(marker.size, data.size)
            return AesGcm.decrypt(key, nonce, ciphertext, aad(owner, version, nonce))
        }
    }
}
