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

import java.security.MessageDigest
import java.util.Base64
import org.astermail.android.api.keys.VaultHistoryEntry
import org.json.JSONArray
import org.json.JSONObject

private const val STORAGE_KEY_LENGTH = 32
private const val RETIRED_STORAGE_KEK_DOMAIN = "aster-retired-storage-kek-v1"
private const val PGP_PRIVATE_KEY_HEADER = "-----BEGIN PGP PRIVATE KEY"

fun open_history_entries(
    entries: List<VaultHistoryEntry>?,
    open: (VaultHistoryEntry) -> JSONObject?,
): List<JSONObject>? {
    if (entries == null) return null
    val archived = mutableListOf<JSONObject>()
    for (entry in entries) {
        archived.add(runCatching { open(entry) }.getOrNull() ?: return null)
    }
    return archived
}

fun known_ratchet_identities(vault: JSONObject): Set<String> {
    val known = mutableSetOf<String>()
    vault.optString("ratchet_identity_public", "").takeIf { it.isNotEmpty() }?.let { known.add(it) }
    vault.optJSONArray("ratchet_previous_keys")?.let { array ->
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.optString("ratchet_identity_public", "")
                ?.takeIf { it.isNotEmpty() }
                ?.let { known.add(it) }
        }
    }
    return known
}

private fun ratchet_public_of(set: JSONObject): String = set.optString("ratchet_identity_public", "")

fun fold_ratchet_history(vault: JSONObject, archived: List<JSONObject>): Int {
    val known = known_ratchet_identities(vault).toMutableSet()
    val recovered = mutableListOf<JSONObject>()
    for (source in archived) {
        for (set in retain_previous_ratchet_keys(source)) {
            val identity_public = ratchet_public_of(set)
            if (identity_public.isEmpty() || !known.add(identity_public)) continue
            recovered.add(set)
        }
    }
    if (recovered.isEmpty()) return 0
    vault.put("ratchet_previous_keys", merge_previous_ratchet_keys(vault.optJSONArray("ratchet_previous_keys"), recovered))
    return recovered.size
}

fun retired_storage_kek_id(raw: ByteArray): String {
    val domain = RETIRED_STORAGE_KEK_DOMAIN.toByteArray(Charsets.UTF_8)
    val input = ByteArray(domain.size + 1 + raw.size)
    System.arraycopy(domain, 0, input, 0, domain.size)
    System.arraycopy(raw, 0, input, domain.size + 1, raw.size)
    return try {
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(input))
    } finally {
        input.fill(0)
    }
}

private fun storage_key_union_id(encoded: String?): String? {
    if (encoded.isNullOrEmpty()) return null
    val raw = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
    return try {
        if (raw.size == STORAGE_KEY_LENGTH) retired_storage_kek_id(raw) else null
    } finally {
        raw.fill(0)
    }
}

private fun storage_source_keys(source: JSONObject): List<String> {
    val keys = mutableListOf<String>()
    source.optString("data_kek", "").takeIf { it.isNotEmpty() }?.let { keys.add(it) }
    source.optJSONObject("storage_rekey")?.optJSONArray("prior_keys")?.let { keys.addAll(json_strings(it)) }
    source.optJSONArray("legacy_keks")?.let { array ->
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.optString("k", "")?.takeIf { it.isNotEmpty() }?.let { keys.add(it) }
        }
    }
    return keys
}

fun missing_storage_keys(vault: JSONObject, archived: List<JSONObject>): List<String> {
    val retired = json_strings(vault.optJSONArray("retired_storage_kek_ids")).toSet()
    val held = storage_source_keys(vault).mapNotNull(::storage_key_union_id).toMutableSet()
    val carried = mutableListOf<String>()
    for (source in archived) {
        for (encoded in storage_source_keys(source)) {
            val id = storage_key_union_id(encoded) ?: continue
            if (id in held || id in retired) continue
            held.add(id)
            carried.add(encoded)
        }
    }
    return carried
}

fun carry_missing_storage_keys(vault: JSONObject, archived: List<JSONObject>, now: String): Int {
    val carried = missing_storage_keys(vault, archived)
    if (carried.isEmpty()) return 0
    val legacy = vault.optJSONArray("legacy_keks") ?: JSONArray()
    for (encoded in carried) legacy.put(JSONObject().put("k", encoded).put("added_at", now))
    vault.put("legacy_keks", legacy)
    return carried.size
}

fun missing_same_key_texts(
    vault: JSONObject,
    sources: List<JSONObject>,
    identity: (String) -> String = ::pgp_key_identity,
): List<String> {
    val present = vault_identity_key_materials(vault).toSet()
    val candidates = sources.flatMap(::vault_identity_key_materials).distinct().filter { it !in present }
    if (candidates.isEmpty()) return emptyList()
    val held = present.map(identity).filter { it.startsWith("fp:") }.toSet()
    return candidates.filter { identity(it) in held }
}

