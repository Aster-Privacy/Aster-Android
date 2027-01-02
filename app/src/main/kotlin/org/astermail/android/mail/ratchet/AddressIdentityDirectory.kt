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

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.astermail.android.api.ratchet.AddressBundleUpload
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.UploadAddressBundleRequest
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.AddressKeySet
import org.astermail.android.crypto.ratchet.AddressKeySource
import org.astermail.android.crypto.ratchet.DerivedAddressKey
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore

enum class AddressEntryState { ACTIVE, INACTIVE, FAILED }

enum class DirectoryTrust { ACCOUNT, DOWNGRADED, ENTRY, ENDORSED, REPLACED, INVALID }

data class ResolvedRecipientBundle(
    val bundle: PrekeyBundleResponse,
    val scoped: Boolean,
    val trust: DirectoryTrust,
    val owner_pin: OwnerPinStatus? = null,
    val owner_fingerprint: String? = null,
)

enum class OwnerPinStatus { FIRST, OK, CHANGED }

open class SenderIdentityLookupException(message: String, cause: Throwable? = null) :
    java.io.IOException(message, cause)

class SenderKeysUnsavedException : SenderIdentityLookupException("sender keys are not saved yet")

class SenderAddressEntryMismatchException(message: String) : Exception(message)

fun is_directory_trust_rejected(trust: DirectoryTrust): Boolean =
    trust == DirectoryTrust.REPLACED || trust == DirectoryTrust.DOWNGRADED || trust == DirectoryTrust.INVALID

