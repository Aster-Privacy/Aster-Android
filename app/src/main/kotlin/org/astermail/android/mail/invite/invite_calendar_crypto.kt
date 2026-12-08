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

package org.astermail.android.mail.invite

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.json.Json
import org.astermail.android.crypto.AesGcm

const val calendar_key_suffix = "astermail-calendar-v1"
const val calendar_data_context = "astermail-calendar-v2"
const val calendar_nonce_size = 12
const val calendar_format_v2_byte: Byte = 0x02
const val calendar_blob_max_bytes = 4096
const val event_blob_max_bytes = 65536

val calendar_json: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = true
}

data class encrypted_payload(
    val encrypted_blob: String,
    val blob_nonce: String,
)

data class calendar_binding(
    val calendar_id: String,
    val event_id: String? = null,
)

data class calendar_decrypt_result(
    val plaintext: String,
    val bound: Boolean,
    val format: Int = if (bound) 2 else 1,
    val current: Boolean = false,
)

class calendar_keys(
    val write_kek: ByteArray?,
    val read_keks: List<ByteArray>,
    val legacy_keys: List<ByteArray>,
    val v3: calendar_v3_keyring = calendar_v3_keyring.empty,
) {
    constructor(
        write_kek: ByteArray?,
        read_keks: List<ByteArray>,
        legacy_key: ByteArray,
        v3: calendar_v3_keyring = calendar_v3_keyring.empty,
    ) : this(write_kek, read_keks, listOf(legacy_key), v3)

    init {
        require(legacy_keys.isNotEmpty())
    }

    val legacy_key: ByteArray get() = legacy_keys.first()

    val write_format: Int get() = when {
        v3.has_pq -> calendar_format_v3
        else -> 2
    }

    val writes_v2: Boolean get() = write_format >= 2

    val has_pq: Boolean get() = v3.has_pq

    val can_write: Boolean get() = if (v3.has_pq) v3.write != null else write_kek != null

    fun encrypt(plaintext_json: String, binding: calendar_binding, nonce: ByteArray? = null): encrypted_payload {
        if (v3.has_pq) {
            val key = v3.write ?: throw calendar_v3_unavailable_exception()
            return encrypt_calendar_payload_v3(key, plaintext_json, binding, nonce)
        }
        val key = write_kek ?: throw calendar_v3_unavailable_exception()
        return encrypt_calendar_payload_v2(key, plaintext_json, binding, nonce)
    }

    fun decrypt(encrypted_blob: String, blob_nonce: String, binding: calendar_binding): String =
        decrypt_detailed(encrypted_blob, blob_nonce, binding).plaintext

    fun decrypt_detailed(encrypted_blob: String, blob_nonce: String, binding: calendar_binding): calendar_decrypt_result {
        if (is_v3_blob(encrypted_blob)) {
            val result = decrypt_calendar_payload_v3(v3, encrypted_blob, blob_nonce, binding)
            return calendar_decrypt_result(result.plaintext, bound = true, format = calendar_format_v3, current = result.current)
        }
        return decrypt_calendar_record_detailed(read_keks, encrypted_blob, blob_nonce, binding)
    }

    fun needs_rewrite(result: calendar_decrypt_result): Boolean =
        if (v3.has_pq) !(result.format == calendar_format_v3 && result.current) else calendar_record_level(result) < 2

    fun clear() {
        write_kek?.fill(0)
        read_keks.forEach { it.fill(0) }
        legacy_keys.forEach { it.fill(0) }
        v3.clear()
    }
}

fun calendar_record_level(result: calendar_decrypt_result): Int = when {
    result.format == calendar_format_v3 -> 3
    result.format == 2 && result.bound -> 2
    else -> 1
}

fun calendar_record_rejected(level: Int, in_v3_ledger: Boolean, in_bound_ledger: Boolean): Boolean =
    (level < 3 && in_v3_ledger) || (level < 2 && in_bound_ledger)

fun derive_calendar_key(identity_key: String): ByteArray =
    MessageDigest.getInstance("SHA-256").digest((identity_key + calendar_key_suffix).toByteArray(Charsets.UTF_8))

fun encode_binding(calendar_id: String, event_id: String? = null): ByteArray =
    listOf("event_id=" + (event_id ?: ""), "calendar_id=$calendar_id", "version=2")
        .joinToString("\n")
        .toByteArray(Charsets.UTF_8)

