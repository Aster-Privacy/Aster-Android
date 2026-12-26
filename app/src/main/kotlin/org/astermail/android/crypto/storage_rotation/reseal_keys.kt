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
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.astermail.android.crypto.AccountFieldRead
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.mail.ratchet.RatchetStateStore
import org.json.JSONObject

const val ESCROW_HKDF_SALT = "Aster_Mail_Plaintext_Escrow"
const val ESCROW_HKDF_INFO = "plaintext_escrow_key"
const val RATCHET_HKDF_SALT = "Aster Mail_Ratchet_State_Encryption"
const val RATCHET_HKDF_INFO = "ratchet_state_key"
const val METADATA_HKDF_SALT = "aster-metadata-salt-v1"
const val METADATA_HKDF_INFO_PREFIX = "aster-metadata-encryption-v1:"
const val RESEAL_NONCE_LENGTH = 12
const val RESEAL_KEY_LENGTH = 32

data class SealedValue(val ciphertext: String, val nonce: String)

data class VaultKeyView(
    val data_kek: String?,
    val data_kek_random: Boolean,
    val storage_rekey_state: String?,
    val prior_keys: List<String>,
    val legacy_keks: List<String>,
    val server_known_kek_ids: List<String> = emptyList(),
    val retired_key_hashes: List<String> = emptyList(),
) {
    companion object {
        fun of(vault: JSONObject): VaultKeyView {
            val rekey = vault.optJSONObject("storage_rekey")
            val prior = rekey?.optJSONArray("prior_keys")
            val legacy = vault.optJSONArray("legacy_keks")
            val prior_values = ArrayList<String>()
            for (i in 0 until (prior?.length() ?: 0)) {
                val value = prior?.optString(i, "").orEmpty()
                if (value.isNotBlank()) prior_values.add(value)
            }
            val legacy_values = ArrayList<String>()
            for (i in 0 until (legacy?.length() ?: 0)) {
                val value = legacy?.optJSONObject(i)?.optString("k", "").orEmpty()
                if (value.isNotBlank()) legacy_values.add(value)
            }
            return VaultKeyView(
                data_kek = vault.optString("data_kek", "").takeIf { it.isNotBlank() },
                data_kek_random = vault.opt("data_kek_random") == true,
                storage_rekey_state = rekey?.optString("state", "")?.takeIf { it.isNotBlank() },
                prior_keys = prior_values,
                legacy_keks = legacy_values,
                server_known_kek_ids = (server_known_kek_ids(vault) + pending_kek_ids(vault)).distinct(),
                retired_key_hashes = vault_retired_hashes(vault),
            )
        }
    }
}

fun decode_b64(value: String?): ByteArray? {
    if (value.isNullOrEmpty()) return null
    return runCatching { Base64.getDecoder().decode(value.trim()) }.getOrNull()
}

fun encode_b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

fun hmac_sha256(key: ByteArray, data: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    return mac.doFinal(data)
}

fun hkdf_sha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = RESEAL_KEY_LENGTH): ByteArray {
    val prk = hmac_sha256(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
    val out = ByteArray(length)
    var previous = ByteArray(0)
    var offset = 0
    var counter = 1
    while (offset < length) {
        previous = hmac_sha256(prk, previous + info + byteArrayOf(counter.toByte()))
        val take = minOf(previous.size, length - offset)
        System.arraycopy(previous, 0, out, offset, take)
        offset += take
        counter += 1
    }
    prk.fill(0)
    return out
}

fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

fun derive_escrow_key(raw: ByteArray): ByteArray =
    hkdf_sha256(raw, ESCROW_HKDF_SALT.toByteArray(), ESCROW_HKDF_INFO.toByteArray())

fun derive_ratchet_key(raw: ByteArray): ByteArray =
    hkdf_sha256(raw, RATCHET_HKDF_SALT.toByteArray(), RATCHET_HKDF_INFO.toByteArray())

fun derive_metadata_key(raw: ByteArray, context: String): ByteArray =
    hkdf_sha256(raw, METADATA_HKDF_SALT.toByteArray(), (METADATA_HKDF_INFO_PREFIX + context).toByteArray())

fun derive_hmac_key(raw: ByteArray, info: String): ByteArray = sha256(raw + info.toByteArray(Charsets.UTF_8))

fun storage_key_id(raw: ByteArray): String = encode_b64(sha256(raw).copyOf(12))

fun gcm_open(key: ByteArray, ciphertext: ByteArray, nonce: ByteArray, aad: ByteArray? = null): ByteArray? {
    if (nonce.isEmpty() || key.size != RESEAL_KEY_LENGTH) return null
    if (aad == null && AccountFieldRead.framed(ciphertext)) {
        return runCatching { AccountFieldRead.open_stored(key, nonce, ciphertext) }.getOrNull()
    }
    return runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        if (aad != null) cipher.updateAAD(aad)
        cipher.doFinal(ciphertext)
    }.getOrNull()
}

