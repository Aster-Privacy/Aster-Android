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

import java.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.api.ApiError
import org.astermail.android.auth.MASTER_KEY_VAULT_FORMAT
import org.astermail.android.auth.same_account
import org.astermail.android.auth.stored_vault_format
import org.astermail.android.crypto.VaultKdf
import org.astermail.android.folders.FOLDER_KEY_PINS_FIELD
import org.astermail.android.folders.merge_folder_key_pins
import org.astermail.android.mail.LEGACY_SCHEDULED_UNTAGGED_FIELD
import org.astermail.android.mail.MAIL_LEGACY_RETIRED_FIELD
import org.astermail.android.mail.SCHEDULED_UNTAGGED_FIELD
import org.astermail.android.mail.earliest_scheduled_untagged
import org.astermail.android.mail.merge_mail_legacy_retired_marker
import org.astermail.android.mail.ratchet.LaneReplay
import org.astermail.android.mail.ratchet.key_history_full
import org.astermail.android.mail.ratchet.outgrows_ratchet_history
import org.astermail.android.mail.ratchet.require_publish_owner
import org.astermail.android.storage.RetiredStorageKeys
import org.json.JSONArray
import org.json.JSONObject

const val VAULT_PATH = "/crypto/v1/keys/vault"
const val MAX_VAULT_CONFLICT_RETRIES = 3
const val VAULT_CHANGED_CODE = "VAULT_CHANGED"
private const val CLIENT_UPGRADE_REQUIRED_CODE = "CLIENT_UPGRADE_REQUIRED"
const val VAULT_LEVEL2_NOT_ADMITTED_CODE = "VAULT_LEVEL2_NOT_ADMITTED"
private val STORAGE_KEY_FIELDS = listOf("data_kek", "data_kek_random", "storage_rekey")

data class ServerVaultSnapshot(
    val encrypted_vault: String,
    val vault_nonce: String,
    val vault_sha256: String?,
    val vault_kdf_iterations: Int = VaultKdf.DEFAULT_ITERATIONS,
    val server_vault_format: Int = 1,
)

fun vault_format_for_write(vault: JSONObject, snapshot: ServerVaultSnapshot): Int =
    maxOf(stored_vault_format(vault), snapshot.server_vault_format)

fun parse_server_vault_format(data: JsonObject?): Int =
    data?.long("vault_format")?.toInt()?.coerceAtLeast(1) ?: 1

data class SealedVault(
    val encrypted_vault: String,
    val vault_nonce: String,
    val kdf_iterations: Int = VaultKdf.DEFAULT_ITERATIONS,
    val bound: Boolean = false,
    val from_server: Boolean = false,
)

fun is_level2_not_admitted(error: Throwable?): Boolean =
    (error as? ApiError.Conflict)?.code == VAULT_LEVEL2_NOT_ADMITTED_CODE

fun parse_vault_kdf_iterations(data: JsonObject?): Int? {
    val raw = data?.get("vault_kdf_iterations") ?: return VaultKdf.DEFAULT_ITERATIONS
    if (raw is JsonNull) return VaultKdf.DEFAULT_ITERATIONS
    val value = data.long("vault_kdf_iterations") ?: return null
    if (value != VaultKdf.DEFAULT_ITERATIONS.toLong() && value != VaultKdf.LEVEL2_ITERATIONS.toLong()) return null
    return value.toInt()
}

class LocalStorageKeys(
    val data_kek: String?,
    val legacy_keks: List<String>,
    val retired_hashes: Collection<String> = emptyList(),
) {
    companion object {
        val NONE = LocalStorageKeys(null, emptyList())
    }
}

enum class VaultEdit { CHANGED, UNCHANGED, ABORT }

class VaultDraft(val vault: JSONObject, val snapshot: ServerVaultSnapshot) {
    var device_key_set: JSONObject? = null
}

sealed class VaultUpdateOutcome {
    class Written(val vault: JSONObject, val sealed: SealedVault) : VaultUpdateOutcome()
    class Unchanged(val vault: JSONObject) : VaultUpdateOutcome()
    object Aborted : VaultUpdateOutcome()
    class Failed(val reason: String) : VaultUpdateOutcome()
}

