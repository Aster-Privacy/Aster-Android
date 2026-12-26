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
import org.astermail.android.auth.LoginProof
import org.astermail.android.auth.json_strings
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject

const val SERVER_KNOWN_KEK_IDS_FIELD = "server_known_kek_ids"
const val PENDING_KEK_IDS_FIELD = "pending_kek_ids"
const val MAX_SERVER_KNOWN_KEK_IDS = 64
const val PENDING_ID_SWEEP_STEP = "pending_id_sweep"
const val PENDING_ID_SWEEP_WAIT_MS = 7L * 24 * 60 * 60 * 1000
private const val SERVER_KNOWN_ID_DOMAIN = "aster-server-known-kek-v1"
private const val LOGIN_PROOF_ITERATIONS = 310000

fun server_known_kek_id(raw: ByteArray): String? {
    if (raw.size != RESEAL_KEY_LENGTH) return null
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(SERVER_KNOWN_ID_DOMAIN.toByteArray(Charsets.UTF_8))
    digest.update(0)
    return encode_b64(digest.digest(raw))
}

fun server_known_kek_ids(vault: JSONObject): List<String> =
    json_strings(vault.optJSONArray(SERVER_KNOWN_KEK_IDS_FIELD))

fun pending_kek_ids(vault: JSONObject): List<String> = json_strings(vault.optJSONArray(PENDING_KEK_IDS_FIELD))

fun merge_server_known_ids(existing: List<String>, added: List<String>): List<String> {
    val newest = added.distinct().takeLast(MAX_SERVER_KNOWN_KEK_IDS)
    val kept = if (existing.containsAll(newest)) existing else existing - newest.toSet() + newest
    return kept.distinct().takeLast(MAX_SERVER_KNOWN_KEK_IDS)
}

private fun storage_key_id(encoded: String): String? {
    val raw = decode_b64(encoded) ?: return null
    return try {
        server_known_kek_id(raw)
    } finally {
        raw.fill(0)
    }
}

private fun held_storage_keys(vault: JSONObject): List<String> {
    val view = VaultKeyView.of(vault)
    return view.prior_keys + view.legacy_keks
}

fun record_server_known_ids(
    vault: JSONObject,
    ids: List<String>,
    resealed_ids: Set<String> = emptySet(),
): Boolean {
    val known = server_known_kek_ids(vault)
    val pending = pending_kek_ids(vault)
    val held = held_storage_keys(vault).mapNotNull(::storage_key_id).toSet() - resealed_ids +
        listOfNotNull(storage_key_id(vault.optString("data_kek", "")))
    val (waiting, settled) = merge_server_known_ids(pending, ids).partition { it in held }
    val next_known = merge_server_known_ids(known, settled)
    val next_pending = waiting - next_known.toSet()
    if (next_known == known && next_pending == pending) return false
    if (next_known != known) vault.put(SERVER_KNOWN_KEK_IDS_FIELD, JSONArray(next_known))
    put_pending_kek_ids(vault, next_pending)
    return true
}

private fun put_pending_kek_ids(vault: JSONObject, ids: List<String>) {
    if (ids.isEmpty()) vault.remove(PENDING_KEK_IDS_FIELD) else vault.put(PENDING_KEK_IDS_FIELD, JSONArray(ids))
}

fun merge_kek_id_fields(server: JSONObject, next: JSONObject) {
    val known = merge_server_known_ids(server_known_kek_ids(server), server_known_kek_ids(next))
    if (known.isNotEmpty()) next.put(SERVER_KNOWN_KEK_IDS_FIELD, JSONArray(known))
    put_pending_kek_ids(next, merge_server_known_ids(pending_kek_ids(server), pending_kek_ids(next)) - known.toSet())
}

fun pending_storage_keys(vault: JSONObject, refused_keys: List<ByteArray> = emptyList()): List<ByteArray> {
    val pending = pending_kek_ids(vault).toSet()
    val refused = refused_keys.mapNotNull(::server_known_kek_id).toSet()
    val data_kek = vault.optString("data_kek", "")
    return held_storage_keys(vault).distinct()
        .filter { it != data_kek }
        .filter { encoded -> storage_key_id(encoded).let { it in pending && it !in refused } }
        .mapNotNull(::decode_b64)
}

