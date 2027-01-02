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

package org.astermail.android.mail

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.astermail.android.api.ApiError
import org.astermail.android.api.recovery.RecoveryApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.auth.CodeRestoreResult
import org.astermail.android.storage.SessionKeyStore

interface LockedSentMailCounts {
    fun read(account_id: String): Int
    fun write(account_id: String, count: Int)
    fun needs_recount(account_id: String): Boolean = false

    fun record(account_id: String, count: Int, complete: Boolean) {
        val earlier = if (complete) 0 else read(account_id)
        write(account_id, maxOf(earlier, count))
    }
}

object NoLockedSentMailCounts : LockedSentMailCounts {
    override fun read(account_id: String): Int = 0
    override fun write(account_id: String, count: Int) = Unit
}

@Singleton
class LockedSentMailStore @Inject constructor(
    @ApplicationContext context: Context,
) : LockedSentMailCounts {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    override fun read(account_id: String): Int {
        if (account_id.isEmpty()) return 0
        return maxOf(stored(KEY_PREFIX + account_id), stored(RETIRED_KEY_PREFIX + account_id))
    }

    override fun needs_recount(account_id: String): Boolean =
        account_id.isNotEmpty() &&
            runCatching { prefs.contains(RETIRED_KEY_PREFIX + account_id) }.getOrDefault(false)

    private fun stored(key: String): Int =
        runCatching { prefs.getInt(key, 0) }.getOrDefault(0).coerceAtLeast(0)

    override fun write(account_id: String, count: Int) {
        if (account_id.isEmpty()) return
        runCatching {
            val editor = prefs.edit()
            if (count > 0) editor.putInt(KEY_PREFIX + account_id, count) else editor.remove(KEY_PREFIX + account_id)
            editor.remove(RETIRED_KEY_PREFIX + account_id)
            editor.apply()
        }
        _version.update { it + 1 }
    }

    fun notify_changed() {
        _version.update { it + 1 }
    }

    companion object {
        private const val PREFS_NAME = "aster_locked_sent_mail"
        private const val KEY_PREFIX = "aster_locked_sent_mail_v2_"
        private const val RETIRED_KEY_PREFIX = "aster_locked_sent_mail_"
    }
}

interface LockedItemSightings {
    fun count(account_id: String): Int
    fun note(account_id: String, item_id: String)
    fun opened(account_id: String, item_id: String)
    fun clear(account_id: String)
}

object NoLockedItemSightings : LockedItemSightings {
    override fun count(account_id: String): Int = 0
    override fun note(account_id: String, item_id: String) = Unit
    override fun opened(account_id: String, item_id: String) = Unit
    override fun clear(account_id: String) = Unit
}

fun locked_attachment_sighting_id(attachment_id: String): String =
    if (attachment_id.isEmpty()) "" else "attachment:$attachment_id"

fun locked_message_sighting_id(message_id: String): String =
    if (message_id.isEmpty()) "" else "message:$message_id"

const val MAX_LOCKED_ITEM_SIGHTINGS = 200
const val LOCKED_ITEM_SIGHTING_TTL_MS = 30L * 24 * 60 * 60 * 1000

fun fresh_locked_item_sightings(entries: Set<String>, now: Long): Map<String, Long> =
    entries.mapNotNull { entry ->
        val split = entry.lastIndexOf('@')
        if (split <= 0) return@mapNotNull null
        val seen_at = entry.substring(split + 1).toLongOrNull() ?: return@mapNotNull null
        if (now - seen_at >= LOCKED_ITEM_SIGHTING_TTL_MS) null else entry.substring(0, split) to seen_at
    }.toMap()

fun with_locked_item_sighting(sightings: Map<String, Long>, item_id: String, now: Long): Map<String, Long> {
    if (item_id.isEmpty() || sightings.containsKey(item_id)) return sightings
    return (sightings + (item_id to now)).entries
        .sortedByDescending { it.value }
        .take(MAX_LOCKED_ITEM_SIGHTINGS)
        .associate { it.key to it.value }
}

