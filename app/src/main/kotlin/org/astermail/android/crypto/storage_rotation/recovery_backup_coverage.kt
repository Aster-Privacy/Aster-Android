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

import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import org.astermail.android.api.ApiError
import org.astermail.android.auth.server_side_backup_generation
import org.astermail.android.crypto.sync_format_readiness
import org.astermail.android.mail.ratchet.collect_vault_key_fingerprints
import org.astermail.android.mail.ratchet.max_retained_ratchet_key_sets
import org.json.JSONObject

const val BACKUP_RETRY_DELAY_MS = 15L * 60L * 1000L
const val BACKUP_BOUND_FIELD = "backup_bound"
private const val REFUSAL_DETAILS_FIELD = "details"

private const val BACKUP_KEYS_SEPARATOR = "\n"

enum class BackupCoverage { CURRENT, STALE, WOULD_SHRINK }

fun backup_coverage(
    recorded: Set<String>?,
    vault_keys: Set<String>,
    vault_at_cap: Boolean = false,
): BackupCoverage {
    val missing = recorded != null && !vault_keys.containsAll(recorded)
    val gained = recorded == null || !recorded.containsAll(vault_keys)
    return when {
        vault_keys.isEmpty() -> if (missing) BackupCoverage.WOULD_SHRINK else BackupCoverage.CURRENT
        missing && !vault_at_cap -> BackupCoverage.WOULD_SHRINK
        gained -> BackupCoverage.STALE
        else -> BackupCoverage.CURRENT
    }
}

fun vault_at_key_cap(vault: JSONObject, cap: Int = max_retained_ratchet_key_sets): Boolean =
    (vault.optJSONArray("ratchet_previous_keys")?.length() ?: 0) >= cap

fun written_backup_keys(keys: Collection<String>?): Set<String> = keys.orEmpty().toSet()

fun drops_published_key(error: Throwable): Boolean =
    error is ApiError.Conflict && error.code == BACKUP_DROPS_PUBLISHED_KEY_CODE

suspend fun <T> write_with_local_keys(
    on_uncovered: () -> Throwable,
    write: suspend (Boolean) -> T,
): T =
    try {
        write(false)
    } catch (error: ApiError.Conflict) {
        if (!drops_published_key(error)) throw error
        try {
            write(true)
        } catch (again: ApiError.Conflict) {
            throw if (drops_published_key(again)) on_uncovered() else again
        }
    }

fun encode_backup_keys(keys: Set<String>): String = keys.sorted().joinToString(BACKUP_KEYS_SEPARATOR)

fun decode_backup_keys(value: String?): Set<String>? =
    value?.split(BACKUP_KEYS_SEPARATOR)?.filter { it.isNotBlank() }?.toSet()

fun backup_retry_allowed(retry_at: Long?, now: Long): Boolean = retry_at == null || now >= retry_at

fun backup_key_fingerprints(
    vault: JSONObject,
    collect: (JSONObject) -> List<String> = ::collect_vault_key_fingerprints,
): List<String>? = runCatching { collect(vault) }.getOrNull()?.takeIf { it.isNotEmpty() }

fun server_backup_coverage(reply: ApiReply): Boolean? {
    if (reply.error) return null
    val field = (reply.data as? JsonObject)?.get(BACKUP_COVERS_PUBLISHED_KEYS_FIELD) as? JsonPrimitive
    return field?.booleanOrNull
}

fun server_backup_generation(reply: ApiReply): Long? {
    if (reply.error) return null
    val field = (reply.data as? JsonObject)?.get(BACKUP_GENERATION_FIELD) as? JsonPrimitive ?: return null
    if (field is JsonNull) return null
    return field.longOrNull?.takeIf { it >= 0 }?.let(::server_side_backup_generation)
}