fun pending_blocked_rows(counts: StepCounts): Int = saturating_add(sweep_blocked_rows(counts), counts.under_listed)

private fun covered_every_row(result: ResealRunResult): Boolean =
    result.status == ResealRunStatus.DONE && result.full_pass && result.held_stale == 0 &&
        pending_blocked_rows(result.counts) == 0

suspend fun settle_pending_ids(
    view: VaultKeyView,
    pending_keys: List<ByteArray>,
    reseal: ResealRunResult,
    attempts: ProgressStore,
    now_ms: Long = System.currentTimeMillis(),
    sweep: suspend (List<ByteArray>) -> ResealRunResult,
): Set<String> {
    if (pending_keys.isEmpty() || !view.data_kek_random) return emptySet()
    val ids = pending_keys.mapNotNull(::server_known_kek_id).toSet()
    if (covered_every_row(reseal)) return ids
    if (reseal.status != ResealRunStatus.DONE && reseal.status != ResealRunStatus.NOT_NEEDED) return emptySet()
    val sweep_id = legacy_sweep_id(view, pending_keys)
    val last_try = runCatching { attempts.load() }.getOrNull()?.takeIf { it.key_id == sweep_id }
        ?.steps?.get(PENDING_ID_SWEEP_STEP)?.cursor?.toLongOrNull()
    if (last_try != null && now_ms - last_try in 0 until PENDING_ID_SWEEP_WAIT_MS) return emptySet()
    val result = sweep(pending_keys)
    if (result.status != ResealRunStatus.DONE) return emptySet()
    if (result.held_stale == 0 && result.blocked_total == 0) return ids
    val tried = mutableMapOf(PENDING_ID_SWEEP_STEP to StepProgress(cursor = now_ms.toString()))
    attempts.save(ResealProgress(sweep_id, tried))
    return emptySet()
}

fun login_proof_ids(
    passphrase: ByteArray,
    salts: List<ByteArray>,
    derive_v1: (ByteArray, ByteArray) -> ByteArray = { pass, salt ->
        CryptoNative.derive_pbkdf2_hash(pass, salt, LOGIN_PROOF_ITERATIONS)
    },
): List<String> = salts.filter { it.isNotEmpty() }.distinctBy(::encode_b64).flatMap { salt ->
    val v1 = runCatching { derive_v1(passphrase, salt) }.getOrNull() ?: return@flatMap emptyList()
    val v2 = LoginProof.derive_v2(v1)
    try {
        listOfNotNull(server_known_kek_id(v1), server_known_kek_id(v2))
    } finally {
        v1.fill(0)
        v2.fill(0)
    }
}

fun session_login_proof_ids(
    store: SessionKeyStore,
    passphrase: ByteArray,
    known_salts: List<ByteArray> = emptyList(),
): List<String> {
    val salts = store.get_retired_password_salts() + known_salts.map { it.copyOf() } +
        listOfNotNull(store.get_password_salt())
    val session_proof = store.get()
    return try {
        (login_proof_ids(passphrase, salts) + listOfNotNull(session_proof?.let(::server_known_kek_id))).distinct()
    } finally {
        salts.forEach { it.fill(0) }
        session_proof?.fill(0)
    }
}

suspend fun publish_server_known_ids(
    updater: VaultUpdater,
    ids: List<String>,
    resealed_ids: Set<String> = emptySet(),
    resealed_under: String? = null,
): VaultUpdateOutcome = updater.update { draft ->
    val current = VaultKeyView.of(draft.vault)
    val still_resealed = current.data_kek == resealed_under && !needs_storage_reseal(current)
    val covered = if (still_resealed) resealed_ids else emptySet()
    if (record_server_known_ids(draft.vault, ids, covered)) VaultEdit.CHANGED else VaultEdit.UNCHANGED
}