@Singleton
class LockedItemSightingStore @Inject constructor(
    @ApplicationContext context: Context,
    private val locked_sent_mail_store: LockedSentMailStore,
) : LockedItemSightings {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun read(account_id: String): Map<String, Long> {
        if (account_id.isEmpty()) return emptyMap()
        return runCatching {
            fresh_locked_item_sightings(
                prefs.getStringSet(KEY_PREFIX + account_id, emptySet()).orEmpty(),
                System.currentTimeMillis(),
            )
        }.getOrDefault(emptyMap())
    }

    private fun write(account_id: String, sightings: Map<String, Long>) {
        runCatching {
            val editor = prefs.edit()
            if (sightings.isEmpty()) {
                editor.remove(KEY_PREFIX + account_id)
            } else {
                editor.putStringSet(KEY_PREFIX + account_id, sightings.map { "${it.key}@${it.value}" }.toSet())
            }
            editor.apply()
        }
        locked_sent_mail_store.notify_changed()
    }

    override fun count(account_id: String): Int = read(account_id).size

    override fun note(account_id: String, item_id: String) {
        if (account_id.isEmpty() || item_id.isEmpty()) return
        val current = read(account_id)
        val next = with_locked_item_sighting(current, item_id, System.currentTimeMillis())
        if (next !== current) write(account_id, next)
    }

    override fun opened(account_id: String, item_id: String) {
        if (account_id.isEmpty() || item_id.isEmpty()) return
        val current = read(account_id)
        if (current.containsKey(item_id)) write(account_id, current - item_id)
    }

    override fun clear(account_id: String) {
        if (account_id.isEmpty() || read(account_id).isEmpty()) return
        write(account_id, emptyMap())
    }

    private companion object {
        const val PREFS_NAME = "aster_locked_items"
        const val KEY_PREFIX = "aster_locked_items_"
    }
}