private enum class CasWrite { WRITTEN, CONFLICT, NOT_ADMITTED, ENCRYPT_FAILED, ROUNDTRIP_FAILED, FAILED }

private fun legacy_entries(vault: JSONObject): List<JSONObject> {
    val array = vault.optJSONArray("legacy_keks") ?: return emptyList()
    return (0 until array.length()).mapNotNull { i ->
        array.optJSONObject(i)?.takeIf { it.optString("k", "").isNotBlank() }
    }
}

const val SET_ASIDE_STORAGE_KEKS_FIELD = "set_aside_storage_keks"

fun merge_set_aside_storage_keks(vault: JSONObject, sources: List<JSONObject>) {
    val merged = JSONArray()
    val seen = HashSet<String>()
    for (source in listOf(vault) + sources) {
        val array = source.optJSONArray(SET_ASIDE_STORAGE_KEKS_FIELD) ?: continue
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val value = entry.optString("k", "")
            if (value.isNotBlank() && seen.add(value)) merged.put(entry)
        }
    }
    if (merged.length() > 0) vault.put(SET_ASIDE_STORAGE_KEKS_FIELD, merged)
}

const val UNSWEPT_SERVER_KNOWN_KEKS_FIELD = "unswept_server_known_keks"

fun merge_unswept_server_known_keks(vault: JSONObject, sources: List<JSONObject>) {
    val merged = LinkedHashSet<String>()
    for (source in listOf(vault) + sources) {
        val array = source.optJSONArray(UNSWEPT_SERVER_KNOWN_KEKS_FIELD) ?: continue
        for (i in 0 until array.length()) {
            val value = array.optString(i, "")
            if (value.isNotBlank()) merged.add(value)
        }
    }
    if (merged.isNotEmpty()) vault.put(UNSWEPT_SERVER_KNOWN_KEKS_FIELD, JSONArray(merged.toList()))
}

suspend fun VaultUpdater.set_aside_storage_keys(
    values: List<String>,
    retiring_hashes: Collection<String>,
    now: String = Instant.now().toString(),
): Boolean {
    val outcome = update { draft ->
        val held = JSONObject()
        merge_set_aside_storage_keks(held, listOf(draft.vault))
        val before = held.optJSONArray(SET_ASIDE_STORAGE_KEKS_FIELD)?.length() ?: 0
        val moved = legacy_entries(draft.vault).filter {
            RetiredStorageKeys.is_retired(it.optString("k", ""), retiring_hashes.toSet())
        }
        val added = moved + values.map { JSONObject().put("k", it).put("added_at", now) }
        merge_set_aside_storage_keks(
            held,
            listOf(JSONObject().put(SET_ASIDE_STORAGE_KEKS_FIELD, JSONArray(added))),
        )
        val after = held.optJSONArray(SET_ASIDE_STORAGE_KEKS_FIELD)?.length() ?: 0
        if (after == before) {
            VaultEdit.UNCHANGED
        } else {
            draft.vault.put(SET_ASIDE_STORAGE_KEKS_FIELD, held.get(SET_ASIDE_STORAGE_KEKS_FIELD))
            VaultEdit.CHANGED
        }
    }
    return outcome is VaultUpdateOutcome.Written || outcome is VaultUpdateOutcome.Unchanged
}

