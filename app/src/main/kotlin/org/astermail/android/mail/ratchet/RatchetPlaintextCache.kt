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

import android.content.Context
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SecurePrefs

data class PlaintextBinding(val sender: String, val conversation_id: String) {
    val normalized_sender: String get() = MessageEscrow.normalize_sender(sender)
}

@Singleton
class RatchetPlaintextCache @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext context: Context,
    private val state_store: RatchetStateStore,
) {

    private val prefs = SecurePrefs.open(context, prefs_name)
    private val mutex = Mutex()
    private val flag_lock = Any()
    private val unauthenticated = MutableStateFlow(read_flagged(unauthenticated_key))
    private val unconfirmed = MutableStateFlow(read_flagged(unconfirmed_key))
    private val downgraded = MutableStateFlow(read_flagged(downgraded_key))
    private val held = MutableStateFlow(read_flagged(held_key))
    private val floor_pending = MutableStateFlow(read_flagged(floor_pending_key))
    private val undecided = MutableStateFlow(read_flagged(undecided_key))

    val unauthenticated_ids: StateFlow<Set<String>> = unauthenticated.asStateFlow()

    val unconfirmed_sender_ids: StateFlow<Set<String>> = unconfirmed.asStateFlow()

    fun is_sender_unauthenticated(message_id: String?): Boolean =
        !message_id.isNullOrBlank() && message_id in unauthenticated.value

    fun is_sender_unconfirmed(message_id: String?): Boolean =
        !message_id.isNullOrBlank() && message_id in unconfirmed.value

    fun is_downgraded(message_id: String?): Boolean =
        !message_id.isNullOrBlank() && message_id in downgraded.value

    fun is_sender_held(message_id: String?): Boolean =
        !message_id.isNullOrBlank() && message_id in held.value

    fun is_floor_pending(message_id: String?): Boolean =
        !message_id.isNullOrBlank() && message_id in floor_pending.value

    fun is_undecided(message_id: String?): Boolean =
        !message_id.isNullOrBlank() && message_id in undecided.value

    fun mark_undecided(message_id: String) {
        if (message_id.isBlank()) return
        synchronized(flag_lock) {
            val next = (undecided.value - message_id + message_id).toList().takeLast(max_undecided).toSet()
            if (next == undecided.value) return
            prefs.edit().putString(undecided_key, next.joinToString(index_separator)).commit()
            undecided.value = next
        }
    }

    fun mark_sender_held(message_id: String) {
        if (message_id.isBlank()) return
        set_flag(held, held_key, message_id, true)
        set_flag(unconfirmed, unconfirmed_key, message_id, true)
    }

    fun mark_floor_pending(message_id: String) {
        if (message_id.isBlank()) return
        set_flag(floor_pending, floor_pending_key, message_id, true)
        set_flag(unconfirmed, unconfirmed_key, message_id, true)
    }

    fun held_ids(): Set<String> = held.value

    fun held_identity(message_id: String?): String? {
        if (message_id.isNullOrBlank()) return null
        return prefs.getString(held_identity_prefix + message_id, null)
    }

    fun record_held_identity(message_id: String, fingerprint: String?) {
        if (message_id.isBlank()) return
        synchronized(flag_lock) {
            if (message_id !in current_index()) return
            val key = held_identity_prefix + message_id
            val editor = prefs.edit()
            if (fingerprint.isNullOrBlank()) editor.remove(key) else editor.putString(key, fingerprint)
            editor.commit()
        }
    }

    fun release_sender_held(message_id: String) {
        if (message_id.isBlank()) return
        set_flag(held, held_key, message_id, false)
        synchronized(flag_lock) {
            prefs.edit().remove(held_identity_prefix + message_id).commit()
        }
    }

    fun release_floor_pending(message_id: String) {
        if (message_id.isBlank()) return
        set_flag(floor_pending, floor_pending_key, message_id, false)
    }

    fun mark_unconfirmed(message_id: String) {
        if (message_id.isBlank()) return
        set_flag(unconfirmed, unconfirmed_key, message_id, true)
    }

    fun mark_downgraded(message_id: String) {
        if (message_id.isBlank()) return
        set_flag(downgraded, downgraded_key, message_id, true)
        set_flag(unconfirmed, unconfirmed_key, message_id, true)
    }

    suspend fun get(message_id: String, sender: String? = null): String? {
        if (message_id.isBlank()) return null
        val entry = read_entry(message_id) ?: return null
        if (sender != null && entry.sender != null && entry.sender != MessageEscrow.normalize_sender(sender)) {
            return null
        }
        return entry.plaintext
    }

    suspend fun put(
        message_id: String,
        plaintext: String,
        sender_unauthenticated: Boolean = false,
        unconfirmed_sender: Boolean = false,
        binding: PlaintextBinding? = null,
    ) {
        if (message_id.isBlank()) return
        val existing = read_entry(message_id)
        if (existing != null && existing.is_foreign(binding) &&
            (sender_unauthenticated || !is_sender_unauthenticated(message_id) || binding == null)
        ) {
            return
        }
        val key = state_store.derive_state_encryption_key()
        if (key == null) {
            mutex.withLock {
                if (sender_unauthenticated) flag_unauthenticated(message_id)
                set_flag(unconfirmed, unconfirmed_key, message_id, unconfirmed_sender || holds_unconfirmed(message_id))
            }
            return
        }
        if (!saved_copy_owner_holds()) {
            key.fill(0)
            return
        }
        try {
            val payload = if (binding != null) {
                MessageEscrow.encode_bound_payload(binding.sender, binding.conversation_id, plaintext, unconfirmed_sender)
            } else {
                plaintext.toByteArray(Charsets.UTF_8)
            }
            val nonce = RatchetCrypto.random_bytes(12)
            val ciphertext = try {
                RatchetCrypto.aes_gcm_encrypt(payload, key, nonce, null)
            } finally {
                payload.fill(0)
            }
            val prefix = if (binding != null) bound_marker else ""
            val encoded = prefix + RatchetCrypto.b64_encode(nonce) + ":" + RatchetCrypto.b64_encode(ciphertext)
            mutex.withLock { store_bounded(message_id, encoded, sender_unauthenticated, unconfirmed_sender) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        } finally {
            key.fill(0)
        }
    }

    fun opening_key(message_id: String?): String? {
        if (message_id.isNullOrBlank()) return null
        return prefs.getString(opening_prefix + message_id, null)
    }

    suspend fun record_opening_key(message_id: String, binding: PlaintextBinding?, fingerprint: String?) {
        if (message_id.isBlank()) return
        val entry = read_entry(message_id) ?: return
        if (entry.is_foreign(binding)) return
        synchronized(flag_lock) {
            if (message_id !in current_index()) return
            val editor = prefs.edit()
            val key = opening_prefix + message_id
            if (fingerprint == null) editor.remove(key) else editor.putString(key, fingerprint)
            editor.commit()
        }
    }

    suspend fun get_bound(message_id: String): Pair<String, PlaintextBinding>? {
        if (message_id.isBlank()) return null
        val entry = read_entry(message_id) ?: return null
        val sender = entry.sender ?: return null
        val conversation_id = entry.conversation_id ?: return null
        return entry.plaintext to PlaintextBinding(sender, conversation_id)
    }

    private suspend fun read_entry(message_id: String): CachedEntry? {
        val stored = mutex.withLock { prefs.getString(key_for(message_id), null) } ?: return null
        val bound = stored.startsWith(bound_marker)
        val parts = stored.removePrefix(bound_marker).split(':', limit = 2)
        if (parts.size != 2) return null
        val keys = state_store.state_encryption_key_candidates()
        if (keys.isEmpty()) return null
        val opened = try {
            val nonce = RatchetCrypto.b64_decode(parts[0])
            val ciphertext = RatchetCrypto.b64_decode(parts[1])
            keys.firstNotNullOfOrNull { candidate ->
                try {
                    RatchetCrypto.aes_gcm_decrypt(ciphertext, candidate, nonce, null)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } finally {
            keys.forEach { it.fill(0) }
        } ?: return null
        return try {
            if (!bound) {
                CachedEntry(String(opened, Charsets.UTF_8), null, null)
            } else {
                MessageEscrow.decode_bound_payload(opened)?.let { CachedEntry(it.plaintext, it.sender, it.conversation_id) }
            }
        } finally {
            opened.fill(0)
        }
    }

    private class CachedEntry(val plaintext: String, val sender: String?, val conversation_id: String?) {
        fun is_foreign(binding: PlaintextBinding?): Boolean {
            if (sender == null) return false
            if (binding == null || sender != binding.normalized_sender) return true
            return conversation_id != null && conversation_id != binding.conversation_id
        }
    }

    private fun store_bounded(
        message_id: String,
        encoded: String,
        sender_unauthenticated: Boolean,
        unconfirmed_sender: Boolean,
    ) = synchronized(flag_lock) {
        val retained = current_index().filter { it != message_id }.toMutableList()
        retained.add(message_id)
        val overflow = retained.size - max_entries
        val evicted = if (overflow > 0) retained.subList(0, overflow).toList() else emptyList()
        if (overflow > 0) repeat(overflow) { retained.removeAt(0) }

        val flagged = unauthenticated.value - evicted.toSet() - message_id
        val next_flagged = if (sender_unauthenticated) flagged + message_id else flagged
        val evicted_ids = evicted.toSet()
        val retained_unconfirmed = unconfirmed.value - evicted_ids - message_id
        val next_unconfirmed = if (unconfirmed_sender || holds_unconfirmed(message_id)) {
            retained_unconfirmed + message_id
        } else {
            retained_unconfirmed
        }
        val next_held = held.value - evicted_ids
        val next_pending = floor_pending.value - evicted_ids
        val next_downgraded = downgraded.value - evicted_ids

        val editor = prefs.edit()
        evicted.forEach {
            editor.remove(key_for(it))
            editor.remove(opening_prefix + it)
            editor.remove(held_identity_prefix + it)
        }
        editor.putString(key_for(message_id), encoded)
        editor.putString(index_key, retained.joinToString(index_separator))
        editor.putString(unauthenticated_key, next_flagged.joinToString(index_separator))
        editor.putString(unconfirmed_key, next_unconfirmed.joinToString(index_separator))
        if (next_held != held.value) editor.putString(held_key, next_held.joinToString(index_separator))
        if (next_pending != floor_pending.value) editor.putString(floor_pending_key, next_pending.joinToString(index_separator))
        if (next_downgraded != downgraded.value) {
            editor.putString(downgraded_key, next_downgraded.joinToString(index_separator))
        }
        editor.commit()
        unauthenticated.value = next_flagged
        unconfirmed.value = next_unconfirmed
        held.value = next_held
        floor_pending.value = next_pending
        downgraded.value = next_downgraded
    }

    private fun flag_unauthenticated(message_id: String) = synchronized(flag_lock) {
        val next_flagged = (unauthenticated.value - message_id + message_id).toList().takeLast(max_entries).toSet()
        prefs.edit().putString(unauthenticated_key, next_flagged.joinToString(index_separator)).commit()
        unauthenticated.value = next_flagged
    }

    private fun set_flag(flow: MutableStateFlow<Set<String>>, pref_key: String, message_id: String, flagged: Boolean) {
        synchronized(flag_lock) {
            val without = flow.value - message_id
            val next = if (flagged) bounded_flags(without, message_id) else without
            if (next == flow.value) return
            prefs.edit().putString(pref_key, next.joinToString(index_separator)).commit()
            flow.value = next
        }
    }

    private fun bounded_flags(without: Set<String>, message_id: String): Set<String> {
        val joined = without.toList() + message_id
        val overflow = joined.size - max_entries
        if (overflow <= 0) return joined.toSet()
        val cached = current_index().toHashSet()
        val stale = joined.filter { it != message_id && it !in cached }.take(overflow).toHashSet()
        return joined.filter { it !in stale }.takeLast(max_entries).toSet()
    }

    private fun read_flagged(pref_key: String): Set<String> =
        prefs.getString(pref_key, null)
            ?.split(index_separator)
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()

    fun confirm_sender(message_id: String) {
        if (holds_unconfirmed(message_id)) return
        set_flag(unconfirmed, unconfirmed_key, message_id, false)
    }

    private fun holds_unconfirmed(message_id: String): Boolean =
        message_id in downgraded.value || message_id in held.value || message_id in floor_pending.value

    private fun current_index(): List<String> {
        val stored = prefs.getString(index_key, null)
        if (stored != null) {
            return stored.split(index_separator).filter { it.isNotEmpty() }
        }
        return prefs.all.keys
            .filter { it.startsWith(entry_prefix) }
            .map { it.removePrefix(entry_prefix) }
    }

    suspend fun remove(message_ids: Collection<String>) {
        if (message_ids.isEmpty()) return
        val gone = message_ids.toSet()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { remove_stored(gone) }
    }

    private suspend fun remove_stored(gone: Set<String>) {
        mutex.withLock {
            synchronized(flag_lock) {
                val editor = prefs.edit()
                gone.forEach {
                    editor.remove(key_for(it))
                    editor.remove(opening_prefix + it)
                    editor.remove(held_identity_prefix + it)
                }
                editor.putString(index_key, current_index().filter { it !in gone }.joinToString(index_separator))
                listOf(
                    unauthenticated to unauthenticated_key,
                    unconfirmed to unconfirmed_key,
                    downgraded to downgraded_key,
                    held to held_key,
                    floor_pending to floor_pending_key,
                    undecided to undecided_key,
                ).forEach { (flow, pref_key) ->
                    val next = flow.value - gone
                    editor.putString(pref_key, next.joinToString(index_separator))
                    flow.value = next
                }
                editor.commit()
            }
        }
    }

    fun clear() = synchronized(flag_lock) {
        prefs.edit().clear().commit()
        unauthenticated.value = emptySet()
        unconfirmed.value = emptySet()
        downgraded.value = emptySet()
        held.value = emptySet()
        floor_pending.value = emptySet()
        undecided.value = emptySet()
    }

    private fun key_for(message_id: String): String = entry_prefix + message_id

    companion object {
        const val prefs_name = "aster_ratchet_plaintext_v1"
        private const val entry_prefix = "ratchet_plaintext_"
        private const val opening_prefix = "ratchet_opener_"
        private const val held_identity_prefix = "ratchet_heldkey_"
        private const val index_key = "aster_plaintext_index_v1"
        private const val unauthenticated_key = "aster_plaintext_unauthenticated_v1"
        private const val unconfirmed_key = "aster_plaintext_unconfirmed_sender_v1"
        private const val downgraded_key = "aster_plaintext_downgraded_v1"
        private const val held_key = "aster_plaintext_sender_held_v1"
        private const val floor_pending_key = "aster_plaintext_floor_pending_v1"
        private const val undecided_key = "aster_plaintext_undecided_v1"
        private const val index_separator = "\u001F"
        private const val bound_marker = "b1|"
        internal const val max_entries = 2000
        internal const val max_undecided = 4000
    }
}