@Singleton
class ImportedAttachmentLockProbe @Inject constructor(
    private val resealer: SentMailResealer,
    private val session_key_store: SessionKeyStore,
) {
    private val results = mutableMapOf<String, Pair<Boolean, Long>>()
    private val lock = Mutex()

    suspend fun locked(account_id: String): Boolean? {
        if (account_id.isEmpty()) return false
        return lock.withLock {
            val now = System.currentTimeMillis()
            results[account_id]?.takeIf { now - it.second < PROBE_TTL_MS }?.first ?: run {
                val identity_key = session_key_store.get_identity_key()
                if (identity_key.isNullOrEmpty() || session_key_store.get_user_id() != account_id) return@withLock null
                val passphrase = session_key_store.get_passphrase()
                if (passphrase == null || passphrase.isEmpty()) return@withLock null
                val locked = try {
                    withContext(Dispatchers.Default) { resealer.imported_attachments_locked(passphrase) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                } finally {
                    passphrase.fill(0)
                }
                val still_current = session_key_store.get_identity_key() == identity_key &&
                    session_key_store.get_user_id() == account_id
                if (!still_current) return@withLock null
                if (locked != null) results[account_id] = locked to now
                locked
            }
        }
    }

    suspend fun forget(account_id: String) {
        lock.withLock { results.remove(account_id) }
    }

    private companion object {
        const val PROBE_TTL_MS = 10 * 60 * 1000L
    }
}

data class LockedDataStatus(
    val inactive_key_sets: Int,
    val locked_sent_mail: Int,
    val signature: String,
    val locked_pgp_keys: Boolean = false,
    val locked_imported_attachments: Boolean = false,
    val locked_items: Int = 0,
)

data class LockedDataRecovery(
    val restored_key_sets: Int = 0,
    val recovered_sent_mail: Int = 0,
    val failed: Boolean = false,
    val incomplete: Int = 0,
    val rate_limited: Boolean = false,
    val no_room: Boolean = false,
)

fun locked_data_signature(
    inactive_key_set_ids: List<String>,
    locked_sent_mail: Int,
    locked_pgp_keys: Boolean = false,
    locked_imported_attachments: Boolean = false,
    locked_items: Int = 0,
): String {
    val ids = inactive_key_set_ids.filter { it.isNotEmpty() }.sorted()
    val base = ids.joinToString(",") + "|" + if (locked_sent_mail > 0) "sent" else ""
    val with_keys = if (locked_pgp_keys) "$base|keys" else base
    val with_imported = if (locked_imported_attachments) "$with_keys|imported" else with_keys
    return if (locked_items > 0) "$with_imported|seen" else with_imported
}

fun locked_data_status(
    inactive_key_set_ids: List<String>,
    locked_sent_mail: Int,
    locked_pgp_keys: Boolean = false,
    locked_imported_attachments: Boolean = false,
    locked_items: Int = 0,
): LockedDataStatus {
    val ids = inactive_key_set_ids.filter { it.isNotEmpty() }
    val locked = locked_sent_mail.coerceAtLeast(0)
    val seen = locked_items.coerceAtLeast(0)
    return LockedDataStatus(
        inactive_key_sets = ids.size,
        locked_sent_mail = locked,
        signature = locked_data_signature(ids, locked, locked_pgp_keys, locked_imported_attachments, seen),
        locked_pgp_keys = locked_pgp_keys,
        locked_imported_attachments = locked_imported_attachments,
        locked_items = seen,
    )
}

fun has_locked_data(status: LockedDataStatus?): Boolean =
    status != null && (
        status.inactive_key_sets > 0 ||
            status.locked_sent_mail > 0 ||
            status.locked_pgp_keys ||
            status.locked_imported_attachments ||
            status.locked_items > 0
        )

fun should_note_locked_message(is_undecryptable: Boolean, is_sealed_to_missing_keys: Boolean): Boolean =
    is_undecryptable && is_sealed_to_missing_keys

private fun has_recoverable_locked_data(status: LockedDataStatus): Boolean =
    status.inactive_key_sets > 0 ||
        status.locked_sent_mail > 0 ||
        status.locked_pgp_keys ||
        status.locked_imported_attachments

fun should_show_recover_data_row(status: LockedDataStatus?, vault_unlocked: Boolean): Boolean =
    vault_unlocked && has_locked_data(status)

fun message_locked_by_reset(sealed_to_missing_keys: Boolean, status: LockedDataStatus?): Boolean =
    sealed_to_missing_keys && status != null && status.inactive_key_sets > 0

fun should_show_locked_data_banner(
    status: LockedDataStatus?,
    vault_unlocked: Boolean,
    preferences_loaded: Boolean,
    dismissed_signature: String,
): Boolean {
    if (!vault_unlocked || !preferences_loaded || status == null) return false
    if (!has_recoverable_locked_data(status)) return false
    return status.signature != dismissed_signature
}

class LockedDataService internal constructor(
    private val list_inactive_key_set_ids: suspend () -> List<String>?,
    private val locked_counts: LockedSentMailCounts,
    private val current_passphrase: () -> ByteArray?,
    private val restore_inactive_key_sets: suspend (String) -> CodeRestoreResult,
    private val recover_with_conversion: suspend (String, String) -> AccountDataConversionSummary?,
    private val reseal_sent_mail: suspend (ByteArray, ByteArray) -> SentMailResealSummary,
    private val on_changed: () -> Unit,
    private val restore_inactive_key_sets_with_code: suspend (String) -> CodeRestoreResult = { CodeRestoreResult() },
    private val vault_pgp_keys_locked: () -> Boolean = { false },
    private val repair_vault_pgp_keys: suspend (String) -> Int = { 0 },
    private val imported_attachments_locked: suspend (String) -> Boolean? = { false },
    private val forget_imported_probe: suspend (String) -> Unit = {},
    private val reseal_imported_attachments: suspend (ByteArray, ByteArray) -> SentMailResealSummary =
        { _, _ -> SentMailResealSummary() },
    private val sightings: LockedItemSightings = NoLockedItemSightings,
) {
    @Inject
    constructor(
        recovery_api: RecoveryApi,
        locked_sent_mail_store: LockedSentMailStore,
        session_key_store: SessionKeyStore,
        auth_repository: AuthRepository,
        conversion: AccountDataConversion,
        resealer: SentMailResealer,
        imported_probe: ImportedAttachmentLockProbe,
        sighting_store: LockedItemSightingStore,
    ) : this(
        list_inactive_key_set_ids = {
            kotlin.runCatching { recovery_api.list_inactive_key_sets().inactive_key_sets.map { it.id } }.getOrNull()
        },
        locked_counts = locked_sent_mail_store,
        current_passphrase = { session_key_store.get_passphrase() },
        restore_inactive_key_sets = { auth_repository.restore_inactive_key_sets(it) },
        recover_with_conversion = { account_id, password ->
            conversion.recover_sent_mail_with_password(account_id, password)
        },
        reseal_sent_mail = { old, current -> resealer.run(old, current) },
        on_changed = { locked_sent_mail_store.notify_changed() },
        restore_inactive_key_sets_with_code = { auth_repository.restore_inactive_key_sets_with_code(it) },
        vault_pgp_keys_locked = { auth_repository.vault_pgp_keys_locked() },
        repair_vault_pgp_keys = { auth_repository.repair_vault_pgp_keys(it) },
        imported_attachments_locked = { imported_probe.locked(it) },
        forget_imported_probe = { imported_probe.forget(it) },
        reseal_imported_attachments = { old, current -> resealer.reseal_imported_only(old, current) },
        sightings = sighting_store,
    )

    suspend fun status(account_id: String): LockedDataStatus? {
        if (account_id.isEmpty()) return null
        val ids = try {
            list_inactive_key_set_ids()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        val pgp_locked = withContext(Dispatchers.Default) {
            runCatching { vault_pgp_keys_locked() }.getOrDefault(false)
        }
        val imported_locked = try {
            imported_attachments_locked(account_id) == true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
        val seen = runCatching { sightings.count(account_id) }.getOrDefault(0)
        if (ids == null && !pgp_locked && !imported_locked && seen == 0) return null
        return locked_data_status(ids.orEmpty(), locked_counts.read(account_id), pgp_locked, imported_locked, seen)
    }

    suspend fun recover_locked_data(account_id: String, password: String): LockedDataRecovery {
        if (account_id.isEmpty() || password.isEmpty()) return LockedDataRecovery()
        var restored = 0
        var recovered = 0
        var failed = false
        var no_room = false

        try {
            restored += repair_vault_pgp_keys(password)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            failed = true
        }

        try {
            val result = restore_inactive_key_sets(password)
            restored += result.restored
            no_room = result.no_room
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            failed = true
        }

        try {
            val (count, sent_failed) = recover_sent_mail(account_id, password)
            recovered = count
            failed = failed || sent_failed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            failed = true
        }

        runCatching { forget_imported_probe(account_id) }
        if (restored > 0 || recovered > 0) runCatching { sightings.clear(account_id) }
        runCatching { on_changed() }
        return LockedDataRecovery(restored, recovered, failed, no_room = no_room)
    }

    suspend fun recover_locked_data_with_code(account_id: String, code: String): LockedDataRecovery {
        if (account_id.isEmpty() || code.isBlank()) return LockedDataRecovery()

        var restored = 0
        var incomplete = 0
        var failed = false
        var rate_limited = false
        var no_room = false
        try {
            val result = restore_inactive_key_sets_with_code(code)
            restored = result.restored
            incomplete = result.incomplete
            no_room = result.no_room
            failed = restored == 0 && incomplete > 0
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ApiError.RateLimited) {
            rate_limited = true
        } catch (_: Throwable) {
            failed = true
        }

        if (restored > 0) {
            runCatching { forget_imported_probe(account_id) }
            runCatching { sightings.clear(account_id) }
        }
        runCatching { on_changed() }
        return LockedDataRecovery(
            restored_key_sets = restored,
            failed = failed,
            incomplete = incomplete,
            rate_limited = rate_limited,
            no_room = no_room,
        )
    }

    private suspend fun reseal_still_locked_imported(
        account_id: String,
        old: ByteArray,
        current: ByteArray,
    ): SentMailResealSummary {
        forget_imported_probe(account_id)
        if (imported_attachments_locked(account_id) == false) return SentMailResealSummary()
        return reseal_imported_attachments(old, current)
    }

    private suspend fun recover_sent_mail(account_id: String, password: String): Pair<Int, Boolean> {
        val current = current_passphrase()
        if (current == null || current.isEmpty()) return 0 to true
        val old = password.toByteArray(Charsets.UTF_8)
        try {
            if (old.contentEquals(current)) return 0 to false
            val converted = recover_with_conversion(account_id, password)
            if (converted != null) {
                val imported = reseal_still_locked_imported(account_id, old, current)
                return (converted.converted + imported.rewritten) to (converted.failed > 0 || imported.failed > 0)
            }
            val summary = reseal_sent_mail(old, current)
            locked_counts.record(account_id, summary.locked_after_reseal(), summary.is_complete)
            return summary.rewritten to (summary.failed > 0)
        } finally {
            old.fill(0)
            current.fill(0)
        }
    }
}