fun preserve_vault_fields(
    server: JSONObject,
    next: JSONObject,
    local: LocalStorageKeys,
    allow_storage_key_change: Boolean,
    now: String,
): JSONObject {
    val server_fields = server.keys().asSequence().toList()
    for (field in server_fields) {
        if (!next.has(field)) next.put(field, server.get(field))
    }
    merge_mail_legacy_retired_marker(server.opt(MAIL_LEGACY_RETIRED_FIELD), next.opt(MAIL_LEGACY_RETIRED_FIELD))
        ?.let { next.put(MAIL_LEGACY_RETIRED_FIELD, it) }
    merge_folder_key_pins(server.opt(FOLDER_KEY_PINS_FIELD), next.opt(FOLDER_KEY_PINS_FIELD))
        ?.let { next.put(FOLDER_KEY_PINS_FIELD, it) }
    earliest_scheduled_untagged(server.opt(SCHEDULED_UNTAGGED_FIELD), next.opt(SCHEDULED_UNTAGGED_FIELD))
        ?.let { next.put(SCHEDULED_UNTAGGED_FIELD, it) }
    if (server.has(LEGACY_SCHEDULED_UNTAGGED_FIELD)) {
        next.put(LEGACY_SCHEDULED_UNTAGGED_FIELD, server.get(LEGACY_SCHEDULED_UNTAGGED_FIELD))
    }
    val displaced = ArrayList<String>()
    if (!allow_storage_key_change) {
        next.optString("data_kek", "").takeIf { it.isNotBlank() }?.let(displaced::add)
        for (field in STORAGE_KEY_FIELDS) {
            if (server.has(field)) next.put(field, server.get(field)) else next.remove(field)
        }
    } else {
        server.optString("data_kek", "").takeIf { it.isNotBlank() }?.let(displaced::add)
    }
    local.data_kek?.takeIf { it.isNotBlank() }?.let(displaced::add)
    displaced.addAll(local.legacy_keks.filter { it.isNotBlank() })
    val current = next.optString("data_kek", "")
    val retired = local.retired_hashes.toSet()
    val merged = JSONArray()
    val seen = HashSet<String>()
    for (entry in legacy_entries(server) + legacy_entries(next)) {
        val value = entry.optString("k", "")
        if (value == current || !seen.add(value) || RetiredStorageKeys.is_retired(value, retired)) continue
        merged.put(entry)
    }
    for (value in displaced) {
        if (value == current || !seen.add(value) || RetiredStorageKeys.is_retired(value, retired)) continue
        merged.put(JSONObject().put("k", value).put("added_at", now))
    }
    if (merged.length() > 0 || server.has("legacy_keks") || next.has("legacy_keks")) {
        next.put("legacy_keks", merged)
    }
    merge_retired_marker(next, listOf(vault_retired_hashes(server), local.retired_hashes))
    merge_kek_id_fields(server, next)
    merge_set_aside_storage_keks(next, listOf(server))
    if (server.has(LANE_REPLAY_FIELD) || next.has(LANE_REPLAY_FIELD)) {
        next.put(LANE_REPLAY_FIELD, LaneReplay.merge_maps(next.opt(LANE_REPLAY_FIELD), server.opt(LANE_REPLAY_FIELD)))
    }
    return next
}

const val LANE_REPLAY_FIELD = "lane_replay"

const val VAULT_ROLLED_BACK = "vault_rolled_back"

const val VAULT_CAS_UNSUPPORTED = "vault_cas_unsupported"

