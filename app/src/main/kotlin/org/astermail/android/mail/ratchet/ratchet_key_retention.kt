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

package org.astermail.android.mail.ratchet

import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.storage_rotation.VaultDraft
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject

const val max_retained_ratchet_key_sets = 32
const val ratchet_history_max_bytes = 480 * 1024
const val vault_max_bytes = 720 * 1024
const val key_history_full = "key_history_full"

private val retained_key_fields = listOf(
    "ratchet_identity_key",
    "ratchet_identity_public",
    "ratchet_signed_prekey",
    "ratchet_signed_prekey_public",
    "ratchet_pq_identity_key",
    "ratchet_pq_identity_public",
    "ratchet_pq_identity_seed",
)

private fun JSONObject.text(name: String): String = optString(name, "").trim()

private const val pq_secret_bytes = 2400
private const val pq_public_offset = 1152
private const val pq_public_bytes = 1184

fun kept_pq_public(stored_public: String?, secret_b64: String?): String {
    if (!stored_public.isNullOrBlank()) return stored_public
    if (secret_b64.isNullOrBlank()) return ""
    val secret = runCatching {
        android.util.Base64.decode(secret_b64, android.util.Base64.NO_WRAP)
    }.getOrNull() ?: return ""
    return try {
        if (secret.size != pq_secret_bytes) {
            ""
        } else {
            android.util.Base64.encodeToString(
                secret.copyOfRange(pq_public_offset, pq_public_offset + pq_public_bytes),
                android.util.Base64.NO_WRAP,
            )
        }
    } finally {
        secret.fill(0)
    }
}

private fun pq_secret_of(entry: JSONObject): String =
    entry.text("ratchet_pq_identity_key").ifBlank { entry.text("ratchet_pq_identity_seed") }

fun holds_pq_secret(entry: JSONObject): Boolean = pq_secret_of(entry).isNotBlank()

private fun holds_retained_keys(entry: JSONObject): Boolean =
    listOf(entry.text("ratchet_identity_key"), entry.text("ratchet_signed_prekey"), pq_secret_of(entry)).any { it.isNotBlank() }

private val pq_identity_fields = listOf(
    "ratchet_pq_identity_key",
    "ratchet_pq_identity_public",
    "ratchet_pq_identity_seed",
)

private val key_set_fields = listOf(
    "ratchet_identity_key",
    "ratchet_identity_public",
    "ratchet_signed_prekey",
    "ratchet_signed_prekey_public",
) + pq_identity_fields

private fun entry_bytes(entry: JSONObject): Int = entry.toString().length + 1

class PqSecretReader(
    private val expand: (String) -> String? = ::expand_pq_identity_secret,
    private val verify: (String) -> String? = ::verified_pq_public,
) {
    private val expanded = mutableMapOf<String, String?>()
    private val verified = mutableMapOf<String, String?>()

    fun expanded_secret(seed: String): String? {
        if (seed !in expanded) expanded[seed] = expand(seed)
        return expanded[seed]
    }

    fun public_of(secret: String): String? {
        if (secret !in verified) verified[secret] = verify(secret)
        return verified[secret]
    }
}

private class PqHolding(entry: JSONObject, private val reader: PqSecretReader) {
    private val stored_key = entry.text("ratchet_pq_identity_key")
    private val stored_seed = entry.text("ratchet_pq_identity_seed")
    private val texts = listOf(stored_key, stored_seed).filter { it.isNotBlank() }
    private val named_publics = setOf(
        entry.text("ratchet_pq_identity_public"),
        kept_pq_public(null, stored_key),
    ).filter { it.isNotBlank() }
    private val valid_secrets: Map<String, String> by lazy {
        listOfNotNull(
            stored_key.takeIf { it.isNotBlank() },
            stored_seed.takeIf { it.isNotBlank() }?.let { reader.expanded_secret(it) },
        )
            .mapNotNull { secret -> reader.public_of(secret)?.let { secret to it } }
            .toMap()
    }