@Singleton
open class AddressIdentityDirectory @Inject constructor(
    private val session_key_store: SessionKeyStore,
    private val ratchet_api: RatchetApi,
    private val identity_pins: RatchetIdentityPinStore,
    private val owner_keys: AddressOwnerKeys? = null,
    private val lane_keys: RecoveryLaneKeyStore? = null,
    private val token_store: TokenStore? = null,
    private val refusals: AddressRefusalStore? = null,
    private val saved_keys: SavedKeySetCheck? = null,
    private val key_saver: javax.inject.Provider<RatchetBootstrapService>? = null,
) {
    private val owner_source = PublishOwnerSource(session_key_store, token_store)

    private val publish_api = OwnerBoundRatchetApi(ratchet_api, owner_source)

    private class HeldBundle(val bundle: PrekeyBundleResponse, val held_at_ms: Long)

    private val held_bundles = HashMap<String, HeldBundle>()

    @Volatile
    internal var held_clock: () -> Long = { System.currentTimeMillis() }

    private suspend fun held_fetch(
        kind: String,
        username: String,
        email: String,
        hold: Boolean,
        fetch: suspend () -> PrekeyBundleResponse?,
    ): PrekeyBundleResponse? {
        val owner = lane_drop_owner { session_key_store.get_user_id() }
            ?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: return fetch()
        val key = listOf(owner, kind, username.lowercase(java.util.Locale.ROOT), AddressIdentity.normalize(email))
            .joinToString("\u0000")
        val now = held_clock()
        synchronized(held_bundles) {
            held_bundles.entries.removeAll { now - it.value.held_at_ms !in 0..HELD_BUNDLE_MS }
            val held = if (hold) held_bundles[key] else held_bundles.remove(key)
            if (held != null) return held.bundle
        }
        val fetched = fetch() ?: return null
        if (hold) synchronized(held_bundles) { held_bundles[key] = HeldBundle(fetched, now) }
        return fetched
    }

    private data class PublishedState(
        val fingerprint: String,
        val state: AddressEntryState,
        val retry_at: Long,
    )

    private class KeySave(val fingerprint: String, val until: Long)

    private val save_mutex = Mutex()

    @Volatile
    private var last_save: KeySave? = null

    private data class UploadOutcome(val state: AddressEntryState, val retry_ms: Long)

    internal var now_ms: () -> Long = { System.currentTimeMillis() }

    private val publish_mutex = Mutex()
    private val published_states = HashMap<String, PublishedState>()

    @Volatile
    private var unsupported_until = 0L

    private val known_addresses = HashMap<String, List<String>>()
    private val listed_addresses = HashMap<String, List<String>>()

    private val refused_forms = HashMap<String, Long>()
    private val lane_retry_at = HashMap<String, Long>()

    private fun refusal_key(form: String): String =
        AddressRefusalStore.key_of(session_key_store.get_user_id().orEmpty(), form)

    private fun refused_until(form: String): Long {
        val key = refusal_key(form)
        val local = synchronized(refused_forms) { refused_forms[key] } ?: 0L
        val stored = refusals?.refused_until(key) ?: 0L
        return maxOf(local, stored)
    }

    private fun is_refused(form: String): Boolean = now_ms() < refused_until(form)

    private fun record_refusal(form: String) = record_hold(form, now_ms() + REJECTED_HOLD_MS)

    private fun record_hold(form: String, until: Long) {
        val key = refusal_key(form)
        synchronized(refused_forms) { refused_forms[key] = until }
        refusals?.refuse(key, until, now_ms())
    }

    fun clear() {
        synchronized(published_states) { published_states.clear() }
        synchronized(known_addresses) {
            known_addresses.clear()
            listed_addresses.clear()
        }
        synchronized(refused_forms) { refused_forms.clear() }
        synchronized(lane_retry_at) { lane_retry_at.clear() }
        last_save = null
        unsupported_until = 0L
        AddressIdentity.clear_cache()
    }

    fun current_source(): AddressKeySource? {
        val identity_jwk = session_key_store.get_ratchet_identity_jwk()?.takeIf { it.isNotBlank() } ?: return null
        val identity_public = session_key_store.get_ratchet_identity_public_b64()?.takeIf { it.isNotBlank() }
            ?: return null
        val signed_prekey_jwk = session_key_store.get_ratchet_signed_prekey_jwk()?.takeIf { it.isNotBlank() }
            ?: return null
        val signed_prekey_public = session_key_store.get_ratchet_signed_prekey_public_b64()
            ?.takeIf { it.isNotBlank() } ?: return null
        return AddressKeySource(
            identity_jwk = identity_jwk,
            identity_public = identity_public,
            signed_prekey_jwk = signed_prekey_jwk,
            signed_prekey_public = signed_prekey_public,
            pq_identity_secret = session_key_store.get_ratchet_pq_identity_secret()?.takeIf { it.isNotBlank() },
            pq_identity_public = session_key_store.get_ratchet_pq_identity_public()?.takeIf { it.isNotBlank() },
        )
    }

    fun previous_sources(): List<AddressKeySource> {
        val raw = session_key_store.get_ratchet_previous_keys_json()
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val entries = org.json.JSONArray(raw)
            (0 until entries.length()).mapNotNull { index ->
                val entry = entries.optJSONObject(index) ?: return@mapNotNull null
                val identity_jwk = entry.optString("ratchet_identity_key", "")
                val identity_public = entry.optString("ratchet_identity_public", "")
                val signed_prekey_jwk = entry.optString("ratchet_signed_prekey", "")
                val signed_prekey_public = entry.optString("ratchet_signed_prekey_public", "")
                if (identity_jwk.isBlank() || signed_prekey_jwk.isBlank() || signed_prekey_public.isBlank()) {
                    return@mapNotNull null
                }
                AddressKeySource(
                    identity_jwk = identity_jwk,
                    identity_public = identity_public,
                    signed_prekey_jwk = signed_prekey_jwk,
                    signed_prekey_public = signed_prekey_public,
                    pq_identity_secret = entry.optString("ratchet_pq_identity_key", "").ifBlank { null },
                    pq_identity_seed = entry.optString("ratchet_pq_identity_seed", "").ifBlank { null },
                    pq_identity_public = entry.optString("ratchet_pq_identity_public", "").ifBlank { null },
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun previous_identity_jwks(): List<String> {
        val raw = session_key_store.get_ratchet_previous_keys_json()
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val entries = org.json.JSONArray(raw)
            (0 until entries.length()).mapNotNull { index ->
                entries.optJSONObject(index)?.optString("ratchet_identity_key", "")?.takeIf { it.isNotBlank() }
            }
        }.getOrDefault(emptyList())
    }

    fun account_identity_jwks(): List<String> =
        (listOfNotNull(session_key_store.get_ratchet_identity_jwk()?.takeIf { it.isNotBlank() }) +
            previous_identity_jwks()).distinct()

    private fun key_fingerprint(): String {
        val previous_count = runCatching {
            org.json.JSONArray(session_key_store.get_ratchet_previous_keys_json().orEmpty().ifBlank { "[]" }).length()
        }.getOrDefault(0)
        return listOf(
            session_key_store.get_ratchet_identity_public_b64().orEmpty(),
            session_key_store.get_ratchet_signed_prekey_public_b64().orEmpty(),
            session_key_store.get_ratchet_pq_identity_public().orEmpty(),
            previous_count.toString(),
        ).joinToString("|")
    }

    fun is_primary_address(address: String?): Boolean {
        val primary = session_key_store.get_user_email()
        return address.isNullOrBlank() || primary.isNullOrBlank() ||
            AddressIdentity.same_canonical_address(address, primary)
    }

    private suspend fun is_key_set_saved(source: AddressKeySource): Boolean = saved_keys?.is_saved(source) != false

    private suspend fun save_keys_for_send() {
        val source = current_source() ?: return
        if (is_key_set_saved(source)) return
        val saver = key_saver?.get() ?: return
        val is_settled = withTimeoutOrNull(SEND_SAVE_WINDOW_MS) {
            save_mutex.withLock {
                val last = last_save
                if (last != null && last.fingerprint == key_fingerprint() && now_ms() < last.until) return@withLock true
                val result = try_saving_keys(saver)
                val wait_ms = if (result == KeySetSave.UNREACHABLE) UNREACHABLE_HOLD_MS else RATCHET_REPAIR_WAIT_MS
                last_save = KeySave(key_fingerprint(), now_ms() + wait_ms)
                true
            }
        }
        if (is_settled == null) last_save = KeySave(key_fingerprint(), now_ms() + UNREACHABLE_HOLD_MS)
    }

    private suspend fun try_saving_keys(saver: RatchetBootstrapService): KeySetSave {
        var result = KeySetSave.UNREACHABLE
        for (attempt in 0 until MAX_SEND_SAVES) {
            if (attempt > 0) delay(SAVE_RETRY_MS * attempt)
            result = try {
                saver.save_current_key_set()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                KeySetSave.UNREACHABLE
            }
            if (result == KeySetSave.SAVED || result == KeySetSave.REFUSED) return result
        }
        return result
    }

    private suspend fun signature_wait(form: String, identity_key: String): Long? {
        val username = recipient_lookup_username(form).ifEmpty { return null }
        val published = try {
            ratchet_api.fetch_address_prekey_bundle(username, form)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        } ?: return null
        if (published.address_scoped != true || published.owner_signature.isNullOrBlank()) return null
        if (published.kem_identity_key != identity_key) return null
        if (local_key_sets(form).any { matches_entry(it, published) }) return ACTIVE_REFRESH_MS
        val held = previous_sources().any { source ->
            runCatching { AddressIdentity.derive_key_set(source, form) }.getOrNull()
                ?.let { matches_entry(it, published) } == true
        }
        return if (held) next_signature_wait(form) else null
    }

    private fun next_signature_wait(form: String): Long? {
        val now = now_ms()
        fun step_form(step: Int) = "$form|signature|$step|${key_fingerprint()}"
        fun elapsed(step: Int): Long? {
            val left = refused_until(step_form(step)) - now
            return (SIGNATURE_WAIT_KEPT_MS - left).takeIf { left in 1..SIGNATURE_WAIT_KEPT_MS }
        }
        val last = SIGNATURE_RETRY_MS.indices.lastOrNull { elapsed(it) != null }
        val left = last?.let { SIGNATURE_RETRY_MS[it] - (elapsed(it) ?: 0L) } ?: 0L
        if (left > 0L) return left
        val next = (last ?: -1) + 1
        val wait = SIGNATURE_RETRY_MS.getOrNull(next) ?: return null
        record_hold(step_form(next), now + SIGNATURE_WAIT_KEPT_MS)
        return wait
    }

    private suspend fun upload_entry(form: String, may_publish_unsaved: Boolean): UploadOutcome {
        val source = current_source()
        if (source != null && !may_publish_unsaved && !is_key_set_saved(source)) return UploadOutcome(AddressEntryState.FAILED, 0L)
        val entry = AddressIdentity.sign_entry(source, previous_identity_jwks(), form)
            ?: return UploadOutcome(AddressEntryState.FAILED, 0L)
        val owner_signature = owner_keys?.sign(
            AddressIdentity.owner_binding_text(
                entry.address,
                entry.kem_identity_key,
                entry.signed_prekey,
                entry.pq_kem_public_key,
            ),
        )
        if (owner_keys != null && owner_signature == null) {
            signature_wait(form, entry.kem_identity_key)?.let { return UploadOutcome(AddressEntryState.ACTIVE, it) }
        }
        val result = publish_api.upload_address_bundle(
            UploadAddressBundleRequest(
                address = entry.address,
                kem_identity_key = entry.kem_identity_key,
                signed_prekey = entry.signed_prekey,
                signed_prekey_signature = entry.signed_prekey_signature,
                pq_kem_public_key = entry.pq_kem_public_key,
                owner_signature = owner_signature,
            ),
        )
        if (result is AddressBundleUpload.Accepted) SenderKeyInvalidation.invalidate_all()
        return when (result) {
            is AddressBundleUpload.Accepted -> if (result.active) {
                UploadOutcome(AddressEntryState.ACTIVE, ACTIVE_REFRESH_MS)
            } else {
                UploadOutcome(AddressEntryState.INACTIVE, INACTIVE_RETRY_MS)
            }
            AddressBundleUpload.Unsupported -> {
                unsupported_until = now_ms() + INACTIVE_RETRY_MS
                UploadOutcome(AddressEntryState.INACTIVE, INACTIVE_RETRY_MS)
            }
            AddressBundleUpload.Rejected -> {
                record_refusal(form)
                UploadOutcome(AddressEntryState.INACTIVE, REJECTED_HOLD_MS)
            }
            AddressBundleUpload.Failed -> UploadOutcome(AddressEntryState.FAILED, 0L)
        }
    }

    private suspend fun publish_forms(
        exact: String,
        fingerprint: String,
        may_publish_unsaved: Boolean,
    ): AddressEntryState {
        val forms = AddressIdentity.entry_forms(exact)
        val first = forms.firstOrNull() ?: return AddressEntryState.INACTIVE
        val result = try {
            val outcome = if (is_refused(first)) {
                UploadOutcome(AddressEntryState.INACTIVE, (refused_until(first) - now_ms()).coerceAtLeast(INACTIVE_RETRY_MS))
            } else {
                upload_entry(first, may_publish_unsaved)
            }
            for (form in forms.drop(1)) {
                if (now_ms() < unsupported_until) break
                if (is_refused(form)) continue
                try {
                    upload_entry(form, may_publish_unsaved)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
            }
            outcome
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            UploadOutcome(AddressEntryState.FAILED, 0L)
        }
        if (result.state == AddressEntryState.ACTIVE) ensure_address_lane_keys(forms)
        synchronized(published_states) {
            published_states[exact] = PublishedState(fingerprint, result.state, now_ms() + result.retry_ms)
        }
        return result.state
    }

    private suspend fun ensure_address_lane_keys(forms: List<String>) {
        val store = lane_keys ?: return
        val source = current_source() ?: return
        forms.firstOrNull()?.let { exact ->
            synchronized(lane_retry_at) { lane_retry_at[exact] = now_ms() + INACTIVE_RETRY_MS }
        }
        for (form in forms) {
            val derived = try {
                AddressIdentity.derive_key_set(source, form)
            } catch (_: Throwable) {
                null
            } ?: continue
            try {
                store.ensure_lane_key_current(derived.identity_jwk, derived.identity_public, derived.address_form)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
        }
    }

    suspend fun address_entry_state(address: String): AddressEntryState =
        with_publish_owner(owner_source) { owned_entry_state(address, may_publish_unsaved = false) }

    private suspend fun sender_entry_state(address: String): AddressEntryState =
        with_publish_owner(owner_source) {
            val needs_publish = now_ms() >= unsupported_until &&
                cached_state(AddressIdentity.normalize(address), key_fingerprint()) == null
            if (needs_publish) save_keys_for_send()
            owned_entry_state(address, may_publish_unsaved = key_saver != null)
        }

    private suspend fun owned_entry_state(address: String, may_publish_unsaved: Boolean): AddressEntryState {
        val exact = AddressIdentity.normalize(address)
        if (exact.isEmpty() || session_key_store.get_ratchet_identity_jwk().isNullOrBlank()) {
            return AddressEntryState.FAILED
        }
        val fingerprint = key_fingerprint()
        cached_state(exact, fingerprint)?.let { return it }
        if (now_ms() < unsupported_until) return AddressEntryState.INACTIVE
        return publish_mutex.withLock {
            cached_state(exact, fingerprint)?.let { return@withLock it }
            if (now_ms() < unsupported_until) return@withLock AddressEntryState.INACTIVE
            publish_forms(exact, fingerprint, may_publish_unsaved)
        }
    }

    private fun cached_state(exact: String, fingerprint: String): AddressEntryState? {
        val known = synchronized(published_states) { published_states[exact] } ?: return null
        return if (known.fingerprint == fingerprint && now_ms() < known.retry_at) known.state else null
    }

    suspend fun publish_address_entries(addresses: List<String>) =
        with_publish_owner(owner_source) { publish_entries(addresses) }

    private suspend fun publish_entries(addresses: List<String>) {
        val round = lane_keys?.begin_address_round()
        val unique = addresses
            .map { AddressIdentity.normalize(it) }
            .filter { it.isNotEmpty() && !is_primary_address(it) }
            .distinct()
        for (address in unique) {
            if (now_ms() < unsupported_until) return
            try {
                if (address_entry_state(address) == AddressEntryState.ACTIVE) retry_unlisted_rows(address)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
        }
        if (round != null) note_tried_rows(round)
    }

    private fun are_rows_tried(address: String): Boolean {
        val store = lane_keys ?: return false
        val source = current_source() ?: return false
        return AddressIdentity.entry_forms(address).all { form ->
            val derived = runCatching { AddressIdentity.derive_key_set(source, form) }.getOrNull()
            derived == null || store.were_rows_tried(derived.identity_public)
        }
    }

    private suspend fun retry_unlisted_rows(address: String) {
        if (are_rows_tried(address)) return
        val is_due = synchronized(lane_retry_at) { now_ms() >= (lane_retry_at[address] ?: 0L) }
        if (is_due) ensure_address_lane_keys(AddressIdentity.entry_forms(address))
    }

    private fun note_tried_rows(round: Int) {
        val store = lane_keys ?: return
        val account_public = session_key_store.get_ratchet_identity_public_b64()?.takeIf { it.isNotBlank() } ?: return
        if (session_key_store.get_user_email().isNullOrBlank() || now_ms() < unsupported_until) return
        if (complete_address_list() == null) return
        val published = synchronized(known_addresses) {
            known_addresses.takeIf { it.keys.containsAll(RatchetIdentityPinStore.own_address_sources) }
                ?.values?.flatten()
        } ?: return
        val fingerprint = key_fingerprint()
        val is_every_row_tried = published.map { AddressIdentity.normalize(it) }
            .filter { it.isNotEmpty() && !is_primary_address(it) }
            .distinct()
            .all { address ->
                when (cached_state(address, fingerprint)) {
                    AddressEntryState.ACTIVE -> are_rows_tried(address)
                    AddressEntryState.INACTIVE -> true
                    else -> false
                }
            }
        if (is_every_row_tried) store.note_address_rows_tried(round, account_public)
    }

    private fun complete_address_list(): List<String>? = synchronized(known_addresses) {
        listed_addresses.takeIf { it.keys.containsAll(RatchetIdentityPinStore.own_address_sources) }
            ?.values?.flatten()
    }

    fun remember_own_addresses(source: String, addresses: List<String>, is_complete: Boolean = false) {
        identity_pins.remember_own_addresses(source, addresses)
        synchronized(known_addresses) {
            if (is_complete) listed_addresses[source] = addresses.toList() else listed_addresses.remove(source)
        }
        note_deleted_addresses()
    }

    suspend fun publish_own_addresses(source: String, addresses: List<String>) {
        synchronized(known_addresses) { known_addresses[source] = addresses.toList() }
        attribute_own_pins(addresses)
        publish_address_entries(addresses)
    }

    private fun note_deleted_addresses() {
        val store = lane_keys ?: return
        val listed = complete_address_list()
        if (listed == null) {
            store.set_deleted_address_forms(emptySet())
            return
        }
        val current = listed + listOfNotNull(session_key_store.get_user_email())
        fun forms(addresses: List<String>): Set<String> = addresses.flatMap { AddressIdentity.entry_forms(it) }.toSet()
        store.set_deleted_address_forms(forms(identity_pins.saved_own_addresses()) - forms(current))
        note_tried_rows(store.begin_address_round())
    }

    private suspend fun attribute_own_pins(addresses: List<String>) {
        try {
            val owned = own_address_pins(addresses)
            if (owned.isNotEmpty()) identity_pins.attribute_own_pins(owned)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    private fun own_address_pins(addresses: List<String>): List<OwnAddressPins> {
        val account_jwk = session_key_store.get_ratchet_identity_jwk()
        return addresses.filter { it.isNotBlank() }.distinct().mapNotNull { address ->
            val forms = (listOf(address.trim()) + AddressIdentity.entry_forms(address))
                .map { it.lowercase(java.util.Locale.ROOT) }
                .filter { it.isNotEmpty() }
                .distinct()
            val derived = runCatching { AddressIdentity.derive_sender_identity(account_jwk, address) }.getOrNull()
            val keys = (receiver_key_sets(address).map { it.identity_public } + listOfNotNull(derived?.identity_public))
                .filter { it.isNotBlank() }
                .distinct()
            if (forms.isEmpty() || keys.isEmpty()) return@mapNotNull null
            val conversations = forms.flatMap { a -> forms.map { b -> X3dh.derive_conversation_id(a, b) } }.toSet()
            OwnAddressPins(address, conversations, keys)
        }
    }

    suspend fun publish_known_addresses() {
        val addresses = synchronized(known_addresses) { known_addresses.values.flatten() }
        if (addresses.isEmpty()) return
        attribute_own_pins(addresses)
        publish_address_entries(addresses)
    }

    fun account_sender_identity(): DerivedAddressKey? {
        val jwk = session_key_store.get_ratchet_identity_jwk()?.takeIf { it.isNotBlank() } ?: return null
        val public = session_key_store.get_ratchet_identity_public_b64()?.takeIf { it.isNotBlank() } ?: return null
        return DerivedAddressKey(jwk, public)
    }

    suspend fun resolve_sender_identity(sender_email: String): DerivedAddressKey? =
        sender_identity_for(sender_email) { sender_entry_state(it) }

    suspend fun check_sender_identity(sender_email: String): DerivedAddressKey? =
        sender_identity_for(sender_email) { address_entry_state(it) }

    private suspend fun sender_identity_for(
        sender_email: String,
        entry_state: suspend (String) -> AddressEntryState,
    ): DerivedAddressKey? {
        if (is_primary_address(sender_email)) return account_sender_identity()
        return when (entry_state(sender_email)) {
            AddressEntryState.FAILED -> confirm_sender_identity(sender_email)
            AddressEntryState.INACTIVE -> account_sender_identity()
            AddressEntryState.ACTIVE ->
                AddressIdentity.derive_sender_identity(session_key_store.get_ratchet_identity_jwk(), sender_email)
        }
    }

    private fun local_key_sets(address: String): List<AddressKeySet> = try {
        val source = current_source()
        if (source == null) {
            emptyList()
        } else {
            AddressIdentity.entry_forms(address).mapNotNull { AddressIdentity.derive_key_set(source, it) }
        }
    } catch (_: Throwable) {
        emptyList()
    }

    private fun matches_entry(set: AddressKeySet, entry: PrekeyBundleResponse): Boolean =
        set.identity_public == entry.kem_identity_key &&
            set.signed_prekey_public == entry.signed_prekey &&
            set.pq_identity_public.orEmpty() == entry.pq_kem_public_key.orEmpty()

    private suspend fun confirm_sender_identity(sender_email: String): DerivedAddressKey? {
        val username = recipient_lookup_username(sender_email)
            .ifEmpty { throw SenderIdentityLookupException("sender address lookup failed") }
        val published = try {
            ratchet_api.fetch_address_prekey_bundle(username, sender_email)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw SenderIdentityLookupException("sender address lookup failed", t)
        } ?: throw SenderIdentityLookupException("sender address lookup failed")
        if (published.address_scoped != true) return account_sender_identity()
        val local_sets = local_key_sets(sender_email)
        val own = local_sets.firstOrNull { matches_entry(it, published) }
            ?: unsaved_sender_set(local_sets, published)
            ?: throw SenderAddressEntryMismatchException("published sender address entry does not match")
        return DerivedAddressKey(own.identity_jwk, own.identity_public)
    }

    private suspend fun unsaved_sender_set(
        local_sets: List<AddressKeySet>,
        published: PrekeyBundleResponse,
    ): AddressKeySet? {
        val source = current_source() ?: return null
        if (is_key_set_saved(source)) return null
        return local_sets.firstOrNull { it.identity_public == published.kem_identity_key }
            ?: throw SenderKeysUnsavedException()
    }

    fun local_address_bundle(address: String, identity_public: String): PrekeyBundleResponse? {
        val own = local_key_sets(address).firstOrNull { it.identity_public == identity_public } ?: return null
        return PrekeyBundleResponse(
            user_id = "",
            kem_identity_key = own.identity_public,
            signed_prekey = own.signed_prekey_public,
            signed_prekey_signature = "",
            pq_kem_public_key = own.pq_identity_public,
            address_scoped = true,
        )
    }

    fun own_address_identity(sender_email: String, sender_identity: DerivedAddressKey): String? {
        if (is_primary_address(sender_email)) return null
        val account = session_key_store.get_ratchet_identity_public_b64()
        return sender_identity.identity_public.takeIf { it != account }
    }

    fun receiver_key_sets(address: String?, keep_without_pq: Boolean = false): List<AddressKeySet> {
        if (address.isNullOrBlank()) return emptyList()
        return runCatching {
            AddressIdentity.receiver_key_sets(current_source(), previous_sources(), address, keep_without_pq)
        }.getOrDefault(emptyList())
    }

    fun is_own_address_identity_key(addresses: List<String>, identity_key: String?): Boolean {
        if (identity_key.isNullOrBlank() || addresses.isEmpty()) return false
        return runCatching {
            AddressIdentity.is_own_address_identity_key(account_identity_jwks(), addresses, identity_key)
        }.getOrDefault(false)
    }

    private sealed class Classification {
        data class Trusted(
            val trust: DirectoryTrust,
            val owner_pin: OwnerPinStatus? = null,
            val owner_fingerprint: String? = null,
        ) : Classification()
        object Fallback : Classification()
    }

    private data class OwnerCheck(val status: OwnerPinStatus, val fingerprint: String)

    suspend fun commit_owner_pin(email: String, resolved: ResolvedRecipientBundle): Boolean {
        if (resolved.owner_pin != OwnerPinStatus.FIRST) return true
        val fingerprint = resolved.owner_fingerprint?.takeIf { it.isNotBlank() } ?: return false
        if (email.isBlank()) return false
        return try {
            identity_pins.pin_owner_key_if_absent(email, fingerprint)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun verify_entry_owner(
        username: String,
        email: String,
        bundle: PrekeyBundleResponse,
        identity_pin: String?,
        pin_email: String,
    ): OwnerCheck? {
        val signature = bundle.owner_signature?.takeIf { it.isNotBlank() } ?: return null
        val keys = owner_keys ?: return null
        val owner_key = keys.account_public_key(username, email) ?: return null
        val bound = AddressIdentity.entry_forms(email).any { form ->
            PrekeyBindingVerifier.verify_text(
                signature,
                owner_key,
                AddressIdentity.owner_binding_text(
                    form,
                    bundle.kem_identity_key,
                    bundle.signed_prekey,
                    bundle.pq_kem_public_key,
                ),
            ) == PrekeyBindingResult.VERIFIED
        }
        if (!bound) return null
        val served = PrekeyBindingVerifier.owner_fingerprint(owner_key) ?: return null
        runCatching { identity_pins.record_identity_proof(email, bundle.kem_identity_key, served) }
        val pinned = read_pin_state(email) { identity_pins.owner_key_pin(pin_email) }?.takeIf { it.isNotBlank() }
        return when {
            pinned == null ->
                if (identity_pin != null && identity_pin != identity_pins.fingerprint_of(bundle.kem_identity_key)) {
                    null
                } else {
                    OwnerCheck(OwnerPinStatus.FIRST, served)
                }
            pinned.equals(served, ignoreCase = true) -> OwnerCheck(OwnerPinStatus.OK, served)
            else -> {
                runCatching { identity_pins.flag_owner_key_change(pin_email, served, now_ms()) }
                OwnerCheck(OwnerPinStatus.CHANGED, served)
            }
        }
    }

    private inline fun <T> read_pin_state(email: String, read: () -> T): T = try {
        read()
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        throw RecipientLookupUnavailableException(email, t)
    }

    private suspend fun classify_scoped(
        username: String,
        conversation_id: String,
        email: String,
        bundle: PrekeyBundleResponse,
        session_identity: String?,
        pin_email: String,
    ): Classification {
        val pinned = read_pin_state(email) { identity_pins.pinned_fingerprint(conversation_id) }
        val rooted = read_pin_state(email) { identity_pins.is_address_rooted(conversation_id) }
        val verification = AddressIdentity.verify_entry(
            email,
            bundle.kem_identity_key,
            bundle.signed_prekey,
            bundle.signed_prekey_signature,
            bundle.pq_kem_public_key,
        )
        if (!verification.valid) {
            return if (rooted) Classification.Trusted(DirectoryTrust.INVALID) else Classification.Fallback
        }
        val owner = verify_entry_owner(username, email, bundle, pinned?.takeIf { it.isNotBlank() }, pin_email)
        val owner_pin = owner?.status
        val bound = owner_pin == OwnerPinStatus.OK || owner_pin == OwnerPinStatus.FIRST
        val trusted = { trust: DirectoryTrust ->
            if (bound) {
                Classification.Trusted(trust, owner_pin, owner?.fingerprint)
            } else {
                Classification.Trusted(trust)
            }
        }
        if (pinned == null) {
            if (!session_identity.isNullOrBlank()) {
                return if (session_identity == bundle.kem_identity_key) {
                    trusted(DirectoryTrust.ENTRY)
                } else {
                    Classification.Fallback
                }
            }
            return if (bound) trusted(DirectoryTrust.ENTRY) else Classification.Fallback
        }
        if (owner_pin == OwnerPinStatus.CHANGED) return Classification.Trusted(DirectoryTrust.REPLACED)
        if (pinned == identity_pins.fingerprint_of(bundle.kem_identity_key)) {
            return trusted(DirectoryTrust.ENTRY)
        }
        if (verification.endorsers.any { identity_pins.fingerprint_of(it) == pinned }) {
            val accepted = owner ?: verify_entry_owner(
                username,
                email,
                bundle,
                identity_pins.fingerprint_of(bundle.kem_identity_key),
                pin_email,
            )
            val accepted_bound = accepted?.status == OwnerPinStatus.OK || accepted?.status == OwnerPinStatus.FIRST
            return if (accepted_bound) {
                Classification.Trusted(DirectoryTrust.ENDORSED, accepted?.status, accepted?.fingerprint)
            } else {
                Classification.Trusted(DirectoryTrust.ENDORSED)
            }
        }
        if (HandshakeFloor.accepts_replacement_entry(HandshakeFloorSwitch.enforced, owner_pin)) {
            return trusted(DirectoryTrust.ENTRY)
        }
        return if (rooted) Classification.Trusted(DirectoryTrust.REPLACED) else Classification.Fallback
    }

    suspend fun resolve_recipient_bundle(
        username: String,
        email: String,
        conversation_id: String,
        session_identity: String? = null,
        pin_email: String = email,
        hold: Boolean = false,
    ): ResolvedRecipientBundle? {
        val account_bundle: suspend () -> PrekeyBundleResponse? = {
            held_fetch("account", username, email, hold) { ratchet_api.fetch_prekey_bundle(username, email) }
        }
        val normalized = AddressIdentity.normalize(email)
        if (normalized.isEmpty()) {
            val account = account_bundle() ?: return null
            return ResolvedRecipientBundle(account, scoped = false, trust = DirectoryTrust.ACCOUNT)
        }
        val first = held_fetch("address", username, email, hold) { ratchet_api.fetch_address_prekey_bundle(username, email) }
            ?: account_bundle()
            ?: return null
        if (first.address_scoped != true) {
            val rooted = read_pin_state(email) { identity_pins.is_address_rooted(conversation_id) }
            return ResolvedRecipientBundle(
                first,
                scoped = false,
                trust = if (rooted) DirectoryTrust.DOWNGRADED else DirectoryTrust.ACCOUNT,
            )
        }
        return when (val classification = classify_scoped(username, conversation_id, normalized, first, session_identity, pin_email)) {
            is Classification.Trusted -> ResolvedRecipientBundle(
                first,
                scoped = true,
                trust = classification.trust,
                owner_pin = classification.owner_pin,
                owner_fingerprint = classification.owner_fingerprint,
            )
            Classification.Fallback -> {
                val account = account_bundle() ?: return null
                if (account.address_scoped == true) return null
                ResolvedRecipientBundle(account, scoped = false, trust = DirectoryTrust.ACCOUNT)
            }
        }
    }

    suspend fun is_sender_entry_endorsed(
        username: String,
        sender_email: String,
        sender_identity_key: String,
        known_fingerprints: List<String>,
    ): Boolean {
        if (sender_identity_key.isBlank() || known_fingerprints.isEmpty()) return false
        val entry = try {
            ratchet_api.fetch_address_prekey_bundle(username, sender_email)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        } ?: return false
        if (entry.address_scoped != true || entry.kem_identity_key != sender_identity_key) return false
        val verification = AddressIdentity.verify_entry(
            AddressIdentity.normalize(sender_email),
            entry.kem_identity_key,
            entry.signed_prekey,
            entry.signed_prekey_signature,
            entry.pq_kem_public_key,
        )
        if (!verification.valid) return false
        return verification.endorsers.any { identity_pins.fingerprint_of(it) in known_fingerprints }
    }

    suspend fun sender_owner_sibling(
        username: String,
        sender_email: String,
        sender_identity_key: String,
    ): Boolean {
        if (sender_identity_key.isBlank()) return false
        val keys = owner_keys ?: return false
        val form = AddressIdentity.normalize(sender_email)
        if (form.isBlank()) return false
        val entry = try {
            ratchet_api.fetch_address_prekey_bundle(username, sender_email)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        } ?: return false
        if (entry.address_scoped != true || entry.kem_identity_key != sender_identity_key) return false
        val verification = AddressIdentity.verify_entry(
            form,
            entry.kem_identity_key,
            entry.signed_prekey,
            entry.signed_prekey_signature,
            entry.pq_kem_public_key,
        )
        if (!verification.valid) return false
        val signature = entry.owner_signature?.takeIf { it.isNotBlank() } ?: return false
        return try {
            val owner_key = keys.account_public_key(username, sender_email) ?: return false
            val served = PrekeyBindingVerifier.owner_fingerprint(owner_key) ?: return false
            if (!identity_pins.owner_key_authorizes_siblings(sender_email, served)) return false
            val bound = PrekeyBindingVerifier.verify_text(
                signature,
                owner_key,
                AddressIdentity.owner_binding_text(
                    form,
                    entry.kem_identity_key,
                    entry.signed_prekey,
                    entry.pq_kem_public_key,
                ),
            ) == PrekeyBindingResult.VERIFIED
            if (bound) runCatching { identity_pins.record_identity_proof(sender_email, sender_identity_key, served) }
            bound
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private const val MAX_SEND_SAVES = 3
        private const val SAVE_RETRY_MS = 2_000L
        private const val SEND_SAVE_WINDOW_MS = 25_000L
        private const val UNREACHABLE_HOLD_MS = 30_000L
        const val ADDRESS_IDENTITY_VERSION: Int = 1
        const val INACTIVE_RETRY_MS: Long = 10L * 60 * 1000
        const val ACTIVE_REFRESH_MS: Long = 6L * 60 * 60 * 1000
        const val REJECTED_HOLD_MS: Long = 6L * 60 * 60 * 1000
        const val HELD_BUNDLE_MS: Long = 10L * 60 * 1000
        const val SIGNATURE_WAIT_KEPT_MS: Long = 7L * 24 * 60 * 60 * 1000
        private val SIGNATURE_RETRY_MS = listOf(1L, 5L, 30L, 120L).map { it * 60 * 1000 }
    }
}

