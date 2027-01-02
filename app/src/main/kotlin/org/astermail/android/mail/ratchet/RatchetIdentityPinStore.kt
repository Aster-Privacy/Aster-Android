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

import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.ratchet.AddressIdentity
import android.content.Context
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.mail.safety.SafetyNumberEngine
import org.astermail.android.mail.safety.SafetyNumberRecord
import org.astermail.android.mail.safety.SafetyNumberRecordRead
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore

enum class IdentityPinOutcome {
    FIRST_CONTACT,
    UNCHANGED,
    CHANGED,
}

data class IdentityChange(
    val conversation_id: String,
    val sender_email: String,
    val previous_fingerprint: String,
    val current_fingerprint: String,
    val observed_at: Long,
    val revertible: Boolean = false,
    val holds_send: Boolean = false,
    val matches_saved_keys: Boolean = false,
    val unsigned: Boolean = false,
)

data class OwnAddressPins(
    val address: String,
    val conversation_ids: Set<String>,
    val identity_keys: List<String>,
)

enum class IdentityProofStatus { CONFIRMED, UNSIGNED, UNPUBLISHED, UNKNOWN }

@Singleton
class RatchetIdentityPinStore @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
    private val session_key_store: SessionKeyStore,
) : OneTimePrekeyPeerStore {

    private val prefs = SecurePrefs.open(context, prefs_name)
    private val mutex = Mutex()
    private val pending_guard = Any()
    private val contact_guard = Any()

    @Volatile
    private var loaded_scope: String? = null

    @Volatile
    private var indexed_names: Pair<String, Map<String, Set<String>>>? = null

    @Volatile
    private var earlier_contacts: EarlierContacts? = null

    private class EarlierContacts(
        val scope: String,
        val own_email: String,
        val own_addresses: Set<String>,
        val accounts: List<String>,
        val names: Map<String, Boolean>,
        val conversations: Set<String>,
    )

    private val account_index_lock = Any()
    private var account_index: AccountBoundIndex? = null

    private class AccountBoundIndex(
        val scope: String,
        val floors: HashMap<String, Long>,
        val unbound: java.util.TreeSet<String>,
    )

    private val pending = MutableStateFlow<List<IdentityChange>>(emptyList())
    val unacknowledged_changes: StateFlow<List<IdentityChange>> = pending.asStateFlow()

    init {
        runCatching { refresh_scope() }
    }

    suspend fun record(
        conversation_id: String,
        sender_email: String,
        sender_identity_key_b64: String,
        observed_at: Long,
    ): IdentityPinOutcome {
        if (conversation_id.isBlank() || sender_identity_key_b64.isBlank()) {
            return IdentityPinOutcome.UNCHANGED
        }
        val current = fingerprint(sender_identity_key_b64) ?: return IdentityPinOutcome.UNCHANGED
        val scope = refresh_scope()
        val key = scoped(scope, pin_key(conversation_id))

        return mutex.withLock {
            val stored = read_string(scope, pin_key(conversation_id))
            val decision = RatchetIdentityPinRules.decide(stored, current)
            if (decision != IdentityPinDecision.KEEP && is_retired_or_unreadable(scope, conversation_id, sender_email, current)) {
                return@withLock IdentityPinOutcome.CHANGED
            }
            if (decision == IdentityPinDecision.FLAG_DRIFT && is_sibling_pair(scope, sender_email, stored, current)) {
                return@withLock IdentityPinOutcome.UNCHANGED
            }
            when (decision) {
                IdentityPinDecision.PIN_FIRST -> {
                    prefs.edit().putString(key, current).commit()
                    IdentityPinOutcome.FIRST_CONTACT
                }
                IdentityPinDecision.KEEP -> IdentityPinOutcome.UNCHANGED
                IdentityPinDecision.FLAG_DRIFT -> {
                    synchronized(pending_guard) {
                        val updated = pending.value
                            .filterNot { it.conversation_id == conversation_id } +
                            IdentityChange(
                                conversation_id = conversation_id,
                                sender_email = sender_email,
                                previous_fingerprint = stored.orEmpty(),
                                current_fingerprint = current,
                                observed_at = observed_at,
                                holds_send = holds_send_locked(conversation_id),
                                unsigned = flagged_unsigned_locked(conversation_id, current),
                            )
                        prefs.edit()
                            .putString(scoped(scope, pending_key), encode_pending(updated))
                            .commit()
                        pending.value = updated
                    }
                    IdentityPinOutcome.CHANGED
                }
            }
        }
    }

    fun evaluate(conversation_id: String, peer_email: String, identity_key_b64: String): IdentityPinOutcome {
        if (conversation_id.isBlank() || identity_key_b64.isBlank()) return IdentityPinOutcome.CHANGED
        val current = fingerprint(identity_key_b64) ?: return IdentityPinOutcome.CHANGED
        val scope = refresh_scope()
        val pinned = read_string(scope, pin_key(conversation_id))
        val contact = contact_of(peer_email)
        val retired = runCatching {
            absorb_conversation(scope, conversation_id, contact)
            retired_view(scope, conversation_id, contact)
        }.getOrNull() ?: return IdentityPinOutcome.CHANGED
        val remembered = if (contact == null) emptyList() else read_history(scope, contact)
        val siblings = contact?.let { runCatching { contact_siblings(scope, it) }.getOrNull() }.orEmpty()
        if (current in siblings && current !in retired) return IdentityPinOutcome.UNCHANGED
        return RatchetIdentityPinRules.outgoing_outcome(remembered, pinned, current, retired)
    }

    suspend fun pin_if_absent(
        conversation_id: String,
        peer_email: String,
        identity_key_b64: String,
    ): Unit = mutex.withLock {
        if (conversation_id.isBlank()) return@withLock
        val current = fingerprint(identity_key_b64) ?: return@withLock
        val scope = refresh_scope()
        if (read_string(scope, pin_key(conversation_id)) != null) return@withLock
        val contact = contact_of(peer_email)
        absorb_conversation(scope, conversation_id, contact)
        if (contact != null && current in contact_retired(scope, contact)) return@withLock
        val rotated_to = contact?.let { contact_marker(scope, rotated_contact_prefix, it) }
        if (rotated_to != null && rotated_to != current) return@withLock
        prefs.edit().putString(scoped(scope, pin_key(conversation_id)), current).commit()
        contact?.let { append_history(scope, it, current) }
    }

    suspend fun flag_identity_change(
        conversation_id: String,
        peer_email: String,
        identity_key_b64: String,
        observed_at: Long,
        signature_checked: Boolean = false,
    ): Unit = mutex.withLock {
        if (conversation_id.isBlank()) return@withLock
        val current = fingerprint(identity_key_b64) ?: return@withLock
        val scope = refresh_scope()
        val pinned = read_string(scope, pin_key(conversation_id))
        val remembered = contact_of(peer_email)?.let { read_history(scope, it) }.orEmpty()
        val stored = (listOfNotNull(pinned) + remembered.asReversed())
            .firstOrNull { it.isNotBlank() }
            ?: return@withLock
        if (stored == current) return@withLock
        if (is_unreadable(scope, conversation_id, peer_email)) return@withLock
        val toward_retired = is_retired_or_unreadable(scope, conversation_id, peer_email, current)
        val unsigned = signature_checked && lacks_known_account_signature(scope, peer_email, current)
        synchronized(pending_guard) {
            if (toward_retired && pending.value.any { it.conversation_id == conversation_id }) {
                val held = pending.value.map {
                    if (it.conversation_id == conversation_id) {
                        it.copy(holds_send = true, matches_saved_keys = false)
                    } else {
                        it
                    }
                }
                prefs.edit().putString(scoped(scope, pending_key), encode_pending(held)).commit()
                pending.value = held
                return@withLock
            }
            val revertible = pending.value
                .filter { it.conversation_id == conversation_id }
                .all { it.revertible && it.current_fingerprint == current }
            val updated = pending.value.filterNot { it.conversation_id == conversation_id } +
                IdentityChange(
                    conversation_id = conversation_id,
                    sender_email = peer_email,
                    previous_fingerprint = stored,
                    current_fingerprint = current,
                    observed_at = observed_at,
                    revertible = revertible,
                    holds_send = true,
                    unsigned = unsigned,
                )
            prefs.edit().putString(scoped(scope, pending_key), encode_pending(updated)).commit()
            pending.value = updated
        }
    }

    private fun lacks_known_account_signature(scope: String, peer_email: String, identity: String): Boolean = runCatching {
        val contact = contact_of(peer_email) ?: return@runCatching false
        val known = read_owner_entry(scope, contact).values
        val signer = synchronized(contact_guard) { identity_proofs(scope, contact)[identity] }
        known.isNotEmpty() && known.none { it.equals(signer, ignoreCase = true) }
    }.getOrDefault(false)

    fun fingerprint_of(identity_key_b64: String): String? =
        if (identity_key_b64.isBlank()) null else fingerprint(identity_key_b64)

    fun pinned_fingerprint(conversation_id: String): String? {
        if (conversation_id.isBlank()) return null
        return read_string(refresh_scope(), pin_key(conversation_id))
    }

    fun remembered_sender_fingerprints(sender_email: String): List<String> {
        val contact = contact_of(sender_email) ?: return emptyList()
        return read_history(refresh_scope(), contact).orEmpty()
    }

    fun is_address_rooted(conversation_id: String): Boolean {
        if (conversation_id.isBlank()) return false
        return read_boolean(refresh_scope(), rooted_key(conversation_id))
    }

    fun retired_fingerprints(conversation_id: String, peer_email: String? = null): List<String> {
        val contact = peer_email?.let { contact_of(it) }
        if (conversation_id.isBlank() && contact == null) return emptyList()
        val scope = refresh_scope()
        absorb_conversation(scope, conversation_id, contact)
        return retired_view(scope, conversation_id, contact)
    }

    fun is_retired_identity(conversation_id: String, peer_email: String, identity_key_b64: String): Boolean {
        val current = fingerprint_of(identity_key_b64) ?: return false
        return current in retired_fingerprints(conversation_id, peer_email)
    }

    fun has_identity_history(conversation_id: String, peer_email: String? = null): Boolean {
        val contact = peer_email?.let { contact_of(it) }
        if (conversation_id.isBlank() && contact == null) return false
        val scope = refresh_scope()
        absorb_conversation(scope, conversation_id, contact)
        val local_rooted = conversation_id.isNotBlank() && read_boolean(scope, rooted_key(conversation_id))
        val local_confirmed = conversation_id.isNotBlank() && read_boolean(scope, confirmed_key(conversation_id))
        return RatchetIdentityPinRules.has_identity_history(
            rooted = local_rooted || (contact != null && read_boolean(scope, peer_rooted_key(contact.id))),
            confirmed = local_confirmed || (contact != null && contact_marker(scope, confirmed_contact_prefix, contact) != null),
            retired_fingerprints = retired_view(scope, conversation_id, contact),
            rotated = contact != null && contact_marker(scope, rotated_contact_prefix, contact) != null,
        )
    }

    private fun is_retired_or_unreadable(
        scope: String,
        conversation_id: String,
        peer_email: String,
        current: String,
    ): Boolean {
        val retired = runCatching { retired_view(scope, conversation_id, contact_of(peer_email)) }.getOrNull()
            ?: return true
        return current in retired
    }

    private fun is_unreadable(scope: String, conversation_id: String, peer_email: String): Boolean =
        runCatching { retired_view(scope, conversation_id, contact_of(peer_email)) }.isFailure

    private fun retired_view(scope: String, conversation_id: String, contact: PinContact?): List<String> {
        val siblings = contact?.let { contact_siblings(scope, it) }.orEmpty()
        val local = if (conversation_id.isBlank()) {
            emptyList()
        } else {
            seeded_retired(scope, conversation_id, read_string(scope, pin_key(conversation_id))).filterNot { it in siblings }
        }
        val shared = contact?.let { contact_retired(scope, it) }.orEmpty()
        return RatchetIdentityPinRules.merge_remembered(listOf(local, shared.filterNot { it in local }), Int.MAX_VALUE)
    }

    private fun contact_retired(scope: String, contact: PinContact): List<String> {
        val siblings = contact_siblings(scope, contact)
        return stored_contact_retired(scope, contact).filterNot { it in siblings }
    }

    private fun stored_contact_retired(scope: String, contact: PinContact): List<String> {
        val stored = read_contact_strings(scope, retired_contact_prefix, contact)
            ?: throw IllegalStateException("saved contact history unavailable")
        return RatchetIdentityPinRules.merge_remembered(stored.map { it.second.split(separator) }, Int.MAX_VALUE)
    }

    private fun contact_replaced(scope: String, contact: PinContact): List<String> {
        val stored = read_contact_strings(scope, replaced_contact_prefix, contact)
            ?: throw IllegalStateException("saved contact history unavailable")
        return RatchetIdentityPinRules.merge_remembered(stored.map { it.second.split(separator) }, Int.MAX_VALUE)
    }

    private fun record_replaced(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        contact: PinContact,
        pinned: String,
        replaced: List<String?>,
    ) {
        val known = contact_replaced(scope, contact)
        val updated = RatchetIdentityPinRules.retire_fingerprints(known, pinned, replaced.filterNot { it.isNullOrBlank() })
        if (updated == known) return
        write_contact_value(editor, scope, replaced_contact_prefix, contact, updated.joinToString(separator))
    }

    private fun contact_has_identity(scope: String, contact: PinContact): Boolean {
        val history = read_history(scope, contact) ?: throw IllegalStateException("saved contact history unavailable")
        return history.isNotEmpty() ||
            read_boolean(scope, peer_rooted_key(contact.id)) ||
            contact_siblings(scope, contact).isNotEmpty() ||
            stored_contact_retired(scope, contact).isNotEmpty()
    }

    private fun may_grant_owner_authority(scope: String, contact: PinContact, fingerprint: String): Boolean {
        val saved = saved_account_key(scope, contact)
        return contact_marker(scope, owner_late_prefix, contact) == null &&
            (saved == null || saved.equals(fingerprint, ignoreCase = true)) &&
            !contact_has_identity(scope, contact) &&
            !unattributed_pins_present(scope)
    }

    private fun unattributed_pins_present(scope: String): Boolean {
        val own_prefix = if (scope.isEmpty()) null else RatchetIdentityPinRules.account_key_prefix(scope)
        val pinned = HashSet<String>()
        val known = HashSet<String>()
        val attributed = listOf(history_prefix, retired_contact_prefix, sibling_contact_prefix, replaced_contact_prefix)
        for ((stored_key, value) in prefs.all) {
            val legacy = when {
                own_prefix != null && stored_key.startsWith(own_prefix) -> stored_key.removePrefix(own_prefix)
                RatchetIdentityPinRules.is_account_scoped(stored_key) -> continue
                else -> stored_key
            }
            val text = (value as? String)?.takeIf { it.isNotBlank() } ?: continue
            when {
                legacy.startsWith(pin_key("")) -> pinned.add(text)
                attributed.any { legacy.startsWith(it) } -> known.addAll(text.split(separator).filter { it.isNotBlank() })
            }
        }
        return pinned.any { it !in known }
    }

    private fun contact_siblings(scope: String, contact: PinContact): List<String> {
        val stored = read_contact_strings(scope, sibling_contact_prefix, contact)
            ?: throw IllegalStateException("saved contact history unavailable")
        return RatchetIdentityPinRules.merge_remembered(stored.map { it.second.split(separator) }, Int.MAX_VALUE)
    }

    private fun is_sibling_pair(scope: String, peer_email: String, stored: String?, current: String): Boolean {
        val contact = contact_of(peer_email) ?: return false
        return runCatching {
            val siblings = contact_siblings(scope, contact)
            val known = read_history(scope, contact).orEmpty() + siblings
            current in siblings || (stored != null && stored in siblings && current in known)
        }.getOrDefault(false)
    }

    fun has_pending_change(email: String): Boolean {
        val contact = contact_of(email) ?: return false
        refresh_scope()
        return synchronized(pending_guard) { pending.value.any { concerns(it, contact) } }
    }

    fun has_held_send_change(email: String): Boolean {
        val contact = contact_of(email) ?: return false
        refresh_scope()
        return synchronized(pending_guard) { pending.value.any { it.holds_send && concerns(it, contact) } }
    }

    suspend fun mark_held_changes_match_saved_keys(email: String): Unit = mutex.withLock {
        val contact = contact_of(email) ?: return@withLock
        val scope = refresh_scope()
        synchronized(pending_guard) {
            val updated = pending.value.map {
                if (it.holds_send && concerns(it, contact)) it.copy(matches_saved_keys = true) else it
            }
            if (updated != pending.value) {
                prefs.edit().putString(scoped(scope, pending_key), encode_pending(updated)).commit()
                pending.value = updated
            }
        }
    }

    private fun holds_send_locked(conversation_id: String): Boolean =
        pending.value.any { it.conversation_id == conversation_id && it.holds_send }

    private fun flagged_unsigned_locked(conversation_id: String, identity: String): Boolean =
        pending.value.any { it.conversation_id == conversation_id && it.current_fingerprint == identity && it.unsigned }

    private fun concerns(change: IdentityChange, contact: PinContact): Boolean =
        owner_change_contact_id(change.conversation_id) == contact.id ||
            (!change.conversation_id.startsWith(owner_change_prefix) && contact_of(change.sender_email)?.id == contact.id)

    suspend fun drop_reverted_changes(email: String, user_confirmed: Boolean = false): Unit = mutex.withLock {
        val contact = contact_of(email) ?: return@withLock
        val scope = refresh_scope()
        synchronized(pending_guard) {
            val updated = pending.value.filterNot { concerns(it, contact) && (user_confirmed || it.revertible) }
            if (updated.size != pending.value.size) {
                prefs.edit().putString(scoped(scope, pending_key), encode_pending(updated)).commit()
                pending.value = updated
            }
        }
    }

    fun serves_flagged_identity(email: String, identity_keys_b64: List<String>, used_identity_key_b64: String): Boolean {
        val contact = contact_of(email) ?: return true
        refresh_scope()
        val served = identity_keys_b64.map { fingerprint(it) ?: return true }.toSet()
        val used = fingerprint(used_identity_key_b64) ?: return true
        return synchronized(pending_guard) {
            pending.value.any {
                concerns(it, contact) && it.current_fingerprint in served && it.current_fingerprint != used
            }
        }
    }

    fun is_trusted_identity(email: String, identity_key_b64: String): Boolean = runCatching {
        val contact = contact_of(email) ?: return@runCatching false
        val identity = fingerprint(identity_key_b64) ?: return@runCatching false
        val scope = refresh_scope()
        synchronized(contact_guard) {
            identity in current_identities_locked(scope, contact, email) || identity in contact_siblings(scope, contact)
        }
    }.getOrDefault(false)

    suspend fun move_pin_to_sibling(email: String, identity_key_b64: String): Boolean = mutex.withLock {
        val contact = contact_of(email) ?: return@withLock false
        val identity = fingerprint(identity_key_b64) ?: return@withLock false
        val scope = refresh_scope()
        val moved = synchronized(contact_guard) {
            val siblings = contact_siblings(scope, contact)
            if (identity !in siblings || identity in contact_retired(scope, contact)) return@withLock false
            val proofs = identity_proofs(scope, contact)
            val unproven = current_identities_locked(scope, contact, email)
                .filter { it != identity && proofs[it] == null }
            if (unproven.isEmpty()) return@withLock false
            val editor = prefs.edit()
            contact_conversations(scope, contact, email)
                .filter { read_string(scope, pin_key(it)) in unproven }
                .forEach {
                    editor.putString(scoped(scope, pin_key(it)), identity)
                        .remove(scoped(scope, keys_key(it)))
                }
            write_contact_value(
                editor,
                scope,
                sibling_contact_prefix,
                contact,
                (siblings + unproven).distinct().takeLast(max_sibling_identities).joinToString(separator),
            )
            val committed = editor.commit()
            indexed_names = null
            committed
        }
        if (moved) append_history(scope, contact, identity)
        moved
    }

    suspend fun adopt_sibling_identity(peer_email: String, identity_key_b64: String): Boolean = mutex.withLock {
        val contact = contact_of(peer_email) ?: return@withLock false
        val current = fingerprint(identity_key_b64) ?: return@withLock false
        val scope = refresh_scope()
        val awaiting = synchronized(pending_guard) {
            pending.value.any {
                owner_change_contact_id(it.conversation_id) == contact.id ||
                    (!it.conversation_id.startsWith(owner_change_prefix) && contact_of(it.sender_email)?.id == contact.id)
            }
        }
        if (awaiting) return@withLock false
        val saved = synchronized(contact_guard) {
            if (current in contact_replaced(scope, contact)) return@withLock false
            val rotated_to = contact_marker(scope, rotated_contact_prefix, contact)
            if (rotated_to != null && rotated_to != current) return@withLock false
            val siblings = contact_siblings(scope, contact)
            if (current in siblings) {
                true
            } else {
                val updated = (siblings + current).takeLast(max_sibling_identities)
                val editor = prefs.edit()
                write_contact_value(editor, scope, sibling_contact_prefix, contact, updated.joinToString(separator))
                val committed = editor.commit()
                indexed_names = null
                committed
            }
        }
        if (!saved) return@withLock false
        append_history(scope, contact, current)
        true
    }

    fun sibling_fingerprints(peer_email: String): List<String> {
        val contact = contact_of(peer_email) ?: return emptyList()
        return contact_siblings(refresh_scope(), contact)
    }

    private fun contact_marker(scope: String, prefix: String, contact: PinContact): String? {
        val stored = read_contact_strings(scope, prefix, contact)
            ?: throw IllegalStateException("saved contact history unavailable")
        return (stored.firstOrNull { it.first == contact.id } ?: stored.firstOrNull())?.second
    }

    private fun write_contact_value(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        prefix: String,
        contact: PinContact,
        value: String?,
    ) {
        val names = contact_names(scope, prefix, contact) ?: listOf(contact.id)
        names.filter { it != contact.id }.forEach { editor.remove(scoped(scope, prefix + it)) }
        if (value.isNullOrBlank()) {
            editor.remove(scoped(scope, prefix + contact.id))
        } else {
            editor.putString(scoped(scope, prefix + contact.id), value)
        }
    }

    private fun retire_for_contact(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        contact: PinContact?,
        pinned: String,
        replaced: List<String?>,
    ) {
        if (contact == null) return
        val siblings = contact_siblings(scope, contact)
        record_replaced(editor, scope, contact, pinned, replaced.filterNot { it in siblings })
        val shared = contact_retired(scope, contact)
        val updated = RatchetIdentityPinRules.retire_fingerprints(shared, pinned, replaced.filterNot { it in siblings })
        if (updated == shared && pinned !in shared) return
        write_contact_value(editor, scope, retired_contact_prefix, contact, updated.joinToString(separator))
        prune_history(editor, scope, contact, updated)
    }

    private fun prune_history(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        contact: PinContact,
        retired: List<String>,
    ) {
        val history = read_history(scope, contact) ?: return
        val kept = history.filterNot { it in retired }
        if (kept.size == history.size) return
        write_contact_value(editor, scope, history_prefix, contact, kept.joinToString(separator).ifEmpty { null })
    }

    private fun moved_away(scope: String, conversation_id: String, pinned: String?): List<String> {
        if (pinned.isNullOrBlank()) return emptyList()
        val recorded = pending.value
            .filter { it.conversation_id == conversation_id && it.previous_fingerprint != pinned }
            .map { it.previous_fingerprint }
        return RatchetIdentityPinRules.retire_fingerprints(stored_retired(scope, conversation_id), pinned, recorded)
    }

    private fun absorb_conversation(scope: String, conversation_id: String, contact: PinContact?) {
        if (contact == null || conversation_id.isBlank() || conversation_id.startsWith(owner_change_prefix)) return
        synchronized(contact_guard) {
            val pinned = read_string(scope, pin_key(conversation_id))
            val editor = prefs.edit()
            var changed = false
            val shared = contact_retired(scope, contact)
            val siblings = contact_siblings(scope, contact)
            val added = moved_away(scope, conversation_id, pinned).filterNot { it in shared || it in siblings }
            if (added.isNotEmpty()) {
                val merged = RatchetIdentityPinRules.retire_fingerprints(shared, null, added)
                write_contact_value(editor, scope, retired_contact_prefix, contact, merged.joinToString(separator))
                prune_history(editor, scope, contact, merged)
                changed = true
            }
            if (read_boolean(scope, confirmed_key(conversation_id)) &&
                contact_marker(scope, confirmed_contact_prefix, contact) == null
            ) {
                write_contact_value(editor, scope, confirmed_contact_prefix, contact, marker_value)
                changed = true
            }
            if (read_boolean(scope, rooted_key(conversation_id)) &&
                !read_boolean(scope, peer_rooted_key(contact.id))
            ) {
                editor.putBoolean(scoped(scope, peer_rooted_key(contact.id)), true)
                changed = true
            }
            if (changed) {
                check(editor.commit()) { "saved contact history unavailable" }
                indexed_names = null
            }
        }
    }

    private fun stored_retired(scope: String, conversation_id: String): List<String> =
        read_string(scope, retired_key(conversation_id))
            ?.split(separator)
            ?.filter { it.isNotBlank() }
            .orEmpty()

    private fun seeded_retired(scope: String, conversation_id: String, pinned: String?): List<String> {
        val recorded = pending.value
            .filter { it.conversation_id == conversation_id }
            .map { it.previous_fingerprint }
        return RatchetIdentityPinRules.retire_fingerprints(stored_retired(scope, conversation_id), pinned, recorded)
    }

    private fun retire_on_move(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        conversation_id: String,
        retired: List<String>,
        pinned: String,
        replaced: List<String?>,
    ) {
        val updated = RatchetIdentityPinRules.retire_fingerprints(retired, pinned, replaced)
        if (updated.isEmpty()) {
            editor.remove(scoped(scope, retired_key(conversation_id)))
        } else {
            editor.putString(scoped(scope, retired_key(conversation_id)), updated.joinToString(separator))
        }
    }

    fun is_peer_pinned(recipient_email: String): Boolean {
        val contact = contact_of(recipient_email) ?: return false
        val scope = refresh_scope()
        val history = read_history(scope, contact)
            ?: throw IllegalStateException("saved contact history unavailable")
        return history.isNotEmpty() || read_boolean(scope, peer_rooted_key(contact.id))
    }

    suspend fun mark_address_rooted(conversation_id: String, peer_email: String? = null): Unit = mutex.withLock {
        if (conversation_id.isBlank()) return@withLock
        val scope = refresh_scope()
        val contact = peer_email?.let { contact_of(it) }
        absorb_conversation(scope, conversation_id, contact)
        val editor = prefs.edit()
        var changed = false
        if (!read_boolean(scope, rooted_key(conversation_id))) {
            editor.putBoolean(scoped(scope, rooted_key(conversation_id)), true)
            changed = true
        }
        if (contact != null && !read_boolean(scope, peer_rooted_key(contact.id))) {
            editor.putBoolean(scoped(scope, peer_rooted_key(contact.id)), true)
            changed = true
        }
        if (changed) editor.commit()
    }

    suspend fun replace_pin(
        conversation_id: String,
        identity_key_b64: String,
        peer_email: String? = null,
    ): Unit = mutex.withLock {
        if (conversation_id.isBlank()) return@withLock
        val current = fingerprint(identity_key_b64) ?: return@withLock
        val scope = refresh_scope()
        val contact = peer_email?.let { contact_of(it) }
        absorb_conversation(scope, conversation_id, contact)
        val previous = read_string(scope, pin_key(conversation_id))
        val siblings = contact?.let { contact_siblings(scope, it) }.orEmpty()
        val retired = seeded_retired(scope, conversation_id, previous)
        val shared_retired = contact?.let { contact_retired(scope, it) }.orEmpty()
        check((current !in retired || current in siblings) && current !in shared_retired) { "identity key was replaced earlier" }
        val rotated_to = contact?.let { contact_marker(scope, rotated_contact_prefix, it) }
        check(rotated_to == null || rotated_to == current) { "identity key change awaits review" }
        val editor = prefs.edit()
            .putString(scoped(scope, pin_key(conversation_id)), current)
            .remove(scoped(scope, keys_key(conversation_id)))
        val replaced = listOf(previous).filterNot { it in siblings }
        retire_on_move(editor, scope, conversation_id, retired.filterNot { it in siblings }, current, replaced)
        synchronized(contact_guard) {
            if (!previous.isNullOrBlank() && previous != current && previous !in siblings) {
                retire_for_contact(editor, scope, contact, current, listOf(previous))
            }
            editor.commit()
            indexed_names = null
        }
        contact?.let { append_history(scope, it, current) }
        synchronized(pending_guard) {
            val updated = pending.value.filterNot { it.conversation_id == conversation_id }
            if (updated.size != pending.value.size) {
                prefs.edit().putString(scoped(scope, pending_key), encode_pending(updated)).commit()
                pending.value = updated
            }
        }
    }

    fun remember_own_addresses(source: String, addresses: List<String>) {
        val scope = refresh_scope()
        val merged = addresses.map { it.trim().lowercase(java.util.Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
        synchronized(contact_guard) {
            val known = read_string(scope, own_addresses_key + source)?.split(separator).orEmpty()
                .filter { it.isNotEmpty() }
            prefs.edit()
                .putString(scoped(scope, own_addresses_key + source), (known + merged).distinct().joinToString(separator))
                .commit()
        }
    }

    fun own_addresses_known(): Boolean = runCatching { own_addresses(refresh_scope()) != null }.getOrDefault(false)

    fun saved_own_addresses(): List<String> = runCatching { own_addresses(refresh_scope()) }.getOrNull().orEmpty()

    private fun own_addresses(scope: String): List<String>? {
        val saved = own_address_sources.map { read_string(scope, own_addresses_key + it) ?: return null }
        return saved.flatMap { it.split(separator) }.filter { it.isNotEmpty() }
    }

    fun identity_status(email: String, owner_fingerprint: String): IdentityProofStatus = runCatching {
        val contact = contact_of(email) ?: return@runCatching IdentityProofStatus.UNKNOWN
        val scope = refresh_scope()
        synchronized(contact_guard) {
            val current = current_identities_locked(scope, contact, email)
            val proofs = identity_proofs(scope, contact)
            if (current.all { proofs[it] == owner_fingerprint }) {
                IdentityProofStatus.CONFIRMED
            } else {
                IdentityProofStatus.UNKNOWN
            }
        }
    }.getOrDefault(IdentityProofStatus.UNKNOWN)

    fun record_identity_proof(email: String, identity_key_b64: String, owner_fingerprint: String) {
        val contact = contact_of(email) ?: return
        val identity = fingerprint(identity_key_b64) ?: return
        if (owner_fingerprint.isBlank()) return
        val scope = refresh_scope()
        synchronized(contact_guard) {
            save_identity_proofs(scope, contact, identity_proofs(scope, contact) + (identity to owner_fingerprint))
        }
    }

    suspend fun record_owner_evidence(email: String, identity_key_b64: String, owner_fingerprint: String): Unit =
        mutex.withLock {
            val contact = contact_of(email) ?: return@withLock
            val identity = fingerprint(identity_key_b64) ?: return@withLock
            val owner = owner_fingerprint.trim().lowercase(java.util.Locale.ROOT)
            if (owner.isEmpty()) return@withLock
            runCatching {
                val scope = refresh_scope()
                val noted = owner_evidence(scope, contact)
                if (noted.lastOrNull() == identity to owner) return@runCatching
                val updated = noted.filterNot { it.first == identity } + (identity to owner)
                val editor = prefs.edit()
                write_contact_value(
                    editor,
                    scope,
                    owner_evidence_prefix,
                    contact,
                    updated.takeLast(max_identity_proofs).joinToString(separator) { it.first + proof_separator + it.second },
                )
                editor.commit()
                indexed_names = null
            }
        }

    private fun owner_evidence(scope: String, contact: PinContact): List<Pair<String, String>> {
        val stored = read_contact_strings(scope, owner_evidence_prefix, contact)
            ?: throw IllegalStateException("saved contact history unavailable")
        return stored.flatMap { it.second.split(separator) }
            .filter { it.contains(proof_separator) }
            .map { it.substringBeforeLast(proof_separator) to it.substringAfterLast(proof_separator) }
    }

    private fun named_owner(scope: String, contact: PinContact): String? {
        val current = if (own_addresses(scope) != null) {
            current_identities_locked(scope, contact, contact.id)
        } else {
            read_history(scope, contact)?.takeLast(1) ?: throw IllegalStateException("saved contact history unavailable")
        }
        return owner_evidence(scope, contact).lastOrNull { it.first in current }?.second
    }

    private fun is_owner_confirmed(scope: String, contact: PinContact, owner_fingerprint: String): Boolean =
        named_owner(scope, contact).equals(owner_fingerprint.trim(), ignoreCase = true)

    private fun settled_pair(owner_fingerprint: String, named: String): String =
        owner_fingerprint.trim().lowercase(java.util.Locale.ROOT) + proof_separator + named

    private fun names_unsettled_owner(scope: String, contact: PinContact, owner_fingerprint: String): Boolean {
        val named = named_owner(scope, contact) ?: return false
        return !named.equals(owner_fingerprint.trim(), ignoreCase = true) &&
            contact_marker(scope, owner_settled_prefix, contact) != settled_pair(owner_fingerprint, named)
    }

    private fun settle_named_owner(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        contact: PinContact,
        owner_fingerprint: String,
    ) {
        val named = runCatching { named_owner(scope, contact) }.getOrNull() ?: return
        write_contact_value(editor, scope, owner_settled_prefix, contact, settled_pair(owner_fingerprint, named))
    }

    fun account_key_standing(email: String, owner_fingerprint: String): AccountKeyStanding =
        key_standing(email, owner_fingerprint) { scope, contact, saved ->
            contact_marker(scope, owner_held_prefix, contact) != null ||
                contact_marker(scope, owner_late_prefix, contact) != null ||
                (saved == null && is_contact_known(scope, contact))
        }

    fun file_key_standing(email: String, owner_fingerprint: String): AccountKeyStanding =
        key_standing(email, owner_fingerprint) { scope, contact, saved ->
            contact_marker(scope, owner_late_prefix, contact) in reviewed_late_markers ||
                owner_origin(scope, contact) != sent_origin_value ||
                named_owner(scope, contact) != null ||
                (saved == null && is_contact_known(scope, contact))
        }

    suspend fun keep_for_return(account_id: String, own_email: String?): Unit = mutex.withLock {
        val own = own_email?.let { normalize_email(it) } ?: return@withLock
        if (account_id.isBlank()) return@withLock
        prefs.edit().putString(scoped(account_id, return_address_key), PinIdentity.canonical_id(own)).commit()
        earlier_contacts = null
    }

    suspend fun remember_sign_in_address(account_id: String, address_hash: String): Unit = mutex.withLock {
        if (account_id.isBlank() || address_hash.isBlank()) return@withLock
        prefs.edit().putString(scoped(account_id, sign_in_address_key), address_hash).commit()
        earlier_contacts = null
    }

    fun awaits_return_review(email: String): Boolean {
        val contact = contact_of(email) ?: return false
        return awaits_return_review(refresh_scope(), contact)
    }

    private fun awaits_return_review(scope: String, contact: PinContact): Boolean =
        contact_marker(scope, return_held_prefix, contact) != null ||
            (
                !read_boolean(scope, "$sent_to_prefix${contact.id}") &&
                    !is_own_contact(scope, contact) &&
                    earlier_record(scope, contact) != null
                )

    suspend fun hold_return_review(email: String): Unit = mutex.withLock {
        val contact = contact_of(email) ?: throw IllegalStateException("contact unavailable")
        val scope = refresh_scope()
        if (contact_marker(scope, return_held_prefix, contact) != null) return@withLock
        val editor = prefs.edit()
        write_contact_value(editor, scope, return_held_prefix, contact, marker_value)
        check(editor.commit()) { "saved contact history unavailable" }
        indexed_names = null
    }

    private fun is_own_contact(scope: String, contact: PinContact): Boolean {
        val saved = own_address_sources.flatMap { read_string(scope, own_addresses_key + it)?.split(separator).orEmpty() }
        return (saved + listOfNotNull(session_key_store.get_user_email()))
            .filter { it.isNotBlank() }
            .any { PinIdentity.canonical_id(it) == contact.id }
    }

    private fun earlier_contacts_of(scope: String): EarlierContacts? {
        val own = session_key_store.get_user_email()?.let { normalize_email(it) } ?: return null
        if (scope.isEmpty()) return null
        return earlier_contacts?.takeIf { it.scope == scope && it.own_email == own }
            ?: read_earlier_contacts(scope, own).also { earlier_contacts = it }
    }

    private fun earlier_record(scope: String, contact: PinContact): Boolean? {
        val known = earlier_contacts_of(scope) ?: return null
        known.names[contact.id]?.let { return it }
        if (known.conversations.isEmpty()) return null
        val is_known = known.own_addresses.flatMap { address_forms(it) }.any { mine ->
            address_forms(contact.id).any { X3dh.derive_conversation_id(mine, it) in known.conversations }
        }
        return if (is_known) false else null
    }

    private fun read_earlier_contacts(scope: String, own: String): EarlierContacts {
        val saved = prefs.all
        val own_id = PinIdentity.canonical_id(own)
        val own_prefix = RatchetIdentityPinRules.account_key_prefix(scope)
        val typed = saved[own_prefix + sign_in_address_key] as? String
        val returned = saved.entries
            .filter { (key, value) ->
                RatchetIdentityPinRules.is_account_scoped(key) && key.endsWith("/$return_address_key") &&
                    !key.startsWith(own_prefix) && value is String &&
                    (
                        value == own_id || (
                            typed != null && (
                                typed == CryptoNative.hash_email(value) ||
                                    typed == CryptoNative.hash_email_keeping_dots(value) ||
                                    typed == saved[key.removeSuffix(return_address_key) + sign_in_address_key]
                                )
                            )
                        )
            }
        val earlier = returned.map { it.key.removeSuffix(return_address_key) }
        val names = HashMap<String, Boolean>()
        val conversations = HashSet<String>()
        for (key in saved.keys) {
            val account = earlier.firstOrNull { key.startsWith(it) } ?: continue
            val entry = key.removePrefix(account)
            val prefix = earlier_contact_prefixes.firstOrNull { entry.startsWith(it) }
            when {
                prefix != null -> {
                    val id = PinIdentity.stored_name_id(entry.removePrefix(prefix))
                    names[id] = names[id] == true || prefix == owner_prefix
                }
                entry.startsWith(conversation_pin_prefix) -> conversations.add(entry.removePrefix(conversation_pin_prefix))
            }
        }
        val accounts = earlier.map { it.removeSuffix("/").substringAfter('/') }
        val own_addresses = setOf(own) + returned.mapNotNull { it.value as? String }
        return EarlierContacts(scope, own, own_addresses, accounts, names, conversations)
    }

    private fun owner_origin(scope: String, contact: PinContact): String {
        contact_marker(scope, owner_origin_prefix, contact)?.let { return it }
        val is_settled = read_boolean(scope, "$sent_to_prefix${contact.id}") ||
            read_owner_entry(scope, contact).state == SavedKeyState.ABSENT
        return if (is_settled) sent_origin_value else earlier_origin_value
    }

    private fun mail_origin(scope: String, contact: PinContact, owner_fingerprint: String): String = when {
        saved_account_key(scope, contact) != null || is_owner_confirmed(scope, contact, owner_fingerprint) -> sent_origin_value
        read_boolean(scope, "$sent_to_prefix${contact.id}") -> reply_origin_value
        else -> mail_origin_value
    }

    fun file_review_kind(email: String, owner_fingerprint: String): AccountKeyReviewKind {
        val contact = contact_of(email) ?: return AccountKeyReviewKind.UNCONFIRMED
        return runCatching {
            val scope = refresh_scope()
            val owner = read_owner_entry(scope, contact)
            val saved = owner.values + listOfNotNull(saved_account_key(scope, contact))
            val late = contact_marker(scope, owner_late_prefix, contact)
            val origin = owner_origin(scope, contact)
            val is_same_key = saved.all { it.equals(owner_fingerprint.trim(), ignoreCase = true) }
            when {
                awaits_return_review(scope, contact) -> AccountKeyReviewKind.UNCONFIRMED
                !is_same_key || named_owner(scope, contact) != null || late == sent_marker_value ->
                    AccountKeyReviewKind.UNCONFIRMED
                origin == earlier_origin_value && owner.state == SavedKeyState.FOUND ->
                    AccountKeyReviewKind.EARLIER_CONTACT
                late == received_marker_value || origin == mail_origin_value ||
                    (origin == sent_origin_value && !read_boolean(scope, "$sent_to_prefix${contact.id}")) ->
                    AccountKeyReviewKind.FIRST_FILE
                else -> AccountKeyReviewKind.UNCONFIRMED
            }
        }.getOrDefault(AccountKeyReviewKind.UNCONFIRMED)
    }

    private fun key_standing(
        email: String,
        owner_fingerprint: String,
        needs_review: (String, PinContact, String?) -> Boolean,
    ): AccountKeyStanding {
        val contact = contact_of(email) ?: return AccountKeyStanding.UNPROVEN
        return runCatching {
            val scope = refresh_scope()
            val served = owner_fingerprint.trim()
            val owner = read_owner_entry(scope, contact)
            val is_readable = owner.state == SavedKeyState.ABSENT || owner.state == SavedKeyState.FOUND
            val earlier = saved_account_key(scope, contact)
            val saved = owner.values.firstOrNull() ?: earlier
            fun is_marked(prefix: String) =
                contact_marker(scope, prefix, contact)?.equals(served, ignoreCase = true) == true
            when {
                served.isEmpty() || !is_readable -> AccountKeyStanding.UNPROVEN
                saved != null && !saved.equals(served, ignoreCase = true) -> AccountKeyStanding.UNPROVEN
                is_owner_confirmed(scope, contact, served) && !awaits_return_review(scope, contact) ->
                    AccountKeyStanding.PROVEN
                names_unsettled_owner(scope, contact, served) -> AccountKeyStanding.UNPROVEN
                is_marked(owner_confirmed_prefix) || is_number_verified(email, served) -> AccountKeyStanding.PROVEN
                is_marked(owner_approved_prefix) -> AccountKeyStanding.APPROVED
                awaits_return_review(scope, contact) -> AccountKeyStanding.UNPROVEN
                earlier != null && !earlier.equals(served, ignoreCase = true) -> AccountKeyStanding.UNPROVEN
                needs_review(scope, contact, saved) -> AccountKeyStanding.UNPROVEN
                saved != null -> AccountKeyStanding.SAVED
                else -> AccountKeyStanding.FIRST_CONTACT
            }
        }.getOrDefault(AccountKeyStanding.UNPROVEN)
    }

    private fun saved_account_key(scope: String, contact: PinContact): String? =
        read_string(scope, "$attachment_key_prefix${contact.id}")?.takeIf { it.isNotBlank() }
            ?: contact_marker(scope, owner_only_prefix, contact)

    private fun is_contact_known(scope: String, contact: PinContact): Boolean =
        read_boolean(scope, "$sent_to_prefix${contact.id}") || contact_has_identity(scope, contact)

    private fun is_number_verified(email: String, served: String): Boolean {
        val read = safety_number_record(email) as? SafetyNumberRecordRead.Found ?: return false
        return same_fingerprint(read.record.contact_fingerprint, served)
    }

    suspend fun mark_late_account_key(email: String, was_known: Boolean): Unit = mutex.withLock {
        val contact = contact_of(email) ?: return@withLock
        val scope = refresh_scope()
        if (read_owner_entry(scope, contact).state != SavedKeyState.ABSENT ||
            saved_account_key(scope, contact) != null
        ) {
            return@withLock
        }
        if (!was_known && !is_contact_known(scope, contact)) return@withLock
        val noted = contact_marker(scope, owner_late_prefix, contact)
        val late = when {
            read_boolean(scope, "$sent_to_prefix${contact.id}") -> sent_marker_value
            contact_has_identity(scope, contact) -> received_marker_value
            else -> marker_value
        }
        if (noted == null || (noted == marker_value && late != marker_value)) {
            val editor = prefs.edit()
            write_contact_value(editor, scope, owner_late_prefix, contact, late)
            check(editor.commit()) { "saved contact history unavailable" }
            indexed_names = null
        }
    }

    private fun mark_received_first(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        contact: PinContact,
    ) {
        val noted = contact_marker(scope, owner_late_prefix, contact)
        if ((noted == null || noted == marker_value) &&
            !read_boolean(scope, "$sent_to_prefix${contact.id}") &&
            saved_account_key(scope, contact) == null &&
            contact_has_identity(scope, contact)
        ) {
            write_contact_value(editor, scope, owner_late_prefix, contact, received_marker_value)
        }
    }

    suspend fun hold_unconfirmed_account_key(email: String): Boolean = mutex.withLock {
        val contact = contact_of(email) ?: throw IllegalStateException("contact unavailable")
        val scope = refresh_scope()
        if (contact_marker(scope, owner_held_prefix, contact) != null) return@withLock true
        if (read_boolean(scope, "$sent_to_prefix${contact.id}") ||
            read_string(scope, "$attachment_key_prefix${contact.id}") != null ||
            read_owner_entry(scope, contact).state != SavedKeyState.ABSENT ||
            !contact_has_identity(scope, contact)
        ) {
            return@withLock false
        }
        val editor = prefs.edit()
        write_contact_value(editor, scope, owner_held_prefix, contact, marker_value)
        check(editor.commit()) { "saved contact history unavailable" }
        indexed_names = null
        true
    }

    suspend fun approve_account_key(account: String, email: String, owner_fingerprint: String): Boolean =
        mutex.withLock {
            val contact = contact_of(email) ?: return@withLock false
            val approved = owner_fingerprint.trim()
            val scope = refresh_scope()
            if (approved.isEmpty() || scope.isEmpty() || scope != account.trim()) return@withLock false
            runCatching {
                val entry = read_owner_entry(scope, contact)
                val saved_key = entry.values.firstOrNull()
                if (entry.state == SavedKeyState.CONFLICT || entry.state == SavedKeyState.UNREADABLE) {
                    return@runCatching false
                }
                if (saved_key != null && !saved_key.equals(approved, ignoreCase = true)) return@runCatching false
                val editor = prefs.edit()
                write_contact_value(editor, scope, owner_approved_prefix, contact, approved)
                settle_named_owner(editor, scope, contact, approved)
                if (saved_key == null) {
                    editor.putString(scoped(scope, "$attachment_key_prefix${contact.id}"), approved)
                }
                if (saved_key == null && awaits_return_review(scope, contact) && earlier_record(scope, contact) == true) {
                    editor.putString(scoped(scope, owner_key(contact.id)), approved)
                }
                write_contact_value(editor, scope, return_held_prefix, contact, null)
                val saved = editor.commit()
                indexed_names = null
                saved
            }.getOrDefault(false)
        }

    suspend fun remember_account_only(email: String, owner_fingerprint: String?): Unit = mutex.withLock {
        val contact = contact_of(email) ?: return@withLock
        val scope = refresh_scope()
        val saved = contact_marker(scope, owner_only_prefix, contact)
        if (saved.equals(owner_fingerprint, ignoreCase = true)) return@withLock
        val editor = prefs.edit()
        write_contact_value(editor, scope, owner_only_prefix, contact, owner_fingerprint)
        editor.commit()
        indexed_names = null
    }

    fun has_account_only(email: String): Boolean {
        val contact = contact_of(email) ?: return false
        return contact_marker(refresh_scope(), owner_only_prefix, contact) != null
    }

    fun is_account_only(email: String, owner_fingerprint: String): Boolean {
        val contact = contact_of(email) ?: return false
        return contact_marker(refresh_scope(), owner_only_prefix, contact).equals(owner_fingerprint, ignoreCase = true)
    }

    suspend fun settle_account_key(account: String, email: String, owner_fingerprint: String): Unit =
        mutex.withLock {
            val contact = contact_of(email) ?: return@withLock
            val scope = refresh_scope()
            if (scope.isEmpty() || scope != account.trim()) return@withLock
            runCatching {
                val approved = contact_marker(scope, owner_approved_prefix, contact) ?: return@runCatching
                if (!approved.equals(owner_fingerprint.trim(), ignoreCase = true)) return@runCatching
                val editor = prefs.edit()
                write_contact_value(editor, scope, owner_confirmed_prefix, contact, approved)
                write_contact_value(editor, scope, owner_held_prefix, contact, null)
                write_contact_value(editor, scope, owner_approved_prefix, contact, null)
                editor.commit()
                indexed_names = null
            }
        }

    private fun contact_conversations(scope: String, contact: PinContact, email: String): List<String> {
        val saved_addresses = checkNotNull(own_addresses(scope)) { "own address list unavailable" }
        val own_addresses = saved_addresses + listOfNotNull(session_key_store.get_user_email())
        val contact_forms = (address_forms(email) + address_forms(contact.id)).distinct()
        return own_addresses.flatMap { address_forms(it) }
            .distinct()
            .flatMap { own -> contact_forms.map { X3dh.derive_conversation_id(own, it) } }
            .distinct()
    }

    private fun current_identities_locked(scope: String, contact: PinContact, email: String): List<String> {
        val conversations = contact_conversations(scope, contact, email)
        val retired = contact_retired(scope, contact)
        val pinned = conversations.mapNotNull { read_string(scope, pin_key(it))?.takeIf { pin -> pin.isNotBlank() } }
            .distinct()
            .filterNot { it in retired }
        if (pinned.isNotEmpty()) return pinned
        val history = read_history(scope, contact)
            ?: throw IllegalStateException("saved contact history unavailable")
        return history.takeLast(1)
    }

    private fun address_forms(address: String): List<String> =
        (listOf(address.trim()) + AddressIdentity.entry_forms(address))
            .map { it.lowercase(java.util.Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()

    private fun identity_proofs(scope: String, contact: PinContact): Map<String, String> {
        val stored = read_contact_strings(scope, proof_contact_prefix, contact)
            ?: throw IllegalStateException("saved contact history unavailable")
        return stored.flatMap { it.second.split(separator) }
            .filter { it.contains(proof_separator) }
            .associate { it.substringBeforeLast(proof_separator) to it.substringAfterLast(proof_separator) }
    }

    private fun save_identity_proofs(scope: String, contact: PinContact, proofs: Map<String, String>) {
        val editor = prefs.edit()
        write_contact_value(
            editor,
            scope,
            proof_contact_prefix,
            contact,
            proofs.entries.toList().takeLast(max_identity_proofs)
                .joinToString(separator) { it.key + proof_separator + it.value },
        )
        editor.commit()
        indexed_names = null
    }

    suspend fun attribute_own_pins(owned: List<OwnAddressPins>): Unit = mutex.withLock {
        if (owned.isEmpty()) return@withLock
        val scope = refresh_scope()
        for (own in owned) {
            val contact = contact_of(own.address) ?: continue
            val keys = own.identity_keys.mapNotNull { fingerprint(it) }.toSet()
            if (keys.isEmpty()) continue
            own.conversation_ids
                .filter { it.isNotBlank() }
                .mapNotNull { read_string(scope, pin_key(it))?.takeIf { pinned -> pinned in keys } }
                .distinct()
                .forEach { append_history(scope, contact, it) }
        }
    }

    private fun is_unproven_endorsement(
        scope: String,
        contact: PinContact,
        previous: String?,
        current: String,
    ): Boolean {
        val known = previous ?: read_history(scope, contact)?.lastOrNull() ?: return false
        if (known == current) return false
        if (contact_marker(scope, owner_held_prefix, contact) == null) return false
        val owner = read_owner_entry(scope, contact).takeIf { it.state == SavedKeyState.FOUND } ?: return true
        return !is_owner_confirmed(scope, contact, owner.values.first())
    }

    suspend fun adopt_endorsed_identity(
        conversation_id: String,
        peer_email: String,
        identity_key_b64: String,
        observed_at: Long,
    ): Boolean = mutex.withLock {
        if (conversation_id.isBlank()) return@withLock false
        val current = fingerprint(identity_key_b64) ?: return@withLock false
        val scope = refresh_scope()
        val contact = contact_of(peer_email)
        absorb_conversation(scope, conversation_id, contact)
        val previous = read_string(scope, pin_key(conversation_id))?.takeIf { it.isNotBlank() }
        if (contact != null && is_unproven_endorsement(scope, contact, previous, current)) return@withLock false
        val siblings = contact?.let { contact_siblings(scope, it) }.orEmpty()
        val retired = seeded_retired(scope, conversation_id, previous).filterNot { it in siblings }
        if (current in retired) return@withLock false
        val shared_retired = contact?.let { contact_retired(scope, it) }.orEmpty()
        if (current in shared_retired) return@withLock false
        val rotated_to = contact?.let { contact_marker(scope, rotated_contact_prefix, it) }
        if (rotated_to != null && rotated_to != current) return@withLock false
        val remembered = contact
            ?.let { read_history(scope, it) ?: throw IllegalStateException("saved contact history unavailable") }
            .orEmpty()
        val superseded = (listOfNotNull(previous) + remembered.asReversed())
            .filter { it != current && it !in retired && it !in shared_retired && it !in siblings }
            .distinct()
        val moved = previous != current &&
            (previous != null || (current !in remembered && superseded.isNotEmpty()))
        val replaced = (listOfNotNull(previous) + superseded).filterNot { it in siblings }
        val editor = prefs.edit().putString(scoped(scope, pin_key(conversation_id)), current)
        if (previous != current) {
            editor.remove(scoped(scope, keys_key(conversation_id)))
            retire_on_move(editor, scope, conversation_id, retired, current, if (moved) replaced else listOf(previous))
        }
        val notice = (previous ?: superseded.firstOrNull())?.takeIf { moved }?.let { notice_previous ->
            IdentityChange(
                conversation_id = conversation_id,
                sender_email = peer_email,
                previous_fingerprint = notice_previous,
                current_fingerprint = current,
                observed_at = observed_at,
            )
        }
        val saved = synchronized(pending_guard) {
            val updated = notice?.let { change ->
                val revertible = pending.value
                    .filter { it.conversation_id == conversation_id }
                    .all { it.revertible && it.current_fingerprint == current }
                pending.value.filterNot { it.conversation_id == conversation_id } +
                    change.copy(revertible = revertible, holds_send = holds_send_locked(conversation_id))
            }
            updated?.let { editor.putString(scoped(scope, pending_key), encode_pending(it)) }
            val committed = synchronized(contact_guard) {
                if (moved && contact != null) {
                    retire_for_contact(editor, scope, contact, current, replaced)
                    write_contact_value(editor, scope, rotated_contact_prefix, contact, current)
                }
                val stored = editor.commit()
                indexed_names = null
                stored
            }
            if (committed && updated != null) pending.value = updated
            committed
        }
        if (!saved) return@withLock false
        contact?.let { append_history(scope, it, current) }
        moved
    }

    suspend fun accept_bundle_keys(
        conversation_id: String,
        identity_key_b64: String,
        signed_prekey_b64: String,
        pq_kem_public_key_b64: String?,
        signed_at: Long,
    ): Boolean = mutex.withLock {
        if (conversation_id.isBlank()) return@withLock true
        val current = fingerprint(identity_key_b64) ?: return@withLock true
        val scope = refresh_scope()
        if (read_string(scope, pin_key(conversation_id)) != current) return@withLock true
        val digest = keys_digest(signed_prekey_b64, pq_kem_public_key_b64)
        val stored = read_string(scope, keys_key(conversation_id))?.split(separator)
        val stored_digest = stored?.getOrNull(0)?.takeIf { it.isNotBlank() }
        val stored_signed_at = stored?.getOrNull(1)?.toLongOrNull()
        if (RatchetIdentityPinRules.is_rolled_back_bundle(
                stored_digest,
                stored_signed_at,
                digest,
                signed_at,
                System.currentTimeMillis(),
            )
        ) {
            return@withLock false
        }
        if (stored_digest == null || stored_signed_at == null || signed_at >= stored_signed_at) {
            val latest = maxOf(signed_at, stored_signed_at ?: 0L)
            if (stored_digest != digest || stored_signed_at != latest) {
                prefs.edit().putString(scoped(scope, keys_key(conversation_id)), "$digest$separator$latest").commit()
            }
        }
        true
    }

    private fun keys_digest(signed_prekey_b64: String, pq_kem_public_key_b64: String?): String =
        RatchetCrypto.sha256("$signed_prekey_b64|${pq_kem_public_key_b64.orEmpty()}".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun sender_continuity(
        conversation_id: String,
        sender_email: String,
        sender_identity_key_b64: String,
    ): SenderIdentityContinuity {
        if (sender_identity_key_b64.isBlank()) return SenderIdentityContinuity.NEW
        val current = fingerprint(sender_identity_key_b64) ?: return SenderIdentityContinuity.NEW
        val scope = refresh_scope()
        val contact = contact_of(sender_email)
        absorb_conversation(scope, conversation_id, contact)
        val retired = retired_view(scope, conversation_id, contact)
        val siblings = contact?.let { contact_siblings(scope, it) }.orEmpty()
        val remembered = if (contact == null) emptyList() else read_history(scope, contact)?.let { it + siblings.filterNot { s -> s in it } }
        val pinned = if (conversation_id.isBlank()) {
            Result.success(null)
        } else {
            runCatching { read_string(scope, pin_key(conversation_id)) }
        }
        return RatchetIdentityPinRules.stored_continuity(
            remembered_fingerprints = remembered,
            pinned_fingerprint = pinned.getOrNull(),
            pin_readable = pinned.isSuccess,
            current_fingerprint = current,
            retired_fingerprints = retired,
        )
    }

    suspend fun remember_sender_identity(sender_email: String, sender_identity_key_b64: String): Unit = mutex.withLock {
        val contact = contact_of(sender_email) ?: return@withLock
        val current = fingerprint(sender_identity_key_b64) ?: return@withLock
        append_history(refresh_scope(), contact, current)
    }

    private fun append_history(scope: String, contact: PinContact, current: String) {
        val retired = runCatching { contact_retired(scope, contact) }.getOrNull() ?: return
        if (current in retired) return
        val existing = read_history(scope, contact) ?: return
        val saved = runCatching { remembered_fingerprints(scope, contact.id) }.getOrNull() ?: return
        if (existing.lastOrNull() == current && saved == existing) return
        val updated = RatchetIdentityPinRules.remember_fingerprint(existing, current, max_remembered_identities)
        prefs.edit().putString(scoped(scope, history_key(contact.id)), updated.joinToString(separator)).commit()
    }

    suspend fun flag_sender_rotation(
        conversation_id: String,
        sender_email: String,
        sender_identity_key_b64: String,
        observed_at: Long,
    ): Unit = mutex.withLock {
        if (conversation_id.isBlank()) return@withLock
        val current = fingerprint(sender_identity_key_b64) ?: return@withLock
        val scope = refresh_scope()
        val pinned = read_string(scope, pin_key(conversation_id))
        val remembered = contact_of(sender_email)?.let { read_history(scope, it) }.orEmpty()
        val previous = (listOfNotNull(pinned) + remembered.asReversed())
            .firstOrNull { it.isNotBlank() && it != current }
            ?: return@withLock
        if (is_unreadable(scope, conversation_id, sender_email)) return@withLock
        val toward_retired = is_retired_or_unreadable(scope, conversation_id, sender_email, current)
        synchronized(pending_guard) {
            if (toward_retired && pending.value.any { it.conversation_id == conversation_id }) return@withLock
            val updated = pending.value.filterNot { it.conversation_id == conversation_id } +
                IdentityChange(
                    conversation_id = conversation_id,
                    sender_email = sender_email,
                    previous_fingerprint = previous,
                    current_fingerprint = current,
                    observed_at = observed_at,
                    holds_send = holds_send_locked(conversation_id),
                    unsigned = flagged_unsigned_locked(conversation_id, current),
                )
            prefs.edit().putString(scoped(scope, pending_key), encode_pending(updated)).commit()
            pending.value = updated
        }
    }

    private fun remembered_fingerprints(scope: String, normalized_email: String): List<String> =
        read_string(scope, history_key(normalized_email))
            ?.split(separator)
            ?.filter { it.isNotBlank() }
            .orEmpty()

    private fun read_history(scope: String, contact: PinContact): List<String>? {
        val stored = read_contact_strings(scope, history_prefix, contact) ?: return null
        val ordered = stored.filterNot { it.first == contact.id } + stored.filter { it.first == contact.id }
        return RatchetIdentityPinRules.merge_remembered(
            ordered.map { entry -> entry.second.split(separator) },
            max_remembered_identities,
        )
    }

    private fun contact_of(email: String): PinContact? =
        normalize_email(email)?.let { PinIdentity.describe(email) }

    private fun stored_contact_names(scope: String): Map<String, Set<String>>? {
        indexed_names?.takeIf { it.first == scope }?.let { return it.second }
        val built = runCatching {
            val own_prefix = if (scope.isEmpty()) null else RatchetIdentityPinRules.account_key_prefix(scope)
            val out = HashMap<String, MutableSet<String>>()
            for (key in prefs.all.keys) {
                val legacy = when {
                    own_prefix != null && key.startsWith(own_prefix) -> key.removePrefix(own_prefix)
                    RatchetIdentityPinRules.is_account_scoped(key) -> continue
                    else -> key
                }
                val prefix = contact_prefixes.firstOrNull { legacy.startsWith(it) } ?: continue
                val name = legacy.removePrefix(prefix)
                if (name.isBlank()) continue
                out.getOrPut(prefix + PinIdentity.stored_name_id(name)) { mutableSetOf() }.add(name)
            }
            out
        }.getOrNull() ?: return null
        indexed_names = scope to built
        return built
    }

    private fun lane_contacts(sender_email: String, contact: PinContact): List<PinContact> {
        if (PinIdentity.trims_alike(sender_email)) return listOf(contact)
        val legacy = contact_of(sender_email.trim()) ?: return listOf(contact)
        return listOf(contact, legacy).distinctBy { it.id }
    }

    private fun lane_names(scope: String, prefix: String, contacts: List<PinContact>): List<String>? {
        val names = ArrayList<String>()
        for (contact in contacts) names += contact_names(scope, prefix, contact) ?: return null
        return names.distinct()
    }

    private fun stored_lane_records(scope: String, prefix: String, contacts: List<PinContact>): LaneRecordRead? {
        val names = lane_names(scope, prefix, contacts) ?: return null
        val records = names.mapNotNull { prefs.getString(scoped(scope, prefix + it), null) }
        if (records.isEmpty()) return LaneRecordRead(null)
        return LaneRecordRead(records.fold(LaneReplay.EMPTY) { merged, record -> LaneReplay.merge(merged, record) })
    }

    private fun contact_names(scope: String, prefix: String, contact: PinContact): List<String>? {
        val stored = stored_contact_names(scope) ?: return null
        return (listOf(contact.id) + contact.spellings + stored[prefix + contact.id].orEmpty()).distinct()
    }

    private fun read_contact_strings(
        scope: String,
        prefix: String,
        contact: PinContact,
    ): List<Pair<String, String>>? = runCatching {
        val names = contact_names(scope, prefix, contact) ?: return null
        names.mapNotNull { name ->
            read_string(scope, prefix + name)?.takeIf { it.isNotBlank() }?.let { name to it }
        }
    }.getOrNull()

    private data class LaneRecordRead(val record: LaneReplayRecord?)

    private data class SavedKeyEntry(val state: SavedKeyState, val values: List<String>)

    private fun read_owner_entry(scope: String, contact: PinContact): SavedKeyEntry {
        val stored = read_contact_strings(scope, owner_prefix, contact)
            ?: return SavedKeyEntry(SavedKeyState.UNREADABLE, emptyList())
        val values = stored.map { it.second }.distinctBy { it.uppercase(java.util.Locale.ROOT) }
        return when (values.size) {
            0 -> SavedKeyEntry(SavedKeyState.ABSENT, values)
            1 -> {
                if (stored.none { it.first == contact.id }) {
                    runCatching {
                        prefs.edit().putString(scoped(scope, owner_key(contact.id)), values.first()).apply()
                    }
                }
                SavedKeyEntry(SavedKeyState.FOUND, values)
            }
            else -> SavedKeyEntry(SavedKeyState.CONFLICT, values)
        }
    }

    fun sender_key_state(sender_email: String): SavedKeyState {
        val contact = contact_of(sender_email) ?: return SavedKeyState.ABSENT
        return runCatching { read_owner_entry(refresh_scope(), contact).state }
            .getOrDefault(SavedKeyState.UNREADABLE)
    }

    suspend fun check_sender_key(
        sender_email: String,
        served_fingerprint: String,
        observed_at: Long,
    ): SavedKeyCheck = mutex.withLock {
        val contact = contact_of(sender_email) ?: return@withLock SavedKeyCheck.UNREADABLE
        runCatching {
            val scope = refresh_scope()
            val entry = read_owner_entry(scope, contact)
            val check = RatchetIdentityPinRules.check_saved_key(
                entry.state,
                entry.values.firstOrNull(),
                served_fingerprint,
            )
            when (check) {
                SavedKeyCheck.FIRST -> {
                    val first_contact = may_grant_owner_authority(scope, contact, served_fingerprint)
                    val is_held = contact_has_identity(scope, contact) &&
                        !is_owner_confirmed(scope, contact, served_fingerprint)
                    val editor = prefs.edit().putString(scoped(scope, owner_key(contact.id)), served_fingerprint)
                    write_contact_value(
                        editor,
                        scope,
                        owner_origin_prefix,
                        contact,
                        mail_origin(scope, contact, served_fingerprint),
                    )
                    if (is_held) {
                        write_contact_value(editor, scope, owner_held_prefix, contact, marker_value)
                        mark_received_first(editor, scope, contact)
                    }
                    if (first_contact) {
                        write_contact_value(editor, scope, owner_authorized_prefix, contact, served_fingerprint)
                    }
                    val saved = editor.commit()
                    indexed_names = null
                    if (saved) SavedKeyCheck.FIRST else SavedKeyCheck.UNREADABLE
                }
                SavedKeyCheck.CHANGED -> {
                    flag_owner_change(scope, contact, entry, served_fingerprint, observed_at)
                    SavedKeyCheck.CHANGED
                }
                else -> check
            }
        }.getOrDefault(SavedKeyCheck.UNREADABLE)
    }

    private fun flag_owner_change(
        scope: String,
        contact: PinContact,
        entry: SavedKeyEntry,
        served_fingerprint: String,
        observed_at: Long,
        from_send: Boolean = false,
    ) {
        val stored = entry.values.firstOrNull { !it.equals(served_fingerprint, ignoreCase = true) } ?: return
        val marker = owner_change_marker(contact.id)
        synchronized(pending_guard) {
            val same_owner = pending.value.filter { owner_change_contact_id(it.conversation_id) == contact.id }
            val known = same_owner.singleOrNull()
            val revertible = from_send && same_owner.all {
                it.revertible && it.current_fingerprint.equals(served_fingerprint, ignoreCase = true)
            }
            val holds_send = from_send || same_owner.any { it.holds_send }
            if (known != null && known.conversation_id == marker && known.revertible == revertible &&
                known.holds_send == holds_send && known.unsigned && !(from_send && known.matches_saved_keys) &&
                known.current_fingerprint.equals(served_fingerprint, ignoreCase = true)
            ) return
            val updated = pending.value.filterNot { owner_change_contact_id(it.conversation_id) == contact.id } +
                IdentityChange(
                    conversation_id = marker,
                    sender_email = contact.id,
                    previous_fingerprint = stored,
                    current_fingerprint = served_fingerprint,
                    observed_at = observed_at,
                    revertible = revertible,
                    holds_send = holds_send,
                    unsigned = true,
                )
            prefs.edit().putString(scoped(scope, pending_key), encode_pending(updated)).commit()
            pending.value = updated
        }
    }

    suspend fun is_replayed_bootstrap(conversation_id: String, ephemeral_key_b64: String): Boolean {
        if (conversation_id.isBlank() || ephemeral_key_b64.isBlank()) return false
        return mutex.withLock {
            LaneReplay.holds_point(seen_bootstraps(refresh_scope(), conversation_id), ephemeral_key_b64)
        }
    }

    suspend fun record_bootstrap(conversation_id: String, ephemeral_key_b64: String): Unit = mutex.withLock {
        if (conversation_id.isBlank() || ephemeral_key_b64.isBlank()) return@withLock
        val scope = refresh_scope()
        val existing = seen_bootstraps(scope, conversation_id)
        if (LaneReplay.holds_point(existing, ephemeral_key_b64)) return@withLock
        val updated = (existing + ephemeral_key_b64).takeLast(max_tracked_bootstraps)
        prefs.edit().putString(scoped(scope, bootstrap_key(conversation_id)), updated.joinToString(separator)).commit()
    }

    fun lane_sender_pin(sender_email: String): LaneSenderPin {
        val contact = contact_of(sender_email) ?: return LaneSenderPin.UNREADABLE
        return runCatching {
            val scope = refresh_scope()
            val names = lane_names(scope, lane_sender_prefix, lane_contacts(sender_email, contact))
                ?: return LaneSenderPin.UNREADABLE
            if (names.any { prefs.getString(scoped(scope, lane_sender_key(it)), null) == lane_pinned_value }) {
                LaneSenderPin.PINNED
            } else {
                LaneSenderPin.UNPINNED
            }
        }.getOrDefault(LaneSenderPin.UNREADABLE)
    }

    suspend fun pin_lane_sender(sender_email: String): Unit = mutex.withLock {
        val contact = contact_of(sender_email) ?: return@withLock
        prefs.edit().putString(scoped(refresh_scope(), lane_sender_key(contact.id)), lane_pinned_value).commit()
    }

    fun lane_key_pin(recipient_email: String): LaneSenderPin {
        val contact = contact_of(recipient_email) ?: return LaneSenderPin.UNREADABLE
        return runCatching {
            if (prefs.getString(scoped(refresh_scope(), lane_key_pin_key(contact.id)), null) == lane_pinned_value) {
                LaneSenderPin.PINNED
            } else {
                LaneSenderPin.UNPINNED
            }
        }.getOrDefault(LaneSenderPin.UNREADABLE)
    }

    suspend fun pin_lane_key(recipient_email: String): Unit = mutex.withLock {
        val contact = contact_of(recipient_email) ?: return@withLock
        prefs.edit().putString(scoped(refresh_scope(), lane_key_pin_key(contact.id)), lane_pinned_value).commit()
    }

    suspend fun claim_lane_nonce(
        sender_email: String,
        conversation_id: String,
        snonce: String,
        message_id: String,
        sent_at: Long,
        vault_record: LaneReplayRecord? = LaneReplay.EMPTY,
        vouched: Boolean = true,
    ): LaneReplayClaim? {
        if (conversation_id.isBlank() || snonce.isBlank() || message_id.isBlank()) return null
        val contact = contact_of(sender_email) ?: return null
        val key = LaneReplay.key(conversation_id, snonce)
        val message = LaneReplay.message(message_id)
        return mutex.withLock {
            val scope = refresh_scope()
            val stored = (
                stored_lane_records(scope, lane_replay_prefix, lane_contacts(sender_email, contact))
                    ?: return@withLock null
                ).record
            if (vault_record == null && stored == null) return@withLock null
            val claim = LaneReplay.claim(
                LaneReplay.merge(stored, vault_record ?: LaneReplay.EMPTY),
                key,
                message,
                sent_at,
                vouched,
            )
            prefs.edit().putString(scoped(scope, lane_replay_key(contact.id)), claim.record.to_json().toString()).commit()
            claim
        }
    }

    suspend fun seed_lane_nonce(
        sender_email: String,
        conversation_id: String,
        snonce: String,
        message_id: String,
        sent_at: Long,
        vault_record: LaneReplayRecord? = LaneReplay.EMPTY,
        vouched: Boolean = true,
    ): LaneSeedOutcome? {
        if (conversation_id.isBlank() || snonce.isBlank() || message_id.isBlank()) return null
        val contact = contact_of(sender_email) ?: return null
        val key = LaneReplay.key(conversation_id, snonce)
        val message = LaneReplay.message(message_id)
        return mutex.withLock {
            try {
                val scope = refresh_scope()
                val stored = stored_lane_records(scope, lane_replay_prefix, lane_contacts(sender_email, contact))
                    ?: return@withLock LaneSeedOutcome(LaneSeed.FAILED, LaneReplay.EMPTY, changed = false)
                val outcome = LaneReplay.seed(
                    LaneReplay.merge(stored.record, vault_record ?: LaneReplay.EMPTY),
                    key,
                    message,
                    sent_at,
                    vouched,
                )
                if (outcome.changed &&
                    !prefs.edit().putString(scoped(scope, lane_replay_key(contact.id)), outcome.record.to_json().toString()).commit()
                ) {
                    LaneSeedOutcome(LaneSeed.FAILED, outcome.record, changed = false)
                } else {
                    outcome
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                LaneSeedOutcome(LaneSeed.FAILED, LaneReplay.EMPTY, changed = false)
            }
        }
    }

    suspend fun judge_delivery(
        key: String,
        item: String,
        sender: String,
        now_seconds: Long,
        record: Boolean,
        position: String? = null,
        claims_key: Boolean = true,
    ): DeliveryVerdict = mutex.withLock {
        try {
            val scope = refresh_scope()
            val entries = DeliveryLog.read(prefs.getString(scoped(scope, delivery_log_key), null))
            val judgment = DeliveryLog.judge(entries, key, item, sender, now_seconds, record, position, claims_key)
            if (judgment.changed &&
                !prefs.edit().putString(scoped(scope, delivery_log_key), DeliveryLog.write(judgment.entries)).commit()
            ) {
                DeliveryVerdict.FAILED
            } else {
                judgment.verdict
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            DeliveryVerdict.FAILED
        }
    }

    suspend fun claim_bootstrap(
        sender_email: String,
        sender_identity_key: String,
        recipient: RatchetRecipientData,
        message_id: String?,
        sender_known: Boolean = true,
    ): BootstrapClaim {
        val ephemeral = recipient.ephemeral_key
        if (sender_identity_key.isBlank() || ephemeral.isNullOrBlank() ||
            recipient.header.dh_public.isBlank() || message_id.isNullOrBlank()
        ) {
            return BootstrapClaim.UNKNOWN
        }
        val contact = contact_of(sender_email) ?: return BootstrapClaim.UNKNOWN
        val keys = LaneReplay.bootstrap_record_keys(sender_identity_key, recipient) ?: return BootstrapClaim.UNKNOWN
        val message = LaneReplay.message(message_id)
        return mutex.withLock {
            try {
                val scope = refresh_scope()
                val slot = scoped(scope, bootstrap_seen_key(contact.id))
                val stored = (
                    stored_lane_records(scope, bootstrap_seen_prefix, lane_contacts(sender_email, contact))
                        ?: return@withLock BootstrapClaim.UNKNOWN
                    ).record
                val outcome = LaneReplay.claim_bootstrap(
                    stored ?: LaneReplay.EMPTY,
                    keys,
                    message,
                    System.currentTimeMillis(),
                    may_evict = sender_known,
                    other_keys = { LaneReplay.other_form_record_keys(sender_identity_key, recipient) },
                )
                if (outcome.changed &&
                    !prefs.edit().putString(slot, outcome.record.to_json().toString()).commit() &&
                    outcome.claim == BootstrapClaim.FIRST
                ) {
                    BootstrapClaim.UNKNOWN
                } else {
                    outcome.claim
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                BootstrapClaim.UNKNOWN
            }
        }
    }

    suspend fun bootstrap_pending(sender_email: String, message_id: String?): Boolean {
        if (message_id.isNullOrBlank()) return false
        val contact = contact_of(sender_email) ?: return false
        val message = LaneReplay.message(message_id)
        return mutex.withLock {
            try {
                val scope = refresh_scope()
                val stored = stored_lane_records(scope, bootstrap_seen_prefix, lane_contacts(sender_email, contact))
                    ?: return@withLock true
                LaneReplay.holds_pending(stored.record, message)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (_: Throwable) {
                true
            }
        }
    }

    fun highest_x3dh_version(conversation_id: String): Int {
        if (conversation_id.isBlank()) return 0
        return read_int(refresh_scope(), x3dh_key(conversation_id))
    }

    suspend fun record_x3dh_version(conversation_id: String, version: Int): Unit = mutex.withLock {
        if (conversation_id.isBlank() || version <= 0) return@withLock
        val scope = refresh_scope()
        if (read_int(scope, x3dh_key(conversation_id)) >= version) return@withLock
        prefs.edit().putInt(scoped(scope, x3dh_key(conversation_id)), version).commit()
    }

    fun account_bound_floor_at(sender_email: String, our_address: String): Long? {
        val key = account_bound_key(sender_email, our_address) ?: return null
        val scope = refresh_scope()
        val own = runCatching { parse_account_bound_floor(read_string(scope, key)) }.getOrNull() ?: return null
        val earliest = (listOf(own) + account_bound_floors_elsewhere(scope, sender_email, key))
            .filter { it > 0L }
            .minOrNull()
        return earliest ?: 0L
    }

    private fun account_bound_floors_elsewhere(scope: String, sender_email: String, own_key: String): List<Long> {
        val contact = contact_of(sender_email) ?: return emptyList()
        val legacy_prefix = "$pair_prefix${contact.id}$separator"
        val index = account_bound_index(scope) ?: return emptyList()
        return synchronized(account_index_lock) {
            index.floors.mapNotNull { (key, floor_at) ->
                floor_at.takeIf { key != own_key && key.startsWith(legacy_prefix) && it > 0L }
            }
        }
    }

    private fun account_bound_index(scope: String): AccountBoundIndex? = synchronized(account_index_lock) {
        account_index?.takeIf { it.scope == scope } ?: build_account_bound_index(scope)?.also { account_index = it }
    }

    private fun build_account_bound_index(scope: String): AccountBoundIndex? {
        val built = runCatching {
            val own_prefix = if (scope.isEmpty()) null else RatchetIdentityPinRules.account_key_prefix(scope)
            val floors = HashMap<String, Long>()
            val unbound = java.util.TreeSet<String>()
            for ((stored_key, value) in prefs.all) {
                val legacy = when {
                    own_prefix != null && stored_key.startsWith(own_prefix) -> stored_key.removePrefix(own_prefix)
                    RatchetIdentityPinRules.is_account_scoped(stored_key) -> continue
                    else -> stored_key
                }
                when {
                    legacy.startsWith(pair_prefix) -> {
                        val floor_at = (value as? String)?.toLongOrNull()?.takeIf { it > 0L } ?: continue
                        floors[legacy] = floors[legacy]?.let { minOf(it, floor_at) } ?: floor_at
                    }
                    legacy.startsWith(unbound_prefix) -> unbound.add(legacy)
                }
            }
            AccountBoundIndex(scope, floors, unbound)
        }.getOrNull()
        return built
    }

    private fun index_floor(scope: String, key: String, floor_at: Long) {
        synchronized(account_index_lock) {
            account_index?.takeIf { it.scope == scope }?.floors?.put(key, floor_at)
        }
    }

    private fun index_unbound(scope: String, key: String, present: Boolean) {
        synchronized(account_index_lock) {
            val index = account_index?.takeIf { it.scope == scope } ?: return
            if (present) index.unbound.add(key) else index.unbound.remove(key)
        }
    }

    suspend fun record_account_bound_opening(
        sender_email: String,
        our_address: String,
        opening_tag: String,
        received_at_us: Long?,
    ): List<AccountUnboundOpening> = mutex.withLock {
        if (opening_tag.isBlank() || received_at_us == null || received_at_us <= 0L) return@withLock emptyList()
        val key = account_bound_key(sender_email, our_address) ?: return@withLock emptyList()
        val scope = refresh_scope()
        val current = parse_account_bound_floor(read_string(scope, key)) ?: 0L
        val floor_at = if (current > 0L) minOf(current, received_at_us) else received_at_us
        val editor = prefs.edit()
        if (floor_at != current) editor.putString(scoped(scope, key), floor_at.toString())
        editor.commit()
        index_floor(scope, key, floor_at)
        val contact = contact_of(sender_email) ?: return@withLock emptyList()
        val earliest = (listOf(floor_at) + account_bound_floors_elsewhere(scope, sender_email, key)).min()
        val own_openings = account_unbound_openings_key(sender_email, our_address)
        val opening_keys = if (account_bound_index(scope) == null) listOfNotNull(own_openings)
        else account_unbound_opening_keys(scope, contact.id)
        opening_keys
            .sortedBy { if (it == own_openings) 0 else 1 }
            .flatMap { read_account_unbound_openings(scope, it) }
            .filter { it.received_at_us == null || it.received_at_us > earliest }
            .distinctBy { it.message_id }
    }

    suspend fun account_unbound_openings_past_floor(): List<AccountUnboundOpening> = mutex.withLock {
        val scope = refresh_scope()
        val index = account_bound_index(scope) ?: error("account index unavailable")
        val floored = synchronized(account_index_lock) { index.floors.isNotEmpty() }
        if (!floored) return@withLock emptyList()
        account_unbound_opening_keys(scope, null).flatMap { key ->
            val contact_id = key.removePrefix(unbound_prefix).substringBefore(separator)
            val floor_at = earliest_contact_floor(scope, contact_id) ?: return@flatMap emptyList()
            read_account_unbound_openings(scope, key)
                .filter { it.received_at_us == null || it.received_at_us > floor_at }
        }.distinctBy { it.message_id }
    }

    suspend fun forget_account_unbound_openings(
        sender_email: String?,
        message_ids: Collection<String>,
    ): Unit = mutex.withLock {
        if (message_ids.isEmpty()) return@withLock
        val contact_id = if (sender_email == null) null else contact_of(sender_email)?.id ?: return@withLock
        val scope = refresh_scope()
        val editor = prefs.edit()
        var changed = false
        account_unbound_opening_keys(scope, contact_id).forEach { key ->
            val openings = read_account_unbound_openings(scope, key)
            val kept = openings.filter { it.message_id !in message_ids }
            if (kept.size != openings.size) {
                write_account_unbound_openings(editor, scope, key, kept)
                changed = true
            }
        }
        if (changed) editor.commit()
    }

    private fun write_account_unbound_openings(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        key: String,
        openings: List<AccountUnboundOpening>,
    ) {
        if (openings.isEmpty()) {
            editor.remove(scoped(scope, key))
            if (scope.isNotEmpty()) editor.remove(key)
            index_unbound(scope, key, false)
        } else {
            editor.putString(scoped(scope, key), encode_account_unbound_openings(openings))
            index_unbound(scope, key, true)
        }
    }

    private fun account_unbound_opening_keys(scope: String, contact_id: String?): List<String> {
        val legacy_prefix = if (contact_id == null) unbound_prefix else "$unbound_prefix$contact_id$separator"
        val index = account_bound_index(scope) ?: return emptyList()
        return synchronized(account_index_lock) { index.unbound.filter { it.startsWith(legacy_prefix) } }
    }

    private fun earliest_contact_floor(scope: String, contact_id: String): Long? {
        val legacy_prefix = "$pair_prefix$contact_id$separator"
        val index = account_bound_index(scope) ?: return null
        return synchronized(account_index_lock) {
            index.floors.mapNotNull { (key, floor_at) -> floor_at.takeIf { key.startsWith(legacy_prefix) && it > 0L } }
                .minOrNull()
        }
    }

    suspend fun note_account_unbound_opening(
        sender_email: String,
        our_address: String,
        message_id: String,
        received_at_us: Long?,
        escrow_key: String? = null,
        queue: Boolean = true,
    ): UnboundNote = mutex.withLock {
        if (message_id.isBlank()) return@withLock UnboundNote()
        val key = account_unbound_openings_key(sender_email, our_address) ?: return@withLock UnboundNote()
        val scope = refresh_scope()
        val opening = AccountUnboundOpening(message_id, received_at_us, escrow_key)
        val index = account_bound_index(scope)
            ?: return@withLock if (queue) UnboundNote(evicted = listOf(opening)) else UnboundNote(floor_pending = true)
        when (val floor_at = account_bound_floor_at(sender_email, our_address)) {
            null -> return@withLock UnboundNote(floor_pending = true)
            0L -> Unit
            else -> when {
                received_at_us == null -> return@withLock UnboundNote(floor_pending = true)
                received_at_us > floor_at -> return@withLock UnboundNote(after_floor = true)
            }
        }
        if (!queue) return@withLock UnboundNote()
        val known_key = synchronized(account_index_lock) { key in index.unbound }
        val existing = if (known_key) read_account_unbound_openings(scope, key) else emptyList()
        if (opening in existing) return@withLock UnboundNote()
        val merged = existing.filter { it.message_id != message_id } + opening
        val (kept, evicted) = if (merged.size <= max_account_unbound_openings) {
            merged to emptyList()
        } else {
            val survivors = merged
                .sortedByDescending { it.received_at_us ?: Long.MAX_VALUE }
                .take(max_account_unbound_openings)
                .mapTo(HashSet()) { it.message_id }
            merged.partition { it.message_id in survivors }
        }
        val editor = prefs.edit()
        val displaced = if (!known_key) evict_account_unbound_sender(editor, scope, key) else emptyList()
        write_account_unbound_openings(editor, scope, key, kept)
        editor.commit()
        UnboundNote(evicted = evicted + displaced)
    }

    data class UnboundNote(
        val evicted: List<AccountUnboundOpening> = emptyList(),
        val after_floor: Boolean = false,
        val floor_pending: Boolean = false,
    )

    private fun evict_account_unbound_sender(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        incoming: String,
    ): List<AccountUnboundOpening> {
        val keys = account_unbound_opening_keys(scope, null).filter { it != incoming }
        if (keys.size < max_account_unbound_senders) return emptyList()
        val victim = keys.minByOrNull { key ->
            read_account_unbound_openings(scope, key).maxOfOrNull { it.received_at_us ?: Long.MAX_VALUE } ?: Long.MIN_VALUE
        } ?: return emptyList()
        val displaced = read_account_unbound_openings(scope, victim)
        write_account_unbound_openings(editor, scope, victim, emptyList())
        return displaced
    }

    data class AccountUnboundOpening(
        val message_id: String,
        val received_at_us: Long?,
        val escrow_key: String? = null,
    )

    private fun parse_account_bound_floor(raw: String?): Long? {
        if (raw == null) return 0L
        return raw.toLongOrNull()?.takeIf { it > 0L }
    }

    private fun read_account_unbound_openings(scope: String, key: String): List<AccountUnboundOpening> =
        runCatching {
            val entries = org.json.JSONArray(read_string(scope, key) ?: return@runCatching emptyList())
            (0 until entries.length()).mapNotNull { index ->
                val entry = entries.optJSONObject(index) ?: return@mapNotNull null
                val message_id = entry.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                AccountUnboundOpening(
                    message_id,
                    if (entry.has("t")) entry.optLong("t") else null,
                    entry.optString("k", "").takeIf { it.isNotBlank() },
                )
            }
        }.getOrDefault(emptyList())

    private fun encode_account_unbound_openings(openings: List<AccountUnboundOpening>): String {
        val entries = org.json.JSONArray()
        openings.forEach { opening ->
            val entry = org.json.JSONObject().put("id", opening.message_id)
            opening.received_at_us?.let { entry.put("t", it) }
            opening.escrow_key?.let { entry.put("k", it) }
            entries.put(entry)
        }
        return entries.toString()
    }

    private fun account_unbound_openings_key(sender_email: String, our_address: String): String? =
        account_bound_key(sender_email, our_address)?.let { "$unbound_prefix${it.removePrefix(pair_prefix)}" }

    private fun account_bound_key(sender_email: String, our_address: String): String? {
        val contact = contact_of(sender_email) ?: return null
        val ours = normalize_email(our_address)?.let { PinIdentity.canonical_id(it) } ?: return null
        return "$pair_prefix${contact.id}$separator$ours"
    }

    fun highest_advertised_x3dh_version(recipient_email: String, conversation_id: String): Int {
        val scope = refresh_scope()
        val legacy = if (conversation_id.isBlank()) 0 else read_int(scope, x3dh_advertised_key(conversation_id))
        val contact = contact_of(recipient_email) ?: return legacy
        val names = contact_names(scope, contact_advertised_prefix, contact) ?: listOf(contact.id)
        return maxOf(legacy, names.maxOf { read_int(scope, contact_advertised_key(it)) })
    }

    suspend fun record_advertised_x3dh_version(
        recipient_email: String,
        conversation_id: String,
        version: Int,
    ): Unit = mutex.withLock {
        if (version <= 0) return@withLock
        val scope = refresh_scope()
        val editor = prefs.edit()
        var changed = false
        if (conversation_id.isNotBlank() && read_int(scope, x3dh_advertised_key(conversation_id)) < version) {
            editor.putInt(scoped(scope, x3dh_advertised_key(conversation_id)), version)
            changed = true
        }
        contact_of(recipient_email)?.id?.let { contact ->
            if (read_int(scope, contact_advertised_key(contact)) < version) {
                editor.putInt(scoped(scope, contact_advertised_key(contact)), version)
                changed = true
            }
        }
        if (changed) editor.commit()
    }

    override suspend fun one_time_prekey_grace_at(peer_tag: String): Long? = mutex.withLock {
        if (peer_tag.isBlank()) return@withLock null
        val key = scoped(refresh_scope(), one_time_prekey_key(peer_tag))
        if (prefs.contains(key)) prefs.getLong(key, 0L) else null
    }

    override suspend fun record_one_time_prekey_grace_at(peer_tag: String, grace_at: Long): Unit = mutex.withLock {
        if (peer_tag.isBlank()) return@withLock
        prefs.edit().putLong(scoped(refresh_scope(), one_time_prekey_key(peer_tag)), grace_at).commit()
    }

    fun is_post_quantum_established(conversation_id: String): Boolean {
        if (conversation_id.isBlank()) return false
        return read_boolean(refresh_scope(), post_quantum_key(conversation_id))
    }

    suspend fun record_post_quantum(conversation_id: String): Unit = mutex.withLock {
        if (conversation_id.isBlank()) return@withLock
        val scope = refresh_scope()
        if (read_boolean(scope, post_quantum_key(conversation_id))) return@withLock
        prefs.edit().putBoolean(scoped(scope, post_quantum_key(conversation_id)), true).commit()
    }

    fun is_pq_signature_seen(recipient_email: String, conversation_id: String): Boolean {
        val scope = refresh_scope()
        if (conversation_id.isNotBlank() && read_boolean(scope, pq_signed_key(conversation_id))) return true
        val contact = contact_of(recipient_email) ?: return false
        val names = contact_names(scope, contact_pq_signed_prefix, contact) ?: listOf(contact.id)
        return names.any { read_boolean(scope, contact_pq_signed_key(it)) }
    }

    suspend fun record_pq_signature_seen(recipient_email: String, conversation_id: String): Unit = mutex.withLock {
        val scope = refresh_scope()
        val editor = prefs.edit()
        var changed = false
        if (conversation_id.isNotBlank() && !read_boolean(scope, pq_signed_key(conversation_id))) {
            editor.putBoolean(scoped(scope, pq_signed_key(conversation_id)), true)
            changed = true
        }
        contact_of(recipient_email)?.id?.let { contact ->
            if (!read_boolean(scope, contact_pq_signed_key(contact))) {
                editor.putBoolean(scoped(scope, contact_pq_signed_key(contact)), true)
                changed = true
            }
        }
        if (changed) editor.commit()
    }

    fun is_prekey_binding_verified(recipient_email: String): Boolean {
        val contact = contact_of(recipient_email) ?: return false
        val scope = refresh_scope()
        val names = contact_names(scope, binding_prefix, contact) ?: return false
        return names.any { read_boolean(scope, binding_key(it)) }
    }

    suspend fun record_prekey_binding_verified(recipient_email: String): Unit = mutex.withLock {
        val normalized = contact_of(recipient_email)?.id ?: return@withLock
        val scope = refresh_scope()
        if (read_boolean(scope, binding_key(normalized))) return@withLock
        prefs.edit().putBoolean(scoped(scope, binding_key(normalized)), true).commit()
    }

    fun owner_key_pin(recipient_email: String): String? {
        val contact = contact_of(recipient_email) ?: return null
        val entry = read_owner_entry(refresh_scope(), contact)
        return when (entry.state) {
            SavedKeyState.ABSENT -> null
            SavedKeyState.FOUND -> entry.values.first()
            SavedKeyState.CONFLICT -> entry.values.joinToString(separator)
            SavedKeyState.UNREADABLE -> throw IllegalStateException("saved contact key unavailable")
        }
    }

    suspend fun mark_sent_to(
        recipient_email: String,
        key_fingerprint: String? = null,
    ): Unit = mutex.withLock {
        val contact = contact_of(recipient_email) ?: return@withLock
        val scope = refresh_scope()
        val key = "$attachment_key_prefix${contact.id}"
        val origin = owner_origin(scope, contact)
        val editor = prefs.edit().putBoolean(scoped(scope, "$sent_to_prefix${contact.id}"), true)
        if (origin == earlier_origin_value) {
            write_contact_value(editor, scope, owner_origin_prefix, contact, origin)
        }
        if (!key_fingerprint.isNullOrBlank() && read_string(scope, key) == null) {
            editor.putString(scoped(scope, key), key_fingerprint)
        }
        editor.commit()
        indexed_names = null
    }

    suspend fun save_text_key(recipient_email: String, key_fingerprint: String?): Unit = mutex.withLock {
        val contact = contact_of(recipient_email) ?: return@withLock
        val scope = refresh_scope()
        if (key_fingerprint.isNullOrBlank() || saved_account_key(scope, contact) != null) return@withLock
        prefs.edit()
            .putString(scoped(scope, "$attachment_key_prefix${contact.id}"), key_fingerprint)
            .commit()
        indexed_names = null
    }

    suspend fun settle_sent_contact(account: String, recipient_email: String, key_fingerprint: String?) {
        if (refresh_scope() != account.trim()) return
        try {
            mark_sent_to(recipient_email, key_fingerprint)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            return
        }
    }

    suspend fun save_first_file_key(recipient_email: String, key_fingerprint: String): Unit = mutex.withLock {
        val contact = contact_of(recipient_email) ?: return@withLock
        val scope = refresh_scope()
        if (key_fingerprint.isBlank() ||
            read_owner_entry(scope, contact).state != SavedKeyState.ABSENT ||
            saved_account_key(scope, contact) != null
        ) {
            return@withLock
        }
        val editor = prefs.edit()
            .putString(scoped(scope, "$attachment_key_prefix${contact.id}"), key_fingerprint)
        if (contact_has_identity(scope, contact)) {
            write_contact_value(editor, scope, owner_held_prefix, contact, marker_value)
        }
        check(editor.commit()) { "saved contact history unavailable" }
        indexed_names = null
    }

    fun was_sent_to(recipient_email: String): Boolean {
        val contact = contact_of(recipient_email) ?: return false
        return read_boolean(refresh_scope(), "$sent_to_prefix${contact.id}")
    }

    fun attachment_key_pin(recipient_email: String): String? {
        val contact = contact_of(recipient_email) ?: return null
        return read_string(refresh_scope(), "$attachment_key_prefix${contact.id}")
    }

    suspend fun pin_owner_key_if_absent(recipient_email: String, fingerprint: String): Boolean = mutex.withLock {
        val contact = contact_of(recipient_email) ?: return@withLock false
        if (fingerprint.isBlank()) return@withLock false
        val scope = refresh_scope()
        val entry = read_owner_entry(scope, contact)
        when (entry.state) {
            SavedKeyState.FOUND -> {
                val matches = entry.values.first().equals(fingerprint, ignoreCase = true)
                if (matches) mark_hosted_contact(scope, contact)
                matches
            }
            SavedKeyState.CONFLICT, SavedKeyState.UNREADABLE -> false
            SavedKeyState.ABSENT -> runCatching {
                val first_contact = may_grant_owner_authority(scope, contact, fingerprint)
                val editor = prefs.edit().putString(scoped(scope, owner_key(contact.id)), fingerprint)
                if (first_contact) write_contact_value(editor, scope, owner_authorized_prefix, contact, fingerprint)
                write_contact_value(editor, scope, owner_origin_prefix, contact, sent_origin_value)
                if (!is_owner_confirmed(scope, contact, fingerprint)) mark_received_first(editor, scope, contact)
                if (contact.kind == PeerKind.EXTERNAL) {
                    write_contact_value(editor, scope, hosted_contact_prefix, contact, marker_value)
                }
                val saved = editor.commit()
                indexed_names = null
                saved
            }.getOrDefault(false)
        }
    }

    private fun mark_hosted_contact(scope: String, contact: PinContact) {
        if (contact.kind != PeerKind.EXTERNAL) return
        runCatching {
            if (contact_marker(scope, hosted_contact_prefix, contact) != null) return@runCatching
            val editor = prefs.edit()
            write_contact_value(editor, scope, hosted_contact_prefix, contact, marker_value)
            editor.commit()
            indexed_names = null
        }
    }

    private fun route_contacts(email: String): List<PinContact> {
        val contact = contact_of(email) ?: return emptyList()
        val at = contact.id.lastIndexOf('@')
        val plus = contact.id.indexOf('+')
        if (plus <= 0 || plus > at) return listOf(contact)
        val base = contact_of(contact.id.substring(0, plus) + contact.id.substring(at))
        return listOfNotNull(contact, base).distinctBy { it.id }
    }

    private fun has_encrypted_record(scope: String, contact: PinContact): Boolean {
        if (encrypted_record_prefixes.any { contact_marker(scope, it, contact) != null }) return true
        if (encrypted_flag_prefixes.any { prefix -> route_names(scope, prefix, contact).any { read_boolean(scope, prefix + it) } }) {
            return true
        }
        return route_names(scope, contact_advertised_prefix, contact).any { read_int(scope, contact_advertised_key(it)) > 0 }
    }

    private fun route_names(scope: String, prefix: String, contact: PinContact): List<String> =
        contact_names(scope, prefix, contact) ?: throw IllegalStateException("saved contact history unavailable")

    fun is_external_route_held(recipient_email: String): Boolean {
        val scope = refresh_scope()
        val contacts = route_contacts(recipient_email)
        val accepted = contacts.firstOrNull() ?: return false
        val scopes = listOf(scope) + earlier_contacts_of(scope)?.accounts.orEmpty()
        if (scopes.none { saved -> contacts.any { has_encrypted_record(saved, it) } }) return false
        return contact_marker(scope, route_accepted_prefix, accepted) == null
    }

    suspend fun accept_external_route(recipient_email: String): Boolean = mutex.withLock {
        val contact = contact_of(recipient_email) ?: return@withLock false
        runCatching {
            val editor = prefs.edit()
            write_contact_value(editor, refresh_scope(), route_accepted_prefix, contact, marker_value)
            val saved = editor.commit()
            indexed_names = null
            saved
        }.getOrDefault(false)
    }

    suspend fun forget_external_route(recipient_email: String): Unit = mutex.withLock {
        val contact = contact_of(recipient_email) ?: return@withLock
        runCatching {
            val scope = refresh_scope()
            if (contact_marker(scope, route_accepted_prefix, contact) == null) return@runCatching
            val editor = prefs.edit()
            write_contact_value(editor, scope, route_accepted_prefix, contact, null)
            editor.commit()
            indexed_names = null
        }
        Unit
    }

    fun owner_key_authorizes_siblings(recipient_email: String, served_fingerprint: String): Boolean {
        val contact = contact_of(recipient_email) ?: return false
        if (served_fingerprint.isBlank()) return false
        return runCatching {
            val scope = refresh_scope()
            val entry = read_owner_entry(scope, contact)
            if (entry.state != SavedKeyState.FOUND) return@runCatching false
            val owner = entry.values.first()
            val authorized = contact_marker(scope, owner_authorized_prefix, contact) ?: return@runCatching false
            owner.equals(served_fingerprint, ignoreCase = true) && authorized.equals(owner, ignoreCase = true)
        }.getOrDefault(false)
    }

    private fun same_fingerprint(first: String, second: String): Boolean {
        val strip = { value: String -> value.filterNot { it.isWhitespace() || it == ':' }.uppercase(java.util.Locale.ROOT) }
        val left = strip(first)
        return left.isNotEmpty() && left == strip(second)
    }

    fun safety_number_record(recipient_email: String): SafetyNumberRecordRead {
        val contact = contact_of(recipient_email) ?: return SafetyNumberRecordRead.Unreadable
        val stored = read_contact_strings(refresh_scope(), safety_number_prefix, contact)
            ?: return SafetyNumberRecordRead.Unreadable
        if (stored.isEmpty()) return SafetyNumberRecordRead.Absent
        val records = stored.map { decode_safety_number_record(it.second) ?: return SafetyNumberRecordRead.Unreadable }
        val distinct = records.distinctBy {
            it.own_fingerprint.uppercase(java.util.Locale.ROOT) to it.contact_fingerprint.uppercase(java.util.Locale.ROOT)
        }
        return if (distinct.size == 1) SafetyNumberRecordRead.Found(distinct.first()) else SafetyNumberRecordRead.Unreadable
    }

    suspend fun save_safety_number_record(recipient_email: String, record: SafetyNumberRecord): Boolean =
        mutex.withLock {
            val contact = contact_of(recipient_email) ?: return@withLock false
            val scope = refresh_scope()
            val names = contact_names(scope, safety_number_prefix, contact) ?: return@withLock false
            runCatching {
                val editor = prefs.edit()
                names.filter { it != contact.id }.forEach { editor.remove(scoped(scope, safety_number_key(it))) }
                editor.putString(scoped(scope, safety_number_key(contact.id)), encode_safety_number_record(record))
                val owner = read_owner_entry(scope, contact)
                    .takeIf { it.state == SavedKeyState.FOUND }
                    ?.values
                    ?.first()
                    ?.takeIf { same_fingerprint(it, record.contact_fingerprint) }
                if (owner != null) {
                    write_contact_value(editor, scope, owner_authorized_prefix, contact, owner)
                    write_contact_value(editor, scope, owner_held_prefix, contact, null)
                    write_contact_value(editor, scope, owner_approved_prefix, contact, null)
                    settle_named_owner(editor, scope, contact, owner)
                }
                write_contact_value(editor, scope, compare_prefix, contact, null)
                val saved = editor.commit()
                indexed_names = null
                saved
            }.getOrDefault(false)
        }

    suspend fun delete_safety_number_record(recipient_email: String): Boolean = mutex.withLock {
        val contact = contact_of(recipient_email) ?: return@withLock false
        val scope = refresh_scope()
        val names = contact_names(scope, safety_number_prefix, contact) ?: return@withLock false
        runCatching {
            val editor = prefs.edit()
            names.forEach {
                editor.remove(scoped(scope, safety_number_key(it)))
                editor.remove(safety_number_key(it))
            }
            write_contact_value(editor, scope, compare_prefix, contact, null)
            editor.commit()
        }.getOrDefault(false)
    }

    private fun encode_safety_number_record(record: SafetyNumberRecord): String =
        org.json.JSONObject()
            .put("own_fingerprint", record.own_fingerprint)
            .put("contact_fingerprint", record.contact_fingerprint)
            .put("verified_at", record.verified_at)
            .toString()

    private fun decode_safety_number_record(raw: String): SafetyNumberRecord? = runCatching {
        val json = org.json.JSONObject(raw)
        val own = json.getString("own_fingerprint")
        val contact = json.getString("contact_fingerprint")
        if (own.isBlank() || contact.isBlank()) return@runCatching null
        SafetyNumberRecord(own, contact, json.optLong("verified_at"))
    }.getOrNull()

    suspend fun flag_owner_key_change(
        recipient_email: String,
        served_fingerprint: String,
        observed_at: Long,
    ): Unit = mutex.withLock {
        val contact = contact_of(recipient_email) ?: return@withLock
        if (served_fingerprint.isBlank()) return@withLock
        val scope = refresh_scope()
        flag_owner_change(
            scope,
            contact,
            read_owner_entry(scope, contact),
            served_fingerprint,
            observed_at,
            from_send = true,
        )
    }

    fun pq_prekey_consumer(key_id: Int): String? =
        prefs.getString(scoped(refresh_scope(), pq_consumed_key(key_id)), null)?.takeIf { it.isNotBlank() }

    fun ec_prekey_consumer(key_id: Int): String? =
        prefs.getString(scoped(refresh_scope(), ec_consumed_key(key_id)), null)?.takeIf { it.isNotBlank() }

    suspend fun record_ec_prekey_consumed(key_id: Int, ephemeral_key_b64: String): Boolean = mutex.withLock {
        if (ephemeral_key_b64.isBlank()) return@withLock false
        val scope = refresh_scope()
        val key = scoped(scope, ec_consumed_key(key_id))
        val existing = prefs.getString(key, null)
        if (!existing.isNullOrBlank()) return@withLock existing == ephemeral_key_b64
        val order = read_string(scope, ec_consumed_order_key)
            ?.split(separator)
            ?.filter { it.isNotBlank() }
            .orEmpty() + key_id.toString()
        val editor = prefs.edit().putString(key, ephemeral_key_b64)
        val overflow = order.size - max_ec_consumed
        if (overflow > 0) {
            order.take(overflow).mapNotNull { it.toIntOrNull() }.forEach {
                editor.remove(scoped(scope, ec_consumed_key(it)))
            }
        }
        editor.putString(scoped(scope, ec_consumed_order_key), order.takeLast(max_ec_consumed).joinToString(separator))
        editor.commit()
    }

    suspend fun record_pq_prekey_consumed(key_id: Int, ephemeral_key_b64: String): Boolean = mutex.withLock {
        if (ephemeral_key_b64.isBlank()) return@withLock false
        val key = scoped(refresh_scope(), pq_consumed_key(key_id))
        val existing = prefs.getString(key, null)
        if (!existing.isNullOrBlank()) return@withLock existing == ephemeral_key_b64
        prefs.edit().putString(key, ephemeral_key_b64).commit()
    }

    private fun seen_bootstraps(scope: String, conversation_id: String): List<String> =
        read_string(scope, bootstrap_key(conversation_id))
            ?.split(separator)
            ?.filter { it.isNotBlank() }
            .orEmpty()

    fun acknowledge_sender(sender_email: String): List<IdentityChange> {
        val normalized = normalize_email(sender_email)?.let { PinIdentity.canonical_id(it) } ?: return emptyList()
        val scope = refresh_scope()
        synchronized(pending_guard) {
            val accepted = pending.value.filter { PinIdentity.canonical_id(it.sender_email) == normalized }
            if (accepted.isEmpty()) return emptyList()
            val updated = pending.value.filterNot { PinIdentity.canonical_id(it.sender_email) == normalized }
            if (!adopt(scope, accepted, updated)) return emptyList()
            pending.value = updated
            return accepted.filterNot { it.matches_saved_keys }
        }
    }

    fun acknowledge_all(): List<IdentityChange> {
        val scope = refresh_scope()
        synchronized(pending_guard) {
            val accepted = pending.value
            if (accepted.isEmpty()) return emptyList()
            if (!adopt(scope, accepted, emptyList())) return emptyList()
            pending.value = emptyList()
            return accepted.filterNot { it.matches_saved_keys }
        }
    }

    private fun adopt(scope: String, accepted: List<IdentityChange>, remaining: List<IdentityChange>): Boolean =
        runCatching {
            synchronized(contact_guard) { adopt_locked(scope, accepted, remaining) }
        }.getOrDefault(false)

    private fun request_comparison(
        editor: android.content.SharedPreferences.Editor,
        scope: String,
        change: IdentityChange,
        is_owner_change: Boolean,
    ) {
        val record = when (val read = safety_number_record(change.sender_email)) {
            SafetyNumberRecordRead.Absent -> return
            SafetyNumberRecordRead.Unreadable -> null
            is SafetyNumberRecordRead.Found -> read.record
        }
        val compared = if (is_owner_change) {
            record != null && same_fingerprint(record.contact_fingerprint, change.current_fingerprint)
        } else {
            !change.unsigned && !lacks_known_account_signature(scope, change.sender_email, change.current_fingerprint)
        }
        if (compared) return
        val contact = contact_of(change.sender_email) ?: return
        write_contact_value(editor, scope, compare_prefix, contact, marker_value)
    }

    fun requires_comparison(recipient_email: String, account_key_only: Boolean = false): Boolean {
        val contact = contact_of(recipient_email) ?: return false
        val scope = refresh_scope()
        contact_marker(scope, compare_prefix, contact) ?: return false
        val record = when (val read = safety_number_record(recipient_email)) {
            SafetyNumberRecordRead.Absent -> return false
            SafetyNumberRecordRead.Unreadable -> return true
            is SafetyNumberRecordRead.Found -> read.record
        }
        val owner = read_owner_entry(scope, contact).takeIf { it.state == SavedKeyState.FOUND }?.values?.first()
            ?: return true
        if (!same_fingerprint(owner, record.contact_fingerprint)) return true
        if (account_key_only) return false
        val compared = SafetyNumberEngine.normalize_fingerprint(record.contact_fingerprint) ?: return true
        return identity_status(recipient_email, compared) != IdentityProofStatus.CONFIRMED
    }

    private fun adopt_locked(scope: String, accepted: List<IdentityChange>, remaining: List<IdentityChange>): Boolean {
        val editor = prefs.edit()
        val contact_updates = LinkedHashMap<String, Pair<PinContact, List<String>>>()
        val sibling_updates = HashMap<String, List<String>>()
        val replaced_updates = HashMap<String, List<String>>()
        run {
            if (remaining.isEmpty()) {
                editor.remove(scoped(scope, pending_key))
            } else {
                editor.putString(scoped(scope, pending_key), encode_pending(remaining))
            }
            val moving = accepted.filterNot { it.matches_saved_keys }
            val disputed_owners = moving
                .mapNotNull { change -> owner_change_contact_id(change.conversation_id)?.let { it to change } }
                .groupBy({ it.first }, { it.second.current_fingerprint.lowercase(java.util.Locale.ROOT) })
                .filterValues { it.distinct().size > 1 }
                .keys
            moving.forEach { change ->
                val owner_id = owner_change_contact_id(change.conversation_id)
                if (owner_id != null && owner_id in disputed_owners) return@forEach
                if (change.conversation_id.isNotBlank() && change.current_fingerprint.isNotBlank()) {
                    val pinned_keys = if (change.conversation_id.startsWith(owner_change_prefix)) {
                        val contact = PinIdentity.describe(change.conversation_id.removePrefix(owner_change_prefix))
                        write_contact_value(editor, scope, owner_authorized_prefix, contact, null)
                        write_contact_value(editor, scope, owner_approved_prefix, contact, change.current_fingerprint)
                        settle_named_owner(editor, scope, contact, change.current_fingerprint)
                        (contact_names(scope, owner_prefix, contact) ?: listOf(contact.id)).map { owner_key(it) }
                    } else {
                        val replaced = read_string(scope, pin_key(change.conversation_id))
                        val contact = contact_of(change.sender_email)
                        val known_siblings = contact
                            ?.let { sibling_updates[it.id] ?: contact_siblings(scope, it) }
                            .orEmpty()
                        val moved_siblings = listOfNotNull(change.previous_fingerprint, replaced)
                            .filter { it.isNotBlank() && it != change.current_fingerprint && it in known_siblings }
                            .distinct()
                        val siblings = known_siblings - moved_siblings.toSet()
                        val local_retired = seeded_retired(scope, change.conversation_id, replaced)
                            .filterNot { it in siblings }
                        val known_retired = contact
                            ?.let { contact_updates[it.id]?.second ?: contact_retired(scope, it) }
                            .orEmpty()
                        if (change.current_fingerprint in local_retired || change.current_fingerprint in known_retired) {
                            return@forEach
                        }
                        val moved_from = listOf(change.previous_fingerprint, replaced).filterNot { it in siblings }
                        retire_on_move(
                            editor,
                            scope,
                            change.conversation_id,
                            local_retired,
                            change.current_fingerprint,
                            moved_from,
                        )
                        editor.putBoolean(scoped(scope, confirmed_key(change.conversation_id)), true)
                        if (contact != null) {
                            val updated_shared = RatchetIdentityPinRules.retire_fingerprints(
                                known_retired + moved_away(scope, change.conversation_id, replaced).filterNot { it in siblings },
                                change.current_fingerprint,
                                moved_from,
                            )
                            contact_updates[contact.id] = contact to updated_shared
                            if (moved_siblings.isNotEmpty()) sibling_updates[contact.id] = siblings
                            replaced_updates[contact.id] = RatchetIdentityPinRules.retire_fingerprints(
                                replaced_updates[contact.id] ?: contact_replaced(scope, contact),
                                change.current_fingerprint,
                                moved_from.filterNot { it.isNullOrBlank() },
                            )
                        }
                        listOf(pin_key(change.conversation_id))
                    }
                    pinned_keys.forEach { editor.putString(scoped(scope, it), change.current_fingerprint) }
                    request_comparison(editor, scope, change, is_owner_change = owner_id != null)
                }
            }
        }
        contact_updates.values.forEach { (contact, retired) ->
            sibling_updates[contact.id]?.let {
                write_contact_value(editor, scope, sibling_contact_prefix, contact, it.joinToString(separator))
            }
            replaced_updates[contact.id]?.let {
                write_contact_value(editor, scope, replaced_contact_prefix, contact, it.joinToString(separator))
            }
            write_contact_value(editor, scope, retired_contact_prefix, contact, retired.joinToString(separator))
            prune_history(editor, scope, contact, retired)
            write_contact_value(editor, scope, confirmed_contact_prefix, contact, marker_value)
            write_contact_value(editor, scope, rotated_contact_prefix, contact, null)
        }
        val saved = editor.commit()
        indexed_names = null
        return saved
    }

    suspend fun clear_account(account_id: String): Unit = mutex.withLock {
        if (account_id.isBlank()) return@withLock
        val keys = runCatching { prefs.all.keys.toList() }.getOrDefault(emptyList())
        val editor = prefs.edit()
        keys.filter { RatchetIdentityPinRules.belongs_to_account(it, account_id) }.forEach { editor.remove(it) }
        editor.commit()
        earlier_contacts = null
        indexed_names = null
        synchronized(account_index_lock) { account_index = null }
        synchronized(pending_guard) {
            if (loaded_scope == account_id.trim()) {
                pending.value = emptyList()
                loaded_scope = null
            }
        }
    }

    suspend fun clear(): Unit = mutex.withLock {
        prefs.edit().clear().commit()
        earlier_contacts = null
        indexed_names = null
        synchronized(account_index_lock) { account_index = null }
        synchronized(pending_guard) {
            pending.value = emptyList()
            loaded_scope = null
        }
    }

    private fun refresh_scope(): String {
        val scope = session_key_store.get_user_id()?.trim().orEmpty()
        if (scope != loaded_scope) {
            synchronized(pending_guard) {
                if (scope != loaded_scope) {
                    loaded_scope = scope
                    pending.value = load_pending(scope)
                }
            }
        }
        return scope
    }

    private fun scoped(scope: String, legacy_key: String): String =
        RatchetIdentityPinRules.scoped_key(scope, legacy_key)

    private fun read_string(scope: String, legacy_key: String): String? {
        val key = scoped(scope, legacy_key)
        prefs.getString(key, null)?.let { return it }
        if (scope.isEmpty()) return null
        val legacy = prefs.getString(legacy_key, null) ?: return null
        prefs.edit().putString(key, legacy).apply()
        return legacy
    }

    private fun read_int(scope: String, legacy_key: String): Int {
        val key = scoped(scope, legacy_key)
        if (prefs.contains(key)) return prefs.getInt(key, 0)
        if (scope.isEmpty() || !prefs.contains(legacy_key)) return 0
        val legacy = prefs.getInt(legacy_key, 0)
        prefs.edit().putInt(key, legacy).apply()
        return legacy
    }

    private fun read_boolean(scope: String, legacy_key: String): Boolean {
        val key = scoped(scope, legacy_key)
        if (prefs.contains(key)) return prefs.getBoolean(key, false)
        if (scope.isEmpty() || !prefs.contains(legacy_key)) return false
        val legacy = prefs.getBoolean(legacy_key, false)
        prefs.edit().putBoolean(key, legacy).apply()
        return legacy
    }

    private fun load_pending(scope: String): List<IdentityChange> = runCatching {
        val raw = read_string(scope, pending_key) ?: return@runCatching emptyList()
        val array = org.json.JSONArray(raw)
        val out = ArrayList<IdentityChange>(array.length())
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            val conversation_id = row.optString("c")
            if (conversation_id.isBlank()) continue
            out.add(
                IdentityChange(
                    conversation_id = conversation_id,
                    sender_email = row.optString("s"),
                    previous_fingerprint = row.optString("p"),
                    current_fingerprint = row.optString("n"),
                    observed_at = row.optLong("t"),
                    revertible = row.optBoolean("r", false),
                    holds_send = row.optBoolean("h", false),
                    matches_saved_keys = row.optBoolean("m", false),
                    unsigned = row.optBoolean("u", false),
                ),
            )
        }
        out.takeLast(max_pending_changes)
    }.getOrDefault(emptyList())

    private fun encode_pending(changes: List<IdentityChange>): String {
        val array = org.json.JSONArray()
        changes.takeLast(max_pending_changes).forEach { change ->
            array.put(
                org.json.JSONObject()
                    .put("c", change.conversation_id)
                    .put("s", change.sender_email)
                    .put("p", change.previous_fingerprint)
                    .put("n", change.current_fingerprint)
                    .put("t", change.observed_at)
                    .put("r", change.revertible)
                    .put("h", change.holds_send)
                    .put("m", change.matches_saved_keys)
                    .put("u", change.unsigned),
            )
        }
        return array.toString()
    }

    private fun fingerprint(sender_identity_key_b64: String): String? = runCatching {
        val raw = RatchetCrypto.b64_decode(sender_identity_key_b64)
        RatchetCrypto.b64_encode(RatchetCrypto.sha256(raw))
    }.getOrNull()

    private fun pin_key(conversation_id: String): String = "$conversation_pin_prefix$conversation_id"

    private fun rooted_key(conversation_id: String): String = "rooted_$conversation_id"

    private fun retired_key(conversation_id: String): String = "retired_$conversation_id"

    private fun confirmed_key(conversation_id: String): String = "confirmed_$conversation_id"


    private fun peer_rooted_key(normalized_email: String): String = "$peer_rooted_prefix$normalized_email"

    private fun bootstrap_key(conversation_id: String): String = "boot_$conversation_id"

    private fun lane_sender_key(contact_id: String): String = "$lane_sender_prefix$contact_id"

    private fun lane_replay_key(contact_id: String): String = "$lane_replay_prefix$contact_id"

    private fun lane_key_pin_key(contact_id: String): String = "lanekeypin_$contact_id"

    private fun bootstrap_seen_key(contact_id: String): String = "$bootstrap_seen_prefix$contact_id"

    private fun history_key(normalized_email: String): String = "$history_prefix$normalized_email"

    private fun post_quantum_key(conversation_id: String): String = "pq_$conversation_id"

    private fun pq_signed_key(conversation_id: String): String = "pqsig_$conversation_id"

    private fun x3dh_key(conversation_id: String): String = "x3dh_$conversation_id"

    private fun x3dh_advertised_key(conversation_id: String): String = "x3dhadv_$conversation_id"

    private fun contact_advertised_key(contact: String): String = "$contact_advertised_prefix$contact"

    private fun contact_pq_signed_key(contact: String): String = "$contact_pq_signed_prefix$contact"
    private fun one_time_prekey_key(peer_tag: String): String = "opk_$peer_tag"

    private fun binding_key(recipient_email: String): String = "$binding_prefix$recipient_email"

    private fun pq_consumed_key(key_id: Int): String = "pqused_$key_id"

    private fun ec_consumed_key(key_id: Int): String = "ecused_$key_id"

    private fun keys_key(conversation_id: String): String = "keys_$conversation_id"

    private fun owner_key(recipient_email: String): String = "$owner_prefix$recipient_email"

    private fun safety_number_key(recipient_email: String): String = "$safety_number_prefix$recipient_email"

    private fun owner_change_marker(recipient_email: String): String = "$owner_change_prefix$recipient_email"

    private fun owner_change_contact_id(conversation_id: String): String? =
        conversation_id.takeIf { it.startsWith(owner_change_prefix) }
            ?.let { PinIdentity.describe(it.removePrefix(owner_change_prefix)).id }

    private fun normalize_email(email: String): String? =
        trim_lookup_address(email).lowercase(java.util.Locale.ROOT).takeIf { it.isNotBlank() }

    companion object {
        const val prefs_name = "aster_ratchet_identity_pins"
        private const val separator = "|"
        private const val max_account_unbound_openings = 256
        private const val max_account_unbound_senders = 512
        private const val unbound_prefix = "x3dhunbound_"
        private const val pair_prefix = "x3dhpair_"
        private const val max_tracked_bootstraps = 64
        private const val lane_pinned_value = "1"
        private const val max_remembered_identities = 16
        private const val conversation_pin_prefix = "pin_"
        private const val return_address_key = "returnaddr"
        private const val sign_in_address_key = "signinaddr"
        private const val return_held_prefix = "returnheld_"
        private const val pending_key = "pending_identity_changes"
        private const val max_pending_changes = 50
        private const val ec_consumed_order_key = "ecused_order"
        private const val max_ec_consumed = 4096
        private const val owner_change_prefix = "owner:"
        private const val owner_prefix = "owner_"
        private const val sent_to_prefix = "sentto_"
        private const val attachment_key_prefix = "attachkey_"
        private const val history_prefix = "hist_"
        private const val proof_contact_prefix = "idproof_"
        private const val own_addresses_key = "ownaddr_list_"
        internal val own_address_sources = listOf("ALIAS", "DOMAIN_ADDRESS", "GHOST")
        private const val proof_separator = '='
        private const val max_identity_proofs = 32
        private const val binding_prefix = "binding_"
        private const val safety_number_prefix = "safetynum_"
        private const val compare_prefix = "safetycmp_"
        private const val contact_advertised_prefix = "x3dhadvc_"
        private const val contact_pq_signed_prefix = "pqsigc_"
        private const val lane_sender_prefix = "lanepin_"
        private const val lane_replay_prefix = "lanereplay_"
        private const val delivery_log_key = "deliverylog"
        private const val bootstrap_seen_prefix = "bootseen_"
        private const val retired_contact_prefix = "idretired_"
        private const val confirmed_contact_prefix = "idconfirmed_"
        private const val rotated_contact_prefix = "idrotated_"
        private const val sibling_contact_prefix = "idsibling_"
        private const val replaced_contact_prefix = "idreplaced_"
        private const val owner_authorized_prefix = "ownerauth_"
        private const val owner_held_prefix = "ownerheld_"
        private const val owner_approved_prefix = "ownerapproved_"
        private const val owner_evidence_prefix = "ownerseen_"
        private const val owner_confirmed_prefix = "ownerconfirmed_"
        private const val owner_settled_prefix = "ownersettled_"
        private const val owner_late_prefix = "ownerlate_"
        private const val owner_only_prefix = "owneronly_"
        private const val owner_origin_prefix = "ownerorigin_"
        private const val max_sibling_identities = 32
        private const val hosted_contact_prefix = "hostedkey_"
        private const val route_accepted_prefix = "routeaccept_"
        private const val peer_rooted_prefix = "peerrooted_"
        private const val marker_value = "1"
        private const val sent_marker_value = "2"
        private const val received_marker_value = "3"
        private const val sent_origin_value = "sent"
        private const val mail_origin_value = "mail"
        private const val earlier_origin_value = "earlier"
        private const val reply_origin_value = "reply"
        private val reviewed_late_markers = setOf(sent_marker_value, received_marker_value)
        private val encrypted_record_prefixes = listOf(
            hosted_contact_prefix,
            proof_contact_prefix,
            history_prefix,
            retired_contact_prefix,
            confirmed_contact_prefix,
            rotated_contact_prefix,
            sibling_contact_prefix,
            replaced_contact_prefix,
            safety_number_prefix,
            lane_sender_prefix,
        )
        private val encrypted_flag_prefixes = listOf(
            binding_prefix,
            contact_pq_signed_prefix,
            peer_rooted_prefix,
        )
        private val contact_prefixes = listOf(
            retired_contact_prefix,
            confirmed_contact_prefix,
            rotated_contact_prefix,
            sibling_contact_prefix,
            replaced_contact_prefix,
            owner_authorized_prefix,
            owner_held_prefix,
            owner_approved_prefix,
            owner_evidence_prefix,
            owner_confirmed_prefix,
            owner_settled_prefix,
            owner_late_prefix,
            owner_only_prefix,
            owner_origin_prefix,
            owner_prefix,
            history_prefix,
            binding_prefix,
            safety_number_prefix,
            compare_prefix,
            contact_advertised_prefix,
            contact_pq_signed_prefix,
            lane_sender_prefix,
            lane_replay_prefix,
            bootstrap_seen_prefix,
            hosted_contact_prefix,
            route_accepted_prefix,
            return_held_prefix,
        )
        private val earlier_contact_prefixes = contact_prefixes + sent_to_prefix + attachment_key_prefix + proof_contact_prefix
    }
}