    fun is_held_by(holders: List<PqHolding>): Boolean {
        if (texts.all { text -> holders.any { text in it.texts } }) return true
        val alike = holders.filter { holder ->
            holder.texts.isNotEmpty() && holder.named_publics.any { it in named_publics }
        }
        if (alike.isEmpty()) return false
        if (valid_secrets.isNotEmpty()) {
            return valid_secrets.keys.all { secret -> alike.any { secret in it.valid_secrets } }
        }
        return alike.any { holder -> holder.valid_secrets.values.any { it in named_publics } }
    }
}

fun verified_pq_public(secret_b64: String?): String? {
    if (secret_b64.isNullOrBlank()) return null
    val secret = runCatching { RatchetCrypto.b64_decode(secret_b64) }.getOrNull() ?: return null
    return try {
        RatchetCrypto.ml_kem_768_verified_public(secret)?.let { RatchetCrypto.b64_encode(it) }
    } finally {
        secret.fill(0)
    }
}

private fun entry_with(fields: List<String>, entry: JSONObject): JSONObject {
    val result = JSONObject()
    for (field in fields) {
        entry.text(field).takeIf { it.isNotBlank() }?.let { result.put(field, it) }
    }
    return result
}

private fun pq_only_entry(entry: JSONObject): JSONObject = entry_with(pq_identity_fields, entry)

fun stored_key_entry(vault: JSONObject): JSONObject = entry_with(key_set_fields, vault)

fun keep_dropped_pq_secrets(
    kept: List<JSONObject>,
    dropped: List<JSONObject>,
    reader: PqSecretReader = PqSecretReader(),
): List<JSONObject> =
    kept + entries_with_missing_pq_secrets(kept, dropped, reader).map(::pq_only_entry)

fun entries_with_missing_pq_secrets(
    held: List<JSONObject>,
    entries: List<JSONObject>,
    reader: PqSecretReader = PqSecretReader(),
): List<JSONObject> {
    val holders = held.map { PqHolding(it, reader) }.toMutableList()
    return entries.filter { entry ->
        if (pq_secret_of(entry).isBlank()) return@filter false
        val holding = PqHolding(entry, reader)
        if (holding.is_held_by(holders)) return@filter false
        holders.add(holding)
    }
}

private fun private_key_id(private_jwk: String): String {
    val scalar = runCatching { RatchetCrypto.jwk_extract_d_bytes(private_jwk) }.getOrNull() ?: return private_jwk
    return try {
        java.util.Base64.getEncoder().encodeToString(scalar)
    } finally {
        scalar.fill(0)
    }
}

private fun private_key_ids(entry: JSONObject): List<String> =
    listOf("ratchet_identity_key", "ratchet_signed_prekey").mapNotNull { field ->
        entry.text(field).takeIf { it.isNotBlank() }?.let { "$field|${private_key_id(it)}" }
    }

fun entries_with_missing_secrets(
    held: List<JSONObject>,
    entries: List<JSONObject>,
    reader: PqSecretReader = PqSecretReader(),
): List<JSONObject> {
    val held_ids = held.flatMap(::private_key_ids).toMutableSet()
    val holders = held.map { PqHolding(it, reader) }.toMutableList()
    return entries.filter { entry ->
        val ids = private_key_ids(entry)
        val holding = PqHolding(entry, reader)
        val is_pq_held = !holds_pq_secret(entry) || holding.is_held_by(holders)
        if (is_pq_held && held_ids.containsAll(ids)) return@filter false
        held_ids.addAll(ids)
        holders.add(holding)
    }
}

fun fits_ratchet_history(entries: List<JSONObject>): Boolean =
    entries.size <= max_retained_ratchet_key_sets || entries.sumOf { entry_bytes(it) } <= ratchet_history_max_bytes

private fun ratchet_history_of(vault: JSONObject): List<JSONObject> {
    val stored = vault.optJSONArray("ratchet_previous_keys") ?: return emptyList()
    return (0 until stored.length()).mapNotNull { stored.optJSONObject(it) }
}

