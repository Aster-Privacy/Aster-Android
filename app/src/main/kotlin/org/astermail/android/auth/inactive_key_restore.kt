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

import java.util.Base64
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.mail.ratchet.entries_with_missing_secrets
import org.astermail.android.mail.ratchet.fits_ratchet_history
import org.astermail.android.mail.ratchet.stored_key_entry
import org.json.JSONArray
import org.json.JSONObject


data class RecoveredKeyCommitResult(
    val written: Boolean,
    val dropped_keks: Int = 0,
    val dropped_ratchet_keys: Int = 0,
    val roundtrip_failed: Boolean = false,
) {
    val dropped_any: Boolean get() = dropped_keks > 0 || dropped_ratchet_keys > 0
}

val RECOVERED_KEYS_NOT_WRITTEN = RecoveredKeyCommitResult(written = false)

val RECOVERED_KEYS_ROUNDTRIP_FAILED = RecoveredKeyCommitResult(written = false, roundtrip_failed = true)

fun encoded_password_storage_keys(
    passphrase: ByteArray,
    kdf_version: Int,
    derive: (ByteArray, Int?) -> ByteArray? = StorageWriteKey.restore_key_derive,
    retired_hashes: Collection<String> = emptyList(),
): List<String> =
    StorageWriteKey.with_restore_read_keys(passphrase, kdf_version, derive) { keys ->
        StorageWriteKey.not_retired(keys, retired_hashes).map { Base64.getEncoder().encodeToString(it) }
    }

fun harvest_storage_keks(
    old_vault: JSONObject,
    password_keys: (Int) -> List<String> = { emptyList() },
): List<String> {
    val harvested = mutableListOf<String>()

    old_vault.optString("data_kek", "").takeIf { it.isNotBlank() }?.let { harvested.add(it) }

    old_vault.optJSONArray("legacy_keks")?.let { array ->
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.optString("k", "")
                ?.takeIf { it.isNotBlank() }
                ?.let { harvested.add(it) }
        }
    }

    val kdf_version = vault_storage_kdf_version(old_vault)
    if (kdf_version <= ROTATABLE_STORAGE_KDF_VERSION) {
        harvested.addAll(password_keys(kdf_version).filter { it.isNotBlank() })
    }

    return harvested
}

class MergedLegacyKeks(val keks: JSONArray, val dropped: Int)

fun merge_legacy_keks(existing: JSONArray?, recovered: List<String>, added_at: String): JSONArray =
    merge_legacy_keks_reporting(existing, recovered, added_at).keks

fun merge_legacy_keks_reporting(
    existing: JSONArray?,
    recovered: List<String>,
    added_at: String,
): MergedLegacyKeks {
    val merged = JSONArray()
    val seen = mutableSetOf<String>()

    if (existing != null) {
        for (i in 0 until existing.length()) {
            val entry = existing.optJSONObject(i) ?: continue
            val kek = entry.optString("k", "")
            if (kek.isBlank() || !seen.add(kek)) continue
            merged.put(entry)
        }
    }

    for (kek in recovered) {
        if (kek.isBlank() || !seen.add(kek)) continue
        merged.put(JSONObject().put("k", kek).put("added_at", added_at))
    }

    return MergedLegacyKeks(merged, 0)
}

fun retain_previous_ratchet_keys(vault: JSONObject): List<JSONObject> {
    val retained = mutableListOf<JSONObject>()
    val identity_key = vault.optString("ratchet_identity_key", "")
    val identity_public = vault.optString("ratchet_identity_public", "")
    val signed_prekey = vault.optString("ratchet_signed_prekey", "")
    val signed_prekey_public = vault.optString("ratchet_signed_prekey_public", "")

    if (
        identity_key.isNotBlank() &&
        identity_public.isNotBlank() &&
        signed_prekey.isNotBlank() &&
        signed_prekey_public.isNotBlank()
    ) {
        val set = JSONObject()
            .put("ratchet_identity_key", identity_key)
            .put("ratchet_identity_public", identity_public)
            .put("ratchet_signed_prekey", signed_prekey)
            .put("ratchet_signed_prekey_public", signed_prekey_public)

        vault.optString("ratchet_pq_identity_key", "").takeIf { it.isNotBlank() }
            ?.let { set.put("ratchet_pq_identity_key", it) }
        vault.optString("ratchet_pq_identity_public", "").takeIf { it.isNotBlank() }
            ?.let { set.put("ratchet_pq_identity_public", it) }
        vault.optString("ratchet_pq_identity_seed", "").takeIf { it.isNotBlank() }
            ?.let { set.put("ratchet_pq_identity_seed", it) }

        retained.add(set)
    }

    vault.optJSONArray("ratchet_previous_keys")?.let { array ->
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { retained.add(it) }
        }
    }

    return retained
}