private val seal_random = SecureRandom()

fun gcm_seal(
    key: ByteArray,
    plaintext: ByteArray,
    aad: ByteArray? = null,
    nonce: ByteArray = ByteArray(RESEAL_NONCE_LENGTH).also { seal_random.nextBytes(it) },
): SealedValue {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
    if (aad != null) cipher.updateAAD(aad)
    return SealedValue(encode_b64(cipher.doFinal(plaintext)), encode_b64(nonce))
}

fun open_with_any(keys: MutableList<ByteArray>, ciphertext: ByteArray, nonce: ByteArray, aad: ByteArray? = null): ByteArray? {
    for (i in keys.indices) {
        val opened = gcm_open(keys[i], ciphertext, nonce, aad) ?: continue
        if (i > 0 && !StorageWriteKey.is_public_mail_kek(keys[i])) keys.add(0, keys.removeAt(i))
        return opened
    }
    return null
}

fun collect_old_storage_raws(
    view: VaultKeyView,
    extra: List<ByteArray> = emptyList(),
    refused: List<ByteArray> = emptyList(),
    constant_materials: List<String?> = emptyList(),
): MutableList<ByteArray> {
    val current = decode_b64(view.data_kek)?.takeIf { it.size == RESEAL_KEY_LENGTH }
    val variants = StorageWriteKey.placeholder_variant_keys(constant_materials)
    val out = ArrayList<ByteArray>()
    fun consider(raw: ByteArray?) {
        if (raw == null) return
        val rejected = raw.size != RESEAL_KEY_LENGTH ||
            StorageWriteKey.is_public_mail_kek(raw) ||
            variants.any { MessageDigest.isEqual(it, raw) } ||
            refused.any { it.size == raw.size && MessageDigest.isEqual(it, raw) } ||
            (current != null && MessageDigest.isEqual(raw, current)) ||
            out.any { MessageDigest.isEqual(it, raw) }
        if (rejected) {
            raw.fill(0)
            return
        }
        out.add(raw)
    }
    view.prior_keys.forEach { consider(decode_b64(it)) }
    view.legacy_keks.forEach { consider(decode_b64(it)) }
    extra.forEach { consider(it.copyOf()) }
    current?.fill(0)
    variants.forEach { it.fill(0) }
    return out
}

