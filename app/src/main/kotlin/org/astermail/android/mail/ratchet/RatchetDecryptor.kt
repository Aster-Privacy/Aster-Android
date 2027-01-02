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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLane
import org.astermail.android.crypto.ratchet.RecoveryLaneKeyed
import org.astermail.android.mail.strip_body_framing
import org.astermail.android.storage.SessionKeyStore

const val RATCHET_UNDECRYPTABLE_SENTINEL = "\u0000ASTER_RATCHET_UNDECRYPTABLE\u0000"

private const val VAULT_REFRESH_COOLDOWN_MS = 5L * 60L * 1000L
private const val FORCED_RECOVERY_WINDOW_MS = 30L * 1000L
private const val PQ_SECRET_MISS_TTL_MS = 10L * 60L * 1000L
private const val MAX_ALIAS_RECIPIENT_ATTEMPTS = 8
private const val UNREADABLE_USE_RECORD_RETRIES = 3

private class UnreadableUseRecord(val record: String) : Exception()

@Singleton
class RatchetDecryptor @Inject constructor(
    private val state_store: RatchetStateStore,
    private val session_key_store: SessionKeyStore,
    private val ratchet_api: RatchetApi,
    private val syncer: RatchetStateSyncer,
    private val conversation_locks: ConversationLocks,
    private val auth_repository: dagger.Lazy<org.astermail.android.auth.AuthRepository>,
    private val identity_pins: RatchetIdentityPinStore,
    private val plaintext_cache: RatchetPlaintextCache,
    private val escrow: MessageEscrow,
    private val address_directory: AddressIdentityDirectory,
    private val keys_api: KeysApi,
    private val lane_replay_vault: LaneReplayVault,
    private val lane_key_store: RecoveryLaneKeyStore = RecoveryLaneKeyStore(ratchet_api),
    private val token_store: org.astermail.android.storage.TokenStore? = null,
) {

    private val owner_source = PublishOwnerSource(session_key_store, token_store)

    internal val reseal_api: RatchetApi by lazy {
        OwnerBoundRatchetApi(ratchet_api, owner_source, password_hash = { auth_repository.get().stored_password_hash_b64() })
    }

    private data class ReceiverKeySet(
        val identity_jwk: String,
        val identity_public_b64: String,
        val signed_prekey_jwk: String,
        val signed_prekey_public_b64: String,
        val pq_identity_secret: String? = null,
        val account_keys: Boolean = true,
    )

    private data class BootstrapOpening(
        val state: RatchetState,
        val plaintext: String,
        val account_keys: Boolean,
    )

    @Volatile
    private var last_vault_refresh_at = 0L

    @Volatile
    private var forced_recovery_until = 0L

    private val pq_secret_missed_at = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private val unreadable_use_record_refusals = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private val ec_one_time_prekeys by lazy {
        EcOneTimePrekeyStore(
            storage = SessionEcOneTimeSecretStorage(session_key_store),
            ratchet_api = reseal_api,
            sync_key_candidates = { state_store.state_encryption_key_candidates() },
            prekey_seal = { PrekeySeal.from_store(session_key_store) },
        )
    }

    private val escrow_upgrade_attempted = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val authentication_failed_ids = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val unbound_sweep_done = java.util.concurrent.atomic.AtomicBoolean(false)

    private val background = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )

    fun begin_forced_recovery() {
        forced_recovery_until = System.currentTimeMillis() + FORCED_RECOVERY_WINDOW_MS
        last_vault_refresh_at = 0L
        pq_secret_missed_at.clear()
        ec_one_time_prekeys.clear_missing()
        syncer.clear_missing_state_cache()
    }

    private fun forced_recovery_active(): Boolean = System.currentTimeMillis() < forced_recovery_until

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun looks_like_ratchet_envelope(body: String): Boolean {
        val trimmed = strip_body_framing(body)
        if (!trimmed.startsWith("{")) return false
        return trimmed.contains("\"double_ratchet_v1\"") || trimmed.contains("\"double_ratchet_v2\"")
    }

    suspend fun try_decrypt(
        body: String,
        our_addresses: List<String>,
        sender_email: String,
        message_id: String? = null,
        received_at_us: Long? = null,
    ): String = withContext(capture_saved_copy_owner(owner_source)) {
        open_envelope(body, our_addresses, sender_email, message_id, received_at_us)
    }

    private suspend fun open_envelope(
        body: String,
        our_addresses: List<String>,
        sender_email: String,
        message_id: String?,
        received_at_us: Long?,
    ): String {
        if (!looks_like_ratchet_envelope(body)) return body
        if (!message_id.isNullOrBlank()) authentication_failed_ids.remove(message_id)
        val envelope = parse_envelope(body)
        if (envelope == null || has_case_duplicate_recipients(envelope)) {
            return RATCHET_UNDECRYPTABLE_SENTINEL
        }
        val sender_checks = HashMap<RatchetRecipientData, ByteArray?>()
        for ((_, recipient) in attempted_entries(envelope, our_addresses, sender_email)) {
            if (!claims_account_bound(recipient) || !is_bootstrap_entry(recipient) || sender_checks.containsKey(recipient)) {
                continue
            }
            val fingerprint = account_sender_fingerprint(sender_email, recipient)
                ?: return RATCHET_UNDECRYPTABLE_SENTINEL
            sender_checks[recipient] = fingerprint
        }
        sweep_account_unbound_openings()
        if (!session_key_store.has_ratchet_keys()) {
            refresh_vault_keys()
            if (!session_key_store.has_ratchet_keys()) {
                return open_from_escrow(envelope, our_addresses, sender_email, message_id, received_at_us)
                    ?: RATCHET_UNDECRYPTABLE_SENTINEL
            }
        }
        val result = try {
            decrypt(envelope, our_addresses, sender_email, message_id, received_at_us, sender_checks)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: ReplayedOpeningException) {
            return RATCHET_UNDECRYPTABLE_SENTINEL
        } catch (_: SenderIdentityUnverifiedException) {
            return RATCHET_UNDECRYPTABLE_SENTINEL
        } catch (_: AmbiguousRatchetMessageException) {
            return RATCHET_UNDECRYPTABLE_SENTINEL
        } catch (t: Throwable) {
            if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.e("AsterRatchet", "decrypt threw")
            if (org.astermail.android.mail.is_transient_decrypt_error(t)) {
                org.astermail.android.api.network.TransientFailureSignal.note()
            } else if (!message_id.isNullOrBlank() && org.astermail.android.mail.is_authentication_failure(t)) {
                authentication_failed_ids.add(message_id)
            }
            null
        }
        if (result != null) return result
        return open_from_escrow(envelope, our_addresses, sender_email, message_id, received_at_us)
            ?: RATCHET_UNDECRYPTABLE_SENTINEL
    }

    suspend fun forget_server_copies(message_ids: Collection<String>, still_current: () -> Boolean): Boolean =
        escrow.forget(message_ids, still_current)

    fun take_authentication_failure(message_id: String): Boolean = authentication_failed_ids.remove(message_id)

    private suspend fun open_from_escrow(
        envelope: RatchetEnvelope,
        our_addresses: List<String>,
        sender_email: String,
        message_id: String?,
        received_at_us: Long?,
    ): String? {
        if (message_id.isNullOrBlank()) return null
        val candidates = escrow_candidates(envelope, our_addresses, sender_email)
        if (any_sender_refused(sender_email, candidates)) return null
        for ((address, recipient) in candidates) {
            val conversation_id = X3dh.derive_conversation_id(address, sender_email)
            val escrowed = fetch_escrow(message_id, recipient, sender_email, conversation_id) ?: continue
            cache_escrowed(
                message_id,
                recipient,
                escrowed,
                sender_email,
                PlaintextBinding(sender_email, conversation_id),
                received_at_us,
                sender_unauthenticated = !escrowed.verified,
                delivery_identity = delivery_identity(envelope, sender_email, our_addresses),
            )
            return escrowed.plaintext
        }
        return null
    }

    private fun delivery_identity(envelope: RatchetEnvelope, sender_email: String, our_addresses: List<String>): String? {
        val claimed = envelope.sender_identity_key
        if (!is_own_identity_key(claimed, our_addresses + sender_email)) return claimed
        val sender = sender_email.trim().lowercase(java.util.Locale.ROOT)
        val own_sender = sender.isNotEmpty() && our_addresses.any { it.trim().lowercase(java.util.Locale.ROOT) == sender }
        return if (own_sender) null else ""
    }

    private suspend fun any_sender_refused(
        sender_email: String,
        candidates: List<Pair<String, RatchetRecipientData>>,
    ): Boolean = candidates.any { (_, recipient) -> account_bound_sender_refused(sender_email, recipient) }

    private suspend fun undecided_opening(sender_email: String, message_id: String?): Boolean {
        if (message_id.isNullOrBlank()) return false
        if (plaintext_cache.is_undecided(message_id)) return true
        return identity_pins.bootstrap_pending(sender_email, message_id)
    }

    private suspend fun cache_escrowed(
        message_id: String?,
        recipient: RatchetRecipientData,
        escrowed: EscrowedPlaintext,
        sender_email: String,
        binding: PlaintextBinding,
        received_at_us: Long?,
        sender_unauthenticated: Boolean = false,
        delivery_identity: String? = null,
    ) {
        val uncommitted = RatchetKeyCommitment.is_missing_when_required(recipient)
        val replayed = delivery_identity != null &&
            judge_delivery(recipient, message_id, sender_email, binding.conversation_id, record = true).let {
                it == DeliveryVerdict.REPEAT || it == DeliveryVerdict.FAILED
            }
        if (undecided_opening(sender_email, message_id)) {
            cache_plaintext(
                message_id,
                escrowed.plaintext,
                sender_unauthenticated = true,
                unconfirmed_sender = true,
                binding = binding,
                downgraded = escrowed.flagged,
                floor_pending = false,
                held = false,
                opening_key = null,
                key_held = false,
            )
            if (!message_id.isNullOrBlank()) runCatching { plaintext_cache.mark_undecided(message_id) }
            return
        }
        val judged = !escrowed.account_bound
        val initial_floor = if (judged) {
            account_bound_floor_verdict(sender_email, received_at_us)
        } else {
            AccountBoundFloorVerdict.CLEAN
        }
        val noted = if (judged && initial_floor == AccountBoundFloorVerdict.CLEAN) {
            note_account_unbound_opening(
                sender_email,
                message_id,
                received_at_us,
                binding.conversation_id,
                recipient,
            )
        } else {
            UnboundNoteResult.NONE
        }
        val floor = effective_floor(initial_floor, noted)
        val dropped_at_cap = noted == UnboundNoteResult.DROPPED
        cache_plaintext(
            message_id,
            escrowed.plaintext,
            sender_unauthenticated = sender_unauthenticated || replayed,
            unconfirmed_sender = escrowed.unconfirmed_sender || dropped_at_cap || replayed || uncommitted,
            binding = binding,
            downgraded = escrowed.flagged || floor == AccountBoundFloorVerdict.AFTER_FLOOR,
            floor_pending = floor == AccountBoundFloorVerdict.UNKNOWN,
            held = dropped_at_cap || (escrowed.verified && escrowed.unconfirmed_sender && !escrowed.flagged),
        )
        if (dropped_at_cap && !escrowed.unconfirmed_sender) {
            upload_escrow(message_id, recipient, escrowed.plaintext, sender_email, binding.conversation_id, true, false)
        }
    }

    suspend fun settle_cached_sender(
        body: String,
        our_addresses: List<String>,
        sender_email: String,
        message_id: String?,
        received_at_us: Long? = null,
    ) {
        sweep_account_unbound_openings()
        if (message_id.isNullOrBlank()) return
        if (opened_without_required_commitment(body, our_addresses, sender_email)) {
            runCatching { plaintext_cache.mark_unconfirmed(message_id) }
            return
        }
        if (!plaintext_cache.is_sender_unconfirmed(message_id)) return
        if (plaintext_cache.is_sender_unauthenticated(message_id)) return
        if (plaintext_cache.is_downgraded(message_id)) return
        if (plaintext_cache.is_sender_held(message_id)) return
        if (plaintext_cache.is_floor_pending(message_id)) {
            when (account_bound_floor_verdict(sender_email, received_at_us)) {
                AccountBoundFloorVerdict.UNKNOWN -> return
                AccountBoundFloorVerdict.AFTER_FLOOR -> {
                    runCatching { plaintext_cache.mark_downgraded(message_id) }
                    return
                }
                AccountBoundFloorVerdict.CLEAN -> runCatching { plaintext_cache.release_floor_pending(message_id) }
            }
        }
        val envelope = parse_envelope(body) ?: return
        if (has_case_duplicate_recipients(envelope)) return
        val address = our_addresses.firstOrNull { address ->
            envelope.recipients.keys.any { it.equals(address, ignoreCase = true) }
        } ?: our_addresses.firstOrNull() ?: return
        val conversation_id = X3dh.derive_conversation_id(address, sender_email)
        val bound_key = runCatching { session_peer_key(state_store.load(conversation_id)) }.getOrNull() ?: return
        val opened_by = runCatching { plaintext_cache.opening_key(message_id) }.getOrNull() ?: return
        if (opened_by != opening_fingerprint(bound_key)) return
        val continuity = sender_continuity(conversation_id, sender_email, bound_key, session_bound = true, address)
        if (continuity != SenderIdentityContinuity.KNOWN) return
        runCatching { plaintext_cache.confirm_sender(message_id) }
    }

    private fun opened_without_required_commitment(
        body: String,
        our_addresses: List<String>,
        sender_email: String,
    ): Boolean {
        if (!DoubleRatchet.require_key_commitment) return false
        val envelope = parse_envelope(body) ?: return false
        return attempted_entries(envelope, our_addresses, sender_email).any { (_, recipient) ->
            RatchetKeyCommitment.is_missing_when_required(recipient)
        }
    }

    private suspend fun refuses_uncommitted(sender_email: String, identity_keys: List<String>): Boolean {
        val email = trim_lookup_address(sender_email).lowercase(java.util.Locale.ROOT)
        if (!email.contains('@')) return false
        val username = recipient_lookup_username(email).ifEmpty { return false }
        val entries = sender_keys.published_history(username, email) ?: return false
        return identity_keys.any { RatchetKeyCommitment.is_dated_from_requirement(it, entries) }
    }

    fun schedule_escrow_upgrade(
        body: String,
        our_addresses: List<String>,
        sender_email: String,
        message_id: String?,
        received_at_us: Long? = null,
    ) {
        if (message_id.isNullOrBlank()) return
        if (!plaintext_cache.is_sender_unauthenticated(message_id)) return
        if (plaintext_cache.is_undecided(message_id)) return
        if (message_id in escrow_upgrade_attempted) return
        background.launch(capture_saved_copy_owner(owner_source)) {
            runCatching { upgrade_from_escrow(body, our_addresses, sender_email, message_id, received_at_us) }
        }
    }

    suspend fun upgrade_from_escrow(
        body: String,
        our_addresses: List<String>,
        sender_email: String,
        message_id: String?,
        received_at_us: Long? = null,
    ): String? {
        if (message_id.isNullOrBlank()) return null
        if (!plaintext_cache.is_sender_unauthenticated(message_id)) return null
        if (undecided_opening(sender_email, message_id)) return null
        if (!escrow_upgrade_attempted.add(message_id)) return null
        if (!looks_like_ratchet_envelope(body)) return null
        val envelope = parse_envelope(body) ?: return null
        if (has_case_duplicate_recipients(envelope)) return null
        val candidates = escrow_candidates(envelope, our_addresses, sender_email)
        if (any_sender_refused(sender_email, candidates)) return null
        for ((address, recipient) in candidates) {
            val conversation_id = X3dh.derive_conversation_id(address, sender_email)
            val escrowed = fetch_escrow(message_id, recipient, sender_email, conversation_id) ?: continue
            if (!escrowed.verified) continue
            cache_escrowed(
                message_id,
                recipient,
                escrowed,
                sender_email,
                PlaintextBinding(sender_email, conversation_id),
                received_at_us,
                delivery_identity = delivery_identity(envelope, sender_email, our_addresses),
            )
            return escrowed.plaintext
        }
        return null
    }

    private fun attempted_entries(
        envelope: RatchetEnvelope,
        our_addresses: List<String>,
        sender_email: String,
    ): List<Pair<String, RatchetRecipientData>> {
        val owned_lower = our_addresses.map { it.trim().lowercase(java.util.Locale.ROOT) }.filter { it.isNotBlank() }.toSet()
        val owned = envelope.recipients.entries.filter { it.key.trim().lowercase(java.util.Locale.ROOT) in owned_lower }
        if (owned.isNotEmpty()) return owned.map { it.key to it.value }
        return escrow_candidates(envelope, our_addresses, sender_email)
    }

    private fun escrow_candidates(
        envelope: RatchetEnvelope,
        our_addresses: List<String>,
        sender_email: String,
    ): List<Pair<String, RatchetRecipientData>> {
        val owned_lower = our_addresses.map { it.trim().lowercase(java.util.Locale.ROOT) }.filter { it.isNotBlank() }.toSet()
        val sender_lower = sender_email.trim().lowercase(java.util.Locale.ROOT)
        val (owned, others) = envelope.recipients.entries.partition {
            it.key.trim().lowercase(java.util.Locale.ROOT) in owned_lower
        }
        val fallback = others
            .filter { it.key.trim().lowercase(java.util.Locale.ROOT) != sender_lower }
            .take(MAX_ALIAS_RECIPIENT_ATTEMPTS)
        return (owned + fallback).map { it.key to it.value }
    }

    private suspend fun fetch_escrow(
        message_id: String?,
        recipient: RatchetRecipientData,
        sender_email: String,
        conversation_id: String,
    ): EscrowedPlaintext? {
        if (message_id.isNullOrBlank()) return null
        return try {
            escrow.fetch_bound(MessageEscrow.dedupe_key(message_id, recipient.header), sender_email, conversation_id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun upload_escrow(
        message_id: String?,
        recipient: RatchetRecipientData,
        plaintext: String,
        sender_email: String,
        conversation_id: String,
        unconfirmed_sender: Boolean,
        flagged: Boolean,
        account_bound: Boolean = false,
    ) {
        if (message_id.isNullOrBlank()) return
        val owner = currentCoroutineContext()[SavedCopyOwner]
        runCatching {
            escrow.upload_bound_in_background(
                MessageEscrow.dedupe_key(message_id, recipient.header),
                plaintext,
                sender_email,
                conversation_id,
                unconfirmed_sender,
                message_id,
                flagged,
                account_bound,
                owner,
            )
        }
    }

    fun use_lane_stripper(stripper: RecoveryLaneStripper) {
        escrow.lane_stripper = stripper
    }

    private fun has_case_duplicate_recipients(envelope: RatchetEnvelope): Boolean {
        val seen = HashSet<String>()
        return envelope.recipients.keys.any { !seen.add(it.trim().lowercase(java.util.Locale.ROOT)) }
    }

    private fun parse_envelope(body: String): RatchetEnvelope? {
        val payload = strip_body_framing(body).trimEnd()
        return try {
            val parsed = json.parseToJsonElement(payload) as? JsonObject ?: return null
            val type = parsed["type"]?.jsonPrimitive?.content
            if (type != "double_ratchet_v1" && type != "double_ratchet_v2") return null
            json.decodeFromString(RatchetEnvelope.serializer(), payload)
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun decrypt(
        envelope: RatchetEnvelope,
        our_addresses: List<String>,
        sender_email: String,
        message_id: String?,
        received_at_us: Long?,
        sender_checks: Map<RatchetRecipientData, ByteArray?> = emptyMap(),
    ): String? {
        val owned_lower = our_addresses.map { it.trim().lowercase(java.util.Locale.ROOT) }.filter { it.isNotBlank() }.toSet()
        val matched = envelope.recipients.entries.firstOrNull { it.key.trim().lowercase(java.util.Locale.ROOT) in owned_lower }
        if (matched != null) {
            return decrypt_entry(
                envelope,
                matched.key,
                matched.value,
                sender_email,
                message_id,
                received_at_us,
                sender_checks,
                our_addresses,
            )
        }

        val sender_lower = sender_email.trim().lowercase(java.util.Locale.ROOT)
        val fallback = envelope.recipients.entries
            .filter { it.key.trim().lowercase(java.util.Locale.ROOT) !in owned_lower && it.key.trim().lowercase(java.util.Locale.ROOT) != sender_lower }
            .take(MAX_ALIAS_RECIPIENT_ATTEMPTS)

        var replayed: ReplayedOpeningException? = null
        for (entry in fallback) {
            val plaintext = try {
                decrypt_entry(envelope, entry.key, entry.value, sender_email, message_id, received_at_us, sender_checks, our_addresses)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (r: ReplayedOpeningException) {
                replayed = r
                null
            } catch (u: SenderIdentityUnverifiedException) {
                throw u
            } catch (a: AmbiguousRatchetMessageException) {
                throw a
            } catch (_: Throwable) {
                null
            }
            if (plaintext != null) return plaintext
        }
        replayed?.let { throw it }

        return null
    }

    private suspend fun decrypt_entry(
        envelope: RatchetEnvelope,
        matched_address: String,
        recipient: RatchetRecipientData,
        sender_email: String,
        message_id: String?,
        received_at_us: Long?,
        sender_checks: Map<RatchetRecipientData, ByteArray?>,
        our_addresses: List<String> = listOf(matched_address),
    ): String? {
        val conversation_id = X3dh.derive_conversation_id(matched_address, sender_email)
        val binding = PlaintextBinding(sender_email, conversation_id)

        return conversation_locks.with_lock(conversation_id) {
            val is_fresh_bootstrap = recipient.ephemeral_key != null &&
                recipient.header.message_number == 0 &&
                recipient.header.previous_chain_length == 0
            val can_bootstrap = recipient.ephemeral_key != null

            var state = state_store.load(conversation_id)
            val loaded_state = state
            val archived = pending_archived_sessions(conversation_id, loaded_state)
            val state_loaded_locally = state != null
            val locally_committed = state?.key_committed == true
            val loaded_dh_chains = (listOfNotNull(loaded_state) + archived).flatMapTo(HashSet<String>()) { known ->
                listOfNotNull(known.dh_remote_public) +
                    known.skipped_message_keys.map { it.dh_public } +
                    known.consumed_message_keys.map { it.dh_public }
            }
            val established_identity_key = session_peer_key(state)
            val bootstrap_already_accepted = can_bootstrap && runCatching {
                identity_pins.is_replayed_bootstrap(conversation_id, recipient.ephemeral_key.orEmpty())
            }.getOrDefault(false)
            val replayed_bootstrap = is_fresh_bootstrap && state != null && bootstrap_already_accepted
            if (state != null && is_fresh_bootstrap && !replayed_bootstrap) {
                state = null
            }
            val uncommitted = RatchetKeyCommitment.is_missing_when_required(recipient)
            val refused_uncommitted = uncommitted && if (received_at_us != null) {
                received_at_us >= RatchetKeyCommitment.required_from_us
            } else {
                refuses_uncommitted(sender_email, listOfNotNull(envelope.sender_identity_key, established_identity_key))
            }
            var archived_opening = if (state == null && !refused_uncommitted) {
                open_archived(archived, loaded_state, recipient)
            } else {
                null
            }
            var server_chains = emptySet<String>()
            if (state == null && archived_opening == null) {
                val from_server = syncer.fetch_from_server(conversation_id)
                if (from_server != null) {
                    server_chains = received_dh_chains(from_server)
                    state = RatchetStateMerge.pending_copy(from_server, archived)
                }
            }

            var plaintext: String? = null
            var decrypt_error: Throwable? = null
            var chained = false
            var bootstrap_claim: BootstrapClaim? = null

            if (state != null && !refused_uncommitted) {
                try {
                    plaintext = DoubleRatchet.decrypt(state!!, recipient)
                    chained = true
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (e: Throwable) {
                    decrypt_error = e
                }
            }
            if (plaintext == null && archived_opening == null && !refused_uncommitted) {
                archived_opening = open_archived(archived, loaded_state, recipient)
            }
            if (archived_opening != null) {
                state = archived_opening.first
                plaintext = archived_opening.second
                chained = true
                decrypt_error = null
            }

            val forced = forced_recovery_active()
            val may_refresh = state_loaded_locally && !is_fresh_bootstrap && !refused_uncommitted
            if (plaintext == null && (decrypt_error != null || forced) && may_refresh) {
                val refreshed = try {
                    syncer.fetch_from_server(conversation_id)?.let { RatchetStateMerge.pending_copy(it, archived) }
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    null
                }
                if (refreshed != null) {
                    try {
                        plaintext = DoubleRatchet.decrypt(refreshed, recipient)
                        state = refreshed
                        chained = true
                        decrypt_error = null
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e2: Throwable) {
                        decrypt_error = e2
                    }
                }
            }

            var opened_with_account_keys = false
            val claims_account_bound = claims_account_bound(recipient)
            val verified_sender_fingerprint = if (plaintext == null && claims_account_bound) {
                if (sender_checks.containsKey(recipient)) {
                    sender_checks[recipient]
                } else {
                    account_sender_fingerprint(sender_email, recipient)
                }
            } else {
                null
            }
            val unverified_sender = plaintext == null && claims_account_bound && verified_sender_fingerprint == null
            val below_minimum = plaintext == null && can_bootstrap &&
                MinimumHandshake.refuses_opening(recipient.x3dh_v, received_at_us)
            if (plaintext == null && can_bootstrap && !unverified_sender && !below_minimum && !refused_uncommitted) {
                val tried = mutableSetOf<String>()
                val account_binding = verified_sender_fingerprint?.let { account_binding_for(it, matched_address) }
                var recovered = decrypt_with_key_sets(
                    conversation_id,
                    envelope.sender_identity_key,
                    recipient,
                    tried,
                    matched_address,
                    account_binding,
                )
                if (recovered == null) {
                    refresh_vault_keys()
                    recovered = decrypt_with_key_sets(
                        conversation_id,
                        envelope.sender_identity_key,
                        recipient,
                        tried,
                        matched_address,
                        account_binding,
                    )
                }
                if (recovered != null) {
                    val claim_identity = recovered.state.remote_identity_key ?: envelope.sender_identity_key
                    val claim_continuity = sender_continuity(
                        conversation_id,
                        sender_email,
                        claim_identity,
                        session_bound = recovered.state.remote_identity_key != null,
                        matched_address,
                    )
                    val claim = identity_pins.claim_bootstrap(
                        sender_email,
                        envelope.sender_identity_key,
                        recipient,
                        message_id,
                        sender_known = claim_continuity == SenderIdentityContinuity.KNOWN,
                    )
                    if (claim == BootstrapClaim.REPLAYED) throw ReplayedOpeningException()
                    bootstrap_claim = claim
                    state = recovered.state
                    plaintext = recovered.plaintext
                    opened_with_account_keys = recovered.account_keys
                }
            }
            val bootstrapped = bootstrap_claim != null
            val stays_archived = chained && state?.let { opened ->
                opened !== loaded_state &&
                    archived.any { RatchetStateMerge.same_session(it, opened) } &&
                    !RatchetStateMerge.archived_session_supersedes(opened, loaded_state)
            } == true
            var floor_unknown = false
            var opened_by: String? = null
            var replayed_delivery = false
            var delivery_sender: String? = null

            suspend fun settle(
                resolved: String,
                unconfirmed: Boolean,
                saved_state: RatchetState?,
                downgraded: Boolean = false,
                held: Boolean = false,
                key_held: Boolean = false,
                opened_unauthenticated: Boolean = false,
                undecided: Boolean = false,
            ) {
                if (!saved_copy_owner_holds()) throw SessionOwnerChangedException()
                val unauthenticated = opened_unauthenticated || replayed_delivery
                if (bootstrapped && !withContext(NonCancellable) { record_one_time_prekey_use(recipient) }) {
                    withContext(NonCancellable) {
                        consume_pq_prekey(recipient)
                        consume_ec_one_time_prekey(recipient)
                    }
                    throw OneTimePrekeyUseUnrecordedException()
                }
                withContext(NonCancellable) {
                    cache_plaintext(
                        message_id,
                        resolved,
                        sender_unauthenticated = unauthenticated,
                        unconfirmed_sender = unconfirmed,
                        binding = binding,
                        downgraded = downgraded,
                        floor_pending = floor_unknown,
                        held = held,
                        opening_key = if (unauthenticated) null else opened_by,
                        key_held = key_held,
                    )
                    val held_key = opened_by
                    if (unauthenticated && held && key_held && held_key != null && !message_id.isNullOrBlank()) {
                        runCatching { plaintext_cache.record_held_identity(message_id, identity_pins.fingerprint_of(held_key)) }
                    }
                    if (undecided && !message_id.isNullOrBlank()) {
                        runCatching { plaintext_cache.mark_undecided(message_id) }
                    }
                    if (!unauthenticated) {
                        delivery_sender?.let {
                            judge_delivery(recipient, message_id, sender_email, conversation_id, record = true, proven_sender = it)
                        }
                    }
                    if (!saved_copy_owner_holds()) throw SessionOwnerChangedException()
                    saved_state?.let {
                        if (stays_archived) state_store.archive(it) else state_store.save_replacing(loaded_state, it)
                    }
                    if (bootstrapped) {
                        consume_pq_prekey(recipient)
                        consume_ec_one_time_prekey(recipient)
                    }
                }
            }

            if (plaintext == null) {
                if (unverified_sender) throw SenderIdentityUnverifiedException()
                val escrowed = fetch_escrow(message_id, recipient, sender_email, conversation_id)
                if (escrowed != null) {
                    cache_escrowed(
                        message_id,
                        recipient,
                        escrowed,
                        sender_email,
                        binding,
                        received_at_us,
                        sender_unauthenticated = !escrowed.verified,
                        delivery_identity = delivery_identity(envelope, sender_email, our_addresses),
                    )
                    return@with_lock escrowed.plaintext
                }
                val copy_below_minimum = can_bootstrap &&
                    MinimumHandshake.refuses_recovery_copy(recipient.header.v, received_at_us)
                if (below_minimum || copy_below_minimum || refused_uncommitted) {
                    decrypt_error?.let { throw it }
                    return@with_lock null
                }
                val recovered = try_recovery_lane(
                    recipient,
                    conversation_id,
                    envelope.sender_identity_key,
                    matched_address,
                )
                if (recovered == null && recipient.recovery != null) {
                    refresh_vault_keys()
                }
                val final_recovery = recovered ?: try_recovery_lane(
                    recipient,
                    conversation_id,
                    envelope.sender_identity_key,
                    matched_address,
                )
                if (final_recovery != null) {
                    val lane_undecided = undecided_opening(sender_email, message_id)
                    val lane_standing = sender_key_standing(sender_email, envelope.sender_identity_key, received_at_us)
                    val continuity = demote_retired(
                        sender_continuity(
                            conversation_id,
                            sender_email,
                            envelope.sender_identity_key,
                            session_bound = false,
                            matched_address,
                        ),
                        lane_standing,
                    )
                    val lane_unconfirmed = continuity == SenderIdentityContinuity.KNOWN &&
                        !SenderKeyRetirement.confirms(lane_standing) &&
                        !(final_recovery.binding != RecoveryLaneBinding.NONE &&
                            is_own_identity_key(envelope.sender_identity_key, listOf(sender_email, matched_address)))
                    val missing_commitment = recipient.kc == null && (locally_committed || state?.key_committed == true)
                    val lane_continuity = if (lane_unconfirmed || lane_undecided || missing_commitment) {
                        SenderIdentityContinuity.NEW
                    } else {
                        continuity
                    }
                    if (continuity == SenderIdentityContinuity.CHANGED) {
                        flag_sender_rotation(conversation_id, sender_email, envelope.sender_identity_key)
                    }
                    val verdict = recovery_lane_verdict(
                        final_recovery,
                        lane_continuity,
                        conversation_id,
                        sender_email,
                        lane_message_identity(message_id, recipient.header),
                    )
                    if (verdict == RecoveryLaneVerdict.REFUSED) return@with_lock null
                    val lane_initial_floor = if (final_recovery.account_keys) {
                        account_bound_floor_verdict(sender_email, received_at_us)
                    } else {
                        AccountBoundFloorVerdict.CLEAN
                    }
                    val lane_noted = if (final_recovery.account_keys && lane_initial_floor == AccountBoundFloorVerdict.CLEAN) {
                        note_account_unbound_opening(
                            sender_email,
                            message_id,
                            received_at_us,
                            conversation_id,
                            recipient,
                        )
                    } else {
                        UnboundNoteResult.NONE
                    }
                    val lane_floor = effective_floor(lane_initial_floor, lane_noted)
                    val lane_dropped_at_cap = lane_noted == UnboundNoteResult.DROPPED
                    val lane_sender = delivery_identity(envelope, sender_email, our_addresses)
                    val lane_trusted = !lane_undecided && verdict == RecoveryLaneVerdict.CONFIRMED
                    val lane_names_position = lane_trusted && final_recovery.binding == RecoveryLaneBinding.TRANSCRIPT
                    val lane_replayed = lane_sender != null &&
                        judge_delivery(
                            recipient,
                            message_id,
                            sender_email,
                            conversation_id,
                            record = lane_names_position,
                            proven_sender = envelope.sender_identity_key.takeIf { lane_names_position },
                            claims_key = false,
                        ).let {
                            it == DeliveryVerdict.REPEAT || it == DeliveryVerdict.FAILED
                        }
                    cache_plaintext(
                        message_id,
                        final_recovery.plaintext,
                        sender_unauthenticated = lane_replayed || !lane_trusted,
                        unconfirmed_sender = uncommitted || lane_replayed || lane_undecided ||
                            lane_floor == AccountBoundFloorVerdict.UNKNOWN || lane_dropped_at_cap,
                        binding = binding,
                        downgraded = lane_floor == AccountBoundFloorVerdict.AFTER_FLOOR,
                        floor_pending = lane_floor == AccountBoundFloorVerdict.UNKNOWN,
                        held = lane_dropped_at_cap,
                        opening_key = envelope.sender_identity_key,
                    )
                    if (lane_undecided && !message_id.isNullOrBlank()) {
                        runCatching { plaintext_cache.mark_undecided(message_id) }
                    }
                    return@with_lock final_recovery.plaintext
                }
                decrypt_error?.let { throw it }
                return@with_lock null
            }

            val final_state = state ?: return@with_lock null
            val resolved = plaintext ?: return@with_lock null
            val session_key = session_peer_key(final_state)
            val identity_key = session_key ?: envelope.sender_identity_key
            opened_by = session_key
            val stored_continuity = sender_continuity(
                conversation_id,
                sender_email,
                identity_key,
                session_bound = session_key != null,
                matched_address,
                adopt_rotation = session_key != null && !stays_archived,
            )
            val standing = if (stored_continuity != SenderIdentityContinuity.KNOWN || bootstrapped) {
                sender_key_standing(sender_email, identity_key, received_at_us)
            } else {
                null
            }
            val retired_sender_key = SenderKeyRetirement.is_retired(standing)
            val judged_continuity = demote_retired(stored_continuity, standing)
            val continuity = if (session_key == null && judged_continuity == SenderIdentityContinuity.KNOWN) {
                SenderIdentityContinuity.NEW
            } else {
                judged_continuity
            }
            val history_retired = is_history_retired(conversation_id, sender_email, identity_key)
            delivery_sender = identity_key.takeUnless { is_own_identity_key(it, listOf(sender_email, matched_address)) }
            replayed_delivery = delivery_sender?.let {
                val verdict =
                    judge_delivery(recipient, message_id, sender_email, conversation_id, record = false, proven_sender = it)
                if (verdict == DeliveryVerdict.REPEAT) {
                    judge_delivery(recipient, message_id, sender_email, conversation_id, record = true, proven_sender = it)
                }
                verdict == DeliveryVerdict.REPEAT || verdict == DeliveryVerdict.FAILED
            } ?: false
            val lane_repeat = withContext(NonCancellable) {
                seed_lane_replay(
                    sender_email,
                    conversation_id,
                    message_id,
                    recipient,
                    vouched = continuity == SenderIdentityContinuity.KNOWN && bootstrap_claim != BootstrapClaim.UNKNOWN,
                )
            } || replayed_delivery
            val bootstrap_unconfirmed = bootstrapped &&
                continuity == SenderIdentityContinuity.KNOWN &&
                !SenderKeyRetirement.confirms(standing) &&
                !(session_key != null && is_own_identity_key(identity_key, listOf(sender_email, matched_address)))
            val directory_confirmed = session_key != null &&
                !history_retired &&
                continuity != SenderIdentityContinuity.KNOWN &&
                SenderKeyRetirement.confirms(standing)
            if (bootstrapped) {
                final_state.account_unbound = final_state.session_binding == null && opened_with_account_keys
            }
            val account_bound_opening = bootstrapped && final_state.session_binding != null && opened_with_account_keys
            val trusted_bound_opening = account_bound_opening &&
                !lane_repeat &&
                !retired_sender_key &&
                !bootstrap_unconfirmed &&
                SenderKeyRetirement.confirms(standing) &&
                (continuity == SenderIdentityContinuity.KNOWN ||
                    (continuity == SenderIdentityContinuity.NEW && directory_confirmed))
            if (trusted_bound_opening) {
                record_account_bound(sender_email, recipient, received_at_us)
                recipient.ifp?.let { owner ->
                    withContext(NonCancellable) {
                        identity_pins.record_owner_evidence(sender_email, identity_key, owner)
                    }
                }
            }
            val initial_floor = if (!account_bound_opening && final_state.account_unbound) {
                account_bound_floor_verdict(sender_email, received_at_us)
            } else {
                AccountBoundFloorVerdict.CLEAN
            }
            val noted = if (final_state.account_unbound && initial_floor == AccountBoundFloorVerdict.CLEAN) {
                note_account_unbound_opening(
                    sender_email,
                    message_id,
                    received_at_us,
                    conversation_id,
                    recipient,
                    bootstrapped,
                )
            } else {
                UnboundNoteResult.NONE
            }
            val floor_verdict = effective_floor(initial_floor, noted)
            val downgraded_from_account_bound = floor_verdict == AccountBoundFloorVerdict.AFTER_FLOOR
            floor_unknown = floor_verdict == AccountBoundFloorVerdict.UNKNOWN
            val dropped_at_cap = noted == UnboundNoteResult.DROPPED
            val trusted_sighting = floor_verdict == AccountBoundFloorVerdict.CLEAN && !bootstrap_unconfirmed && !lane_repeat && (
                continuity == SenderIdentityContinuity.KNOWN ||
                    (continuity == SenderIdentityContinuity.NEW && directory_confirmed)
                )
            val unconfirmed_sender = uncommitted ||
                continuity != SenderIdentityContinuity.KNOWN ||
                lane_repeat ||
                floor_verdict != AccountBoundFloorVerdict.CLEAN ||
                bootstrap_unconfirmed ||
                dropped_at_cap ||
                history_retired
            val sender_held = retired_sender_key ||
                history_retired ||
                bootstrap_unconfirmed ||
                dropped_at_cap ||
                continuity == SenderIdentityContinuity.CHANGED ||
                (continuity != SenderIdentityContinuity.KNOWN && !directory_confirmed)
            val key_change_held = !dropped_at_cap && !bootstrap_unconfirmed && !retired_sender_key
            if (!chained && history_retired) {
                flag_sender_rotation(conversation_id, sender_email, identity_key)
                settle(resolved, true, null, downgraded_from_account_bound, held = true, key_held = key_change_held)
                return@with_lock resolved
            }
            if (bootstrap_claim == BootstrapClaim.UNKNOWN) {
                if (continuity == SenderIdentityContinuity.CHANGED) {
                    flag_sender_rotation(conversation_id, sender_email, identity_key)
                }
                settle(
                    resolved,
                    true,
                    null,
                    downgraded_from_account_bound,
                    sender_held,
                    key_held = key_change_held && (
                        history_retired ||
                            continuity == SenderIdentityContinuity.CHANGED ||
                            (continuity != SenderIdentityContinuity.KNOWN && !directory_confirmed)
                        ),
                    opened_unauthenticated = true,
                    undecided = true,
                )
                return@with_lock resolved
            }
            if (!chained && state_loaded_locally &&
                (bootstrap_claim != BootstrapClaim.FIRST || LaneReplay.holds_point(loaded_dh_chains, recipient.header.dh_public))
            ) {
                settle(
                    resolved,
                    unconfirmed_sender,
                    null,
                    downgraded_from_account_bound,
                    sender_held,
                    key_held = key_change_held && (
                        history_retired ||
                            continuity == SenderIdentityContinuity.CHANGED ||
                            (continuity != SenderIdentityContinuity.KNOWN && !directory_confirmed)
                        ),
                )
                return@with_lock resolved
            }
            if (!chained && state_loaded_locally &&
                !bootstrap_may_replace_session(
                    conversation_id,
                    sender_email,
                    established_identity_key,
                    identity_key,
                    continuity,
                    directory_confirmed,
                )
            ) {
                flag_sender_rotation(conversation_id, sender_email, identity_key)
                settle(resolved, true, null, downgraded_from_account_bound, held = true, key_held = key_change_held)
                return@with_lock resolved
            }
            val sighting = if (chained) IdentitySighting.CHAINED else IdentitySighting.BOOTSTRAP
            if (trusted_sighting &&
                RatchetIdentityPinRules.records_identity(sighting, bootstrap_already_accepted)
            ) {
                record_identity_pin(conversation_id, sender_email, identity_key)
            }
            if (is_fresh_bootstrap || sighting == IdentitySighting.BOOTSTRAP) {
                runCatching {
                    identity_pins.record_bootstrap(conversation_id, recipient.ephemeral_key.orEmpty())
                }
            }
            if (recipient.pq_ciphertext != null || recipient.recovery?.kem_ct != null) {
                runCatching { identity_pins.record_post_quantum(conversation_id) }
            }
            if (bootstrapped) {
                recipient.x3dh_v?.let { version ->
                    runCatching { identity_pins.record_x3dh_version(conversation_id, version) }
                }
            }

            if (!stays_archived) {
                if (continuity == SenderIdentityContinuity.CHANGED) {
                    flag_sender_rotation(conversation_id, sender_email, identity_key)
                } else if (trusted_sighting) {
                    remember_sender_identity(sender_email, identity_key)
                }
            }
            val held_on_server = bootstrapped && !state_loaded_locally &&
                LaneReplay.holds_point(server_chains, recipient.header.dh_public)
            settle(
                resolved,
                unconfirmed_sender,
                final_state.takeUnless { held_on_server },
                downgraded_from_account_bound,
                sender_held,
            )
            upload_escrow(
                message_id,
                recipient,
                resolved,
                sender_email,
                conversation_id,
                unconfirmed_sender,
                downgraded_from_account_bound,
                MessageEscrow.writes_bound_bit(
                    session_bound = final_state.session_binding != null,
                    unconfirmed_sender = unconfirmed_sender,
                    downgraded = downgraded_from_account_bound,
                    standing = standing,
                    continuity = continuity,
                ),
            )
            if (!stays_archived && !held_on_server) syncer.sync(conversation_id, final_state)
            resolved
        }
    }

    private fun received_dh_chains(state: RatchetState): Set<String> =
        (
            listOfNotNull(state.dh_remote_public) +
                state.received_chains.orEmpty().map { it.dh_public } +
                state.skipped_message_keys.map { it.dh_public } +
                state.consumed_message_keys.map { it.dh_public }
            ).toHashSet()

    private suspend fun pending_archived_sessions(
        conversation_id: String,
        active: RatchetState?,
    ): List<RatchetState> {
        val archived = state_store.load_archived(conversation_id)
        return archived.map { entry ->
            RatchetStateMerge.pending_copy(entry, listOfNotNull(active) + archived.filterNot { it === entry })
        }
    }

    private fun open_archived(
        archived: List<RatchetState>,
        active: RatchetState?,
        recipient: RatchetRecipientData,
    ): Pair<RatchetState, String>? {
        val header = recipient.header
        val held_by_active = active?.skipped_message_keys.orEmpty().any {
            it.dh_public == header.dh_public && it.message_number == header.message_number
        }
        if (held_by_active) return null
        for (session in archived) {
            try {
                return session to DoubleRatchet.decrypt(session, recipient)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                continue
            }
        }
        return null
    }

    private suspend fun judge_delivery(
        recipient: RatchetRecipientData,
        message_id: String?,
        sender_email: String,
        conversation_id: String,
        record: Boolean,
        proven_sender: String? = null,
        claims_key: Boolean = true,
    ): DeliveryVerdict? {
        if (message_id.isNullOrBlank()) return null
        val key = DeliveryLog.key(recipient.nonce, recipient.ciphertext) ?: return null
        val pinned = runCatching { identity_pins.pinned_fingerprint(conversation_id) }.getOrNull()
        return withContext(NonCancellable) {
            identity_pins.judge_delivery(
                key,
                DeliveryLog.item(message_id),
                DeliveryLog.group_tag(pinned, sender_email),
                System.currentTimeMillis() / 1000,
                record,
                proven_sender?.let {
                    DeliveryLog.position(it, recipient.header.dh_public, recipient.header.message_number, recipient.nonce)
                },
                claims_key,
            )
        }
    }

    private suspend fun seed_lane_replay(
        sender_email: String,
        conversation_id: String,
        message_id: String?,
        recipient: RatchetRecipientData,
        vouched: Boolean,
    ): Boolean {
        val lane = recipient.recovery ?: return false
        val snonce = lane.snonce?.takeIf { it.isNotBlank() } ?: return false
        val identity = lane_message_identity(message_id, recipient.header).takeIf { it.isNotBlank() } ?: return false
        val sent_at = lane.t?.takeIf { LaneReplay.is_count(it) && it > 0 } ?: System.currentTimeMillis()
        val sender = trim_lookup_address(sender_email).lowercase(java.util.Locale.ROOT)
        return try {
            val owner = lane_replay_vault.owner()
            val vault_record = lane_replay_vault.record_with_legacy_spelling(sender_email)
            if (lane_replay_vault.owner() != owner) return true
            val outcome = identity_pins.seed_lane_nonce(
                sender,
                conversation_id,
                snonce,
                identity,
                sent_at,
                vault_record,
                vouched,
            ) ?: return false
            if (outcome.changed) lane_replay_vault.queue_for_sender(sender_email, outcome.record, owner)
            outcome.seed == LaneSeed.CONFLICT || outcome.seed == LaneSeed.FAILED
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            true
        }
    }

    private fun lane_message_identity(message_id: String?, header: MessageHeader): String =
        if (message_id.isNullOrBlank()) "" else "$message_id:${header.dh_public}:${header.message_number}"

    private suspend fun recovery_lane_verdict(
        recovered: RecoveredLanePlaintext,
        continuity: SenderIdentityContinuity,
        conversation_id: String,
        sender_email: String,
        message_identity: String,
    ): RecoveryLaneVerdict {
        val sender_pin = identity_pins.lane_sender_pin(sender_email)
        val freshness = if (recovered.binding != RecoveryLaneBinding.NONE) {
            claim_lane_freshness(
                sender_email,
                conversation_id,
                recovered,
                message_identity,
                vouched = continuity == SenderIdentityContinuity.KNOWN,
            )
        } else {
            LaneFreshness.UNKNOWN
        }
        val verdict = RecoveryLaneTrust.verdict(recovered.binding, freshness, continuity, sender_pin)
        if (RecoveryLaneTrust.pins(recovered.binding, verdict)) {
            runCatching { identity_pins.pin_lane_sender(sender_email) }
        }
        return verdict
    }

    private suspend fun claim_lane_freshness(
        sender_email: String,
        conversation_id: String,
        recovered: RecoveredLanePlaintext,
        message_identity: String,
        vouched: Boolean,
    ): LaneFreshness {
        val sender = trim_lookup_address(sender_email).lowercase(java.util.Locale.ROOT)
        return try {
            val owner = lane_replay_vault.owner()
            val vault_record = lane_replay_vault.record_with_legacy_spelling(sender_email)
            if (lane_replay_vault.owner() != owner) return LaneFreshness.UNKNOWN
            val claim = identity_pins.claim_lane_nonce(
                sender,
                conversation_id,
                recovered.snonce,
                message_identity,
                recovered.sent_at,
                vault_record,
                vouched,
            ) ?: return LaneFreshness.UNKNOWN
            if (claim.changed) lane_replay_vault.queue_for_sender(sender_email, claim.record, owner)
            claim.freshness
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            LaneFreshness.UNKNOWN
        }
    }

    private suspend fun cache_plaintext(
        message_id: String?,
        plaintext: String,
        sender_unauthenticated: Boolean = false,
        unconfirmed_sender: Boolean = false,
        binding: PlaintextBinding? = null,
        downgraded: Boolean = false,
        floor_pending: Boolean = false,
        held: Boolean = false,
        opening_key: String? = null,
        key_held: Boolean = false,
    ) {
        if (message_id.isNullOrBlank()) return
        if (downgraded) runCatching { plaintext_cache.mark_downgraded(message_id) }
        if (floor_pending && !downgraded) runCatching { plaintext_cache.mark_floor_pending(message_id) }
        if (held) runCatching { plaintext_cache.mark_sender_held(message_id) }
        val unconfirmed = unconfirmed_sender || downgraded || floor_pending || held ||
            runCatching { plaintext_cache.is_downgraded(message_id) }.getOrDefault(true)
        runCatching { plaintext_cache.put(message_id, plaintext, sender_unauthenticated, unconfirmed, binding) }
        runCatching { plaintext_cache.record_opening_key(message_id, binding, opening_fingerprint(opening_key)) }
        if (held && key_held && opening_key != null) {
            runCatching { plaintext_cache.record_held_identity(message_id, identity_pins.fingerprint_of(opening_key)) }
        }
    }

    suspend fun release_acknowledged(changes: List<IdentityChange>) {
        val accepted = changes.filter { it.conversation_id.isNotBlank() && !it.conversation_id.startsWith("owner:") }
        if (accepted.isEmpty()) return
        val held_ids = runCatching { plaintext_cache.held_ids() }.getOrDefault(emptySet())
        if (held_ids.isEmpty()) return
        for (change in accepted) {
            val pinned = runCatching { identity_pins.pinned_fingerprint(change.conversation_id) }.getOrNull()
            if (pinned.isNullOrBlank() || pinned != change.current_fingerprint) continue
            for (message_id in held_ids) {
                if (plaintext_cache.held_identity(message_id) != pinned) continue
                val bound = runCatching { plaintext_cache.get_bound(message_id) }.getOrNull()?.second ?: continue
                if (bound.conversation_id != change.conversation_id) continue
                runCatching { plaintext_cache.release_sender_held(message_id) }
                runCatching { plaintext_cache.confirm_sender(message_id) }
            }
        }
    }

    private fun opening_fingerprint(identity_key: String?): String? {
        val key = identity_key?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun claims_account_bound(recipient: RatchetRecipientData): Boolean =
        (recipient.x3dh_v ?: X3dh.VERSION_LEGACY) >= HandshakeV5.VERSION

    private fun is_bootstrap_entry(recipient: RatchetRecipientData): Boolean =
        recipient.ephemeral_key != null && recipient.header.message_number == 0

    private suspend fun record_account_bound(
        sender_email: String,
        recipient: RatchetRecipientData,
        received_at_us: Long?,
    ) {
        val opening_tag = recipient.ephemeral_key?.takeIf { it.isNotBlank() } ?: return
        val primary = primary_address() ?: return
        val remarked = withContext(NonCancellable) {
            runCatching { identity_pins.record_account_bound_opening(sender_email, primary, opening_tag, received_at_us) }
                .getOrNull()
                .orEmpty()
        }
        settle_account_unbound_openings(sender_email, remarked)
    }

    private suspend fun sweep_account_unbound_openings() {
        if (!unbound_sweep_done.compareAndSet(false, true)) return
        val pending = withContext(NonCancellable) {
            runCatching { identity_pins.account_unbound_openings_past_floor() }.getOrNull()
        }
        if (pending == null) {
            unbound_sweep_done.set(false)
            return
        }
        settle_account_unbound_openings(null, pending)
    }

    private suspend fun settle_account_unbound_openings(
        sender_email: String?,
        remarked: List<RatchetIdentityPinStore.AccountUnboundOpening>,
    ) {
        val settled = remarked.filter { opening ->
            runCatching {
                if (opening.received_at_us == null) {
                    plaintext_cache.mark_floor_pending(opening.message_id)
                } else {
                    plaintext_cache.mark_downgraded(opening.message_id)
                }
            }.isSuccess
        }.map { it.message_id }
        if (settled.isEmpty()) return
        withContext(NonCancellable) {
            runCatching { identity_pins.forget_account_unbound_openings(sender_email, settled) }
        }
    }

    private suspend fun note_account_unbound_opening(
        sender_email: String,
        message_id: String?,
        received_at_us: Long?,
        conversation_id: String,
        recipient: RatchetRecipientData,
        bootstrap: Boolean = is_bootstrap_entry(recipient),
    ): UnboundNoteResult {
        if (message_id.isNullOrBlank()) return UnboundNoteResult.NONE
        val primary = primary_address() ?: return UnboundNoteResult.NONE
        val queue = bootstrap || sender_shows_account_bound(sender_email, primary, conversation_id)
        val escrow_key = MessageEscrow.dedupe_key(message_id, recipient.header)
        val note = withContext(NonCancellable) {
            runCatching {
                identity_pins.note_account_unbound_opening(
                    sender_email,
                    primary,
                    message_id,
                    received_at_us,
                    escrow_key,
                    queue,
                )
            }.getOrNull()
        } ?: return if (queue) UnboundNoteResult.DROPPED else UnboundNoteResult.FLOOR_PENDING
        var dropped_self = false
        note.evicted.forEach { opening ->
            if (opening.message_id == message_id) {
                dropped_self = true
            } else {
                hold_evicted_opening(opening)
            }
        }
        return when {
            dropped_self -> UnboundNoteResult.DROPPED
            note.after_floor -> UnboundNoteResult.AFTER_FLOOR
            note.floor_pending -> UnboundNoteResult.FLOOR_PENDING
            else -> UnboundNoteResult.NONE
        }
    }

    private enum class UnboundNoteResult { NONE, DROPPED, AFTER_FLOOR, FLOOR_PENDING }

    private fun effective_floor(verdict: AccountBoundFloorVerdict, note: UnboundNoteResult): AccountBoundFloorVerdict =
        when (note) {
            UnboundNoteResult.AFTER_FLOOR -> AccountBoundFloorVerdict.AFTER_FLOOR
            UnboundNoteResult.FLOOR_PENDING -> AccountBoundFloorVerdict.UNKNOWN
            else -> verdict
        }

    private suspend fun hold_evicted_opening(opening: RatchetIdentityPinStore.AccountUnboundOpening) {
        runCatching { plaintext_cache.mark_sender_held(opening.message_id) }
        val escrow_key = opening.escrow_key ?: return
        val (plaintext, binding) = runCatching { plaintext_cache.get_bound(opening.message_id) }.getOrNull() ?: return
        val owner = currentCoroutineContext()[SavedCopyOwner]
        runCatching {
            escrow.upload_bound_in_background(
                escrow_key,
                plaintext,
                binding.sender,
                binding.conversation_id,
                true,
                owner = owner,
            )
        }
    }

    private fun sender_shows_account_bound(sender_email: String, primary: String, conversation_id: String): Boolean {
        val version = runCatching { identity_pins.highest_x3dh_version(conversation_id) }.getOrDefault(0)
        if (version >= HandshakeV5.VERSION) return true
        val floor_at = runCatching { identity_pins.account_bound_floor_at(sender_email, primary) }.getOrNull()
        return floor_at == null || floor_at > 0L
    }

    private enum class AccountBoundFloorVerdict { CLEAN, AFTER_FLOOR, UNKNOWN }

    private fun account_bound_floor_verdict(sender_email: String, received_at_us: Long?): AccountBoundFloorVerdict {
        val primary = primary_address() ?: return AccountBoundFloorVerdict.UNKNOWN
        val floor_at = runCatching { identity_pins.account_bound_floor_at(sender_email, primary) }.getOrNull()
            ?: return AccountBoundFloorVerdict.UNKNOWN
        if (floor_at <= 0L) return AccountBoundFloorVerdict.CLEAN
        if (received_at_us == null) return AccountBoundFloorVerdict.UNKNOWN
        return if (received_at_us > floor_at) {
            AccountBoundFloorVerdict.AFTER_FLOOR
        } else {
            AccountBoundFloorVerdict.CLEAN
        }
    }

    private fun primary_address(): String? =
        runCatching { session_key_store.get_user_email() }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun is_primary_entry(address: String?): Boolean {
        val primary = primary_address() ?: return false
        return !address.isNullOrBlank() && AddressIdentity.same_canonical_address(address, primary)
    }

    private suspend fun sender_continuity(
        conversation_id: String,
        sender_email: String,
        sender_identity_key: String,
        session_bound: Boolean,
        own_address: String,
        adopt_rotation: Boolean = true,
    ): SenderIdentityContinuity {
        if (session_bound && is_own_identity_key(sender_identity_key, listOf(sender_email, own_address))) {
            return SenderIdentityContinuity.KNOWN
        }
        val stored = runCatching {
            identity_pins.sender_continuity(conversation_id, sender_email, sender_identity_key)
        }.getOrNull() ?: return SenderIdentityContinuity.CHANGED
        if (stored != SenderIdentityContinuity.CHANGED) return stored
        return if (is_endorsed_address_rotation(conversation_id, sender_email, sender_identity_key, adopt_rotation)) {
            SenderIdentityContinuity.KNOWN
        } else {
            stored
        }
    }

    private fun is_history_retired(conversation_id: String, sender_email: String, identity_key: String): Boolean =
        runCatching { identity_pins.is_retired_identity(conversation_id, sender_email, identity_key) }
            .getOrDefault(true)

    private suspend fun is_endorsed_address_rotation(
        conversation_id: String,
        sender_email: String,
        sender_identity_key: String,
        adopt: Boolean,
    ): Boolean {
        val pinned = try {
            identity_pins.pinned_fingerprint(conversation_id)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            return false
        }
        val username = recipient_lookup_username(sender_email).ifEmpty { return false }
        val sibling = try {
            address_directory.sender_owner_sibling(username, sender_email, sender_identity_key)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            false
        }
        if (sibling && !adopt) return true
        if (sibling) {
            return try {
                identity_pins.adopt_sibling_identity(sender_email, sender_identity_key)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                false
            }
        }
        val basis = try {
            RatchetIdentityPinRules.entry_endorsement_basis(
                pinned_fingerprint = pinned,
                remembered_fingerprints = identity_pins.remembered_sender_fingerprints(sender_email),
                retired_fingerprints = identity_pins.retired_fingerprints(conversation_id, sender_email),
                has_history = identity_pins.has_identity_history(conversation_id, sender_email),
                candidate_fingerprint = identity_pins.fingerprint_of(sender_identity_key),
            )
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            return false
        } ?: return false
        val endorsed = try {
            address_directory.is_sender_entry_endorsed(
                username,
                sender_email,
                sender_identity_key,
                basis.endorsers,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            false
        }
        if (!endorsed || !adopt) return endorsed
        val adopted = runCatching {
            identity_pins.adopt_endorsed_identity(
                conversation_id = conversation_id,
                peer_email = sender_email,
                identity_key_b64 = sender_identity_key,
                observed_at = System.currentTimeMillis(),
            )
        }
        if (adopted.isFailure) return false
        return runCatching {
            identity_pins.pinned_fingerprint(conversation_id) == identity_pins.fingerprint_of(sender_identity_key)
        }.getOrDefault(false)
    }

    private fun is_own_identity_key(sender_identity_key: String, addresses: List<String> = emptyList()): Boolean {
        val candidate = sender_identity_key.trim()
        if (candidate.isEmpty()) return false
        if (address_directory.is_own_address_identity_key(addresses.filter { it.isNotBlank() }, candidate)) return true
        val current = runCatching { session_key_store.get_ratchet_identity_public_b64() }.getOrNull()
        if (current?.trim() == candidate) return true
        val previous_json = runCatching { session_key_store.get_ratchet_previous_keys_json() }.getOrNull()
        if (previous_json.isNullOrBlank()) return false
        return try {
            val entries = org.json.JSONArray(previous_json)
            (0 until entries.length()).any { index ->
                entries.optJSONObject(index)?.optString("ratchet_identity_public", "")?.trim() == candidate
            }
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun bootstrap_may_replace_session(
        conversation_id: String,
        sender_email: String,
        established_identity_key: String?,
        bootstrap_identity_key: String,
        continuity: SenderIdentityContinuity,
        directory_confirmed: Boolean,
    ): Boolean {
        if (established_identity_key != null && established_identity_key == bootstrap_identity_key) return true
        return when (continuity) {
            SenderIdentityContinuity.KNOWN -> true
            SenderIdentityContinuity.NEW -> directory_confirmed
            SenderIdentityContinuity.CHANGED -> directory_confirmed && (
                is_unbound_sender(sender_email) ||
                    sender_binding_vouches_for(conversation_id, sender_email, bootstrap_identity_key)
                )
        }
    }

    private fun is_unbound_sender(sender_email: String): Boolean {
        val owner_pin = try {
            identity_pins.owner_key_pin(sender_email)
        } catch (_: Throwable) {
            return false
        }
        if (!owner_pin.isNullOrBlank()) return false
        return try {
            !identity_pins.is_prekey_binding_verified(sender_email)
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun sender_binding_vouches_for(
        conversation_id: String,
        sender_email: String,
        identity_key: String,
    ): Boolean {
        val email = trim_lookup_address(sender_email).lowercase(java.util.Locale.ROOT)
        if (!email.contains('@') || identity_key.isBlank()) return false
        val username = recipient_lookup_username(email).ifEmpty { return false }
        val saved_owner = try {
            identity_pins.owner_key_pin(sender_email)
        } catch (_: Throwable) {
            return false
        }
        val pinned_owner = saved_owner?.takeIf { it.isNotBlank() }
        val candidates = sender_bundles(username, email, conversation_id).filter { bundle ->
            bundle.kem_identity_key == identity_key &&
                PrekeyBindingVerifier.is_pgp_signature(bundle.signed_prekey_signature)
        }
        if (candidates.isEmpty()) return false
        val owner_key = try {
            keys_api.get_recipient_public_key(username, email).public_key
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (owner_key.isNullOrBlank()) return false
        val served_owner = PrekeyBindingVerifier.owner_fingerprint(owner_key) ?: return false
        return candidates.any { bundle ->
            val result = PrekeyBindingVerifier.verify_binding(
                signature_block = bundle.signed_prekey_signature,
                recipient_public_key_armored = owner_key,
                kem_identity_key_b64 = bundle.kem_identity_key,
                signed_prekey_b64 = bundle.signed_prekey,
                pq_identity_key_b64 = bundle.pq_kem_public_key,
            ).result
            result == PrekeyBindingResult.VERIFIED &&
                when (RatchetIdentityPinRules.decide_owner_key(pinned_owner, served_owner, result)) {
                    OwnerKeyDecision.ACCEPT, OwnerKeyDecision.PIN_FIRST -> true
                    OwnerKeyDecision.UNAVAILABLE, OwnerKeyDecision.UNTRUSTED -> false
                }
        }
    }

    private suspend fun sender_bundles(
        username: String,
        email: String,
        conversation_id: String,
    ): List<PrekeyBundleResponse> {
        val resolved = try {
            address_directory.resolve_recipient_bundle(username, email, conversation_id)?.bundle
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (resolved != null && resolved.address_scoped != true) return listOf(resolved)
        val account = try {
            ratchet_api.fetch_prekey_bundle(username, email)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        return listOfNotNull(resolved, account?.takeIf { it.address_scoped != true })
    }

    private suspend fun sender_key_standing(
        sender_email: String,
        identity_key: String,
        received_at_us: Long?,
    ): SenderKeyStanding {
        val email = trim_lookup_address(sender_email).lowercase(java.util.Locale.ROOT)
        if (!email.contains('@') || identity_key.isBlank()) return SenderKeyStanding.UNAVAILABLE
        val username = recipient_lookup_username(email).ifEmpty { return SenderKeyStanding.UNAVAILABLE }
        return sender_keys.standing(username, email, identity_key, received_at_us)
    }

    private fun demote_retired(
        continuity: SenderIdentityContinuity,
        standing: SenderKeyStanding?,
    ): SenderIdentityContinuity =
        if (continuity == SenderIdentityContinuity.KNOWN && SenderKeyRetirement.is_retired(standing)) {
            SenderIdentityContinuity.NEW
        } else {
            continuity
        }

    private suspend fun remember_sender_identity(sender_email: String, sender_identity_key: String) {
        runCatching { identity_pins.remember_sender_identity(sender_email, sender_identity_key) }
    }

    private suspend fun flag_sender_rotation(
        conversation_id: String,
        sender_email: String,
        sender_identity_key: String,
    ) {
        runCatching {
            sender_keys.invalidate(trim_lookup_address(sender_email).lowercase(java.util.Locale.ROOT))
        }
        runCatching {
            identity_pins.flag_sender_rotation(
                conversation_id = conversation_id,
                sender_email = sender_email,
                sender_identity_key_b64 = sender_identity_key,
                observed_at = System.currentTimeMillis(),
            )
        }
    }

    private fun one_time_prekey_bound(recipient: RatchetRecipientData): Boolean =
        recipient.x3dh_v == X3dh.VERSION_ONE_TIME_BOUND ||
            ((recipient.x3dh_v ?: X3dh.VERSION_LEGACY) >= HandshakeV5.VERSION && recipient.opk_id != null)

    private suspend fun record_one_time_prekey_use(recipient: RatchetRecipientData): Boolean {
        val ephemeral = recipient.ephemeral_key
        val pq_key_id = recipient.pq_key_id
        if (pq_key_id != null && recipient.pq_ciphertext != null && pq_key_id != X3dh.PQ_IDENTITY_KEY_ID) {
            if (ephemeral.isNullOrBlank()) return false
            val saved = runCatching { identity_pins.record_pq_prekey_consumed(pq_key_id, ephemeral) }.getOrDefault(false)
            if (!saved) return false
        }
        val ec_key_id = recipient.opk_id
        if (one_time_prekey_bound(recipient) && ec_key_id != null) {
            if (ephemeral.isNullOrBlank()) return false
            val saved = runCatching { identity_pins.record_ec_prekey_consumed(ec_key_id, ephemeral) }.getOrDefault(false)
            if (!saved) return false
        }
        return true
    }

    private suspend fun consume_pq_prekey(recipient: RatchetRecipientData) {
        val key_id = recipient.pq_key_id ?: return
        if (recipient.pq_ciphertext == null || key_id == X3dh.PQ_IDENTITY_KEY_ID) return
        runCatching { session_key_store.remove_pq_secret(key_id) }
        drop_server_pq_secret(key_id)
    }

    private suspend fun drop_server_pq_secret(key_id: Int) {
        try {
            ratchet_api.delete_pq_secret(key_id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        }
    }

    private val owner_fingerprints = OwnerFingerprintCache()

    private val sender_keys = SenderKeyDirectory(ratchet_api, { session_key_store.get_user_id() })

    private suspend fun published_owner_fingerprint(email: String, fresh: Boolean = false): ByteArray? =
        owner_fingerprints.get(email, fresh) { normalized ->
            val username = recipient_lookup_username(normalized).ifEmpty { return@get null }
            val armored = try {
                keys_api.get_recipient_public_key(username, normalized).public_key
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (armored.isNullOrBlank()) null else HandshakeV5.fingerprint_bytes(PrekeyBindingVerifier.owner_fingerprint(armored))
        }

    private suspend fun own_owner_fingerprint(own_address: String): ByteArray? {
        val identity_key = runCatching { session_key_store.get_identity_key() }.getOrNull()
        val previous_keys = runCatching { session_key_store.get_previous_keys() }.getOrNull()
        if (PublishedSigningKey.candidates(identity_key, previous_keys).isEmpty()) return null
        return local_owner_fingerprint(identity_key, previous_keys, published_owner_fingerprint(own_address))
    }

    private suspend fun account_bound_sender_refused(sender_email: String, recipient: RatchetRecipientData): Boolean =
        (recipient.x3dh_v ?: X3dh.VERSION_LEGACY) >= HandshakeV5.VERSION &&
            account_sender_fingerprint(sender_email, recipient) == null

    private suspend fun account_binding_for(initiator: ByteArray, own_address: String): HandshakeV5.Binding? {
        val responder = own_owner_fingerprint(own_address) ?: return null
        return HandshakeV5.Binding(initiator_fingerprint = initiator, responder_fingerprint = responder)
    }

    private suspend fun account_sender_fingerprint(sender_email: String, recipient: RatchetRecipientData): ByteArray? {
        val initiator = HandshakeV5.fingerprint_from_hex(recipient.ifp) ?: return null
        val pinned_owner = try {
            identity_pins.owner_key_pin(sender_email)?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            return null
        }
        if (owner_pin_conflicted(pinned_owner)) return null
        var expected = if (pinned_owner != null) {
            HandshakeV5.fingerprint_bytes(pinned_owner)
        } else {
            published_owner_fingerprint(sender_email)
        } ?: return null
        if (pinned_owner == null && !expected.contentEquals(initiator)) {
            expected = published_owner_fingerprint(sender_email, fresh = true) ?: return null
        }
        if (!expected.contentEquals(initiator)) {
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("AsterRatchet", "account bound handshake names an unexpected sender key")
            }
            return null
        }
        return initiator
    }

    private suspend fun consume_ec_one_time_prekey(recipient: RatchetRecipientData) {
        if ((recipient.x3dh_v ?: X3dh.VERSION_LEGACY) < X3dh.VERSION_ONE_TIME_BOUND) return
        if ((recipient.x3dh_v ?: X3dh.VERSION_LEGACY) >= HandshakeV5.VERSION && recipient.opk_id == null) return
        try {
            ec_one_time_prekeys.consume(recipient.opk_id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        }
    }

    private suspend fun record_identity_pin(
        conversation_id: String,
        sender_email: String,
        sender_identity_key: String,
    ) {
        val outcome = runCatching {
            identity_pins.record(
                conversation_id = conversation_id,
                sender_email = sender_email,
                sender_identity_key_b64 = sender_identity_key,
                observed_at = System.currentTimeMillis(),
            )
        }.getOrNull()
        if (outcome == IdentityPinOutcome.CHANGED && org.astermail.android.BuildConfig.DEBUG) {
            android.util.Log.w("AsterRatchet", "sender identity key changed for conversation")
        }
    }

    private data class RecoveryLaneCandidate(
        val own_keys: RecoveryLane.OwnKeys,
        val pq_identity_public: String,
        val account_keys: Boolean = true,
    )

    private fun recovery_lane_candidates(own_address: String? = null): List<RecoveryLaneCandidate> {
        val candidates = mutableListOf<RecoveryLaneCandidate>()
        address_directory.receiver_key_sets(own_address, keep_without_pq = true).forEach { set ->
            candidates.add(
                RecoveryLaneCandidate(
                    own_keys = RecoveryLane.OwnKeys(
                        identity_jwk = set.identity_jwk,
                        identity_public = set.identity_public,
                        pq_identity_secret = set.pq_identity_secret,
                        address_form = set.address_form,
                    ),
                    pq_identity_public = set.pq_identity_public.orEmpty(),
                    account_keys = is_primary_entry(own_address),
                ),
            )
        }

        val identity_jwk = session_key_store.get_ratchet_identity_jwk()
        val identity_public = session_key_store.get_ratchet_identity_public_b64()
        if (!identity_jwk.isNullOrBlank() && !identity_public.isNullOrBlank()) {
            candidates.add(
                RecoveryLaneCandidate(
                    own_keys = RecoveryLane.OwnKeys(
                        identity_jwk = identity_jwk,
                        identity_public = identity_public,
                        pq_identity_secret = session_key_store.get_ratchet_pq_identity_secret(),
                    ),
                    pq_identity_public = kept_pq_public(
                        session_key_store.get_ratchet_pq_identity_public(),
                        session_key_store.get_ratchet_pq_identity_secret(),
                    ),
                ),
            )
        }

        val previous_json = session_key_store.get_ratchet_previous_keys_json()
        if (!previous_json.isNullOrBlank()) {
            try {
                val entries = org.json.JSONArray(previous_json)
                for (index in 0 until entries.length()) {
                    val entry = entries.optJSONObject(index) ?: continue
                    val previous_jwk = entry.optString("ratchet_identity_key", "")
                    val previous_public = entry.optString("ratchet_identity_public", "")
                    if (previous_jwk.isBlank() || previous_public.isBlank()) continue
                    val previous_pq_secret = entry
                        .optString("ratchet_pq_identity_key", "")
                        .ifBlank {
                            entry.optString("ratchet_pq_identity_seed", "")
                                .takeIf { it.isNotBlank() }
                                ?.let { expand_pq_identity_secret(it) }
                                .orEmpty()
                        }
                        .ifBlank { null }
                    candidates.add(
                        RecoveryLaneCandidate(
                            own_keys = RecoveryLane.OwnKeys(
                                identity_jwk = previous_jwk,
                                identity_public = previous_public,
                                pq_identity_secret = previous_pq_secret,
                            ),
                            pq_identity_public = kept_pq_public(
                                entry.optString("ratchet_pq_identity_public", ""),
                                previous_pq_secret,
                            ),
                        ),
                    )
                }
            } catch (_: Throwable) {
            }
        }

        return candidates
    }

    private fun pq_identity_secret_candidates(): List<String> {
        val secrets = mutableListOf<String>()

        session_key_store.get_ratchet_pq_identity_secret()
            ?.takeIf { it.isNotBlank() }
            ?.let { secrets.add(it) }

        val previous_json = session_key_store.get_ratchet_previous_keys_json()
        if (!previous_json.isNullOrBlank()) {
            try {
                val entries = org.json.JSONArray(previous_json)
                for (index in 0 until entries.length()) {
                    val entry = entries.optJSONObject(index) ?: continue
                    val previous_secret = entry.optString("ratchet_pq_identity_key", "")
                        .ifBlank {
                            entry.optString("ratchet_pq_identity_seed", "")
                                .takeIf { it.isNotBlank() }
                                ?.let { expand_pq_identity_secret(it) }
                                .orEmpty()
                        }
                    if (previous_secret.isNotBlank()) secrets.add(previous_secret)
                }
            } catch (_: Throwable) {
            }
        }

        return secrets.distinct()
    }

    private suspend fun try_recovery_lane(
        recipient: RatchetRecipientData,
        conversation_id: String,
        sender_identity_key: String,
        own_address: String? = null,
    ): RecoveredLanePlaintext? {
        val opened = open_recovery_lane_message_key(recipient, conversation_id, sender_identity_key, own_address)
            ?: return null

        val message_key = try {
            RatchetCrypto.b64_decode(opened.message_key)
        } catch (t: Throwable) {
            return null
        }

        return try {
            RecoveredLanePlaintext(
                DoubleRatchet.decrypt_with_message_key(recipient, message_key),
                opened.binding,
                opened.snonce,
                opened.sent_at,
                opened.account_keys,
            )
        } catch (t: Throwable) {
            null
        } finally {
            message_key.fill(0)
        }
    }

    private suspend fun open_recovery_lane_message_key(
        recipient: RatchetRecipientData,
        conversation_id: String,
        sender_identity_key: String,
        own_address: String? = null,
    ): OpenedRecoveryLane? {
        val lane = recipient.recovery ?: return null
        if (lane.kem_ct == null && identity_pins.is_post_quantum_established(conversation_id)) {
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("AsterRatchet", "refusing a classical recovery lane on a post-quantum session")
            }
            return null
        }

        val data = RecoveryLane.Data(
            v = lane.v,
            epk = lane.epk,
            kem_ct = lane.kem_ct,
            ciphertext = lane.ciphertext,
            nonce = lane.nonce,
            rid = lane.rid,
            sct = lane.sct,
            snonce = lane.snonce,
            t = lane.t,
            lk = lane.lk,
        )

        val sent_at = data.sent_at
        val transcript = sent_at?.let {
            RecoveryLane.Transcript(
                dh_public = recipient.header.dh_public,
                previous_chain_length = recipient.header.previous_chain_length,
                message_number = recipient.header.message_number,
                nonce = recipient.nonce,
                sent_at = it,
            )
        }
        val bindings = if (transcript == null) {
            listOf(RecoveryLaneBinding.LEGACY, RecoveryLaneBinding.NONE)
        } else {
            listOf(RecoveryLaneBinding.TRANSCRIPT, RecoveryLaneBinding.LEGACY, RecoveryLaneBinding.NONE)
        }
        val ordered = recovery_lane_candidates(own_address)
            .sortedByDescending { it.own_keys.identity_public == lane.rid }

        if (lane.v == RecoveryLaneKeyed.VERSION) {
            return open_keyed_lane(data, conversation_id, sender_identity_key, transcript, ordered)
        }

        var first_opened: OpenedRecoveryLane? = null
        for (binding in bindings) {
            for (candidate in ordered) {
                val opened = if (binding == RecoveryLaneBinding.NONE) {
                    RecoveryLane.open_unauthenticated(
                        data,
                        conversation_id,
                        sender_identity_key,
                        candidate.own_keys,
                        candidate.pq_identity_public,
                    )
                } else {
                    RecoveryLane.open(
                        data,
                        conversation_id,
                        sender_identity_key,
                        candidate.own_keys,
                        candidate.pq_identity_public,
                        if (binding == RecoveryLaneBinding.TRANSCRIPT) transcript else null,
                    )
                }
                if (opened == null) continue
                val earlier = first_opened
                if (earlier == null) {
                    first_opened = OpenedRecoveryLane(
                        opened,
                        binding,
                        if (binding == RecoveryLaneBinding.NONE) "" else lane.snonce.orEmpty(),
                        if (binding == RecoveryLaneBinding.TRANSCRIPT) sent_at ?: 0L else 0L,
                        candidate.account_keys,
                    )
                } else if (earlier.message_key != opened) {
                    throw AmbiguousRatchetMessageException()
                }
            }
        }

        return first_opened
    }

    private suspend fun open_keyed_lane(
        data: RecoveryLane.Data,
        conversation_id: String,
        sender_identity_key: String,
        transcript: RecoveryLane.Transcript?,
        candidates: List<RecoveryLaneCandidate>,
    ): OpenedRecoveryLane? {
        val lane_key_id = data.lk ?: return null
        val sent_at = data.sent_at ?: return null
        if (transcript == null) return null
        val tried = mutableSetOf<String>()
        for (candidate in candidates) {
            val keys = candidate.own_keys
            if (keys.identity_public != data.rid || !tried.add(keys.identity_jwk)) continue
            val secret = lane_key_store.own_lane_key_secret(
                keys.identity_jwk,
                keys.identity_public,
                lane_key_id,
                keys.address_form,
            ) ?: continue
            val opened = try {
                RecoveryLaneKeyed.open(
                    data,
                    conversation_id,
                    sender_identity_key,
                    keys.identity_jwk,
                    secret,
                    transcript,
                )
            } finally {
                secret.wipe()
            } ?: continue
            return OpenedRecoveryLane(opened, RecoveryLaneBinding.TRANSCRIPT, data.snonce.orEmpty(), sent_at)
        }
        return null
    }

    private fun receiver_key_sets(own_address: String? = null): List<ReceiverKeySet> {
        val sets = mutableListOf<ReceiverKeySet>()
        val identity_jwk = session_key_store.get_ratchet_identity_jwk()
        val identity_pub = session_key_store.get_ratchet_identity_public_b64()
        val spk_jwk = session_key_store.get_ratchet_signed_prekey_jwk()
        val spk_pub = session_key_store.get_ratchet_signed_prekey_public_b64()
        if (identity_jwk != null && spk_jwk != null && spk_pub != null) {
            sets.add(ReceiverKeySet(identity_jwk, identity_pub ?: "", spk_jwk, spk_pub))
        }
        val previous_json = session_key_store.get_ratchet_previous_keys_json()
        if (!previous_json.isNullOrBlank()) {
            try {
                val arr = org.json.JSONArray(previous_json)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val prev_identity = obj.optString("ratchet_identity_key", "")
                    val prev_identity_pub = obj.optString("ratchet_identity_public", "")
                    val prev_spk = obj.optString("ratchet_signed_prekey", "")
                    val prev_spk_pub = obj.optString("ratchet_signed_prekey_public", "")
                    if (prev_identity.isNotBlank() && prev_spk.isNotBlank() && prev_spk_pub.isNotBlank()) {
                        sets.add(ReceiverKeySet(prev_identity, prev_identity_pub, prev_spk, prev_spk_pub))
                    }
                }
            } catch (_: Throwable) {
            }
        }
        address_directory.receiver_key_sets(own_address).forEach { set ->
            sets.add(
                ReceiverKeySet(
                    identity_jwk = set.identity_jwk,
                    identity_public_b64 = set.identity_public,
                    signed_prekey_jwk = set.signed_prekey_jwk,
                    signed_prekey_public_b64 = set.signed_prekey_public,
                    pq_identity_secret = set.pq_identity_secret,
                    account_keys = is_primary_entry(own_address),
                ),
            )
        }
        return sets
    }

    private suspend fun decrypt_with_key_sets(
        conversation_id: String,
        sender_identity_key_b64: String,
        recipient: RatchetRecipientData,
        tried: MutableSet<String>,
        own_address: String? = null,
        account_binding: HandshakeV5.Binding? = null,
    ): BootstrapOpening? {
        val key_sets = order_receiver_key_sets(receiver_key_sets(own_address), recipient)
        if (org.astermail.android.BuildConfig.DEBUG) {
            android.util.Log.i("AsterRatchet", "bootstrap over ${key_sets.size} receiver key sets")
        }
        var opened: BootstrapOpening? = null
        for (keys in key_sets) {
            val tag = receiver_key_set_tag(
                keys.identity_public_b64,
                keys.identity_jwk,
                keys.signed_prekey_public_b64,
                keys.signed_prekey_jwk,
            )
            if (!tried.add(tag)) continue
            val candidates = try {
                bootstrap(conversation_id, sender_identity_key_b64, recipient, keys, account_binding)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (unreadable: UnreadableUseRecord) {
                if (opened == null && tried.add("unreadable:${unreadable.record}")) note_unreadable_use_record(unreadable.record)
                emptyList()
            } catch (t: Throwable) {
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("AsterRatchet", "bootstrap threw: ${t.javaClass.simpleName}")
                }
                emptyList()
            }
            for (candidate in candidates) {
                val text = try {
                    DoubleRatchet.decrypt(candidate, recipient)
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    if (org.astermail.android.BuildConfig.DEBUG) {
                        android.util.Log.w("AsterRatchet", "bootstrapped state failed to decrypt: ${t.javaClass.simpleName}")
                    }
                    continue
                }
                val earlier = opened
                if (earlier == null) {
                    opened = BootstrapOpening(candidate, text, keys.account_keys)
                } else if (earlier.plaintext != text) {
                    throw AmbiguousRatchetMessageException()
                }
            }
        }
        return opened
    }

    private fun order_receiver_key_sets(
        key_sets: List<ReceiverKeySet>,
        recipient: RatchetRecipientData,
    ): List<ReceiverKeySet> {
        val hint = recipient.spk_id?.takeIf {
            (recipient.x3dh_v ?: X3dh.VERSION_LEGACY) >= X3dh.VERSION_ONE_TIME_BOUND && it.isNotBlank()
        }
            ?: return key_sets
        val (matching, others) = key_sets.partition { keys ->
            runCatching {
                X3dh.signed_prekey_id(RatchetCrypto.b64_decode(keys.signed_prekey_public_b64)) == hint
            }.getOrDefault(false)
        }
        return matching + others
    }

    private suspend fun refresh_vault_keys(): Boolean {
        val now = System.currentTimeMillis()
        if (now - last_vault_refresh_at < VAULT_REFRESH_COOLDOWN_MS) return false
        last_vault_refresh_at = now
        return try {
            auth_repository.get().try_refresh_vault_keys()
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun bootstrap(
        conversation_id: String,
        sender_identity_key_b64: String,
        recipient: RatchetRecipientData,
        keys: ReceiverKeySet,
        account_binding: HandshakeV5.Binding? = null,
    ): List<RatchetState> {
        val ephemeral_b64 = recipient.ephemeral_key ?: return emptyList()
        if (!X3dh.is_readable_version(recipient.x3dh_v)) {
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("AsterRatchet", "refusing an unsupported x3dh version")
            }
            return emptyList()
        }
        val account_bound = (recipient.x3dh_v ?: X3dh.VERSION_LEGACY) >= HandshakeV5.VERSION
        if (account_bound && account_binding == null) return emptyList()
        val offered_x3dh_version = recipient.x3dh_v ?: 1
        if (offered_x3dh_version < X3dh.receive_floor(identity_pins.highest_x3dh_version(conversation_id))) {
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("AsterRatchet", "refusing a downgraded x3dh handshake")
            }
            return emptyList()
        }
        val identity_jwk = keys.identity_jwk
        val spk_jwk = keys.signed_prekey_jwk
        val spk_pub_b64 = keys.signed_prekey_public_b64

        val sender_identity_raw = RatchetCrypto.b64_decode(sender_identity_key_b64)
        val sender_ephemeral_raw = RatchetCrypto.b64_decode(ephemeral_b64)

        val pq_ciphertext = recipient.pq_ciphertext
        val pq_key_id = recipient.pq_key_id
        val from_identity = pq_key_id == X3dh.PQ_IDENTITY_KEY_ID

        if (pq_ciphertext != null && pq_key_id != null && !from_identity) {
            val consumer = try {
                identity_pins.pq_prekey_consumer(pq_key_id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                throw UnreadableUseRecord("pq:$pq_key_id")
            }
            unreadable_use_record_refusals.remove("pq:$pq_key_id")
            if (!RatchetIdentityPinRules.pq_prekey_accepts(consumer, ephemeral_b64)) {
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("AsterRatchet", "refusing a reused one-time pq prekey")
                }
                runCatching { session_key_store.remove_pq_secret(pq_key_id) }
                drop_server_pq_secret(pq_key_id)
                return emptyList()
            }
        }

        val pq_secrets: List<ByteArray> = when {
            pq_ciphertext == null || pq_key_id == null -> emptyList()
            from_identity -> (keys.pq_identity_secret?.let { listOf(it) } ?: pq_identity_secret_candidates()).mapNotNull {
                try {
                    RatchetCrypto.b64_decode(it)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }
            else -> listOfNotNull(fetch_pq_secret(pq_key_id))
        }

        if (pq_ciphertext != null && pq_key_id != null && pq_secrets.isEmpty()) {
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("AsterRatchet", "bootstrap aborted: pq secret $pq_key_id unavailable")
            }
            return emptyList()
        }

        try {
            val one_time_bound = recipient.x3dh_v == X3dh.VERSION_ONE_TIME_BOUND ||
                (account_bound && recipient.opk_id != null)
            val one_time_prekey_id = recipient.opk_id.takeIf { one_time_bound }
            val one_time_prekey_jwk = if (one_time_bound) {
                if (!X3dh.is_valid_one_time_prekey_id(one_time_prekey_id)) {
                    return emptyList()
                }
                val ec_consumer = try {
                    identity_pins.ec_prekey_consumer(one_time_prekey_id!!)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    throw UnreadableUseRecord("ec:$one_time_prekey_id")
                }
                unreadable_use_record_refusals.remove("ec:$one_time_prekey_id")
                if (!RatchetIdentityPinRules.ec_prekey_accepts(ec_consumer, ephemeral_b64)) {
                    if (org.astermail.android.BuildConfig.DEBUG) {
                        android.util.Log.w("AsterRatchet", "refusing a reused one-time prekey")
                    }
                    return emptyList()
                }
                ec_one_time_prekeys.load_private_jwk(one_time_prekey_id) ?: run {
                    if (org.astermail.android.BuildConfig.DEBUG) {
                        android.util.Log.w("AsterRatchet", "bootstrap aborted: one-time prekey unavailable")
                    }
                    return emptyList()
                }
            } else {
                null
            }

            val pq_ciphertext_raw = pq_ciphertext?.let {
                try {
                    RatchetCrypto.b64_decode(it)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }

            val pq_identity_publics: List<ByteArray?> = if (account_bound) {
                (keys.pq_identity_secret?.let { listOf(it) } ?: pq_identity_secret_candidates())
                    .mapNotNull(::pq_identity_public_of)
                    .distinctBy { RatchetCrypto.b64_encode(it) }
                    .let(::responder_pq_identity_targets)
            } else {
                listOf(null)
            }

            fun derive(
                pq_shared: ByteArray?,
                pq_public: ByteArray?,
                responder_pq_identity: ByteArray?,
            ): RatchetState {
                val secret = X3dh.receive_handshake(
                    receiver_identity_jwk = identity_jwk,
                    receiver_signed_prekey_jwk = spk_jwk,
                    sender_identity_raw = sender_identity_raw,
                    sender_ephemeral_raw = sender_ephemeral_raw,
                    pq_shared_secret = pq_shared,
                    pq_from_identity = from_identity,
                    x3dh_version = recipient.x3dh_v,
                    pq_ciphertext = pq_ciphertext_raw,
                    one_time_prekey_jwk = one_time_prekey_jwk,
                    one_time_prekey_id = one_time_prekey_id,
                    account_binding = account_binding?.copy(responder_pq_identity = responder_pq_identity),
                    pq_public = pq_public,
                    pq_key_id = pq_key_id,
                )
                val shared_secret = secret.shared_secret
                return X3dh.init_receiver_state(
                    conversation_id = conversation_id,
                    shared_secret = shared_secret,
                    own_signed_prekey_jwk = spk_jwk,
                    own_signed_prekey_public_b64 = spk_pub_b64,
                ).also {
                    it.remote_identity_key = sender_identity_key_b64
                    it.session_binding = secret.session_binding?.let { binding -> RatchetCrypto.b64_encode(binding) }
                    shared_secret.fill(0)
                }
            }

            fun derive_all(pq_shared: ByteArray?, pq_public: ByteArray?, identity_public: ByteArray?): List<RatchetState> {
                val targets = if (identity_public != null) listOf(identity_public) else pq_identity_publics
                return targets.mapNotNull { target ->
                    try {
                        derive(pq_shared, pq_public, target)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        null
                    }
                }
            }

            if (pq_ciphertext == null || pq_key_id == null) return derive_all(null, null, null)

            val pq_ct = pq_ciphertext_raw ?: return emptyList()

            return pq_secrets.flatMap { pq_secret ->
                try {
                    val pq_public = if (account_bound) HandshakeV5.pq_public_from_secret(pq_secret) else null
                    val pq_shared = try {
                        RatchetCrypto.ml_kem_768_decapsulate(pq_ct, pq_secret)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        null
                    }
                    pq_shared?.let {
                        try {
                            derive_all(it, pq_public, pq_public.takeIf { from_identity })
                        } finally {
                            pq_shared.fill(0)
                        }
                    }.orEmpty()
                } finally {
                    pq_secret.fill(0)
                }
            }
        } finally {
            pq_secrets.forEach { it.fill(0) }
        }
    }

    internal fun pq_identity_public_of(secret_b64: String): ByteArray? {
        val raw = try {
            RatchetCrypto.b64_decode(secret_b64)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return null
        }
        return try {
            HandshakeV5.pq_public_from_secret(raw)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } finally {
            raw.fill(0)
        }
    }

    private fun note_unreadable_use_record(record: String) {
        val refusals = unreadable_use_record_refusals.merge(record, 1, Int::plus) ?: 1
        if (refusals <= UNREADABLE_USE_RECORD_RETRIES) {
            org.astermail.android.api.network.TransientFailureSignal.note()
        }
    }

    private fun pq_secret_recently_missed(key_id: Int): Boolean {
        val missed_at = pq_secret_missed_at[key_id] ?: return false
        if (System.currentTimeMillis() - missed_at < PQ_SECRET_MISS_TTL_MS) return true
        pq_secret_missed_at.remove(key_id)
        return false
    }

    private fun mark_pq_secret_missed(key_id: Int) {
        pq_secret_missed_at[key_id] = System.currentTimeMillis()
    }

    private suspend fun fetch_pq_secret(key_id: Int): ByteArray? {
        session_key_store.get_pq_secret(key_id)?.let { return it }
        if (pq_secret_recently_missed(key_id)) return null
        val resp = try {
            ratchet_api.fetch_pq_secret(key_id)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            return null
        }
        if (resp == null) {
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("AsterRatchet", "pq secret $key_id: api returned null")
            }
            mark_pq_secret_missed(key_id)
            return null
        }
        val seal = PrekeySeal.from_store(session_key_store)
        val pt = try {
            open_and_reseal_pq_secret(
                reseal_api,
                seal,
                key_id,
                resp,
                org.astermail.android.api.keys.BoundWriteSwitches.prekey(),
            ) { state_store.state_encryption_key_candidates() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } finally {
            seal.wipe()
        }
        if (pt == null) {
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("AsterRatchet", "pq secret $key_id: not readable")
            }
            mark_pq_secret_missed(key_id)
            return null
        }
        session_key_store.put_pq_secret(key_id, pt)
        pq_secret_missed_at.remove(key_id)
        return pt
    }

}

private class ReplayedOpeningException : IllegalStateException("opening message was already used")

private class AmbiguousRatchetMessageException : IllegalStateException("message opens under more than one key")

private class SessionOwnerChangedException : java.io.IOException("account changed before the session was saved")

private class OneTimePrekeyUseUnrecordedException : IllegalStateException("one-time prekey use not recorded")

class SenderIdentityUnverifiedException : IllegalStateException("sender account key could not be verified")
