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

import java.security.MessageDigest
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.OwnLaneIdentity
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject

private const val ml_kem_secret_bytes = 2400

class LaneStorageSecrets private constructor(private val sources: List<Source>) {
    private class Source(
        val identity_jwk: String,
        val identity_public: String,
        val pq_identity_key: String,
        val pq_identity_seed: String,
    ) {
        val fields: List<String> get() = listOf(identity_jwk, identity_public, pq_identity_key, pq_identity_seed)

        fun owns(own: OwnLaneIdentity): Boolean {
            if (identity_public == own.identity_public) return true
            val form = own.address_form ?: return false
            return runCatching { AddressIdentity.derive_sender_identity(identity_jwk, form) }
                .getOrNull()?.identity_public == own.identity_public
        }

        fun stored(): ByteArray? = decoded(pq_identity_key)

        fun expanded(): ByteArray? =
            pq_identity_seed.takeIf { it.isNotBlank() }?.let { expand_pq_identity_secret(it) }?.let { decoded(it) }

        private fun decoded(encoded: String): ByteArray? =
            runCatching { RatchetCrypto.b64_decode(encoded) }.getOrNull()?.takeIf { it.size == ml_kem_secret_bytes }
    }

    fun pq_secrets(own: OwnLaneIdentity): Sequence<ByteArray> = sequence {
        val (paired, others) = sources.partition { it.owns(own) }
        val ordered = paired + others
        val tried = mutableSetOf<String>()
        val form = own.address_form
        for (read in listOf(Source::stored, Source::expanded)) {
            for (source in ordered) {
                val secret = read(source) ?: continue
                if (!tried.add(RatchetCrypto.b64_encode(RatchetCrypto.sha256(secret)))) {
                    secret.fill(0)
                    continue
                }
                if (form == null) {
                    yield(secret)
                    continue
                }
                val derived = AddressIdentity.derive_address_pq_secret(secret, form)
                secret.fill(0)
                if (derived != null) yield(derived)
            }
        }
    }

    fun attempt_id(own: OwnLaneIdentity, record: String, sealed_private: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val parts = listOf(own.identity_jwk, own.identity_public, own.address_form.orEmpty(), record, sealed_private) +
            sources.flatMap { it.fields }
        for (part in parts) {
            val bytes = part.toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
            digest.update(bytes)
            bytes.fill(0)
        }
        return RatchetCrypto.b64_encode(digest.digest())
    }

    companion object {
        private fun source_of(entry: JSONObject): Source = Source(
            identity_jwk = entry.optString("ratchet_identity_key", ""),
            identity_public = entry.optString("ratchet_identity_public", ""),
            pq_identity_key = entry.optString("ratchet_pq_identity_key", ""),
            pq_identity_seed = entry.optString("ratchet_pq_identity_seed", ""),
        )

        private fun sources_of(entries: JSONArray?): List<Source> =
            (0 until (entries?.length() ?: 0)).mapNotNull { entries?.optJSONObject(it) }.map { source_of(it) }

        fun of_vault(vault: JSONObject): LaneStorageSecrets =
            LaneStorageSecrets(listOf(source_of(vault)) + sources_of(vault.optJSONArray("ratchet_previous_keys")))

        fun of_session(store: SessionKeyStore): LaneStorageSecrets {
            val current = Source(
                identity_jwk = store.get_ratchet_identity_jwk().orEmpty(),
                identity_public = store.get_ratchet_identity_public_b64().orEmpty(),
                pq_identity_key = store.get_ratchet_pq_identity_secret().orEmpty(),
                pq_identity_seed = "",
            )
            val previous = store.get_ratchet_previous_keys_json()?.let { runCatching { JSONArray(it) }.getOrNull() }
            return LaneStorageSecrets(listOf(current) + sources_of(previous))
        }
    }
}