class ResealKeys(
    private val new_raw: ByteArray,
    private val old_raws: List<ByteArray>,
    private val held_raws: List<ByteArray> = emptyList(),
    val hold_unreadable: Boolean = false,
    private val readable_raws: List<ByteArray> = emptyList(),
    server_known_ids: Collection<String> = emptyList(),
    retired_hashes: Collection<String> = emptyList(),
    probe_hashes: Collection<String> = emptyList(),
    derive_step: (ByteArray) -> Unit = {},
) {
    val old_ratchet_raw: MutableList<ByteArray> =
        StorageWriteKey.not_retired(old_raws.filter { server_known_kek_id(it) !in server_known_ids }, retired_hashes + probe_hashes)
            .toMutableList()
    val probe_ratchet_raw: List<ByteArray> =
        (old_raws + held_raws).filter { StorageWriteKey.retired_key_hash(it) in probe_hashes }
    val listed_raws: List<ByteArray> = old_raws.filter { server_known_kek_id(it) in server_known_ids }
    val key_id: String = storage_key_id(new_raw)
    private val derived = derive_reseal_material(new_raw, old_raws, old_ratchet_raw, held_raws, readable_raws, probe_ratchet_raw, derive_step)
    val new_aes: ByteArray = new_raw
    val reseal_mark: ByteArray = derive_reseal_mark_key(new_raw)
    val new_escrow: ByteArray = derived.new_escrow
    val new_ratchet: ByteArray = derived.new_ratchet
    val new_ratchet_sync: ByteArray = derived.new_ratchet_sync
    val old_aes: MutableList<ByteArray> = old_raws.toMutableList()
    val old_escrow: MutableList<ByteArray> = derived.old_escrow
    val old_bound_escrow: MutableList<ByteArray> = derived.old_escrow
        .filterIndexed { index, _ -> old_ratchet_raw.any { it === old_raws[index] } }
        .toMutableList()
    val old_ratchet: MutableList<ByteArray> = derived.old_ratchet
    val old_ratchet_sync: MutableList<ByteArray> = derived.old_ratchet_sync
    val held_escrow: List<ByteArray> = derived.held_escrow
    val readable_aes: List<ByteArray> = readable_raws
    val readable_escrow: List<ByteArray> = derived.readable_escrow
    val readable_ratchet: List<ByteArray> = derived.readable_ratchet
    val readable_ratchet_sync: List<ByteArray> = derived.readable_ratchet_sync
    val probe_ratchet: List<ByteArray> = derived.probe_ratchet
    val probe_ratchet_sync: List<ByteArray> = derived.probe_ratchet_sync
    private val readable_metadata_cache = HashMap<String, List<ByteArray>>()
    private val hmac_cache = HashMap<String, ByteArray>()
    private val old_hmac_cache = HashMap<String, List<ByteArray>>()
    private val metadata_cache = HashMap<String, ByteArray>()
    private val old_metadata_cache = HashMap<String, MutableList<ByteArray>>()
    private var disposed = false

    val old_count: Int get() = old_raws.size

    fun hmac(info: String): ByteArray = hmac_cache.getOrPut(info) { derive_hmac_key(new_raw, info) }

    fun old_hmacs(info: String): List<ByteArray> = old_hmac_cache.getOrPut(info) {
        old_raws.map { derive_hmac_key(it, info) }
    }

    fun metadata_key(context: String): ByteArray =
        metadata_cache.getOrPut(context) { derive_metadata_key(new_raw, context) }

    fun old_metadata_keys(context: String): MutableList<ByteArray> = old_metadata_cache.getOrPut(context) {
        old_raws.map { derive_metadata_key(it, context) }.toMutableList()
    }

    fun readable_metadata_keys(context: String): List<ByteArray> = readable_metadata_cache.getOrPut(context) {
        readable_raws.map { derive_metadata_key(it, context) }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        new_escrow.fill(0)
        new_ratchet.fill(0)
        new_ratchet_sync.fill(0)
        old_escrow.forEach { it.fill(0) }
        old_ratchet.forEach { it.fill(0) }
        old_ratchet_sync.forEach { it.fill(0) }
        held_escrow.forEach { it.fill(0) }
        hmac_cache.values.forEach { it.fill(0) }
        old_hmac_cache.values.forEach { list -> list.forEach { it.fill(0) } }
        metadata_cache.values.forEach { it.fill(0) }
        old_metadata_cache.values.forEach { list -> list.forEach { it.fill(0) } }
        reseal_mark.fill(0)
        new_raw.fill(0)
        old_raws.forEach { it.fill(0) }
        held_raws.forEach { it.fill(0) }
        readable_escrow.forEach { it.fill(0) }
        readable_ratchet.forEach { it.fill(0) }
        readable_ratchet_sync.forEach { it.fill(0) }
        probe_ratchet.forEach { it.fill(0) }
        probe_ratchet_sync.forEach { it.fill(0) }
        readable_metadata_cache.values.forEach { list -> list.forEach { it.fill(0) } }
        readable_raws.forEach { it.fill(0) }
    }
}