fun refused_backup_floor(reply: ApiReply): Long? {
    val data = reply.data as? JsonObject ?: return null
    val details = data[REFUSAL_DETAILS_FIELD] as? JsonObject
    val floor = listOf(data[BACKUP_GENERATION_FIELD], details?.get(BACKUP_GENERATION_FIELD))
        .mapNotNull { field -> (field as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull }
        .maxOfOrNull(::server_side_backup_generation) ?: return null
    return floor.takeIf { it > 0 }
}

fun server_backup_unbound(reply: ApiReply): Boolean {
    if (reply.error) return false
    val data = reply.data as? JsonObject ?: return false
    val bound = (data[BACKUP_BOUND_FIELD] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull
    if (bound != null) return !bound
    if (data[BACKUP_GENERATION_FIELD] !is JsonNull) return false
    val updated_at = data[BACKUP_UPDATED_AT_FIELD]
    return updated_at is JsonPrimitive && updated_at !is JsonNull && updated_at.content.isNotBlank()
}

fun status_requests_reseal(reply: ApiReply, writes_bound: Boolean): Boolean =
    server_backup_coverage(reply) == false || (writes_bound && server_backup_unbound(reply))

internal class RegistrationBackupCheck {
    private class Pending(val owner: String, val check: (String) -> Unit)
    private val pending = AtomicReference<Pending?>(null)

    fun expect(owner: String, check: (String) -> Unit) {
        if (owner.isNotBlank()) pending.set(Pending(owner, check))
    }

    fun reported(owner: String, current_owner: String?) {
        val request = pending.get() ?: return
        if (request.owner != owner || !pending.compareAndSet(request, null)) return
        if (owner == current_owner) request.check(owner)
    }
}

internal suspend fun registration_backup_due(reply: ApiReply, user_id: String, current_owner: () -> String?): Boolean {
    if (!server_backup_unbound(reply) || current_owner() != user_id) return false
    sync_format_readiness.invalidate(user_id)
    return refresh_readiness_for(user_id, current_owner) == true
}

internal suspend fun refresh_readiness_for(user_id: String, current_owner: () -> String?): Boolean? {
    if (user_id.isBlank() || current_owner() != user_id) return null
    val readiness = sync_format_readiness.current(user_id)
    if (current_owner() == user_id) return readiness.recovery_backup_v2_or_unknown
    sync_format_readiness.invalidate(user_id)
    return null
}

internal suspend fun needs_backup_refresh(
    reply: ApiReply,
    user_id: String,
    bound_before: Boolean,
    current_owner: () -> String?,
): Boolean {
    if (user_id.isBlank() || current_owner() != user_id || reply.error) return false
    if (status_requests_reseal(reply, bound_before)) return true
    if (!server_backup_unbound(reply)) return false
    return refresh_readiness_for(user_id, current_owner) == true
}

class CoverageBackupBuilder(
    private val inner: RecoveryBackupBuilder,
    private val vault_keys: (JSONObject) -> Set<String>,
    private val recorded: () -> Set<String>?,
    private val record: (Set<String>) -> Unit,
    private val storage_key_due: (JSONObject) -> Boolean = { false },
    private val server_stale: Boolean = false,
    private val vault_at_cap: (JSONObject) -> Boolean = { false },
) : RecoveryBackupBuilder {
    @Volatile private var pending: Set<String>? = null

    @Volatile var declined: Boolean = false
        private set

    override fun build(vault: JSONObject): JsonObject? {
        pending = null
        val keys = vault_keys(vault)
        val coverage = backup_coverage(recorded(), keys, vault_at_cap(vault))
        declined = when (coverage) {
            BackupCoverage.STALE -> false
            BackupCoverage.CURRENT -> !server_stale && !storage_key_due(vault)
            BackupCoverage.WOULD_SHRINK -> true
        }
        if (declined) return null
        val built = inner.build(vault) ?: return null
        pending = keys
        return built
    }

    override fun saved(built: JsonObject) {
        inner.saved(built)
        pending?.let(record)
        pending = null
    }

    override fun note_server_generation(generation: Long) = inner.note_server_generation(generation)

    override fun reaches_server_floor(vault: JSONObject, generation: Long) = inner.reaches_server_floor(vault, generation)
}