fun encode_binding(binding: calendar_binding): ByteArray = encode_binding(binding.calendar_id, binding.event_id)

fun encrypt_calendar_payload_v2(
    key: ByteArray,
    plaintext_json: String,
    binding: calendar_binding,
    nonce: ByteArray? = null,
): encrypted_payload {
    val iv = nonce ?: ByteArray(calendar_nonce_size).also { SecureRandom().nextBytes(it) }
    val ciphertext = AesGcm.encrypt(key, iv, plaintext_json.toByteArray(Charsets.UTF_8), encode_binding(binding))
    val framed = ByteArray(ciphertext.size + 1)
    framed[0] = calendar_format_v2_byte
    ciphertext.copyInto(framed, 1)
    return encrypted_payload(
        encrypted_blob = Base64.getEncoder().encodeToString(framed),
        blob_nonce = Base64.getEncoder().encodeToString(iv),
    )
}

fun is_v2_blob(encrypted_blob: String): Boolean {
    val bytes = runCatching { Base64.getDecoder().decode(encrypted_blob.trim()) }.getOrNull() ?: return false
    return bytes.isNotEmpty() && bytes[0] == calendar_format_v2_byte
}

fun decrypt_calendar_payload_v2_detailed(
    keys: List<ByteArray>,
    encrypted_blob: String,
    blob_nonce: String,
    binding: calendar_binding,
): calendar_decrypt_result? {
    val framed = Base64.getDecoder().decode(encrypted_blob.trim())
    if (framed.isEmpty() || framed[0] != calendar_format_v2_byte) return null
    val iv = Base64.getDecoder().decode(blob_nonce.trim())
    val ciphertext = framed.copyOfRange(1, framed.size)
    val aad = encode_binding(binding)
    for (key in keys) {
        val plain = runCatching { AesGcm.decrypt(key, iv, ciphertext, aad) }.getOrNull() ?: continue
        return calendar_decrypt_result(String(plain, Charsets.UTF_8), bound = true)
    }
    return null
}

fun decrypt_calendar_payload_v2(
    keys: List<ByteArray>,
    encrypted_blob: String,
    blob_nonce: String,
    binding: calendar_binding,
): String? = decrypt_calendar_payload_v2_detailed(keys, encrypted_blob, blob_nonce, binding)?.plaintext

fun decrypt_calendar_record_detailed(
    read_keks: List<ByteArray>,
    encrypted_blob: String,
    blob_nonce: String,
    binding: calendar_binding,
): calendar_decrypt_result {
    if (is_v2_blob(encrypted_blob)) {
        decrypt_calendar_payload_v2_detailed(read_keks, encrypted_blob, blob_nonce, binding)?.let { return it }
    }
    throw calendar_record_rejected_exception()
}

fun encrypt_calendar_payload(key: ByteArray, plaintext_json: String, nonce: ByteArray? = null): encrypted_payload {
    val iv = nonce ?: ByteArray(calendar_nonce_size).also { SecureRandom().nextBytes(it) }
    val ciphertext = AesGcm.encrypt(key, iv, plaintext_json.toByteArray(Charsets.UTF_8))
    return encrypted_payload(
        encrypted_blob = Base64.getEncoder().encodeToString(ciphertext),
        blob_nonce = Base64.getEncoder().encodeToString(iv),
    )
}

fun decrypt_calendar_payload(key: ByteArray, encrypted_blob: String, blob_nonce: String): String {
    val ciphertext = Base64.getDecoder().decode(encrypted_blob.trim())
    val iv = Base64.getDecoder().decode(blob_nonce.trim())
    return String(AesGcm.decrypt(key, iv, ciphertext), Charsets.UTF_8)
}

fun encode_calendar_blob(blob: calendar_blob): String = calendar_json.encodeToString(calendar_blob.serializer(), blob)

fun decode_calendar_blob(json: String): calendar_blob = calendar_json.decodeFromString(calendar_blob.serializer(), json)

fun encode_event_blob(blob: event_blob): String = calendar_json.encodeToString(event_blob.serializer(), blob)

fun decode_event_blob(json: String): event_blob = calendar_json.decodeFromString(event_blob.serializer(), json)