fun outgrows_ratchet_history(next: JSONObject, server: JSONObject, device_key_set: JSONObject? = null): Boolean {
    val entries = ratchet_history_of(next)
    val held = ratchet_history_of(server)
    if (fits_ratchet_history(entries)) return false
    if (entries.sumOf { entry_bytes(it) } <= held.sumOf { entry_bytes(it) }) return false
    val allowed = held + stored_key_entry(server) + listOfNotNull(device_key_set)
    if (entries_with_missing_secrets(allowed, entries).isNotEmpty()) return true
    return vault_bytes(next) > vault_max_bytes
}

fun cap_retained_ratchet_keys(entries: List<JSONObject>, limit: Int = max_retained_ratchet_key_sets): List<JSONObject> {
    val kept = entries.toMutableList()
    var bytes = kept.sumOf { entry_bytes(it) }
    val dropped = mutableListOf<JSONObject>()
    while (kept.size > limit && bytes > ratchet_history_max_bytes) {
        val last = kept.removeAt(kept.size - 1)
        bytes -= entry_bytes(last)
        dropped.add(0, last)
    }
    return kept + entries_with_missing_secrets(kept, dropped)
}

private fun same_signed_prekey(a: JSONObject, b: JSONObject): Boolean {
    val a_public = a.text("ratchet_signed_prekey_public")
    val b_public = b.text("ratchet_signed_prekey_public")
    val a_jwk = a.text("ratchet_signed_prekey")
    val b_jwk = b.text("ratchet_signed_prekey")
    if ((a_public.isBlank() && a_jwk.isBlank()) || (b_public.isBlank() && b_jwk.isBlank())) return true
    if (a_jwk.isNotBlank() && b_jwk.isNotBlank() && private_key_id(a_jwk) != private_key_id(b_jwk)) return false
    if (a_public.isNotBlank() && b_public.isNotBlank()) return a_public == b_public
    return a_jwk.isNotBlank() && a_jwk == b_jwk
}

private fun seeds_agree(a: JSONObject, b: JSONObject): Boolean {
    val a_seed = a.text("ratchet_pq_identity_seed")
    val b_seed = b.text("ratchet_pq_identity_seed")
    return a_seed.isBlank() || b_seed.isBlank() || a_seed == b_seed
}

private fun same_retained_set(a: JSONObject, b: JSONObject): Boolean =
    a.text("ratchet_identity_key") == b.text("ratchet_identity_key") &&
        pq_secret_of(a) == pq_secret_of(b) &&
        seeds_agree(a, b) &&
        same_signed_prekey(a, b)

fun receiver_key_set_tag(
    identity_public_b64: String,
    identity_jwk: String,
    signed_prekey_public_b64: String,
    signed_prekey_jwk: String,
): String = listOf(
    identity_public_b64,
    signed_prekey_public_b64,
    private_key_id(identity_jwk),
    private_key_id(signed_prekey_jwk),
).joinToString("|")

fun merge_retained_ratchet_keys(vararg sources: String?, limit: Int = max_retained_ratchet_key_sets): String? {
    val merged = mutableListOf<JSONObject>()
    for (source in sources) {
        if (source.isNullOrBlank()) continue
        val entries = runCatching { JSONArray(source) }.getOrNull() ?: continue
        for (index in 0 until entries.length()) {
            val entry = entries.optJSONObject(index) ?: continue
            if (!holds_retained_keys(entry)) continue
            val existing = merged.firstOrNull { same_retained_set(it, entry) }
            if (existing == null) {
                merged.add(JSONObject(entry.toString()))
                continue
            }
            for (field in retained_key_fields) {
                if (existing.text(field).isBlank() && entry.text(field).isNotBlank()) {
                    existing.put(field, entry.text(field))
                }
            }
        }
    }
    if (merged.isEmpty()) return null
    val result = JSONArray()
    cap_retained_ratchet_keys(merged, limit).forEach { result.put(it) }
    return result.toString()
}

fun retained_key_sets_equal(a: JSONArray?, b: JSONArray?): Boolean {
    val left = a ?: JSONArray()
    val right = b ?: JSONArray()
    if (left.length() != right.length()) return false
    for (index in 0 until left.length()) {
        val x = left.optJSONObject(index)
        val y = right.optJSONObject(index)
        if (x == null || y == null) {
            if (x != null || y != null) return false
            continue
        }
        if (retained_key_fields.any { x.text(it) != y.text(it) }) return false
    }
    return true
}

