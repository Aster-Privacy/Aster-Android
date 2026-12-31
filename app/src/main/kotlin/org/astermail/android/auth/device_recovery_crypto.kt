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

package org.astermail.android.auth

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import org.astermail.android.crypto.AES_GCM_NONCE_BYTES
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.hkdf_sha256
import org.json.JSONArray
import org.json.JSONObject

const val DEVICE_RECOVERY_INFO = "aster-device-recovery-v1"
const val DEVICE_RECOVERY_INFO_V2 = "aster-device-recovery-v2"
const val DEVICE_SNAPSHOT_FORMAT_V1 = 1
const val DEVICE_RECOVERY_INFO_V3 = "aster-device-recovery-v3"
const val DEVICE_SNAPSHOT_FORMAT_V2 = 2
const val DEVICE_SNAPSHOT_FORMAT_V3 = 3
const val DEVICE_RECOVERY_SECRET_BYTES = 32
const val DEVICE_RECOVERY_SNAPSHOT_VERSION = 1
const val MAX_DEVICE_SECRETS_PER_REQUEST = 16

class DeviceSnapshotMeta(
    val user_id: String,
    val binding_id: String,
    val snapshot_id: String,
    val source_hash: String,
)

class DeviceSnapshotPayload(
    val identity_key: String,
    val previous_keys: List<String>,
    val legacy_identity_keys: List<String>,
    val unlocked_keys: List<Pair<String, String>>,
    val storage_keys: List<String>,
    val ratchet_keys: List<JSONObject>,
    val unswept_keks: List<String> = emptyList(),
)

class DeviceSnapshotBinding(val binding_id: String?, val device_id: String?)

class DeviceSealedBytes(val iv: ByteArray, val ciphertext: ByteArray)