fun archived_ratchet_keys(vault: JSONObject): List<JSONObject> {
    val retained = retain_previous_ratchet_keys(vault)
    return entries_with_missing_secrets(retained, listOf(stored_key_entry(vault))) + retained
}

fun newest_sets_first(groups: List<List<JSONObject>>): List<JSONObject> =
    (0 until (groups.maxOfOrNull { it.size } ?: 0)).flatMap { index -> groups.mapNotNull { it.getOrNull(index) } }

class MergedRatchetKeys(val keys: JSONArray, val dropped: Int)

fun merge_previous_ratchet_keys(existing: JSONArray?, recovered: List<JSONObject>): JSONArray =
    merge_previous_ratchet_keys_reporting(existing, recovered).keys

private fun ratchet_entry_identity(entry: JSONObject): String? {
    fun text(name: String) = entry.optString(name, "").trim()
    val identity = text("ratchet_identity_public").ifBlank { text("ratchet_identity_key") }
    val pq = text("ratchet_pq_identity_public")
        .ifBlank { text("ratchet_pq_identity_key") }
        .ifBlank { text("ratchet_pq_identity_seed") }
    if (identity.isBlank() && pq.isBlank()) return null
    return listOf(identity, text("ratchet_signed_prekey_public"), pq).joinToString("|")
}

private fun is_unnamed_key_set(entry: JSONObject): Boolean =
    ratchet_entry_identity(entry) == null && entry.optString("ratchet_signed_prekey", "").isNotBlank()

private fun entries_to_add(held: List<JSONObject>, entries: List<JSONObject>): List<JSONObject> {
    val named = entries.filter { ratchet_entry_identity(it) != null }
    val missing = entries_with_missing_secrets(held, named)
    val seen = held.mapNotNull(::ratchet_entry_identity).toMutableSet()
    return named.filter { entry ->
        ratchet_entry_identity(entry)?.let(seen::add) == true || missing.any { it === entry }
    }
}

private fun previous_key_sets(vault: JSONObject): List<JSONObject> {
    val array = vault.optJSONArray("ratchet_previous_keys") ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

fun holds_recovered_keys(stored: JSONObject?, written: JSONObject): Boolean {
    if (stored == null) return false
    fun <T : Any> entries(vault: JSONObject, name: String, read: (JSONArray, Int) -> T?): Set<T> {
        val array = vault.optJSONArray(name) ?: return emptySet()
        return (0 until array.length()).mapNotNull { read(array, it) }.toSet()
    }
    fun texts(vault: JSONObject, name: String) = entries(vault, name) { array, index -> array.optString(index) }
    fun ratchets(vault: JSONObject) = entries(vault, "ratchet_previous_keys") { array, index ->
        array.optJSONObject(index)?.let(::ratchet_entry_identity)
    }
    fun keks(vault: JSONObject, name: String) = entries(vault, name) { array, index ->
        array.optJSONObject(index)?.optString("k", "")?.takeIf { it.isNotBlank() }
    }
    val set_aside = org.astermail.android.crypto.storage_rotation.SET_ASIDE_STORAGE_KEKS_FIELD
    val stored_keks = keks(stored, "legacy_keks") + keks(stored, set_aside) + stored.optString("data_kek", "")
    val unswept = org.astermail.android.crypto.storage_rotation.UNSWEPT_SERVER_KNOWN_KEKS_FIELD
    return listOf("previous_keys", "legacy_identity_keys", unswept).all { texts(stored, it).containsAll(texts(written, it)) } &&
        ratchets(stored).containsAll(ratchets(written)) &&
        entries_with_missing_secrets(previous_key_sets(stored) + stored, previous_key_sets(written)).isEmpty() &&
        keks(stored, set_aside).containsAll(keks(written, set_aside)) &&
        stored_keks.containsAll(keks(written, "legacy_keks"))
}

fun merge_previous_ratchet_keys_reporting(
    existing: JSONArray?,
    recovered: List<JSONObject>,
): MergedRatchetKeys {
    val held = (0 until (existing?.length() ?: 0)).mapNotNull { existing?.optJSONObject(it) }
    val merged = (entries_to_add(emptyList(), held) + held.filter(::is_unnamed_key_set)).toMutableList()
    val added = entries_to_add(merged, recovered)
    val unnamed = entries_with_missing_secrets(merged, recovered.filter(::is_unnamed_key_set)).size
    if (fits_ratchet_history(merged + added)) return MergedRatchetKeys(JSONArray(merged + added), unnamed)

    var dropped = unnamed
    for (entry in added) {
        if (fits_ratchet_history(merged + entry)) merged.add(entry) else dropped += 1
    }
    return MergedRatchetKeys(JSONArray(merged), dropped)
}