private fun merge_into_vault_previous_keys(vault_json: JSONObject, newest: JSONObject) {
    val merged = merge_retained_ratchet_keys(
        JSONArray().put(newest).toString(),
        vault_json.optJSONArray("ratchet_previous_keys")?.toString(),
    ) ?: return
    vault_json.put("ratchet_previous_keys", JSONArray(merged))
}

fun local_ratchet_key_entry(session_key_store: SessionKeyStore): JSONObject? {
    val local_identity = session_key_store.get_ratchet_identity_jwk()?.takeIf { it.isNotBlank() }
    val local_spk = session_key_store.get_ratchet_signed_prekey_jwk()?.takeIf { it.isNotBlank() }
    val local_pq_secret = session_key_store.get_ratchet_pq_identity_secret()?.takeIf { it.isNotBlank() }
    val local_pq_public = session_key_store.get_ratchet_pq_identity_public()?.takeIf { it.isNotBlank() }
    if (local_identity == null && local_pq_secret == null) return null

    val entry = JSONObject()
    if (local_identity != null) {
        entry.put("ratchet_identity_key", local_identity)
        val identity_public = session_key_store.get_ratchet_identity_public_b64()?.takeIf { it.isNotBlank() }
            ?: runCatching { RatchetCrypto.b64_encode(RatchetCrypto.p256_public_raw_from_private_jwk(local_identity)) }
                .getOrNull()
        identity_public?.let { entry.put("ratchet_identity_public", it) }
    }
    if (local_spk != null) {
        entry.put("ratchet_signed_prekey", local_spk)
        session_key_store.get_ratchet_signed_prekey_public_b64()
            ?.takeIf { it.isNotBlank() }
            ?.let { entry.put("ratchet_signed_prekey_public", it) }
    }
    local_pq_secret?.let { entry.put("ratchet_pq_identity_key", it) }
    local_pq_public?.let { entry.put("ratchet_pq_identity_public", it) }
    return entry
}

fun fold_local_ratchet_keys_into_vault(vault_json: JSONObject, session_key_store: SessionKeyStore) {
    val local = local_ratchet_key_entry(session_key_store)
    val vault_identity_public = runCatching {
        RatchetCrypto.b64_encode(RatchetCrypto.p256_public_raw_from_private_jwk(vault_json.text("ratchet_identity_key")))
    }.getOrDefault("")
    val local_differs = local != null && (
        local.text("ratchet_identity_public") != vault_identity_public ||
            local.text("ratchet_signed_prekey_public") != vault_json.text("ratchet_signed_prekey_public") ||
            (local.text("ratchet_pq_identity_public").isNotBlank() &&
                local.text("ratchet_pq_identity_public") != vault_json.text("ratchet_pq_identity_public"))
        )
    val merged = merge_retained_ratchet_keys(
        if (local_differs) JSONArray().put(local).toString() else null,
        vault_json.optJSONArray("ratchet_previous_keys")?.toString(),
        session_key_store.get_ratchet_previous_keys_json(),
    ) ?: return
    vault_json.put("ratchet_previous_keys", JSONArray(merged))
}

private fun vault_bytes(vault: JSONObject): Int = vault.toString().toByteArray(Charsets.UTF_8).size

fun fold_fitting_local_ratchet_keys_into_vault(draft: VaultDraft, session_key_store: SessionKeyStore) {
    draft.device_key_set = local_ratchet_key_entry(session_key_store)
    fold_fitting_local_ratchet_keys_into_vault(draft.vault, session_key_store, is_history_limited = true)
}

