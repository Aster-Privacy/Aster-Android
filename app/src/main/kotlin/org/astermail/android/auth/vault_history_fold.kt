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
import org.astermail.android.crypto.storage_rotation.merge_set_aside_storage_keks
import org.astermail.android.crypto.storage_rotation.merge_unswept_server_known_keks
import org.astermail.android.mail.ratchet.PqSecretReader
import org.astermail.android.mail.ratchet.entries_with_missing_secrets
import org.astermail.android.mail.ratchet.holds_pq_secret
import org.astermail.android.mail.ratchet.stored_key_entry
import org.json.JSONArray
import org.json.JSONObject

private const val STORAGE_KEY_LENGTH = 32
private const val RETIRED_STORAGE_KEK_DOMAIN = "aster-retired-storage-kek-v1"
private const val PGP_PRIVATE_KEY_HEADER = "-----BEGIN PGP PRIVATE KEY"

class OpenedHistoryRow(val entry: VaultHistoryEntry, val vault: JSONObject)

fun open_history_rows(
    entries: List<VaultHistoryEntry>?,
    open: (VaultHistoryEntry) -> JSONObject?,
): List<OpenedHistoryRow>? {
    if (entries == null) return null
    return entries.mapNotNull { entry ->
        runCatching { open(entry) }.getOrNull()?.let { OpenedHistoryRow(entry, it) }
    }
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

private fun archived_key_sets(source: JSONObject): List<JSONObject> =
    retain_previous_ratchet_keys(source) + stored_key_entry(source)

private fun held_key_sets(vault: JSONObject, previous: JSONArray?): List<JSONObject> =
    listOf(vault) + (0 until (previous?.length() ?: 0)).mapNotNull { previous?.optJSONObject(it) }

fun fold_ratchet_history(
    vault: JSONObject,
    archived: List<JSONObject>,
    reader: PqSecretReader = PqSecretReader(),
): Int {
    val known = known_ratchet_identities(vault).toMutableSet()
    val recovered = mutableListOf<JSONObject>()
    for (source in archived) {
        for (set in retain_previous_ratchet_keys(source)) {
            val identity_public = ratchet_public_of(set)
            if (identity_public.isEmpty() || !known.add(identity_public)) continue
            recovered.add(set)
        }
    }
    val stored = vault.optJSONArray("ratchet_previous_keys")
    val merged = if (recovered.isEmpty()) stored else merge_previous_ratchet_keys(stored, recovered)
    val candidates = held_key_sets(vault, stored) + archived.flatMap(::archived_key_sets)
    val missing = entries_with_missing_secrets(held_key_sets(vault, merged), candidates, reader)
    if (recovered.isEmpty() && missing.isEmpty()) return 0
    val previous = merged ?: JSONArray()
    missing.forEach { previous.put(it) }
    vault.put("ratchet_previous_keys", previous)
    return recovered.size + missing.size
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
    reader: PqSecretReader = PqSecretReader(),
) {
    if (archived.isEmpty()) return
    fold_ratchet_history(vault, archived, reader)
    if (!pgp_history_limited) fold_pgp_history(vault, archived, unlocks, identity)
    with_legacy_identity_texts(vault, missing_same_key_texts(vault, archived, identity))
    carry_missing_storage_keys(vault, archived, now)
    merge_set_aside_storage_keks(vault, archived)
    merge_unswept_server_known_keks(vault, archived)
}

fun fold_and_check_history(
    vault: JSONObject,
    archived: List<JSONObject>,
    now: String,
    unlocks: (String) -> Boolean,
    key_history_limit: Int = 0,
    identity: (String) -> String = ::pgp_key_identity,
): Boolean {
    val reader = PqSecretReader()
    fold_vault_history(vault, archived, now, identity, unlocks, key_history_limit > 0, reader)
    return runCatching { history_covered_by(vault, archived, unlocks, identity, key_history_limit, reader) }
        .getOrDefault(false)
}

fun fold_and_cover_history_rows(
    vault: JSONObject,
    rows: List<OpenedHistoryRow>,
    now: String,
    unlocks: (String) -> Boolean,
    key_history_limit: Int = 0,
    identity: (String) -> String = ::pgp_key_identity,
    reader: PqSecretReader = PqSecretReader(),
): List<OpenedHistoryRow> {
    if (rows.isEmpty()) return emptyList()
    fold_vault_history(vault, rows.map { it.vault }, now, identity, unlocks, key_history_limit > 0, reader)
    return rows.filter { row ->
        runCatching { row_covered_by(vault, row.vault, unlocks, identity, key_history_limit, reader) }.getOrDefault(false)
    }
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
    unlocks: (String) -> Boolean,
    identity: (String) -> String = ::pgp_key_identity,
    key_history_limit: Int = 0,
    reader: PqSecretReader = PqSecretReader(),
): Boolean = archived.all { row_covered_by(vault, it, unlocks, identity, key_history_limit, reader) }

@Suppress("UNUSED_PARAMETER")
fun row_covered_by(
    vault: JSONObject,
    row: JSONObject,
    unlocks: (String) -> Boolean,
    identity: (String) -> String = ::pgp_key_identity,
    key_history_limit: Int = 0,
    reader: PqSecretReader = PqSecretReader(),
): Boolean {
    if (!history_kept_by(vault, listOf(row), reader)) return false
    if (missing_same_key_texts(vault, listOf(row), identity).isNotEmpty()) return false
    val known_texts = archived_pgp_keys(vault).toSet()
    val known_pgp = known_texts.mapNotNull { private_key_fingerprint(it, identity) }.toSet()
    for (key in archived_pgp_keys(row)) {
        if (key in known_texts) continue
        val fingerprint = private_key_fingerprint(key, identity) ?: return false
        if (fingerprint !in known_pgp) return false
    }
    return true
}

fun history_kept_by(
    vault: JSONObject,
    archived: List<JSONObject>,
    reader: PqSecretReader = PqSecretReader(),
): Boolean {
    val known_ratchet = known_ratchet_identities(vault)
    for (source in archived) {
        for (set in retain_previous_ratchet_keys(source)) {
            val identity_public = ratchet_public_of(set)
            val is_known = if (identity_public.isEmpty()) holds_pq_secret(set) else identity_public in known_ratchet
            if (!is_known) return false
        }
    }
    val held = held_key_sets(vault, vault.optJSONArray("ratchet_previous_keys"))
    if (entries_with_missing_secrets(held, archived.flatMap(::archived_key_sets), reader).isNotEmpty()) return false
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

fun absorbed_history_rows_field(rows: List<OpenedHistoryRow>, still_kept: (JSONObject) -> Boolean): List<String>? {
    val kept = rows.filter { row -> runCatching { still_kept(row.vault) }.getOrDefault(false) }
    if (kept.isEmpty()) return null
    return absorbed_history_digests(kept.map { it.entry })
}

suspend fun <T> vault_history_for_change(
    enabled: Boolean,
    open: suspend () -> T?,
): T? = if (enabled) open() else null