interface DeviceRecoveryKey {
    fun seal(plaintext: ByteArray, aad: ByteArray): DeviceSealedBytes
    fun open(iv: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray
}

fun device_snapshot_aad(user_id: String, snapshot_id: String, source_hash: String): ByteArray =
    "$DEVICE_RECOVERY_INFO|$user_id|$snapshot_id|$source_hash".toByteArray(Charsets.UTF_8)

fun device_snapshot_aad_v2(
    user_id: String,
    device_id: String,
    snapshot_id: String,
    source_hash: String,
    inner_format: Int,
): ByteArray =
    "$DEVICE_RECOVERY_INFO_V2|$user_id|$device_id|$snapshot_id|$source_hash|$inner_format"
        .toByteArray(Charsets.UTF_8)

fun length_prefixed_fields(vararg fields: String): ByteArray {
    val out = ByteArrayOutputStream()
    for (field in fields) {
        val bytes = field.toByteArray(Charsets.UTF_8)
        out.write(ByteBuffer.allocate(4).putInt(bytes.size).array())
        out.write(bytes)
    }
    return out.toByteArray()
}

fun device_snapshot_aad_v3(
    user_id: String,
    binding_id: String,
    snapshot_id: String,
    source_hash: String,
    inner_format: Int,
    legacy_device_id: String,
): ByteArray =
    length_prefixed_fields(
        DEVICE_RECOVERY_INFO_V3,
        user_id,
        binding_id,
        snapshot_id,
        source_hash,
        inner_format.toString(),
        legacy_device_id,
    )

private fun record_outer_aad(record: DeviceSnapshotRecord): ByteArray? = when (record.format) {
    DEVICE_SNAPSHOT_FORMAT_V1 -> device_snapshot_aad(record.user_id, record.snapshot_id, record.source_hash)
    DEVICE_SNAPSHOT_FORMAT_V2 -> if (record.device_id.isEmpty()) {
        null
    } else {
        device_snapshot_aad_v2(
            record.user_id,
            record.device_id,
            record.snapshot_id,
            record.source_hash,
            record.inner_format,
        )
    }
    DEVICE_SNAPSHOT_FORMAT_V3 -> if (record.binding_id.isEmpty()) {
        null
    } else {
        device_snapshot_aad_v3(
            record.user_id,
            record.binding_id,
            record.snapshot_id,
            record.source_hash,
            record.inner_format,
            record.device_id,
        )
    }
    else -> null
}

private fun record_inner_aad(record: DeviceSnapshotRecord): ByteArray? = when (record.inner_format) {
    DEVICE_SNAPSHOT_FORMAT_V1 -> device_snapshot_aad(record.user_id, record.snapshot_id, record.source_hash)
    DEVICE_SNAPSHOT_FORMAT_V2 -> if (record.format == DEVICE_SNAPSHOT_FORMAT_V1 || record.device_id.isEmpty()) {
        null
    } else {
        device_snapshot_aad_v2(
            record.user_id,
            record.device_id,
            record.snapshot_id,
            record.source_hash,
            DEVICE_SNAPSHOT_FORMAT_V2,
        )
    }
    DEVICE_SNAPSHOT_FORMAT_V3 -> if (record.format == DEVICE_SNAPSHOT_FORMAT_V3) record_outer_aad(record) else null
    else -> null
}

fun vault_ciphertext_hash(encrypted_vault: String): String {
    val bytes = Base64.getDecoder().decode(encrypted_vault)
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
}

fun same_vault_ciphertext(a: String, b: String): Boolean =
    runCatching { vault_ciphertext_hash(a) == vault_ciphertext_hash(b) }.getOrDefault(false)

fun random_device_secret(random: SecureRandom = SecureRandom()): ByteArray {
    val secret = ByteArray(DEVICE_RECOVERY_SECRET_BYTES)
    do {
        random.nextBytes(secret)
    } while (secret.all { it == 0.toByte() })
    return secret
}

private fun derive_inner_key(secret: ByteArray, snapshot_id: String, info: String = DEVICE_RECOVERY_INFO): ByteArray =
    hkdf_sha256(
        secret,
        snapshot_id.toByteArray(Charsets.UTF_8),
        info.toByteArray(Charsets.UTF_8),
        32,
    )

private fun inner_info(inner_format: Int): String? = when (inner_format) {
    DEVICE_SNAPSHOT_FORMAT_V1 -> DEVICE_RECOVERY_INFO
    DEVICE_SNAPSHOT_FORMAT_V2 -> DEVICE_RECOVERY_INFO_V2
    DEVICE_SNAPSHOT_FORMAT_V3 -> DEVICE_RECOVERY_INFO_V3
    else -> null
}

fun encode_device_snapshot_payload(payload: DeviceSnapshotPayload): ByteArray {
    val unlocked = JSONArray()
    for ((armored, unlocked_armored) in payload.unlocked_keys) {
        unlocked.put(JSONArray().put(armored).put(unlocked_armored))
    }
    val ratchet = JSONArray()
    for (entry in payload.ratchet_keys) ratchet.put(entry)
    val json = JSONObject()
        .put("v", DEVICE_RECOVERY_SNAPSHOT_VERSION)
        .put("identity_key", payload.identity_key)
        .put("previous_keys", JSONArray(payload.previous_keys))
        .put("legacy_identity_keys", JSONArray(payload.legacy_identity_keys))
        .put("unlocked_keys", unlocked)
        .put("storage_keys", JSONArray(payload.storage_keys))
        .put("ratchet_keys", ratchet)
        .put("unswept_keks", JSONArray(payload.unswept_keks))
    return json.toString().toByteArray(Charsets.UTF_8)
}

private fun json_string_list(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    return (0 until array.length()).mapNotNull { array.optString(it, "").takeIf { value -> value.isNotEmpty() } }
}

fun decode_device_snapshot_payload(bytes: ByteArray): DeviceSnapshotPayload? {
    val json = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull() ?: return null
    if (json.optInt("v", 0) != DEVICE_RECOVERY_SNAPSHOT_VERSION) return null
    val identity_key = json.optString("identity_key", "")
    if (identity_key.isEmpty()) return null

    val unlocked = mutableListOf<Pair<String, String>>()
    json.optJSONArray("unlocked_keys")?.let { array ->
        for (i in 0 until array.length()) {
            val pair = array.optJSONArray(i) ?: continue
            if (pair.length() != 2) continue
            val armored = pair.optString(0, "")
            val unlocked_armored = pair.optString(1, "")
            if (armored.isEmpty() || unlocked_armored.isEmpty()) continue
            unlocked.add(armored to unlocked_armored)
        }
    }

    val ratchet = mutableListOf<JSONObject>()
    json.optJSONArray("ratchet_keys")?.let { array ->
        for (i in 0 until array.length()) array.optJSONObject(i)?.let { ratchet.add(it) }
    }

    return DeviceSnapshotPayload(
        identity_key = identity_key,
        previous_keys = json_string_list(json.optJSONArray("previous_keys")),
        legacy_identity_keys = json_string_list(json.optJSONArray("legacy_identity_keys")),
        unlocked_keys = unlocked,
        storage_keys = json_string_list(json.optJSONArray("storage_keys")),
        ratchet_keys = ratchet,
        unswept_keks = json_string_list(json.optJSONArray("unswept_keks")),
    )
}

fun seal_device_snapshot(
    payload: DeviceSnapshotPayload,
    secret: ByteArray,
    device_key: DeviceRecoveryKey,
    meta: DeviceSnapshotMeta,
    random: SecureRandom = SecureRandom(),
): DeviceSealedBytes {
    require(meta.binding_id.isNotEmpty())
    val aad = device_snapshot_aad_v3(
        meta.user_id,
        meta.binding_id,
        meta.snapshot_id,
        meta.source_hash,
        DEVICE_SNAPSHOT_FORMAT_V3,
        "",
    )
    val inner_key = derive_inner_key(secret, meta.snapshot_id, DEVICE_RECOVERY_INFO_V3)
    val plaintext = encode_device_snapshot_payload(payload)
    val nonce = ByteArray(AES_GCM_NONCE_BYTES).also { random.nextBytes(it) }
    try {
        val inner = AesGcm.encrypt(inner_key, nonce, plaintext, aad)
        val combined = nonce + inner
        try {
            return device_key.seal(combined, aad)
        } finally {
            combined.fill(0)
        }
    } finally {
        inner_key.fill(0)
        plaintext.fill(0)
    }
}

fun open_device_snapshot(
    record: DeviceSnapshotRecord,
    secret: ByteArray,
    device_key: DeviceRecoveryKey,
    binding: DeviceSnapshotBinding,
    legacy_formats: Set<Int>,
): DeviceSnapshotPayload? {
    val bound = when (record.format) {
        DEVICE_SNAPSHOT_FORMAT_V1 -> DEVICE_SNAPSHOT_FORMAT_V1 in legacy_formats
        DEVICE_SNAPSHOT_FORMAT_V2 -> DEVICE_SNAPSHOT_FORMAT_V2 in legacy_formats &&
            !binding.device_id.isNullOrEmpty() &&
            record.device_id == binding.device_id
        DEVICE_SNAPSHOT_FORMAT_V3 -> !binding.binding_id.isNullOrEmpty() && record.binding_id == binding.binding_id
        else -> false
    }
    if (!bound) return null
    val outer_aad = record_outer_aad(record) ?: return null
    val inner_aad = record_inner_aad(record) ?: return null
    val info = inner_info(record.inner_format) ?: return null
    val combined = runCatching { device_key.open(record.iv, record.sealed, outer_aad) }.getOrNull() ?: return null
    if (combined.size <= AES_GCM_NONCE_BYTES) {
        combined.fill(0)
        return null
    }
    val inner_key = derive_inner_key(secret, record.snapshot_id, info)
    try {
        val plaintext = runCatching {
            AesGcm.decrypt(
                inner_key,
                combined.copyOfRange(0, AES_GCM_NONCE_BYTES),
                combined.copyOfRange(AES_GCM_NONCE_BYTES, combined.size),
                inner_aad,
            )
        }.getOrNull() ?: return null
        try {
            return decode_device_snapshot_payload(plaintext)
        } finally {
            plaintext.fill(0)
        }
    } finally {
        inner_key.fill(0)
        combined.fill(0)
    }
}

fun rewrap_legacy_device_snapshot(
    record: DeviceSnapshotRecord,
    device_key: DeviceRecoveryKey,
    binding_id: String,
    device_id: String?,
): DeviceSnapshotRecord? {
    if (binding_id.isEmpty()) return null
    val kept_device = when (record.format) {
        DEVICE_SNAPSHOT_FORMAT_V1 -> ""
        DEVICE_SNAPSHOT_FORMAT_V2 -> {
            if (device_id.isNullOrEmpty() || record.device_id != device_id) return null
            record.device_id
        }
        else -> return null
    }
    val inner_format = if (record.format == DEVICE_SNAPSHOT_FORMAT_V1) DEVICE_SNAPSHOT_FORMAT_V1 else record.inner_format
    if (inner_format != DEVICE_SNAPSHOT_FORMAT_V1 && inner_format != DEVICE_SNAPSHOT_FORMAT_V2) return null
    val legacy_aad = record_outer_aad(record) ?: return null
    val combined = runCatching { device_key.open(record.iv, record.sealed, legacy_aad) }.getOrNull() ?: return null
    try {
        if (combined.size <= AES_GCM_NONCE_BYTES) return null
        val bound_aad = device_snapshot_aad_v3(
            record.user_id,
            binding_id,
            record.snapshot_id,
            record.source_hash,
            inner_format,
            kept_device,
        )
        val sealed = runCatching { device_key.seal(combined, bound_aad) }.getOrNull() ?: return null
        return DeviceSnapshotRecord(
            snapshot_id = record.snapshot_id,
            user_id = record.user_id,
            source_hash = record.source_hash,
            created_at = record.created_at,
            iv = sealed.iv,
            sealed = sealed.ciphertext,
            format = DEVICE_SNAPSHOT_FORMAT_V3,
            device_id = kept_device,
            inner_format = inner_format,
            binding_id = binding_id,
        )
    } finally {
        combined.fill(0)
    }
}
