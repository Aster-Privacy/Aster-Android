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

package org.astermail.android.imports

import java.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import org.astermail.android.crypto.AccountFieldRead
import org.astermail.android.crypto.AesGcm
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val HMAC_INFO = "external-accounts-hmac-v1"
private const val INTEGRITY_SUFFIX = "external-accounts-v1"

@Serializable
data class ExternalAccountData(
    val email: String,
    val display_name: String = "",
    val label_name: String? = null,
    val label_color: String? = null,
    val created_at: String,
    val _encrypted_at: String? = null,
)

data class EncryptedAccountPayload(
    val encrypted_account_data: String,
    val account_data_nonce: String,
    val integrity_hash: String,
)

private val json = Json {
    encodeDefaults = true
    explicitNulls = false
}

private fun derive_hmac_key(master: ByteArray): SecretKeySpec {
    val info = HMAC_INFO.toByteArray(Charsets.UTF_8)
    val combined = ByteArray(master.size + info.size)
    System.arraycopy(master, 0, combined, 0, master.size)
    System.arraycopy(info, 0, combined, master.size, info.size)
    val digest = MessageDigest.getInstance("SHA-256").digest(combined)
    combined.fill(0)
    return SecretKeySpec(digest, "HmacSHA256")
}

fun generate_account_token(email: String, master_key: ByteArray): String {
    val hmac_key = derive_hmac_key(master_key)
    val mac = Mac.getInstance("HmacSHA256").apply { init(hmac_key) }
    val normalized = email.lowercase(java.util.Locale.ROOT).trim().toByteArray(Charsets.UTF_8)
    val signed = mac.doFinal(normalized)
    return Base64.getEncoder().encodeToString(signed)
}

fun account_token_exists(email: String, keys: List<ByteArray>, existing_tokens: Set<String>): Boolean {
    try {
        if (existing_tokens.isEmpty()) return false
        return keys.any { generate_account_token(email, it) in existing_tokens }
    } finally {
        keys.forEach { it.fill(0) }
    }
}

private fun generate_integrity_hash(
    encrypted_data: String,
    nonce: String,
    master_key: ByteArray,
): String {
    val hmac_key = derive_hmac_key(master_key)
    val mac = Mac.getInstance("HmacSHA256").apply { init(hmac_key) }
    val combined = "$encrypted_data:$nonce:$INTEGRITY_SUFFIX".toByteArray(Charsets.UTF_8)
    val signed = mac.doFinal(combined)
    return Base64.getEncoder().encodeToString(signed)
}

fun decrypt_account_data_with_keys(
    encrypted_account_data: String,
    account_data_nonce: String,
    integrity_hash: String?,
    keys: List<ByteArray>,
): ExternalAccountData? = keys.filterNot(org.astermail.android.crypto.StorageWriteKey::is_public_mail_kek).firstNotNullOfOrNull { key ->
    try {
        decrypt_account_data(encrypted_account_data, account_data_nonce, key, integrity_hash)
    } catch (cancelled: java.util.concurrent.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

class ExternalAccountDecryptException(message: String) : Exception(message)

fun decrypt_account_data(
    encrypted_account_data: String,
    account_data_nonce: String,
    master_key: ByteArray,
    integrity_hash: String? = null,
): ExternalAccountData {
    if (!integrity_hash.isNullOrEmpty()) {
        val expected = generate_integrity_hash(encrypted_account_data, account_data_nonce, master_key)
        if (!MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), integrity_hash.toByteArray(Charsets.UTF_8))) {
            throw ExternalAccountDecryptException("External account data integrity check failed")
        }
    }

    val ciphertext = Base64.getDecoder().decode(encrypted_account_data)
    val nonce = Base64.getDecoder().decode(account_data_nonce)
    val plaintext = try {
        AccountFieldRead.open_stored(master_key, nonce, ciphertext)
    } catch (t: Throwable) {
        throw ExternalAccountDecryptException("Failed to decrypt external account data")
    }

    return try {
        json.decodeFromString(ExternalAccountData.serializer(), String(plaintext, Charsets.UTF_8))
    } finally {
        plaintext.fill(0)
    }
}

fun encrypt_account_data(
    data: ExternalAccountData,
    master_key: ByteArray,
): EncryptedAccountPayload {
    val payload = data.copy(_encrypted_at = java.time.Instant.now().toString())
    val plaintext = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
    val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
    val ciphertext = AesGcm.encrypt(master_key, nonce, plaintext)
    plaintext.fill(0)

    val encrypted_b64 = Base64.getEncoder().encodeToString(ciphertext)
    val nonce_b64 = Base64.getEncoder().encodeToString(nonce)
    val integrity_hash = generate_integrity_hash(encrypted_b64, nonce_b64, master_key)

    return EncryptedAccountPayload(
        encrypted_account_data = encrypted_b64,
        account_data_nonce = nonce_b64,
        integrity_hash = integrity_hash,
    )
}