private class ResealMaterial(
    val new_escrow: ByteArray,
    val new_ratchet: ByteArray,
    val new_ratchet_sync: ByteArray,
    val old_escrow: MutableList<ByteArray>,
    val old_ratchet: MutableList<ByteArray>,
    val old_ratchet_sync: MutableList<ByteArray>,
    val held_escrow: List<ByteArray>,
    val readable_escrow: List<ByteArray>,
    val readable_ratchet: List<ByteArray>,
    val readable_ratchet_sync: List<ByteArray>,
    val probe_ratchet: List<ByteArray>,
    val probe_ratchet_sync: List<ByteArray>,
)

private fun derive_reseal_material(
    new_raw: ByteArray,
    old_raws: List<ByteArray>,
    old_ratchet_raws: List<ByteArray>,
    held_raws: List<ByteArray>,
    readable_raws: List<ByteArray>,
    probe_raws: List<ByteArray>,
    derive_step: (ByteArray) -> Unit,
): ResealMaterial {
    val made = ArrayList<ByteArray>()
    fun track(key: ByteArray): ByteArray {
        made.add(key)
        derive_step(key)
        return key
    }
    try {
        return ResealMaterial(
            new_escrow = track(derive_escrow_key(new_raw)),
            new_ratchet = track(derive_ratchet_key(new_raw)),
            new_ratchet_sync = track(RatchetStateStore.sync_state_key_from_master(new_raw)),
            old_escrow = old_raws.map { track(derive_escrow_key(it)) }.toMutableList(),
            old_ratchet = old_ratchet_raws.map { track(derive_ratchet_key(it)) }.toMutableList(),
            old_ratchet_sync = old_ratchet_raws.map { track(RatchetStateStore.sync_state_key_from_master(it)) }
                .toMutableList(),
            held_escrow = held_raws.map { track(derive_escrow_key(it)) },
            readable_escrow = readable_raws.map { track(derive_escrow_key(it)) },
            readable_ratchet = readable_raws.map { track(derive_ratchet_key(it)) },
            readable_ratchet_sync = readable_raws.map { track(RatchetStateStore.sync_state_key_from_master(it)) },
            probe_ratchet = probe_raws.map { track(derive_ratchet_key(it)) },
            probe_ratchet_sync = probe_raws.map { track(RatchetStateStore.sync_state_key_from_master(it)) },
        )
    } catch (failure: Throwable) {
        made.forEach { it.fill(0) }
        throw failure
    }
}

fun opens_under_any(keys: List<ByteArray>, ciphertext: ByteArray, nonce: ByteArray, aads: List<ByteArray?> = listOf(null)): Boolean =
    aads.any { aad -> keys.any { key -> gcm_open(key, ciphertext, nonce, aad)?.also { it.fill(0) } != null } }

fun opens_under_readable(keys: ResealKeys, ciphertext_b64: String?, nonce_b64: String?): Boolean {
    val ciphertext = decode_b64(ciphertext_b64) ?: return false
    val nonce = decode_b64(nonce_b64) ?: return false
    return opens_under_any(keys.readable_aes, ciphertext, nonce)
}

fun build_reseal_keys(
    view: VaultKeyView,
    extra_old: List<ByteArray> = emptyList(),
    refused_old: List<ByteArray> = emptyList(),
    include_constants: Boolean = false,
    constant_materials: List<String?> = emptyList(),
    held_old: List<ByteArray> = emptyList(),
): ResealKeys? = assemble_reseal_keys(view, extra_old, refused_old, include_constants, constant_materials, held_old) { a, b, c, d, e ->
    val given = extra_old.map(StorageWriteKey::retired_key_hash)
    val probes = StorageWriteKey.placeholder_probe_keys(constant_materials)
    val probe_hashes = probes.map(StorageWriteKey::retired_key_hash).toSet()
    probes.forEach { it.fill(0) }
    ResealKeys(a, b, c, d, e, view.server_known_kek_ids, view.retired_key_hashes - given.toSet(), probe_hashes)
}

