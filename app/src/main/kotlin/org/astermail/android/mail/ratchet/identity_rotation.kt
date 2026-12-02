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

import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONObject

suspend fun rotate_ratchet_identity(
    session_key_store: SessionKeyStore,
    write_vault: suspend (edit: (JSONObject) -> Boolean) -> Boolean,
): Boolean {
    require_publish_owner()
    val old_identity = session_key_store.get_ratchet_identity_jwk()?.takeIf { it.isNotBlank() } ?: return false
    val old_spk = session_key_store.get_ratchet_signed_prekey_jwk()?.takeIf { it.isNotBlank() } ?: return false

    val identity_pair = RatchetCrypto.generate_p256_keypair()
    val spk_pair = RatchetCrypto.generate_p256_keypair()
    val identity_jwk = RatchetCrypto.p256_private_to_jwk(identity_pair.private_key)
    val spk_jwk = RatchetCrypto.p256_private_to_jwk(spk_pair.private_key)
    val identity_public = RatchetCrypto.b64_encode(identity_pair.public_raw)
    val spk_public = RatchetCrypto.b64_encode(spk_pair.public_raw)

    require_publish_owner()
    val written = write_vault edit@{ vault ->
        if (vault.optString("ratchet_identity_key", "") != old_identity) return@edit false
        if (vault.optString("ratchet_signed_prekey", "").let { it.isNotBlank() && it != old_spk }) {
            return@edit false
        }
        if (vault.optString("ratchet_signed_prekey", "").isBlank()) {
            vault.put("ratchet_signed_prekey", old_spk)
            session_key_store.get_ratchet_signed_prekey_public_b64()
                ?.takeIf { it.isNotBlank() }
                ?.let { vault.put("ratchet_signed_prekey_public", it) }
        }
        retain_vault_key_set(vault, identity_jwk, spk_jwk)
        vault.put("ratchet_identity_key", identity_jwk)
        vault.put("ratchet_identity_public", identity_public)
        vault.put("ratchet_signed_prekey", spk_jwk)
        vault.put("ratchet_signed_prekey_public", spk_public)
        vault.put("ratchet_regen_v4_done", true)
        true
    }
    if (!written) return false

    require_publish_owner()
    retain_local_ratchet_keys(session_key_store, identity_jwk, spk_jwk, null)
    session_key_store.put_ratchet_keys(identity_jwk, identity_public, spk_jwk, spk_public)
    return true
}
