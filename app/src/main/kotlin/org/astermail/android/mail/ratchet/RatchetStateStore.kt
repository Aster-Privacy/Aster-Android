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

package org.astermail.android.mail.ratchet

import org.astermail.android.crypto.StorageWriteKey
import android.content.Context
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore

@Singleton
class RatchetStateStore @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
    private val session_key_store: SessionKeyStore,
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val prefs = sealed_store(context)
    private val mutex = Mutex()

    suspend fun load(conversation_id: String): RatchetState? = mutex.withLock {
        val raw = prefs.getString(key_for(conversation_id), null) ?: return null
        try {
            json.decodeFromString<RatchetState>(raw).takeIf { DoubleRatchet.is_well_formed(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun is_saved(conversation_id: String): Boolean = mutex.withLock {
        prefs.contains(key_for(conversation_id))
    }

    suspend fun save(state: RatchetState): Unit = mutex.withLock {
        val encoded = json.encodeToString(state)
        prefs.edit().putString(key_for(state.conversation_id), encoded).commit()
    }

    suspend fun delete(conversation_id: String): Unit = mutex.withLock {
        prefs.edit().remove(key_for(conversation_id)).remove(archive_key_for(conversation_id)).commit()
    }

    suspend fun load_archived(conversation_id: String): List<RatchetState> = mutex.withLock {
        read_archive(conversation_id).map { it.state }
    }

    suspend fun archive(state: RatchetState, keep_progress: Boolean = false): Unit = mutex.withLock {
        val entries = read_archive(state.conversation_id)
        val previous = entries.firstOrNull { RatchetStateMerge.same_session(it.state, state) }
        val copy = if (keep_progress) RatchetStateMerge.pending_copy(state, entries.map { it.state }) else state
        val combined = when {
            previous == null -> copy
            keep_progress -> RatchetStateMerge.resume_archived(previous.state, copy)
            else -> RatchetStateMerge.merge(copy, previous.state)
        }
        val entry = ArchivedRatchetState(combined, previous?.archived_at ?: System.currentTimeMillis())
        val kept = (listOf(entry) + entries.filterNot { it === previous })
            .sortedByDescending { it.archived_at }
            .take(max_archived_sessions)
        write_archive(state.conversation_id, kept)
    }

    suspend fun forget_archived(state: RatchetState): Unit = mutex.withLock {
        val entries = read_archive(state.conversation_id)
        val kept = entries.filterNot { RatchetStateMerge.same_session(it.state, state) }
        if (kept.size != entries.size) write_archive(state.conversation_id, kept)
    }

    private suspend fun read_archive(conversation_id: String): List<ArchivedRatchetState> {
        val raw = prefs.getString(archive_key_for(conversation_id), null) ?: return emptyList()
        val oldest = System.currentTimeMillis() - max_archived_age_ms
        return try {
            json.decodeFromString<List<ArchivedRatchetState>>(raw).filter {
                it.archived_at >= oldest &&
                    it.state.conversation_id == conversation_id &&
                    DoubleRatchet.is_well_formed(it.state)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private suspend fun write_archive(conversation_id: String, entries: List<ArchivedRatchetState>) {
        val key = archive_key_for(conversation_id)
        val editor = prefs.edit()
        if (entries.isEmpty()) editor.remove(key) else editor.putString(key, json.encodeToString(entries))
        editor.commit()
    }

    suspend fun sync_floor(conversation_id: String): Long = mutex.withLock {
        prefs.getLong(floor_key_for(conversation_id), 0L)
    }

    suspend fun raise_sync_floor(conversation_id: String, sync_version: Long): Unit = mutex.withLock {
        val key = floor_key_for(conversation_id)
        if (sync_version > prefs.getLong(key, 0L)) {
            prefs.edit().putLong(key, sync_version).commit()
        }
    }

    fun derive_state_encryption_key(): ByteArray? {
        val master = write_master_key() ?: return null
        return try {
            derive_state_key(master)
        } finally {
            master.fill(0)
        }
    }

    fun write_master_key(): ByteArray? =
        StorageWriteKey.write_key(session_key_store)

    fun state_encryption_key_candidates(): List<ByteArray> =
        master_key_candidates().map { master ->
            try {
                derive_state_key(master)
            } finally {
                master.fill(0)
            }
        }

    fun derive_sync_keys(): RatchetSyncKeys? {
        val user_id = session_key_store.get_user_id()?.takeIf { it.isNotEmpty() } ?: return null
        val master = write_master_key() ?: return null
        return try {
            RatchetSyncKeys(derive_sync_state_key(master), derive_state_key(master), user_id)
        } finally {
            master.fill(0)
        }
    }

    fun retired_state_key_candidates(): List<ByteArray> {
        val current = write_master_key()
        return try {
            master_key_candidates().flatMap { master ->
                try {
                    if (current != null && master.contentEquals(current)) {
                        emptyList()
                    } else if (StorageWriteKey.is_public_mail_kek(master)) {
                        emptyList()
                    } else {
                        listOf(derive_sync_state_key(master), derive_state_key(master))
                    }
                } finally {
                    master.fill(0)
                }
            }
        } finally {
            current?.fill(0)
        }
    }

    fun placeholder_state_keys(): List<ByteArray> {
        val materials = StorageWriteKey.stored_identity_materials(session_key_store)
        return StorageWriteKey.placeholder_probe_keys(materials).flatMap { raw ->
            listOf(raw, derive_sync_state_key(raw), derive_state_key(raw))
        }
    }

    private fun derive_sync_state_key(master: ByteArray): ByteArray = sync_state_key_from_master(master)

    private fun derive_state_key(master: ByteArray): ByteArray = state_key_from_master(master)

    fun master_key_candidates(): List<ByteArray> {
        val candidates = mutableListOf<ByteArray>()
        val seen = mutableSetOf<String>()
        fun offer(key: ByteArray?) {
            if (key == null || key.size != 32) return
            if (!seen.add(RatchetCrypto.b64_encode(key))) {
                key.fill(0)
                return
            }
            candidates.add(key)
        }
        offer(StorageWriteKey.write_key(session_key_store))
        StorageWriteKey.read_keys(session_key_store).forEach { offer(it) }
        return StorageWriteKey.without_login_proof(session_key_store, candidates)
    }

    fun identity_jwk_candidates(): List<String> {
        val current = session_key_store.get_ratchet_identity_jwk()
        val previous = ratchet_sets_of(session_key_store.get_ratchet_previous_keys_json())
            .map { it.optString("ratchet_identity_key", "") }
        return (listOfNotNull(current) + previous).filter { it.isNotBlank() }.distinct()
    }

    fun note_master_key_use(master: ByteArray) {
        StorageWriteKey.note_if_public(session_key_store, master)
    }

    private val pending_copies = mutableSetOf<String>()

    internal fun copy_history(dedupe_key: String): CopyHistory? {
        val epoch = session_key_store.account_session_epoch()
        val owner = session_key_store.get_user_id()?.takeIf { it.isNotBlank() } ?: return null
        val digest = RatchetCrypto.b64_encode(RatchetCrypto.sha256(dedupe_key.toByteArray(Charsets.UTF_8)))
        if (epoch != session_key_store.account_session_epoch()) return null
        return CopyHistory(epoch, account_prefix(owner) + "escrow_v3_" + digest)
    }

    internal inner class CopyHistory(private val epoch: Long, private val key: String) {
        private fun current() = epoch == session_key_store.account_session_epoch()

        fun is_current(): Boolean = current()

        suspend fun allows_older(): Boolean = mutex.withLock {
            if (!current() || key in pending_copies) return@withLock false
            try {
                !prefs.contains(key) && current()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                false
            }
        }

        suspend fun remember(): Boolean = mutex.withLock {
            if (!current()) return@withLock false
            try {
                val retry = !pending_copies.add(key)
                if ((retry || !prefs.contains(key)) && !prefs.edit().putBoolean(key, true).commit()) {
                    return@withLock false
                }
                pending_copies.remove(key)
                current()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    fun current_owner(): String? = session_key_store.get_user_id()

    private suspend fun scope() = account_prefix(requireNotNull(session_state_owner(current_owner())))

    private suspend fun key_for(conversation_id: String): String = scope() + "ratchet_state_$conversation_id"

    private suspend fun archive_key_for(conversation_id: String): String = scope() + "ratchet_archive_$conversation_id"

    private suspend fun floor_key_for(conversation_id: String): String = scope() + "ratchet_sync_floor_$conversation_id"

    companion object {
        const val prefs_name = "aster_ratchet_state_v1"
        private const val max_archived_sessions = 2
        private const val max_archived_age_ms = 30L * 24 * 60 * 60 * 1000

        fun sealed_store(context: android.content.Context) =
            org.astermail.android.storage.SealedPrefs(SecurePrefs.open(context, prefs_name), prefs_name)

        internal fun account_prefix(user_id: String): String {
            require(user_id.isNotBlank())
            return "account:" + user_id.length + ":" + user_id + ":"
        }

        fun clear_account(context: android.content.Context, user_id: String?) =
            clear_account(SecurePrefs.open(context, prefs_name), user_id)

        internal fun clear_account(store: android.content.SharedPreferences, user_id: String?) {
            val editor = org.astermail.android.storage.SealedPrefs(store, prefs_name).edit()
            store.all.keys.filter {
                user_id == null || it.startsWith(account_prefix(user_id)) || it.startsWith("ratchet_")
            }.forEach { editor.remove(it) }
            check(editor.commit())
        }

        fun sync_state_key_from_master(master: ByteArray): ByteArray =
            RatchetCrypto.hkdf_sha256(
                ikm = master,
                salt = "Aster Mail_Ratchet_State_Sync".toByteArray(Charsets.UTF_8),
                info = "ratchet_state_sync_key_v3".toByteArray(Charsets.UTF_8),
                length = 32,
            )

        fun state_key_from_master(master: ByteArray): ByteArray =
            RatchetCrypto.hkdf_sha256(
                ikm = master,
                salt = "Aster Mail_Ratchet_State_Encryption".toByteArray(Charsets.UTF_8),
                info = "ratchet_state_key".toByteArray(Charsets.UTF_8),
                length = 32,
            )

        fun is_public_state_key(key: ByteArray): Boolean =
            StorageWriteKey.public_mail_kek_raws().any { raw ->
                val derived = listOf(state_key_from_master(raw), sync_state_key_from_master(raw))
                try {
                    derived.any { java.security.MessageDigest.isEqual(it, key) }
                } finally {
                    derived.forEach { it.fill(0) }
                    raw.fill(0)
                }
            }
    }
}

internal suspend fun RatchetStateStore.save_replacing(previous: RatchetState?, next: RatchetState) {
    if (previous != null && !RatchetStateMerge.same_session(previous, next)) archive(previous)
    save(next)
    forget_archived(next)
}

class RatchetSyncKeys(
    val state_key: ByteArray,
    val compat_key: ByteArray,
    val user_id: String,
) {
    fun wipe() {
        state_key.fill(0)
        compat_key.fill(0)
    }
}