fun with_legacy_identity_texts(vault: JSONObject, texts: List<String>) {
    if (texts.isEmpty()) return
    val merged = (json_strings(vault.optJSONArray("legacy_identity_keys")) + texts).filter { it.isNotEmpty() }.distinct()
    vault.put("legacy_identity_keys", JSONArray(merged))
}

fun fold_vault_history(
    vault: JSONObject,
    archived: List<JSONObject>,
    now: String,
    identity: (String) -> String = ::pgp_key_identity,
    unlocks: (String) -> Boolean,
    pgp_history_limited: Boolean = false,
) {
    if (archived.isEmpty()) return
    fold_ratchet_history(vault, archived)
    if (!pgp_history_limited) fold_pgp_history(vault, archived, unlocks, identity)
    with_legacy_identity_texts(vault, missing_same_key_texts(vault, archived, identity))
    carry_missing_storage_keys(vault, archived, now)
}

fun fold_and_check_history(
    vault: JSONObject,
    archived: List<JSONObject>,
    now: String,
    unlocks: (String) -> Boolean,
    pgp_history_limited: Boolean = false,
    identity: (String) -> String = ::pgp_key_identity,
): Boolean {
    fold_vault_history(vault, archived, now, identity, unlocks, pgp_history_limited)
    return runCatching { history_covered_by(vault, archived, unlocks, identity, pgp_history_limited) }
        .getOrDefault(false)
}

private fun archived_pgp_keys(vault: JSONObject): List<String> =
    (listOf(vault_identity_key(vault)) +
        json_strings(vault.optJSONArray("previous_keys")) +
        json_strings(vault.optJSONArray("legacy_identity_keys")))
        .filter { it.isNotEmpty() }

private fun private_key_fingerprint(armored: String, identity: (String) -> String): String? {
    if (!armored.trimStart().startsWith(PGP_PRIVATE_KEY_HEADER)) return null
    return identity(armored).takeIf { it.startsWith("fp:") }
}

fun fold_pgp_history(
    vault: JSONObject,
    archived: List<JSONObject>,
    unlocks: (String) -> Boolean,
    identity: (String) -> String = ::pgp_key_identity,
): Int {
    val previous = json_strings(vault.optJSONArray("previous_keys"))
    val known = (listOf(vault_identity_key(vault)) + previous)
        .mapNotNull { private_key_fingerprint(it, identity) }
        .toMutableSet()
    val candidates = json_strings(vault.optJSONArray("legacy_identity_keys")) + archived.flatMap(::archived_pgp_keys)
    val recovered = mutableListOf<String>()
    for (key in candidates) {
        val fingerprint = private_key_fingerprint(key, identity) ?: continue
        if (fingerprint in known) continue
        if (!runCatching { unlocks(key) }.getOrDefault(false)) continue
        known.add(fingerprint)
        recovered.add(key)
    }
    if (recovered.isEmpty()) return 0
    vault.put("previous_keys", JSONArray(previous + recovered))
    return recovered.size
}

fun history_covered_by(
    vault: JSONObject,
    archived: List<JSONObject>,
    @Suppress("UNUSED_PARAMETER") unlocks: (String) -> Boolean,
    identity: (String) -> String = ::pgp_key_identity,
    pgp_history_limited: Boolean = false,
): Boolean {
    if (archived.isEmpty()) return true
    if (!history_kept_by(vault, archived)) return false
    if (missing_same_key_texts(vault, archived, identity).isNotEmpty()) return false
    if (pgp_history_limited) return true
    val known_pgp = archived_pgp_keys(vault).mapNotNull { private_key_fingerprint(it, identity) }.toSet()
    for (source in archived) {
        for (key in archived_pgp_keys(source)) {
            val fingerprint = private_key_fingerprint(key, identity) ?: continue
            if (fingerprint !in known_pgp) return false
        }
    }
    return true
}

fun history_kept_by(vault: JSONObject, archived: List<JSONObject>): Boolean {
    val known_ratchet = known_ratchet_identities(vault)
    for (source in archived) {
        for (set in retain_previous_ratchet_keys(source)) {
            if (ratchet_public_of(set) !in known_ratchet) return false
        }
    }
    return missing_storage_keys(vault, archived).isEmpty()
}

fun vault_history_absorbed_field(covered: Boolean): Boolean? = if (covered) true else null

private const val ABSORBED_HISTORY_DIGESTS_MAX = 100

fun absorbed_history_digests(entries: List<VaultHistoryEntry>): List<String>? {
    if (entries.isEmpty() || entries.size > ABSORBED_HISTORY_DIGESTS_MAX) return null
    val digests = LinkedHashSet<String>()
    for (entry in entries) {
        val raw = runCatching { Base64.getDecoder().decode(entry.encrypted_vault.trim()) }.getOrNull() ?: return null
        digests.add(Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(raw)))
    }
    return digests.toList()
}

fun vault_history_absorbed_digests_field(covered: Boolean, entries: List<VaultHistoryEntry>): List<String>? =
    if (covered) absorbed_history_digests(entries) else null

suspend fun vault_history_for_change(
    enabled: Boolean,
    open: suspend () -> List<org.json.JSONObject>?,
): List<org.json.JSONObject>? = if (enabled) open() else null
