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
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.crypto.AesGcm
import org.astermail.android.mail.ratchet.expand_pq_identity_secret

const val calendar_format_v3 = 3
const val calendar_format_v3_byte: Byte = 0x03
const val calendar_v3_key_id_bytes = 16
const val calendar_pq_secret_bytes = 2400
private const val calendar_v3_salt_prefix = "astermail-calendar-v3-pq"
private const val calendar_v3_key_info = "astermail-calendar-v3"
private const val calendar_v3_key_id_prefix = "astermail-calendar-v3-id"

class calendar_key_missing_exception(message: String) : IllegalStateException(message)

class calendar_v3_unavailable_exception : IllegalStateException("account key is not loaded")

class calendar_record_rejected_exception : IllegalStateException("calendar blob rejected")

class calendar_v3_key(val id: String, val key: ByteArray)

class calendar_v3_keyring(
    val has_pq: Boolean,
    val write: calendar_v3_key?,
    val read: Map<String, calendar_v3_key>,
) {
    fun clear() {
        write?.key?.fill(0)
        read.values.forEach { it.key.fill(0) }
    }

    companion object {
        val empty: calendar_v3_keyring get() = calendar_v3_keyring(false, null, emptyMap())
    }
}

data class calendar_v3_decrypt_result(
    val plaintext: String,
    val current: Boolean,
)

class calendar_pq_secrets(
    val current: ByteArray?,
    val all: List<ByteArray>,
)

private fun to_hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

fun encode_binding_v3(binding: calendar_binding): ByteArray {
    require(binding.calendar_id.isNotEmpty()) { "calendar binding requires a calendar id" }
    return listOf("event_id=" + (binding.event_id ?: ""), "calendar_id=${binding.calendar_id}", "version=3")
        .joinToString("\n")
        .toByteArray(Charsets.UTF_8)
}

fun calendar_pq_salt(pq_secret: ByteArray): ByteArray {
    require(pq_secret.size == calendar_pq_secret_bytes) { "invalid post-quantum identity secret" }
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(calendar_v3_salt_prefix.toByteArray(Charsets.UTF_8))
    digest.update(pq_secret)
    return digest.digest()
}

private fun calendar_hkdf_sha256(ikm: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
    val extract = Mac.getInstance("HmacSHA256")
    extract.init(SecretKeySpec(salt, "HmacSHA256"))
    val prk = extract.doFinal(ikm)
    try {
        val expand = Mac.getInstance("HmacSHA256")
        expand.init(SecretKeySpec(prk, "HmacSHA256"))
        expand.update(info)
        expand.update(0x01)
        return expand.doFinal()
    } finally {
        prk.fill(0)
    }
}

fun derive_calendar_v3_key(raw_base: ByteArray, salt: ByteArray): calendar_v3_key {
    require(raw_base.size == 32) { "invalid calendar base key" }
    val key = calendar_hkdf_sha256(raw_base, salt, calendar_v3_key_info.toByteArray(Charsets.UTF_8))
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(calendar_v3_key_id_prefix.toByteArray(Charsets.UTF_8))
    digest.update(key)
    val id = digest.digest().copyOfRange(0, calendar_v3_key_id_bytes)
    return calendar_v3_key(to_hex(id), key)
}

fun derive_calendar_v3_key_from_raw(raw_base: ByteArray, pq_secret: ByteArray): calendar_v3_key =
    derive_calendar_v3_key(raw_base, calendar_pq_salt(pq_secret))

fun build_calendar_v3_keyring(
    write_base: ByteArray?,
    bases: List<ByteArray>,
    pq: calendar_pq_secrets,
): calendar_v3_keyring {
    if (pq.all.isEmpty()) return calendar_v3_keyring.empty
    val salts = pq.all.map { calendar_pq_salt(it) }
    val current_index = pq.current?.let { current -> pq.all.indexOfFirst { it.contentEquals(current) } } ?: -1
    val read = LinkedHashMap<String, calendar_v3_key>()
    var write: calendar_v3_key? = null
    if (write_base != null && write_base.size == 32 && current_index >= 0) {
        write = derive_calendar_v3_key(write_base, salts[current_index])
        read[write.id] = write
    }
    for (base in bases) {
        if (base.size != 32) continue
        for (salt in salts) {
            val derived = derive_calendar_v3_key(base, salt)
            if (read.containsKey(derived.id)) derived.key.fill(0) else read[derived.id] = derived
        }
    }
    return calendar_v3_keyring(has_pq = true, write = write, read = read)
}