fun fold_fitting_local_ratchet_keys_into_vault(
    vault_json: JSONObject,
    session_key_store: SessionKeyStore,
    is_history_limited: Boolean = false,
) {
    val current = local_ratchet_key_entry(session_key_store)
    val complete = JSONObject(vault_json.toString())
    fold_local_ratchet_keys_into_vault(complete, session_key_store)
    val is_complete = if (is_history_limited) {
        !outgrows_ratchet_history(complete, vault_json, current)
    } else {
        vault_bytes(complete) <= vault_max_bytes
    }
    if (is_complete) {
        complete.optJSONArray("ratchet_previous_keys")?.let { vault_json.put("ratchet_previous_keys", it) }
        return
    }
    val held = ratchet_history_of(vault_json)
    val previous = session_key_store.get_ratchet_previous_keys_json()?.let { runCatching { JSONArray(it) }.getOrNull() }
    val local = listOfNotNull(current) +
        (0 until (previous?.length() ?: 0)).mapNotNull { previous?.optJSONObject(it) }
    var bytes = vault_bytes(JSONObject(vault_json.toString()).put("ratchet_previous_keys", JSONArray(held)))
    val kept = held.toMutableList()
    for (entry in entries_with_missing_secrets(held + stored_key_entry(vault_json), local)) {
        val needed = vault_bytes(entry) + 1
        val is_small = bytes + needed <= vault_max_bytes
        val is_kept = if (is_history_limited) {
            fits_ratchet_history(kept + entry) || (entry === current && is_small)
        } else {
            is_small
        }
        if (!is_kept) continue
        kept.add(entry)
        bytes += needed
    }
    if (kept.size > held.size) vault_json.put("ratchet_previous_keys", JSONArray(kept))
}

fun retain_local_ratchet_keys(
    session_key_store: SessionKeyStore,
    incoming_identity_jwk: String?,
    incoming_signed_prekey_jwk: String?,
    incoming_pq_identity_public_b64: String?,
) {
    val local_identity = session_key_store.get_ratchet_identity_jwk()?.takeIf { it.isNotBlank() }
    val local_spk = session_key_store.get_ratchet_signed_prekey_jwk()?.takeIf { it.isNotBlank() }
    val local_pq_secret = session_key_store.get_ratchet_pq_identity_secret()?.takeIf { it.isNotBlank() }
    val local_pq_public = session_key_store.get_ratchet_pq_identity_public()?.takeIf { it.isNotBlank() }

    val identity_replaced = local_identity != null &&
        !incoming_identity_jwk.isNullOrBlank() && incoming_identity_jwk != local_identity
    val spk_replaced = local_spk != null &&
        !incoming_signed_prekey_jwk.isNullOrBlank() && incoming_signed_prekey_jwk != local_spk
    val pq_replaced = local_pq_secret != null &&
        !incoming_pq_identity_public_b64.isNullOrBlank() && incoming_pq_identity_public_b64 != local_pq_public
    if (!identity_replaced && !spk_replaced && !pq_replaced) return

    val entry = local_ratchet_key_entry(session_key_store) ?: return

    val merged = merge_retained_ratchet_keys(
        JSONArray().put(entry).toString(),
        session_key_store.get_ratchet_previous_keys_json(),
    )
    session_key_store.put_ratchet_previous_keys(merged)
}

data class VaultSignedPrekey(val jwk: String, val public_b64: String)

private fun public_b64_from_private_jwk(jwk: String): String? = runCatching {
    RatchetCrypto.b64_encode(RatchetCrypto.p256_public_raw_from_private_jwk(jwk))
}.getOrNull()

fun vault_signed_prekey_to_adopt(vault_json: JSONObject, session_key_store: SessionKeyStore): VaultSignedPrekey? {
    val local_identity = session_key_store.get_ratchet_identity_jwk()?.trim()?.takeIf { it.isNotBlank() }
        ?: return null
    if (vault_json.text("ratchet_identity_key") != local_identity) return null
    val vault_spk = vault_json.text("ratchet_signed_prekey").takeIf { it.isNotBlank() } ?: return null
    val vault_spk_public = vault_json.text("ratchet_signed_prekey_public").takeIf { it.isNotBlank() }
        ?: public_b64_from_private_jwk(vault_spk)
        ?: return null
    val local_spk = session_key_store.get_ratchet_signed_prekey_jwk()?.trim()
    val local_spk_public = session_key_store.get_ratchet_signed_prekey_public_b64()?.trim()
    if (vault_spk == local_spk && vault_spk_public == local_spk_public) return null
    return VaultSignedPrekey(vault_spk, vault_spk_public)
}

