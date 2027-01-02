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

package org.astermail.android.mail.ratchet

import android.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.ratchet.AddressKeySource
import org.astermail.android.crypto.storage_rotation.vault_generation
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONObject

@Singleton
open class SavedKeySetCheck @Inject constructor(
    private val session_key_store: SessionKeyStore,
) {
    private data class Checked(
        val encrypted_vault: String,
        val key_set: List<String?>,
        val is_saved: Boolean,
    )

    @Volatile
    private var last_checked: Checked? = null

    open suspend fun is_saved(source: AddressKeySource): Boolean =
        withContext(Dispatchers.Default) { check_saved(source) }

    private fun check_saved(source: AddressKeySource): Boolean {
        val (encrypted_vault, nonce) = session_key_store.get_encrypted_vault() ?: return false
        val key_set = listOf(source.identity_public, source.signed_prekey_public, source.pq_identity_public)
        last_checked
            ?.takeIf { it.encrypted_vault == encrypted_vault && it.key_set == key_set }
            ?.let { return it.is_saved }
        val vault = open_vault(encrypted_vault, nonce) ?: return false
        val is_saved = vault_holds_ratchet_keys(
            vault,
            source.identity_public,
            source.signed_prekey_public,
            source.pq_identity_public,
        )
        last_checked = Checked(encrypted_vault, key_set, is_saved)
        return is_saved
    }

    private fun open_vault(encrypted_vault: String, nonce: String): JSONObject? {
        val passphrase = session_key_store.get_passphrase() ?: return null
        return try {
            val plain = CryptoNative.unwrap_vault(
                Base64.decode(encrypted_vault, Base64.DEFAULT),
                Base64.decode(nonce, Base64.DEFAULT),
                passphrase,
                session_key_store.get_vault_kdf_iterations(),
            ).plaintext
            try {
                JSONObject(String(plain, Charsets.UTF_8))
                    .takeIf { vault_generation(it) >= session_key_store.vault_generation_floor() }
            } finally {
                plain.fill(0)
            }
        } catch (_: Exception) {
            null
        } finally {
            passphrase.fill(0)
        }
    }
}