class VaultUpdater(
    private val api: ResealApi,
    private val codec: StorageVaultCodec,
    private val user_id: () -> String?,
    private val lock: Mutex,
    private val on_vault_changed: suspend (JSONObject, SealedVault) -> Unit,
    private val now: () -> String = { Instant.now().toString() },
    private val local_keys: () -> LocalStorageKeys = { LocalStorageKeys.NONE },
    private val upgrade_on_rotation: Boolean = false,
    private val generation_floor: () -> Long = { 0L },
    private val owner: String? = user_id(),
) {

    private fun account_refusal(user: String?): String? = when {
        user == null -> "no_account"
        owner != null && !same_account(user, owner) -> "account_changed"
        else -> null
    }

    fun still_owned(): Boolean = account_refusal(user_id()) == null

    private fun rolled_back(vault: JSONObject): Boolean = is_rolled_back_vault(vault, generation_floor())

    private fun stamp(next: JSONObject, server: JSONObject): JSONObject =
        stamp_vault_generation(next, server, generation_floor_source(generation_floor()))

    suspend fun fetch_snapshot(): ServerVaultSnapshot? {
        val reply = api.get(VAULT_PATH)
        if (reply.error) return null
        val data = reply.data?.as_object() ?: return null
        val encrypted_vault = data.str("encrypted_vault")
        val vault_nonce = data.str("vault_nonce")
        val vault_sha256 = data.str("vault_sha256")?.trim()?.takeIf { it.isNotEmpty() }
        if (encrypted_vault.isNullOrEmpty() || vault_nonce.isNullOrEmpty()) return null
        val iterations = parse_vault_kdf_iterations(data) ?: return null
        return ServerVaultSnapshot(
            encrypted_vault,
            vault_nonce,
            vault_sha256,
            iterations,
            parse_server_vault_format(data),
        )
    }

    fun decrypt_snapshot(snapshot: ServerVaultSnapshot): JSONObject? =
        runCatching {
            codec.decrypt_at(snapshot.encrypted_vault, snapshot.vault_nonce, snapshot.vault_kdf_iterations)
        }.getOrNull()

    private fun target_iterations(snapshot: ServerVaultSnapshot, allow_storage_key_change: Boolean): Int =
        if (upgrade_on_rotation && allow_storage_key_change) VaultKdf.LEVEL2_ITERATIONS else snapshot.vault_kdf_iterations


    suspend fun latest(): VaultDraft? {
        if (owner != null && !still_owned()) return null
        val snapshot = fetch_snapshot() ?: return null
        val vault = decrypt_snapshot(snapshot) ?: return null
        if (rolled_back(vault)) return null
        return VaultDraft(vault, snapshot)
    }

    fun preserve(server: JSONObject, next: JSONObject): JSONObject =
        preserve_vault_fields(server, next, local_keys(), false, now())

    private fun rekey_state(vault: JSONObject): String? =
        vault.optJSONObject("storage_rekey")?.optString("state", "")?.takeIf { it.isNotEmpty() }

    private fun legacy_values(vault: JSONObject): Set<String> =
        legacy_entries(vault).map { it.optString("k", "") }.toSet()

    private fun same_key_fields(a: JSONObject, b: JSONObject): Boolean =
        a.optString("identity_key", "") == b.optString("identity_key", "") &&
            a.optString("data_kek", "") == b.optString("data_kek", "") &&
            (a.opt("data_kek_random") == true) == (b.opt("data_kek_random") == true) &&
            rekey_state(a) == rekey_state(b) &&
            legacy_values(a) == legacy_values(b)

    private suspend fun write_with_cas(
        next: JSONObject,
        server: JSONObject,
        snapshot: ServerVaultSnapshot,
        user: String,
        iterations: Int,
    ): Pair<CasWrite, SealedVault?> {
        codec.before_write()
        val sealed = runCatching { codec.encrypt_at(next, iterations) }.getOrNull()
            ?: return CasWrite.ENCRYPT_FAILED to null
        val roundtrip = runCatching { codec.decrypt_sealed(sealed) }.getOrNull()
        if (roundtrip == null || !same_key_fields(roundtrip, next)) return CasWrite.ROUNDTRIP_FAILED to null
        val fingerprints = runCatching { codec.fingerprints(next) }.getOrDefault(emptyList())
        val body = json_object(
            "encrypted_vault" to sealed.encrypted_vault,
            "vault_nonce" to sealed.vault_nonce,
            "expected_user_id" to user,
            "expected_vault_sha256" to snapshot.vault_sha256,
            "vault_format" to maxOf(vault_format_for_write(next, snapshot), MASTER_KEY_VAULT_FORMAT),
            "preserve_pq_prekeys" to true,
            "vault_kdf_iterations" to VaultKdf.to_server(sealed.kdf_iterations),
            "vault_key_fingerprints" to fingerprints.takeIf { it.isNotEmpty() }?.let { list ->
                JsonArray(list.map { JsonPrimitive(it) })
            },
            "storage_key_ids" to collect_storage_key_ids(next, server)?.to_json(),
            "storage_key_ids_version" to STORAGE_KEY_IDS_VERSION,
        )
        if (!same_account(user_id(), user)) return CasWrite.FAILED to null
        require_publish_owner()
        val reply = api.put(VAULT_PATH, body)
        if (reply.code == CLIENT_UPGRADE_REQUIRED_CODE) return CasWrite.FAILED to null
        if (reply.code == VAULT_LEVEL2_NOT_ADMITTED_CODE) return CasWrite.NOT_ADMITTED to null
        if (reply.status == 409 || reply.code == VAULT_CHANGED_CODE || reply.code == "CONFLICT") {
            return CasWrite.CONFLICT to null
        }
        if (reply.error) return CasWrite.FAILED to null
        return CasWrite.WRITTEN to sealed
    }

    suspend fun raise_work_factor(): VaultWorkFactor = lock.withLock {
        require_publish_owner()
        val user = user_id()?.takeIf { account_refusal(it) == null } ?: return@withLock VaultWorkFactor.SKIPPED
        val snapshot = fetch_snapshot() ?: return@withLock VaultWorkFactor.SKIPPED
        if (snapshot.vault_sha256 == null) return@withLock VaultWorkFactor.SKIPPED
        if (snapshot.vault_kdf_iterations == VaultKdf.LEVEL2_ITERATIONS) return@withLock VaultWorkFactor.CURRENT
        val server = decrypt_snapshot(snapshot) ?: return@withLock VaultWorkFactor.SKIPPED
        if (rolled_back(server)) return@withLock VaultWorkFactor.SKIPPED
        val next = stamp(JSONObject(server.toString()), server)
        val (result, sealed) = write_with_cas(next, server, snapshot, user, VaultKdf.LEVEL2_ITERATIONS)
        when (result) {
            CasWrite.WRITTEN -> {
                val written = sealed ?: return@withLock VaultWorkFactor.SKIPPED
                on_vault_changed(next, written)
                VaultWorkFactor.UPGRADED
            }
            CasWrite.CONFLICT -> VaultWorkFactor.CONFLICT
            CasWrite.NOT_ADMITTED -> VaultWorkFactor.NOT_ADMITTED
            else -> VaultWorkFactor.SKIPPED
        }
    }

    suspend fun update(
        allow_storage_key_change: Boolean = false,
        edit: suspend (VaultDraft) -> VaultEdit,
    ): VaultUpdateOutcome = lock.withLock { update_locked(allow_storage_key_change, edit) }

    private suspend fun seal_for_send(next: JSONObject, iterations: Int): SealedVault? {
        codec.before_write()
        val sealed = runCatching { codec.encrypt_at(next, iterations) }.getOrNull() ?: return null
        val roundtrip = runCatching { codec.decrypt_sealed(sealed) }.getOrNull()
        if (roundtrip == null || !same_key_fields(roundtrip, next)) return null
        return sealed
    }

    suspend fun replace_through(
        edit: suspend (VaultDraft) -> VaultEdit,
        send: suspend (JSONObject, SealedVault, ServerVaultSnapshot) -> Boolean,
    ): VaultUpdateOutcome = lock.withLock {
        require_publish_owner()
        val user = user_id()
        account_refusal(user)?.let { return@withLock VaultUpdateOutcome.Failed(it) }
        if (user == null) return@withLock VaultUpdateOutcome.Failed("no_account")
        val snapshot = fetch_snapshot() ?: return@withLock VaultUpdateOutcome.Failed("vault_unavailable")
        require_publish_owner()
        val server = decrypt_snapshot(snapshot) ?: return@withLock VaultUpdateOutcome.Failed("vault_unreadable")
        if (rolled_back(server)) return@withLock VaultUpdateOutcome.Failed(VAULT_ROLLED_BACK)
        val next = JSONObject(server.toString())
        val draft = VaultDraft(next, snapshot)
        when (edit(draft)) {
            VaultEdit.ABORT -> return@withLock VaultUpdateOutcome.Aborted
            VaultEdit.UNCHANGED -> return@withLock VaultUpdateOutcome.Unchanged(server)
            VaultEdit.CHANGED -> Unit
        }
        if (outgrows_ratchet_history(next, server, draft.device_key_set)) {
            return@withLock VaultUpdateOutcome.Failed(key_history_full)
        }
        preserve_vault_fields(server, next, local_keys(), false, now())
        stamp(next, server)
        val sealed = seal_for_send(next, snapshot.vault_kdf_iterations)
            ?: return@withLock VaultUpdateOutcome.Failed("roundtrip_failed")
        if (!same_account(user_id(), user)) return@withLock VaultUpdateOutcome.Failed("write_failed")
        require_publish_owner()
        if (!send(next, sealed, snapshot)) return@withLock VaultUpdateOutcome.Failed("write_failed")
        on_vault_changed(next, sealed)
        VaultUpdateOutcome.Written(next, sealed)
    }

    suspend fun update_locked(
        allow_storage_key_change: Boolean = false,
        edit: suspend (VaultDraft) -> VaultEdit,
    ): VaultUpdateOutcome {
        val user = user_id()
        account_refusal(user)?.let { return VaultUpdateOutcome.Failed(it) }
        if (user == null) return VaultUpdateOutcome.Failed("no_account")
        repeat(MAX_VAULT_CONFLICT_RETRIES + 1) {
            if (!same_account(user_id(), user)) return VaultUpdateOutcome.Failed("account_changed")
            require_publish_owner()
            val snapshot = fetch_snapshot() ?: return VaultUpdateOutcome.Failed("vault_unavailable")
            require_publish_owner()
            val server = decrypt_snapshot(snapshot) ?: return VaultUpdateOutcome.Failed("vault_unreadable")
            if (rolled_back(server)) return VaultUpdateOutcome.Failed(VAULT_ROLLED_BACK)
            val next = JSONObject(server.toString())
            val draft = VaultDraft(next, snapshot)
            when (edit(draft)) {
                VaultEdit.ABORT -> return VaultUpdateOutcome.Aborted
                VaultEdit.UNCHANGED -> {
                    require_publish_owner()
                    on_vault_changed(
                        server,
                        SealedVault(
                            snapshot.encrypted_vault,
                            snapshot.vault_nonce,
                            snapshot.vault_kdf_iterations,
                            from_server = true,
                        ),
                    )
                    return VaultUpdateOutcome.Unchanged(server)
                }
                VaultEdit.CHANGED -> Unit
            }
            if (allow_storage_key_change && snapshot.vault_sha256 == null) {
                return VaultUpdateOutcome.Failed(VAULT_CAS_UNSUPPORTED)
            }
            if (outgrows_ratchet_history(next, server, draft.device_key_set)) {
                return VaultUpdateOutcome.Failed(key_history_full)
            }
            preserve_vault_fields(server, next, local_keys(), allow_storage_key_change, now())
            stamp(next, server)
            val iterations = target_iterations(snapshot, allow_storage_key_change)
            var (result, sealed) = write_with_cas(next, server, snapshot, user, iterations)
            if (
                result == CasWrite.NOT_ADMITTED &&
                iterations != VaultKdf.DEFAULT_ITERATIONS &&
                snapshot.vault_kdf_iterations != VaultKdf.LEVEL2_ITERATIONS
            ) {
                val retry = write_with_cas(next, server, snapshot, user, VaultKdf.DEFAULT_ITERATIONS)
                result = retry.first
                sealed = retry.second
            }
            when (result) {
                CasWrite.WRITTEN -> {
                    val written = sealed ?: return VaultUpdateOutcome.Failed("write_failed")
                    on_vault_changed(next, written)
                    return VaultUpdateOutcome.Written(next, written)
                }
                CasWrite.CONFLICT -> Unit
                CasWrite.NOT_ADMITTED -> return VaultUpdateOutcome.Failed("write_failed")
                CasWrite.ENCRYPT_FAILED -> return VaultUpdateOutcome.Failed("encrypt_failed")
                CasWrite.ROUNDTRIP_FAILED -> return VaultUpdateOutcome.Failed("roundtrip_failed")
                CasWrite.FAILED -> return VaultUpdateOutcome.Failed("write_failed")
            }
        }
        return VaultUpdateOutcome.Failed("conflict_retries_exhausted")
    }
}