fun adopt_vault_signed_prekey(session_key_store: SessionKeyStore, prekey: VaultSignedPrekey): Boolean {
    val identity = session_key_store.get_ratchet_identity_jwk()?.takeIf { it.isNotBlank() } ?: return false
    val identity_public = session_key_store.get_ratchet_identity_public_b64()?.takeIf { it.isNotBlank() }
        ?: public_b64_from_private_jwk(identity)
        ?: return false
    retain_local_ratchet_keys(session_key_store, identity, prekey.jwk, null)
    session_key_store.put_ratchet_keys(identity, identity_public, prekey.jwk, prekey.public_b64)
    return true
}

fun retain_vault_key_set(vault_json: JSONObject, new_identity_jwk: String, new_signed_prekey_jwk: String) {
    val identity = vault_json.text("ratchet_identity_key")
    if (identity.isBlank()) return
    val spk = vault_json.text("ratchet_signed_prekey")
    if (identity == new_identity_jwk.trim() && (spk.isBlank() || spk == new_signed_prekey_jwk.trim())) return
    val entry = JSONObject()
    for (field in retained_key_fields) {
        vault_json.text(field).takeIf { it.isNotBlank() }?.let { entry.put(field, it) }
    }
    merge_into_vault_previous_keys(vault_json, entry)
}

fun retain_vault_pq_identity(vault_json: JSONObject) {
    val entry = JSONObject()
    for (field in listOf("ratchet_pq_identity_key", "ratchet_pq_identity_public", "ratchet_pq_identity_seed")) {
        vault_json.text(field).takeIf { it.isNotBlank() }?.let { entry.put(field, it) }
    }
    if (!holds_retained_keys(entry)) return
    merge_into_vault_previous_keys(vault_json, entry)
}

fun retain_local_pq_identity_in_vault(vault_json: JSONObject, session_key_store: SessionKeyStore) {
    val secret = session_key_store.get_ratchet_pq_identity_secret()?.trim()?.takeIf { it.isNotBlank() } ?: return
    if (secret == vault_json.text("ratchet_pq_identity_key")) return
    val entry = JSONObject().put("ratchet_pq_identity_key", secret)
    session_key_store.get_ratchet_pq_identity_public()
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?.let { entry.put("ratchet_pq_identity_public", it) }
    val extended = JSONObject(vault_json.toString())
    merge_into_vault_previous_keys(extended, entry)
    val is_small = vault_bytes(extended) <= maxOf(vault_max_bytes, vault_bytes(vault_json))
    if (!is_small && !fits_ratchet_history(ratchet_history_of(extended))) return
    vault_json.put("ratchet_previous_keys", extended.getJSONArray("ratchet_previous_keys"))
}

fun vault_holds_ratchet_keys(
    vault_json: JSONObject,
    identity_public_b64: String,
    signed_prekey_public_b64: String,
    pq_identity_public_b64: String?,
): Boolean {
    val vault_identity_jwk = vault_json.text("ratchet_identity_key")
    if (vault_identity_jwk.isBlank()) return false
    val vault_identity_public = runCatching {
        RatchetCrypto.b64_encode(RatchetCrypto.p256_public_raw_from_private_jwk(vault_identity_jwk))
    }.getOrNull() ?: return false
    if (vault_identity_public != identity_public_b64.trim()) return false

    if (vault_json.text("ratchet_signed_prekey").isBlank()) return false
    if (vault_json.text("ratchet_signed_prekey_public") != signed_prekey_public_b64.trim()) return false

    if (pq_identity_public_b64.isNullOrBlank()) return true
    if (vault_json.text("ratchet_pq_identity_public") != pq_identity_public_b64.trim()) return false
    return vault_json.text("ratchet_pq_identity_key").isNotBlank() ||
        vault_json.text("ratchet_pq_identity_seed").isNotBlank()
}