private fun decode_pq_secret(
    secret_b64: String?,
    seed_b64: String?,
    expand_seed: (String) -> String?,
): ByteArray? = runCatching {
    val resolved = secret_b64?.takeIf { it.isNotBlank() }
        ?: seed_b64?.takeIf { it.isNotBlank() }?.let(expand_seed)
        ?: return null
    Base64.getDecoder().decode(resolved.trim()).takeIf { it.size == calendar_pq_secret_bytes }
}.getOrNull()

private fun JsonObject.string_field(name: String): String? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

fun resolve_calendar_pq_secrets(
    current_secret_b64: String?,
    current_seed_b64: String?,
    previous_keys_json: String?,
    expand_seed: (String) -> String? = ::expand_pq_identity_secret,
): calendar_pq_secrets {
    val all = ArrayList<ByteArray>()
    fun remember(bytes: ByteArray?): ByteArray? {
        if (bytes == null) return null
        all.firstOrNull { it.contentEquals(bytes) }?.let { return it }
        all.add(bytes)
        return bytes
    }
    val current = remember(decode_pq_secret(current_secret_b64, current_seed_b64, expand_seed))
    val previous = previous_keys_json?.takeIf { it.isNotBlank() }?.let {
        runCatching { calendar_json.parseToJsonElement(it) as? JsonArray }.getOrNull()
    }.orEmpty()
    for (entry in previous) {
        val obj = entry as? JsonObject ?: continue
        remember(
            decode_pq_secret(
                obj.string_field("ratchet_pq_identity_key"),
                obj.string_field("ratchet_pq_identity_seed"),
                expand_seed,
            ),
        )
    }
    return calendar_pq_secrets(current = current, all = all)
}

private fun decode_framed(encrypted_blob: String): ByteArray? =
    runCatching { Base64.getDecoder().decode(encrypted_blob.trim()) }.getOrNull()

fun is_v3_blob(encrypted_blob: String): Boolean {
    val bytes = decode_framed(encrypted_blob) ?: return false
    return bytes.isNotEmpty() && bytes[0] == calendar_format_v3_byte
}

fun v3_blob_key_id(encrypted_blob: String): String? {
    val bytes = decode_framed(encrypted_blob) ?: return null
    if (bytes.size <= 1 + calendar_v3_key_id_bytes || bytes[0] != calendar_format_v3_byte) return null
    return to_hex(bytes.copyOfRange(1, 1 + calendar_v3_key_id_bytes))
}

fun encrypt_calendar_payload_v3(
    key: calendar_v3_key,
    plaintext_json: String,
    binding: calendar_binding,
    nonce: ByteArray? = null,
): encrypted_payload {
    val aad = encode_binding_v3(binding)
    val iv = nonce ?: ByteArray(calendar_nonce_size).also { SecureRandom().nextBytes(it) }
    require(iv.size == calendar_nonce_size)
    val id = key.id.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    require(id.size == calendar_v3_key_id_bytes)
    val ciphertext = AesGcm.encrypt(key.key, iv, plaintext_json.toByteArray(Charsets.UTF_8), aad)
    val framed = ByteArray(1 + id.size + ciphertext.size)
    framed[0] = calendar_format_v3_byte
    id.copyInto(framed, 1)
    ciphertext.copyInto(framed, 1 + id.size)
    return encrypted_payload(
        encrypted_blob = Base64.getEncoder().encodeToString(framed),
        blob_nonce = Base64.getEncoder().encodeToString(iv),
    )
}

fun decrypt_calendar_payload_v3(
    keyring: calendar_v3_keyring,
    encrypted_blob: String,
    blob_nonce: String,
    binding: calendar_binding,
): calendar_v3_decrypt_result {
    val framed = decode_framed(encrypted_blob)
    val iv = runCatching { Base64.getDecoder().decode(blob_nonce.trim()) }.getOrNull()
    if (framed == null || framed.size <= 1 + calendar_v3_key_id_bytes || framed[0] != calendar_format_v3_byte ||
        iv == null || iv.size != calendar_nonce_size
    ) {
        throw IllegalStateException("calendar blob is not a v3 record")
    }
    val id = to_hex(framed.copyOfRange(1, 1 + calendar_v3_key_id_bytes))
    val key = keyring.read[id] ?: throw calendar_key_missing_exception("calendar key is not available")
    val ciphertext = framed.copyOfRange(1 + calendar_v3_key_id_bytes, framed.size)
    val plain = AesGcm.decrypt(key.key, iv, ciphertext, encode_binding_v3(binding))
    return calendar_v3_decrypt_result(String(plain, Charsets.UTF_8), current = keyring.write?.id == id)
}