internal fun assemble_reseal_keys(
    view: VaultKeyView,
    extra_old: List<ByteArray>,
    refused_old: List<ByteArray>,
    include_constants: Boolean,
    constant_materials: List<String?>,
    held_old: List<ByteArray>,
    make: (ByteArray, List<ByteArray>, List<ByteArray>, Boolean, List<ByteArray>) -> ResealKeys,
): ResealKeys? {
    if (!view.data_kek_random) return null
    val raw = decode_b64(view.data_kek) ?: return null
    if (raw.size != RESEAL_KEY_LENGTH) {
        raw.fill(0)
        return null
    }
    var old: MutableList<ByteArray> = mutableListOf()
    var probe: List<ByteArray> = emptyList()
    var readable: List<ByteArray> = emptyList()
    try {
        old = collect_old_storage_raws(view, extra_old, refused_old, constant_materials)
        probe = StorageWriteKey.placeholder_probe_keys(constant_materials)
        val kept = old
        val probed = probe
        readable = held_old.filter { key ->
            key.size == RESEAL_KEY_LENGTH &&
                !MessageDigest.isEqual(key, raw) &&
                kept.none { MessageDigest.isEqual(it, key) } &&
                probed.none { MessageDigest.isEqual(it, key) }
        }.map { it.copyOf() }
        if (include_constants) {
            old.addAll(probe)
            return make(raw, old, emptyList(), true, readable)
        }
        return make(raw, old, probe, false, readable)
    } catch (failure: Throwable) {
        raw.fill(0)
        old.forEach { it.fill(0) }
        probe.forEach { it.fill(0) }
        readable.forEach { it.fill(0) }
        throw failure
    }
}

fun opens_under_new(keys: ResealKeys, ciphertext_b64: String?, nonce_b64: String?): Boolean {
    val ciphertext = decode_b64(ciphertext_b64) ?: return false
    val nonce = decode_b64(nonce_b64) ?: return false
    val opened = gcm_open(keys.new_aes, ciphertext, nonce) ?: return false
    opened.fill(0)
    return true
}

fun open_under_readable(
    keys: ResealKeys,
    ciphertext_b64: String?,
    nonce_b64: String?,
    aad: ByteArray? = null,
): ByteArray? {
    val ciphertext = decode_b64(ciphertext_b64) ?: return null
    val nonce = decode_b64(nonce_b64) ?: return null
    return open_with_any(keys.readable_aes.toMutableList(), ciphertext, nonce, aad)
}

fun open_under_old(keys: ResealKeys, ciphertext_b64: String?, nonce_b64: String?): ByteArray? {
    val ciphertext = decode_b64(ciphertext_b64) ?: return null
    val nonce = decode_b64(nonce_b64) ?: return null
    return open_with_any(keys.old_aes, ciphertext, nonce)
}

fun seal_under_new(
    keys: ResealKeys,
    plaintext: ByteArray,
    aad: ByteArray? = null,
    aes_key: ByteArray = keys.new_aes,
): SealedValue = if (aes_key === keys.new_aes) {
    gcm_seal(aes_key, plaintext, aad, marked_nonce(keys.reseal_mark, plaintext))
} else {
    gcm_seal(aes_key, plaintext, aad)
}

fun sign_under_new(keys: ResealKeys, info: String, value: String): String =
    encode_b64(hmac_sha256(keys.hmac(info), value.toByteArray(Charsets.UTF_8)))

fun sign_with(key: ByteArray, value: String): String =
    encode_b64(hmac_sha256(key, value.toByteArray(Charsets.UTF_8)))
