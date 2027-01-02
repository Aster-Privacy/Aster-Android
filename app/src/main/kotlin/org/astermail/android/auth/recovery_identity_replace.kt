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
package org.astermail.android.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.Locale
import org.astermail.android.api.auth.ClientPgpKeyData
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.PasswordKdf
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.PgpSigner
import org.json.JSONArray
import org.json.JSONObject

internal const val PGP_PRIVATE_KEY_PBKDF2_ITERATIONS = 310000

private val identity_kek_contexts = listOf(
    "astermail-preferences-v1",
    "astermail-devmode-v1",
    "astermail-labels-v1",
    "astermail-tags-v1",
)

class RecoveryFreshKeys(
    val identity_key: String,
    val signed_prekey: String,
    val signed_prekey_signature: String,
    val pgp_key: ClientPgpKeyData,
)

private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

private fun encode(text: String): String = encode(text.toByteArray(Charsets.UTF_8))

internal fun seal_pgp_private_key_for_server(
    armored_private_key: String,
    password: CharArray,
): Pair<String, String> {
    val rng = SecureRandom()
    val salt = ByteArray(16).also { rng.nextBytes(it) }
    val nonce = ByteArray(12).also { rng.nextBytes(it) }
    val derived = PasswordKdf.derive_aes_key(password, salt, PGP_PRIVATE_KEY_PBKDF2_ITERATIONS)
    try {
        val ciphertext = AesGcm.encrypt(derived, nonce, armored_private_key.toByteArray(Charsets.UTF_8))
        return encode(salt + ciphertext) to encode(nonce)
    } finally {
        derived.fill(0)
    }
}

internal fun identity_derived_keks(identity_key: String): List<String> =
    identity_kek_contexts.map { context ->
        encode(
            MessageDigest.getInstance("SHA-256")
                .digest((identity_key + context).toByteArray(Charsets.UTF_8)),
        )
    }

fun replace_locked_identity(vault: JSONObject, password: CharArray, address: String): RecoveryFreshKeys {
    val locked_identity = vault_identity_key(vault)
    val display_name = address.substringBefore('@').ifEmpty { "User" }
    val identity = PgpKeyGenerator.generate(display_name, address, password)
    val prekey = PgpKeyGenerator.generate(display_name, address, password)
    val signature = checkNotNull(
        PgpSigner.sign_detached(
            prekey.armored_public_key.toByteArray(Charsets.UTF_8),
            identity.armored_private_key,
            password,
        ),
    ) { "the new prekey could not be signed" }
    val (encrypted_private_key, private_key_nonce) =
        seal_pgp_private_key_for_server(identity.armored_private_key, password)
    val previous = listOf(locked_identity) +
        json_strings(vault.optJSONArray("previous_keys")).filter { it != locked_identity }

    vault.put(
        "legacy_keks",
        merge_legacy_keks(
            vault.optJSONArray("legacy_keks"),
            identity_derived_keks(locked_identity),
            Instant.now().toString(),
        ),
    )
    vault.put("previous_keys", JSONArray(previous))
    if (vault.has("identity_private_key") && vault.optString("identity_private_key") == locked_identity) {
        vault.remove("identity_private_key")
    }
    vault.put("identity_key", identity.armored_private_key)
    vault.put("signed_prekey", prekey.armored_public_key)
    vault.put("signed_prekey_private", prekey.armored_private_key)

    return RecoveryFreshKeys(
        identity_key = encode(identity.armored_public_key),
        signed_prekey = encode(prekey.armored_public_key),
        signed_prekey_signature = encode(signature.signature),
        pgp_key = ClientPgpKeyData(
            fingerprint = identity.fingerprint.uppercase(Locale.ROOT),
            key_id = identity.key_id.uppercase(Locale.ROOT),
            public_key_armored = identity.armored_public_key,
            encrypted_private_key = encrypted_private_key,
            private_key_nonce = private_key_nonce,
        ),
    )
}
