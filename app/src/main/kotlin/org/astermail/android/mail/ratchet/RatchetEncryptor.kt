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

import kotlinx.coroutines.CancellationException
import org.astermail.android.BuildConfig
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLane
import org.astermail.android.crypto.ratchet.RecoveryLaneKeyed
import org.astermail.android.storage.SessionKeyStore

open class RatchetEncryptionException(
    val recipient: String?,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

open class RatchetIdentityPinException(
    recipient: String?,
    message: String,
) : RatchetEncryptionException(recipient, message)

open class RecipientKeyUntrustedException(
    recipient: String?,
    message: String,
) : RatchetIdentityPinException(recipient, message)

class RecipientKeyUnconfirmedException(
    recipient: String,
) : RecipientKeyUntrustedException(recipient, "recipient key is not confirmed")

enum class AccountKeyReviewKind { UNCONFIRMED, FIRST_FILE, EARLIER_CONTACT }

class AccountKeyReviewException(
    recipient: String,
    val fingerprint: String,
    val kind: AccountKeyReviewKind = AccountKeyReviewKind.UNCONFIRMED,
) : RecipientKeyUntrustedException(recipient, "recipient account key awaits a review")

class RecipientComparisonRequiredException(
    recipient: String,
) : RatchetIdentityPinException(recipient, "recipient safety number awaits a comparison")

class PostQuantumUnavailableException(
    val recipients: List<String>,
    val identities: Map<String, String> = emptyMap(),
    val unverified: List<String> = emptyList(),
    val downgraded: List<String> = emptyList(),
) : Exception("post-quantum key agreement unavailable for ${recipients.joinToString(", ")}") {
    fun coverage(): PostQuantumCoverage = PostQuantumCoverage(
        missing = recipients,
        downgraded = downgraded,
        unverified = unverified,
        identities = identities,
    )
}

enum class PostQuantumRecipientStatus { SUPPORTED, UNSUPPORTED, DOWNGRADED, UNVERIFIED }

data class PostQuantumCoverage(
    val missing: List<String> = emptyList(),
    val downgraded: List<String> = emptyList(),
    val unavailable: List<String> = emptyList(),
    val unverified: List<String> = emptyList(),
    val identities: Map<String, String> = emptyMap(),
    val refused: List<String> = emptyList(),
) {
    fun consent(): Map<String, String> = missing.associate { recipient ->
        val key = consent_recipient_key(recipient)
        key to (identities[key]?.takeIf { it.isNotBlank() } ?: NO_BUNDLE_IDENTITY)
    }
}

internal fun is_lookup_unavailable(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(8).any {
        it is RecipientLookupUnavailableException || it is java.io.IOException
    }

internal fun classify_post_quantum_bundle(
    pq_capable: Boolean?,
    pq_prekey_pair: Pair<Int, ByteArray>?,
    pq_identity_raw: ByteArray?,
    signature_covers_pq_identity: Boolean,
): PostQuantumRecipientStatus = when {
    signature_covers_pq_identity && pq_identity_raw?.size == X3dh.ML_KEM_768_EK_LEN ->
        PostQuantumRecipientStatus.SUPPORTED
    pq_identity_raw?.size == X3dh.ML_KEM_768_EK_LEN -> PostQuantumRecipientStatus.UNVERIFIED
    X3dh.supports_pq(pq_prekey_pair, pq_identity_raw) -> PostQuantumRecipientStatus.UNSUPPORTED
    pq_capable == true -> PostQuantumRecipientStatus.DOWNGRADED
    else -> PostQuantumRecipientStatus.UNSUPPORTED
}

internal fun classify_prekey_bundle(
    bundle: PrekeyBundleResponse,
    signature_covers_pq_identity: Boolean,
): PostQuantumRecipientStatus {
    val pq_prekey_pair = bundle.pq_prekey?.let {
        runCatching { it.key_id to RatchetCrypto.b64_decode(it.public_key) }.getOrNull()
    }
    val pq_identity_raw = bundle.pq_kem_public_key
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { RatchetCrypto.b64_decode(it) }.getOrNull() }
    return classify_post_quantum_bundle(
        bundle.pq_capable,
        pq_prekey_pair,
        pq_identity_raw,
        signature_covers_pq_identity,
    )
}

internal fun unsigned_bundle_status(
    bundle: PrekeyBundleResponse,
    signature_covers_pq_identity: Boolean,
): PostQuantumRecipientStatus =
    classify_prekey_bundle(bundle, signature_covers_pq_identity)
        .takeIf { it != PostQuantumRecipientStatus.SUPPORTED }
        ?: PostQuantumRecipientStatus.UNVERIFIED

internal fun session_reused_for_send(
    bootstrap: BootstrapData,
    sender_identity_public: String?,
    bundle: PrekeyBundleResponse?,
): Boolean {
    if (bootstrap.sender_identity_key != sender_identity_public) return false
    return bundle == null || bundle.kem_identity_key == bootstrap.recipient_identity_key
}

internal fun session_uses_signed_pq_key(bootstrap: BootstrapData): Boolean =
    bootstrap.pq_ciphertext != null &&
        (bootstrap.pq_key_id == X3dh.PQ_IDENTITY_KEY_ID || bootstrap.recipient_pq_signed == true)

internal fun session_restarts_for_signed_pq_key(
    bootstrap: BootstrapData,
    advertised_pq_identity: String?,
    signature_covers_pq_identity: Boolean,
): Boolean =
    signature_covers_pq_identity &&
        !advertised_pq_identity.isNullOrBlank() &&
        !session_uses_signed_pq_key(bootstrap)

internal fun session_post_quantum_status(
    bootstrap: BootstrapData,
    advertised_pq_identity: String?,
    signature_covers_pq_identity: Boolean,
): PostQuantumRecipientStatus =
    if (signature_covers_pq_identity &&
        session_uses_signed_pq_key(bootstrap) &&
        !advertised_pq_identity.isNullOrBlank() &&
        advertised_pq_identity == bootstrap.recipient_pq_identity_key
    ) {
        PostQuantumRecipientStatus.SUPPORTED
    } else if (!signature_covers_pq_identity && !advertised_pq_identity.isNullOrBlank()) {
        PostQuantumRecipientStatus.UNVERIFIED
    } else {
        PostQuantumRecipientStatus.UNSUPPORTED
    }

private class RecipientEncryption(
    val data: RatchetRecipientData,
    val post_quantum_status: PostQuantumRecipientStatus,
    val identity_key: String?,
) {
    val post_quantum_signed: Boolean get() = post_quantum_status == PostQuantumRecipientStatus.SUPPORTED
}

@Singleton
class RatchetEncryptor @Inject constructor(
    private val state_store: RatchetStateStore,
    private val session_key_store: SessionKeyStore,
    private val ratchet_api: RatchetApi,
    private val syncer: RatchetStateSyncer,
    private val conversation_locks: ConversationLocks,
    private val keys_api: KeysApi,
    private val identity_pins: RatchetIdentityPinStore,
    private val address_directory: AddressIdentityDirectory,
    private val sender_key_heal: RatchetSenderKeyHeal,
    private val lane_key_store: RecoveryLaneKeyStore = RecoveryLaneKeyStore(ratchet_api),
) {
    internal var warn: (String) -> Unit = { message -> android.util.Log.w("AsterRatchet", message) }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    internal var require_verified_prekey_bundle: Boolean = PrekeyBundlePolicy.require_verified_prekey_bundle

    internal var now_ms: () -> Long = { System.currentTimeMillis() }

    private val owner_keys_pinned_at = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun owner_key_matches_pin(recipient_email: String, armored_public_key: String): Boolean {
        val pinned_at = owner_keys_pinned_at[recipient_email.lowercase(java.util.Locale.ROOT)]
        if (owner_key_pinned_during_send(pinned_at, now_ms())) {
            android.util.Log.w("AsterRatchet", "fallback key was first pinned during this send")
            return false
        }
        return owner_key_trusted(
            identity_pins.owner_key_pin(recipient_email),
            PrekeyBindingVerifier.owner_fingerprint(armored_public_key),
        )
    }

    suspend fun check_post_quantum_coverage(
        sender_email: String,
        recipients: List<String>,
    ): PostQuantumCoverage {
        if (sender_email.isBlank()) return PostQuantumCoverage()
        val owner = lane_drop_owner { session_key_store.get_user_id() }?.trim()?.takeIf { it.isNotEmpty() }
        return with_queued_send_owner(owner) { check_post_quantum_coverage_for_owner(sender_email, recipients) }
    }

    private suspend fun check_post_quantum_coverage_for_owner(
        sender_email: String,
        recipients: List<String>,
    ): PostQuantumCoverage {
        val missing = mutableListOf<String>()
        val refused = mutableListOf<String>()
        val downgraded = mutableListOf<String>()
        val unavailable = mutableListOf<String>()
        val unverified = mutableListOf<String>()
        val identities = linkedMapOf<String, String>()
        val without_bundle = mutableListOf<String>()
        val note_evaluated_identity = { recipient_email: String, identity_key: String? ->
            val key = consent_recipient_key(recipient_email)
            if (identity_key.isNullOrBlank()) identities.remove(key) else identities[key] = identity_key
        }
        for (recipient_email in recipients) {
            val status = runCatching {
                val conversation_id = X3dh.derive_conversation_id(sender_email, recipient_email)
                val lookup_email = recipient_lookup_address(recipient_email)
                val username = recipient_lookup_username(lookup_email).ifEmpty {
                    throw RatchetEncryptionException(recipient_email, "recipient address has no username to look up")
                }
                val stored_state = state_store.load(conversation_id)
                require_owner(recipient_email)
                val bootstrap = stored_state?.bootstrap
                if (bootstrap != null) {
                    val session_identity = bootstrap.recipient_identity_key ?: stored_state?.remote_identity_key
                    val sender_identity_public = runCatching { address_directory.check_sender_identity(sender_email) }
                        .getOrNull()
                        ?.identity_public
                        ?: session_key_store.get_ratchet_identity_public_b64()
                    val sender_changed = bootstrap.sender_identity_key != sender_identity_public
                    require_owner(recipient_email)
                    var check_failed = false
                    val entry = if (sender_changed) {
                        address_directory.resolve_recipient_bundle(
                            username,
                            lookup_email,
                            conversation_id,
                            pin_email = recipient_email,
                            hold = true,
                        )
                    } else {
                        try {
                            address_directory.resolve_recipient_bundle(
                                username,
                                lookup_email,
                                conversation_id,
                                bootstrap.recipient_identity_key,
                                pin_email = recipient_email,
                                hold = true,
                            )
                        } catch (c: kotlinx.coroutines.CancellationException) {
                            throw c
                        } catch (t: QueuedSendOwnerChangedException) {
                            throw t
                        } catch (t: Throwable) {
                            if (is_lookup_unavailable(t)) throw t
                            check_failed = true
                            null
                        }
                    }
                    if (entry == null) {
                        note_evaluated_identity(recipient_email, session_identity)
                        return@runCatching if (check_failed) {
                            PostQuantumRecipientStatus.UNVERIFIED
                        } else {
                            PostQuantumRecipientStatus.UNSUPPORTED
                        }
                    }
                    val bundle = entry.bundle
                    val covers = pq_binding_covered(conversation_id, recipient_email, entry, commit = false)
                    val renews = !session_reused_for_send(bootstrap, sender_identity_public, bundle) ||
                        RecoveryLanePolicy.session_lacks_advertised_pq_key(bootstrap, bundle.pq_kem_public_key) ||
                        session_restarts_for_signed_pq_key(bootstrap, bundle.pq_kem_public_key, covers)
                    note_evaluated_identity(
                        recipient_email,
                        if (renews) bundle.kem_identity_key else session_identity,
                    )
                    if (renews) {
                        floored_status(classify_prekey_bundle(bundle, covers), recipient_email, conversation_id, bundle, covers)
                    } else {
                        session_post_quantum_status(bootstrap, bundle.pq_kem_public_key, covers)
                    }
                } else {
                    val entry = address_directory.resolve_recipient_bundle(
                        username,
                        lookup_email,
                        conversation_id,
                        pin_email = recipient_email,
                        hold = true,
                    )
                    note_evaluated_identity(recipient_email, entry?.bundle?.kem_identity_key)
                    if (entry == null) {
                        without_bundle.add(recipient_email)
                        return@runCatching PostQuantumRecipientStatus.UNSUPPORTED
                    }
                    val covers = pq_binding_covered(conversation_id, recipient_email, entry, commit = false)
                    floored_status(classify_prekey_bundle(entry.bundle, covers), recipient_email, conversation_id, entry.bundle, covers)
                }
            }.getOrElse {
                if (it is CancellationException) throw it
                if (it is QueuedSendOwnerChangedException) throw it
                if (is_lookup_unavailable(it)) null else PostQuantumRecipientStatus.UNVERIFIED
            }
            if (status == null) {
                unavailable.add(recipient_email)
                continue
            }
            if (status == PostQuantumRecipientStatus.SUPPORTED) continue
            missing.add(recipient_email)
            if (refuses_classical_fallback(sender_email, recipient_email)) refused.add(recipient_email)
            if (status == PostQuantumRecipientStatus.UNVERIFIED) {
                unverified.add(recipient_email)
                continue
            }
            if (status == PostQuantumRecipientStatus.DOWNGRADED ||
                post_quantum_established(sender_email, recipient_email)
            ) {
                downgraded.add(recipient_email)
            }
        }
        if (without_bundle.isNotEmpty()) {
            for (recipient_email in recipients) {
                if (recipient_email !in missing && recipient_email !in unavailable) missing.add(recipient_email)
            }
        }
        return PostQuantumCoverage(
            missing = missing,
            downgraded = downgraded,
            unavailable = unavailable,
            unverified = unverified,
            identities = identities,
            refused = refused,
        )
    }

    fun refuses_classical_fallback(sender_email: String, recipient_email: String): Boolean {
        if (!HandshakeFloorSwitch.enforced) return false
        val is_own = AddressIdentity.normalize(recipient_email) == AddressIdentity.normalize(sender_email)
        val seen = runCatching {
            identity_pins.is_pq_signature_seen(recipient_email, X3dh.derive_conversation_id(sender_email, recipient_email))
        }.getOrDefault(true)
        return HandshakeFloor.refuses_classical(true, is_own, seen)
    }

    private fun floored_status(
        status: PostQuantumRecipientStatus,
        recipient_email: String,
        conversation_id: String,
        bundle: PrekeyBundleResponse,
        covers: Boolean,
    ): PostQuantumRecipientStatus {
        val pq_identity_raw = bundle.pq_kem_public_key
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { RatchetCrypto.b64_decode(it) }.getOrNull() }
        if (status == PostQuantumRecipientStatus.UNVERIFIED && pq_identity_raw?.size == X3dh.ML_KEM_768_EK_LEN) {
            return status
        }
        val dropped = signed_pq_identity_dropped(
            runCatching { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) }.getOrDefault(true),
            bundle_signs_pq_identity(covers, pq_identity_raw),
        )
        return post_quantum_status_with_floor(status, dropped)
    }

    suspend fun encrypt_envelope(
        sender_email: String,
        recipients: List<String>,
        body: String,
        allow_non_post_quantum: Boolean = false,
        without_one_time: Boolean = false,
    ): String? {
        if (recipients.isEmpty()) return null
        val owner = lane_drop_owner { session_key_store.get_user_id() }
        return with_queued_send_owner(owner) {
            encrypt_envelope_for_owner(sender_email, recipients, body, allow_non_post_quantum, without_one_time)
        }
    }

    private suspend fun require_owner(recipient: String?) {
        require_queued_send_owner(recipient) { session_key_store.get_user_id() }
    }

    private suspend fun encrypt_envelope_for_owner(
        sender_email: String,
        recipients: List<String>,
        body: String,
        allow_non_post_quantum: Boolean,
        without_one_time: Boolean,
    ): String? {
        require_owner(null)
        session_key_store.get_ratchet_identity_public_b64()
            ?: throw RatchetEncryptionException(null, "missing ratchet identity public key")
        session_key_store.get_ratchet_identity_jwk()
            ?: throw RatchetEncryptionException(null, "missing ratchet identity key")
        val sender_identity = try {
            address_directory.resolve_sender_identity(sender_email)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw RatchetEncryptionException(null, "sender address identity unavailable", t)
        } ?: throw RatchetEncryptionException(null, "sender address identity unavailable")
        require_owner(null)
        val sender_identity_public = sender_identity.identity_public
        val sender_identity_jwk = sender_identity.identity_jwk
        val own_address_identity = address_directory.own_address_identity(sender_email, sender_identity)
        val own_address = AddressIdentity.normalize(sender_email)

        val per_recipient = mutableMapOf<String, RatchetRecipientData>()
        val unsigned_recipients = linkedMapOf<String, String?>()
        val unverified = mutableSetOf<String>()
        val downgraded = mutableSetOf<String>()
        recipients.forEach { require_return_review(it) }
        mark_known_recipients(sender_email, recipients.filter {
            own_address_identity == null || AddressIdentity.normalize(it) != own_address
        })
        for (recipient_email in recipients) {
            val required_identity = own_address_identity
                ?.takeIf { AddressIdentity.normalize(recipient_email) == own_address }
            val encryption = try {
                encrypt_for_recipient(
                    sender_email,
                    sender_identity_public,
                    sender_identity_jwk,
                    recipient_email,
                    body,
                    required_identity,
                    without_one_time,
                )
            } catch (e: OwnAddressBundleMissingException) {
                if (required_identity != null && recipients.any { AddressIdentity.normalize(it) != own_address }) {
                    warn(OWN_ADDRESS_BUNDLE_MISSING_WARNING)
                    continue
                }
                throw e
            } catch (e: RatchetEncryptionException) {
                throw e
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Throwable) {
                throw RatchetEncryptionException(recipient_email, "ratchet encryption failed for recipient", e)
            }
            if (encryption == null) {
                throw RatchetEncryptionException(recipient_email, "no prekey bundle available for recipient")
            }
            val key = recipient_email.lowercase(java.util.Locale.ROOT)
            per_recipient[key] = encryption.data
            if (!encryption.post_quantum_signed) {
                unsigned_recipients[key] = encryption.identity_key
                when {
                    encryption.post_quantum_status == PostQuantumRecipientStatus.UNVERIFIED -> unverified.add(key)
                    encryption.post_quantum_status == PostQuantumRecipientStatus.DOWNGRADED ||
                        post_quantum_established(sender_email, recipient_email) -> downgraded.add(key)
                }
            }
        }

        unsigned_recipients.keys.firstOrNull { key -> refuses_classical_fallback(sender_email, key) }?.let { key ->
            throw HandshakeFloorRefusedException(key)
        }
        val refused = post_quantum_refusals(unsigned_recipients, allow_non_post_quantum, current_post_quantum_consent())
        if (refused.isNotEmpty()) {
            throw PostQuantumUnavailableException(
                refused,
                refused.mapNotNull { key -> unsigned_recipients[key]?.let { consent_recipient_key(key) to it } }.toMap(),
                unverified = refused.filter { it in unverified },
                downgraded = refused.filter { it in downgraded },
            )
        }

        val envelope = RatchetEnvelope(
            type = "double_ratchet_v2",
            sender_identity_key = sender_identity_public,
            recipients = per_recipient,
        )
        require_owner(null)
        return json.encodeToString(envelope)
    }

    private val verifying_key_cache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private suspend fun pq_binding_signed(
        conversation_id: String,
        recipient_email: String,
        bundle: PrekeyBundleResponse,
        commit: Boolean,
    ): Boolean = try {
        verify_prekey_binding(conversation_id, recipient_email, bundle, commit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (t: Throwable) {
        if (!commit && is_lookup_unavailable(t)) throw t
        false
    }

    private suspend fun pq_binding_covered(
        conversation_id: String,
        recipient_email: String,
        resolved: ResolvedRecipientBundle,
        commit: Boolean = true,
    ): Boolean = when (resolved.trust) {
        DirectoryTrust.ENTRY, DirectoryTrust.ENDORSED -> true
        DirectoryTrust.REPLACED, DirectoryTrust.INVALID -> false
        DirectoryTrust.ACCOUNT, DirectoryTrust.DOWNGRADED ->
            pq_binding_signed(conversation_id, recipient_email, resolved.bundle, commit)
    }

    private suspend fun verify_prekey_binding(
        conversation_id: String,
        recipient_email: String,
        bundle: PrekeyBundleResponse,
        commit: Boolean,
    ): Boolean = checked_prekey_binding(conversation_id, recipient_email, bundle, commit).first

    private suspend fun checked_prekey_binding(
        conversation_id: String,
        recipient_email: String,
        bundle: PrekeyBundleResponse,
        commit: Boolean = true,
    ): Pair<Boolean, Long?> {
        val pinned_owner = identity_pins.owner_key_pin(recipient_email)?.takeIf { it.isNotBlank() }
        val signature = bundle.signed_prekey_signature
        val signed = PrekeyBindingVerifier.is_pgp_signature(signature)
        if (!signed && pinned_owner == null) {
            if (prekey_bundle_needs_pgp_fallback(
                    require_verified_prekey_bundle,
                    PrekeyBindingResult.UNSIGNED_LEGACY,
                    null,
                    null,
                )
            ) {
                throw UnverifiedPrekeyBundleException(recipient_email)
            }
            if (BuildConfig.DEBUG) {
                android.util.Log.w("AsterRatchet", "prekey bundle carries a legacy unsigned binding")
            }
            return false to null
        }

        val verifying_key = fetch_verifying_key(recipient_email, report_unavailable = !commit)
        val verdict = when {
            !signed -> PrekeyBindingVerdict(PrekeyBindingResult.UNSIGNED_LEGACY, false)
            verifying_key == null -> PrekeyBindingVerdict(PrekeyBindingResult.UNVERIFIABLE, false)
            else -> PrekeyBindingVerifier.verify_binding(
                signature_block = signature,
                recipient_public_key_armored = verifying_key,
                kem_identity_key_b64 = bundle.kem_identity_key,
                signed_prekey_b64 = bundle.signed_prekey,
                pq_identity_key_b64 = bundle.pq_kem_public_key,
            )
        }
        val result = verdict.result
        val served_owner = PrekeyBindingVerifier.owner_fingerprint(verifying_key)

        if (prekey_bundle_needs_pgp_fallback(require_verified_prekey_bundle, result, pinned_owner, served_owner)) {
            throw UnverifiedPrekeyBundleException(recipient_email)
        }

        when (RatchetIdentityPinRules.decide_owner_key(pinned_owner, served_owner, result)) {
            OwnerKeyDecision.ACCEPT -> {
                if (result == PrekeyBindingResult.VERIFIED) {
                    if (commit) runCatching { identity_pins.record_prekey_binding_verified(recipient_email) }
                    served_owner?.let {
                        runCatching { identity_pins.record_identity_proof(recipient_email, bundle.kem_identity_key, it) }
                    }
                } else if (BuildConfig.DEBUG) {
                    android.util.Log.w("AsterRatchet", "prekey bundle signature could not be checked: $result")
                }
            }
            OwnerKeyDecision.PIN_FIRST -> if (commit && !contact_identity_known(conversation_id, recipient_email)) {
                if (!identity_pins.pin_owner_key_if_absent(recipient_email, served_owner.orEmpty())) {
                    throw RatchetEncryptionException(recipient_email, "recipient owner key pin unavailable")
                }
                owner_keys_pinned_at[recipient_email.lowercase(java.util.Locale.ROOT)] = now_ms()
                runCatching { identity_pins.record_prekey_binding_verified(recipient_email) }
            }
            OwnerKeyDecision.UNAVAILABLE -> throw RatchetEncryptionException(
                recipient_email,
                "recipient owner key unavailable",
            )
            OwnerKeyDecision.UNTRUSTED -> {
                verifying_key_cache.remove(recipient_lookup_address(recipient_email).lowercase(java.util.Locale.ROOT))
                if (pinned_owner != null && served_owner != null &&
                    !served_owner.equals(pinned_owner, ignoreCase = true)
                ) {
                    val observed_at = System.currentTimeMillis()
                    runCatching { identity_pins.flag_owner_key_change(recipient_email, served_owner, observed_at) }
                    runCatching {
                        identity_pins.flag_identity_change(
                            conversation_id = conversation_id,
                            peer_email = recipient_email,
                            identity_key_b64 = bundle.kem_identity_key,
                            observed_at = observed_at,
                            signature_checked = true,
                        )
                    }
                }
                throw RecipientKeyUntrustedException(
                    recipient_email,
                    "recipient key is not trusted",
                )
            }
        }
        return verdict.covers_pq_identity to verdict.signed_at
    }

    private suspend fun require_current_bundle_keys(
        conversation_id: String,
        recipient_email: String,
        bundle: PrekeyBundleResponse,
        signed_at: Long?,
    ) {
        if (signed_at == null) return
        val accepted = identity_pins.accept_bundle_keys(
            conversation_id = conversation_id,
            identity_key_b64 = bundle.kem_identity_key,
            signed_prekey_b64 = bundle.signed_prekey,
            pq_kem_public_key_b64 = bundle.pq_kem_public_key,
            signed_at = signed_at,
        )
        if (!accepted) reject_directory_bundle(conversation_id, recipient_email, bundle)
    }

    private fun contact_identity_known(conversation_id: String, recipient_email: String): Boolean = try {
        identity_pins.is_peer_pinned(recipient_email) ||
            !identity_pins.pinned_fingerprint(conversation_id).isNullOrBlank()
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (_: Throwable) {
        true
    }

    private suspend fun mark_late_account_key(
        conversation_id: String,
        recipient_email: String,
        has_session: Boolean,
    ) = try {
        identity_pins.mark_late_account_key(
            recipient_email,
            has_session || contact_identity_known(conversation_id, recipient_email),
        )
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (t: Throwable) {
        throw RecipientLookupUnavailableException(recipient_email, t)
    }

    private suspend fun require_return_review(recipient_email: String) {
        val awaits_review = try {
            identity_pins.awaits_return_review(recipient_email)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw RecipientLookupUnavailableException(recipient_email, t)
        }
        if (!awaits_review) return
        require_pinned_owner(recipient_email)
        val served_key = fetch_verifying_key(recipient_email, require_answer = true)
        if (served_key == null) {
            try {
                identity_pins.hold_return_review(recipient_email)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                throw RecipientLookupUnavailableException(recipient_email, t)
            }
            throw RecipientKeyMissingException(recipient_email)
        }
        val served = PrekeyBindingVerifier.owner_fingerprint(served_key)
            ?: throw RatchetEncryptionException(recipient_email, "recipient owner key unavailable")
        when (identity_pins.account_key_standing(recipient_email, served)) {
            AccountKeyStanding.PROVEN -> Unit
            AccountKeyStanding.APPROVED -> note_account_key_use(recipient_email, served)
            else -> throw AccountKeyReviewException(recipient_email, served)
        }
    }

    private suspend fun mark_known_recipients(sender_email: String, recipients: List<String>) {
        for (recipient_email in recipients) {
            val conversation_id = X3dh.derive_conversation_id(sender_email, recipient_email)
            mark_late_account_key(conversation_id, recipient_email, state_store.is_saved(conversation_id))
        }
    }

    private fun late_owner_pin(conversation_id: String, recipient_email: String, resolved: ResolvedRecipientBundle): Boolean =
        resolved.owner_pin == OwnerPinStatus.FIRST && contact_identity_known(conversation_id, recipient_email)

    internal suspend fun verify_identity_pin(
        conversation_id: String,
        recipient_email: String,
        bundle: PrekeyBundleResponse,
    ) {
        if (bundle.kem_identity_key.isBlank()) {
            throw RatchetIdentityPinException(
                recipient_email,
                "recipient prekey bundle carries no identity key",
            )
        }
        val was_known = contact_identity_known(conversation_id, recipient_email)
        when (identity_pins.evaluate(conversation_id, recipient_email, bundle.kem_identity_key)) {
            IdentityPinOutcome.UNCHANGED -> Unit
            IdentityPinOutcome.FIRST_CONTACT ->
                identity_pins.pin_if_absent(conversation_id, recipient_email, bundle.kem_identity_key)
            IdentityPinOutcome.CHANGED -> {
                runCatching {
                    identity_pins.flag_identity_change(
                        conversation_id = conversation_id,
                        peer_email = recipient_email,
                        identity_key_b64 = bundle.kem_identity_key,
                        observed_at = System.currentTimeMillis(),
                        signature_checked = true,
                    )
                }
                throw RatchetIdentityPinException(
                    recipient_email,
                    "recipient identity key does not match the pinned identity",
                )
            }
        }
        if (was_known) identity_pins.hold_unconfirmed_account_key(recipient_email)
        identity_pins.remember_account_only(recipient_email, null)
        record_sent_contact(recipient_email)
    }

    private suspend fun record_sent_contact(recipient_email: String) {
        try {
            if (identity_pins.was_sent_to(recipient_email)) return
            val fingerprint = first_account_key(recipient_email)
            if (note_sent_contact(recipient_email, fingerprint)) {
                identity_pins.save_text_key(recipient_email, fingerprint)
            } else {
                identity_pins.mark_sent_to(recipient_email, fingerprint)
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            return
        }
    }

    private suspend fun first_account_key(recipient_email: String): String? = try {
        if (identity_pins.owner_key_pin(recipient_email).isNullOrBlank()) {
            PrekeyBindingVerifier.owner_fingerprint(fetch_verifying_key(recipient_email))
        } else {
            null
        }
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (_: Throwable) {
        null
    }

    private suspend fun record_reused_session(conversation_id: String, recipient_email: String) {
        if (identity_pins.was_sent_to(recipient_email)) return
        try {
            if (contact_identity_known(conversation_id, recipient_email)) {
                identity_pins.hold_unconfirmed_account_key(recipient_email)
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            return
        }
        record_sent_contact(recipient_email)
    }

    private fun differs_from_pinned_identity(
        conversation_id: String,
        recipient_email: String,
        session_identity: String?,
    ): Boolean {
        val identity = session_identity?.takeIf { it.isNotBlank() } ?: return false
        val pinned = identity_pins.pinned_fingerprint(conversation_id)?.takeIf { it.isNotBlank() } ?: return false
        return pinned != identity_pins.fingerprint_of(identity) &&
            identity_pins.evaluate(conversation_id, recipient_email, identity) == IdentityPinOutcome.CHANGED
    }

    private suspend fun differs_from_pinned_owner(recipient_email: String): Boolean {
        val pinned_owner = try {
            identity_pins.owner_key_pin(recipient_email)?.takeIf { it.isNotBlank() }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw RecipientLookupUnavailableException(recipient_email, t)
        } ?: return false
        if (owner_pin_conflicted(pinned_owner)) return true
        if (!served_owner_differs(recipient_email, pinned_owner)) return false
        verifying_key_cache.remove(recipient_lookup_address(recipient_email).lowercase(java.util.Locale.ROOT))
        return served_owner_differs(recipient_email, pinned_owner)
    }

    private suspend fun served_owner_differs(recipient_email: String, pinned_owner: String): Boolean {
        val served_owner = PrekeyBindingVerifier.owner_fingerprint(fetch_verifying_key(recipient_email)) ?: return false
        return !served_owner.equals(pinned_owner, ignoreCase = true)
    }

    fun require_compared(recipient_email: String, account_key_only: Boolean = false) {
        val awaits_comparison = try {
            identity_pins.requires_comparison(recipient_email, account_key_only)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw RecipientLookupUnavailableException(recipient_email, t)
        }
        if (awaits_comparison) throw RecipientComparisonRequiredException(recipient_email)
    }

    private suspend fun require_pinned_owner(recipient_email: String) {
        if (!differs_from_pinned_owner(recipient_email)) return
        val served_owner = PrekeyBindingVerifier.owner_fingerprint(fetch_verifying_key(recipient_email))
            ?: throw RatchetEncryptionException(recipient_email, "recipient owner key unavailable")
        runCatching { identity_pins.flag_owner_key_change(recipient_email, served_owner, System.currentTimeMillis()) }
        throw RecipientKeyUntrustedException(recipient_email, "recipient key is not trusted")
    }

    private suspend fun fetch_verifying_key(
        recipient_email: String,
        report_unavailable: Boolean = false,
        require_answer: Boolean = false,
    ): String? {
        val lookup_email = recipient_lookup_address(recipient_email)
        val cache_key = lookup_email.lowercase(java.util.Locale.ROOT)
        verifying_key_cache[cache_key]?.let { return it }
        val username = recipient_lookup_username(lookup_email).ifEmpty { return null }
        var unavailable: Throwable? = null
        var unanswered: Throwable? = null
        repeat(2) {
            val key = runCatching {
                keys_api.get_recipient_public_key(username, lookup_email).public_key
            }.onSuccess { unanswered = null }.onFailure {
                unavailable = it.takeIf(::is_lookup_unavailable)
                unanswered = it.takeUnless { failure -> failure is org.astermail.android.api.ApiError.NotFoundError }
            }.getOrNull()
            if (!key.isNullOrBlank()) {
                verifying_key_cache[cache_key] = key
                return key
            }
        }
        if (report_unavailable) unavailable?.let { throw it }
        if (require_answer) {
            unanswered?.let {
                if (it is kotlinx.coroutines.CancellationException) throw it
                throw RecipientLookupUnavailableException(recipient_email, it)
            }
        }
        return null
    }

    private suspend fun encrypt_for_recipient(
        sender_email: String,
        sender_identity_public: String,
        sender_identity_jwk: String,
        recipient_email: String,
        body: String,
        required_identity: String? = null,
        without_one_time: Boolean = false,
    ): RecipientEncryption? {
        val conversation_id = X3dh.derive_conversation_id(sender_email, recipient_email)
        val username = recipient_lookup_username(recipient_lookup_address(recipient_email)).ifEmpty {
            throw RatchetEncryptionException(recipient_email, "recipient address has no username to look up")
        }

        val heal_sender_jwk: suspend () -> String? = {
            healed_sender_jwk(sender_email, sender_identity_public, sender_identity_jwk)
        }

        return conversation_locks.with_lock(conversation_id) {
            encrypt_for_recipient_locked(
                conversation_id,
                username,
                sender_identity_public,
                sender_identity_jwk,
                recipient_email,
                body,
                required_identity,
                heal_sender_jwk,
                without_one_time,
                sender_email,
            )
        }
    }

    private val own_owner_fingerprints = OwnerFingerprintCache()

    private suspend fun own_owner_fingerprint(sender_email: String): ByteArray? {
        if (sender_email.isBlank()) return null
        val identity_key = runCatching { session_key_store.get_identity_key() }.getOrNull()
        val previous_keys = runCatching { session_key_store.get_previous_keys() }.getOrNull()
        if (PublishedSigningKey.candidates(identity_key, previous_keys).isEmpty()) return null
        val published = own_owner_fingerprints.get(sender_email) { normalized ->
            val username = recipient_lookup_username(normalized).ifEmpty { return@get null }
            runCatching {
                keys_api.get_recipient_public_key(username, normalized).public_key
            }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { HandshakeV5.fingerprint_bytes(PrekeyBindingVerifier.owner_fingerprint(it)) }
        }
        return local_owner_fingerprint(identity_key, previous_keys, published)
    }

    private suspend fun account_handshake_binding(
        sender_email: String,
        recipient_email: String,
        entry: ResolvedRecipientBundle,
    ): HandshakeV5.Binding? {
        val bundle = entry.bundle
        if (entry.scoped || bundle.address_scoped == true) return null
        if (!account_binding_trusted(entry.trust)) return null
        if ((bundle.x3dh_max_version ?: 0) < HandshakeV5.VERSION) return null
        val signing_public_key = bundle.signing_public_key?.takeIf { it.isNotBlank() } ?: return null
        val pinned_owner = identity_pins.owner_key_pin(recipient_email)?.takeIf { it.isNotBlank() }
        var verifying_key = fetch_verifying_key(recipient_email) ?: return null
        var served_owner = HandshakeV5.fingerprint_bytes(PrekeyBindingVerifier.owner_fingerprint(verifying_key))
            ?: return null
        if (pinned_owner != null && HandshakeV5.fingerprint_bytes(pinned_owner)?.contentEquals(served_owner) != true) {
            verifying_key_cache.remove(recipient_lookup_address(recipient_email).lowercase(java.util.Locale.ROOT))
            verifying_key = fetch_verifying_key(recipient_email) ?: return null
            served_owner = HandshakeV5.fingerprint_bytes(PrekeyBindingVerifier.owner_fingerprint(verifying_key))
                ?: return null
            if (HandshakeV5.fingerprint_bytes(pinned_owner)?.contentEquals(served_owner) != true) return null
        }
        val verdict = PrekeyBindingVerifier.verify_account_binding(
            account_signature = bundle.account_signature,
            recipient_public_key_armored = verifying_key,
            kem_identity_key_b64 = bundle.kem_identity_key,
            signed_prekey_b64 = bundle.signed_prekey,
            pq_identity_key_b64 = bundle.pq_kem_public_key?.takeIf { it.isNotBlank() },
            signing_public_key_b64 = signing_public_key,
            x3dh_max_version = bundle.x3dh_max_version,
        )
        if (verdict != PrekeyBindingResult.VERIFIED) return null
        val initiator = own_owner_fingerprint(sender_email) ?: return null
        return HandshakeV5.Binding(initiator_fingerprint = initiator, responder_fingerprint = served_owner)
    }

    private suspend fun resolve_own_address_bundle(
        username: String,
        recipient_email: String,
        required_identity: String,
        candidate: ResolvedRecipientBundle?,
    ): PrekeyBundleResponse {
        val bundle = candidate?.bundle?.takeIf { candidate.scoped && it.kem_identity_key == required_identity }
            ?: run {
                val fetched = try {
                    ratchet_api.fetch_address_prekey_bundle(username, recipient_lookup_address(recipient_email))
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    throw RecipientLookupUnavailableException(recipient_email, t)
                }
                if (fetched == null || fetched.address_scoped != true) {
                    throw OwnAddressBundleMissingException(recipient_email)
                }
                if (fetched.kem_identity_key != required_identity) {
                    throw RecipientLookupUnavailableException(recipient_email)
                }
                fetched
            }
        val valid = try {
            AddressIdentity.verify_entry(
                AddressIdentity.normalize(recipient_lookup_address(recipient_email)),
                bundle.kem_identity_key,
                bundle.signed_prekey,
                bundle.signed_prekey_signature,
                bundle.pq_kem_public_key,
            ).valid
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            false
        }
        if (!valid) throw OwnAddressBundleRefusedException(recipient_email)
        return bundle
    }

    private fun post_quantum_established(sender_email: String, recipient_email: String): Boolean = runCatching {
        post_quantum_expected(X3dh.derive_conversation_id(sender_email, recipient_email), recipient_email)
    }.getOrDefault(false)

    private fun post_quantum_expected(conversation_id: String, recipient_email: String): Boolean {
        val established = try {
            identity_pins.is_post_quantum_established(conversation_id)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw RecipientLookupUnavailableException(recipient_email, t)
        }
        return established && recipient_is_known(conversation_id, recipient_email)
    }

    fun is_known_recipient(sender_email: String, recipient_email: String): Boolean =
        recipient_is_known(X3dh.derive_conversation_id(sender_email, recipient_email), recipient_email)

    private suspend fun has_open_account_key(conversation_id: String, recipient_email: String): Boolean =
        !identity_pins.is_address_rooted(conversation_id) &&
            identity_pins.hold_unconfirmed_account_key(recipient_email)

    suspend fun refuses_account_key(sender_email: String, recipient_email: String): Boolean {
        val conversation_id = X3dh.derive_conversation_id(sender_email, recipient_email)
        if (!recipient_is_known(conversation_id, recipient_email)) return false
        if (identity_pins.is_address_rooted(conversation_id)) return true
        val is_open = identity_pins.hold_unconfirmed_account_key(recipient_email)
        if (!is_open && !identity_pins.has_account_only(recipient_email)) return true
        val served = PrekeyBindingVerifier.owner_fingerprint(
            fetch_verifying_key(recipient_email, require_answer = true),
        ) ?: return true
        val saved = identity_pins.owner_key_pin(recipient_email)?.takeIf { it.isNotBlank() }
        if (!owner_key_trusted(saved, served)) return true
        return when (identity_pins.account_key_standing(recipient_email, served)) {
            AccountKeyStanding.PROVEN, AccountKeyStanding.FIRST_CONTACT, AccountKeyStanding.SAVED ->
                !identity_pins.is_account_only(recipient_email, served)
            AccountKeyStanding.APPROVED -> {
                identity_pins.remember_account_only(recipient_email, served)
                false
            }
            AccountKeyStanding.UNPROVEN -> throw AccountKeyReviewException(recipient_email, served)
        }
    }

    private fun recipient_is_known(conversation_id: String, recipient_email: String): Boolean {
        val reads = listOf(
            runCatching { identity_pins.is_address_rooted(conversation_id) },
            runCatching { !identity_pins.pinned_fingerprint(conversation_id).isNullOrBlank() },
            runCatching { !identity_pins.owner_key_pin(recipient_email).isNullOrBlank() },
            runCatching { identity_pins.is_peer_pinned(recipient_email) },
        )
        if (reads.any { it.getOrNull() == true }) return true
        reads.firstNotNullOfOrNull { it.exceptionOrNull() }?.let {
            throw RecipientLookupUnavailableException(recipient_email, it)
        }
        return false
    }

    private suspend fun verify_directory_bundle(
        conversation_id: String,
        recipient_email: String,
        resolved: ResolvedRecipientBundle,
    ): Boolean {
        val bundle = resolved.bundle
        return when (resolved.trust) {
            DirectoryTrust.ACCOUNT -> {
                val (covers, signed_at) = checked_prekey_binding(conversation_id, recipient_email, bundle)
                verify_identity_pin(conversation_id, recipient_email, bundle)
                require_current_bundle_keys(conversation_id, recipient_email, bundle, signed_at)
                covers
            }
            DirectoryTrust.DOWNGRADED -> {
                val pinned = try {
                    identity_pins.pinned_fingerprint(conversation_id)
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    null
                }
                if (pinned == null || pinned != identity_pins.fingerprint_of(bundle.kem_identity_key)) {
                    check_account_signature(conversation_id, recipient_email, bundle)
                    reject_directory_bundle(conversation_id, recipient_email, bundle)
                }
                if (downgraded_bundle_refused(identity_pins.highest_advertised_x3dh_version(recipient_email, conversation_id))) {
                    throw RecipientKeyUntrustedException(recipient_email, "recipient key is not trusted")
                }
                val (covers, signed_at) = checked_prekey_binding(conversation_id, recipient_email, bundle)
                verify_identity_pin(conversation_id, recipient_email, bundle)
                require_current_bundle_keys(conversation_id, recipient_email, bundle, signed_at)
                covers
            }
            DirectoryTrust.REPLACED, DirectoryTrust.INVALID ->
                reject_directory_bundle(conversation_id, recipient_email, bundle)
            DirectoryTrust.ENTRY -> {
                if (resolved.owner_pin == null) require_pinned_owner(recipient_email)
                val late_owner = late_owner_pin(conversation_id, recipient_email, resolved)
                verify_identity_pin(conversation_id, recipient_email, bundle)
                if (!late_owner && !address_directory.commit_owner_pin(recipient_email, resolved)) {
                    throw RatchetEncryptionException(recipient_email, "recipient owner key pin unavailable")
                }
                runCatching { identity_pins.mark_address_rooted(conversation_id, recipient_email) }
                true
            }
            DirectoryTrust.ENDORSED -> {
                if (resolved.owner_pin == null) require_pinned_owner(recipient_email)
                if (identity_pins.fingerprint_of(bundle.kem_identity_key) in identity_pins.retired_fingerprints(conversation_id, recipient_email)) {
                    reject_directory_bundle(conversation_id, recipient_email, bundle)
                }
                if (late_owner_pin(conversation_id, recipient_email, resolved)) {
                    verify_identity_pin(conversation_id, recipient_email, bundle)
                    return true
                }
                if (!address_directory.commit_owner_pin(recipient_email, resolved)) {
                    throw RatchetEncryptionException(recipient_email, "recipient owner key pin unavailable")
                }
                identity_pins.adopt_endorsed_identity(
                    conversation_id = conversation_id,
                    peer_email = recipient_email,
                    identity_key_b64 = bundle.kem_identity_key,
                    observed_at = System.currentTimeMillis(),
                )
                if (identity_pins.pinned_fingerprint(conversation_id) != identity_pins.fingerprint_of(bundle.kem_identity_key)) {
                    reject_directory_bundle(conversation_id, recipient_email, bundle)
                }
                runCatching { identity_pins.mark_address_rooted(conversation_id, recipient_email) }
                true
            }
        }
    }

    private suspend fun check_account_signature(
        conversation_id: String,
        recipient_email: String,
        bundle: PrekeyBundleResponse,
    ) {
        val pinned_owner = try {
            identity_pins.owner_key_pin(recipient_email)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw RecipientLookupUnavailableException(recipient_email, t)
        }
        if (pinned_owner.isNullOrBlank()) return
        if (PrekeyBindingVerifier.is_pgp_signature(bundle.signed_prekey_signature)) {
            fetch_verifying_key(recipient_email, require_answer = true)
        }
        try {
            checked_prekey_binding(conversation_id, recipient_email, bundle, commit = false)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            return
        }
    }

    private suspend fun reject_directory_bundle(
        conversation_id: String,
        recipient_email: String,
        bundle: PrekeyBundleResponse,
    ): Nothing {
        runCatching {
            identity_pins.flag_identity_change(
                conversation_id = conversation_id,
                peer_email = recipient_email,
                identity_key_b64 = bundle.kem_identity_key,
                observed_at = System.currentTimeMillis(),
                signature_checked = true,
            )
        }
        throw RecipientKeyUntrustedException(recipient_email, "recipient key is not trusted")
    }

    private suspend fun encrypt_for_recipient_locked(
        conversation_id: String,
        username: String,
        sender_identity_public: String,
        sender_identity_jwk: String,
        recipient_email: String,
        body: String,
        required_identity: String? = null,
        heal_sender_jwk: suspend () -> String? = { null },
        without_one_time: Boolean = false,
        sender_email: String = "",
    ): RecipientEncryption? {
        require_owner(recipient_email)
        val loaded_state = state_store.load(conversation_id)
        if (required_identity == null) {
            mark_late_account_key(
                conversation_id,
                recipient_email,
                loaded_state != null || state_store.is_saved(conversation_id),
            )
        }
        var state = loaded_state
        if (state != null && state.bootstrap == null) {
            state = null
        }
        val awaits_key_review = required_identity == null && identity_pins.has_held_send_change(recipient_email)
        if (awaits_key_review) {
            state = null
        }
        if (state != null && required_identity != null &&
            state.bootstrap?.recipient_identity_key != required_identity
        ) {
            state = null
        }

        var bundle: PrekeyBundleResponse? = null
        var resolved: ResolvedRecipientBundle? = null
        var session_status = PostQuantumRecipientStatus.UNSUPPORTED

        if (state != null) {
            val boot = state.bootstrap!!
            val sender_changed = boot.sender_identity_key != sender_identity_public
            var recipient_changed = false
            if (!sender_changed) {
                require_owner(recipient_email)
                resolved = try {
                    address_directory.resolve_recipient_bundle(
                        username,
                        recipient_lookup_address(recipient_email),
                        conversation_id,
                        boot.recipient_identity_key,
                        pin_email = recipient_email,
                    )
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    session_status = PostQuantumRecipientStatus.UNVERIFIED
                    null
                }
                val advertised_entry = resolved
                bundle = advertised_entry?.bundle
                if (advertised_entry != null) {
                    val advertised = advertised_entry.bundle
                    recipient_changed =
                        boot.recipient_identity_key != advertised.kem_identity_key ||
                            RecoveryLanePolicy.session_lacks_advertised_pq_key(boot, advertised.pq_kem_public_key)
                    if (!recipient_changed && !advertised.pq_kem_public_key.isNullOrBlank()) {
                        val covers = pq_binding_covered(conversation_id, recipient_email, advertised_entry)
                        recipient_changed = session_restarts_for_signed_pq_key(boot, advertised.pq_kem_public_key, covers)
                        session_status = session_post_quantum_status(boot, advertised.pq_kem_public_key, covers)
                    }
                }
            }
            if (!sender_changed && !recipient_changed && required_identity == null) {
                recipient_changed = resolved?.trust == DirectoryTrust.REPLACED ||
                    differs_from_pinned_owner(recipient_email) ||
                    differs_from_pinned_identity(conversation_id, recipient_email, boot.recipient_identity_key)
            }
            if (!sender_changed && !recipient_changed && X3dh.require_signed_ratchet_keys) {
                recipient_changed = X3dh.session_below_minimum(boot.x3dh_version) ||
                    session_status != PostQuantumRecipientStatus.SUPPORTED
            }
            if (sender_changed || recipient_changed) {
                state = null
            }
            val reused_entry = resolved
            if (state != null && reused_entry != null &&
                (reused_entry.trust == DirectoryTrust.ENTRY || reused_entry.trust == DirectoryTrust.ENDORSED) &&
                reused_entry.bundle.kem_identity_key == boot.recipient_identity_key &&
                !late_owner_pin(conversation_id, recipient_email, reused_entry) &&
                !address_directory.commit_owner_pin(recipient_email, reused_entry)
            ) {
                throw RatchetEncryptionException(recipient_email, "recipient owner key pin unavailable")
            }
        }

        var ephemeral_b64: String? = null
        var pq_ciphertext_b64: String? = null
        var pq_key_id: Int? = null
        var x3dh_version: Int? = null
        var one_time_prekey_id: Int? = null
        var signed_prekey_id: String? = null
        var initiator_fingerprint: String? = null
        var post_quantum_status = session_status

        if (state != null && required_identity == null) {
            require_compared(recipient_email)
            record_reused_session(conversation_id, recipient_email)
        }

        if (state == null) {
            require_owner(recipient_email)
            val local_bundle = required_identity?.let { address_directory.local_address_bundle(recipient_email, it) }
            if (local_bundle == null) require_owner(recipient_email)
            val directory_entry = if (local_bundle != null) null else try {
                address_directory.resolve_recipient_bundle(
                    username,
                    recipient_lookup_address(recipient_email),
                    conversation_id,
                    pin_email = recipient_email,
                )
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (BuildConfig.DEBUG) android.util.Log.w("AsterRatchet", "prekey bundle fetch threw: ${t.javaClass.simpleName}")
                if (awaits_key_review) throw RecipientKeyUntrustedException(recipient_email, "recipient key is not trusted")
                throw RecipientLookupUnavailableException(recipient_email, t)
            }

            val resolved_bundle: PrekeyBundleResponse
            val signature_covers_pq_identity: Boolean
            var account_binding: HandshakeV5.Binding? = null
            if (required_identity != null) {
                resolved_bundle = local_bundle ?: try {
                    resolve_own_address_bundle(username, recipient_email, required_identity, directory_entry)
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (e: RatchetEncryptionException) {
                    throw e
                } catch (t: Throwable) {
                    throw RecipientLookupUnavailableException(recipient_email, t)
                }
                try {
                    identity_pins.replace_pin(conversation_id, resolved_bundle.kem_identity_key, recipient_email)
                    identity_pins.mark_address_rooted(conversation_id, recipient_email)
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    throw RecipientLookupUnavailableException(recipient_email, t)
                }
                signature_covers_pq_identity = true
            } else {
                val entry = directory_entry ?: run {
                    if (BuildConfig.DEBUG) android.util.Log.w("AsterRatchet", "no prekey bundle for recipient")
                    if (awaits_key_review) {
                        throw RecipientKeyUntrustedException(recipient_email, "recipient key is not trusted")
                    }
                    if (recipient_is_known(conversation_id, recipient_email) &&
                        !has_open_account_key(conversation_id, recipient_email)
                    ) {
                        throw RecipientEntryWithheldException(recipient_email)
                    }
                    throw RecipientEntryMissingException(recipient_email)
                }
                resolved_bundle = entry.bundle
                signature_covers_pq_identity = verify_directory_bundle(conversation_id, recipient_email, entry)
                if (awaits_key_review) {
                    identity_pins.mark_held_changes_match_saved_keys(recipient_email)
                    throw RecipientKeyUntrustedException(recipient_email, "recipient key is not trusted")
                }
                require_compared(recipient_email)
                account_binding = account_handshake_binding(sender_email, recipient_email, entry)
            }

            try {
                HandshakeV5.require_no_downgrade(
                    account_binding != null,
                    identity_pins.highest_advertised_x3dh_version(recipient_email, conversation_id),
                )
            } catch (_: HandshakeDowngradeException) {
                if (HandshakeFloorSwitch.enforced) throw HandshakeFloorRefusedException(recipient_email)
                throw UnverifiedPrekeyBundleException(recipient_email)
            }

            bundle = resolved_bundle

            val recipient_identity_raw = RatchetCrypto.b64_decode(resolved_bundle.kem_identity_key)
            val recipient_spk_raw = RatchetCrypto.b64_decode(resolved_bundle.signed_prekey)
            val pq_prekey_pair = resolved_bundle.pq_prekey
                ?.takeIf { pq ->
                    account_binding == null || HandshakeV5.verify_one_time_prekey(
                        resolved_bundle.signing_public_key,
                        HandshakeV5.KIND_PQ,
                        pq.key_id,
                        pq.public_key,
                        pq.signature,
                    )
                }
                ?.let {
                    runCatching { it.key_id to RatchetCrypto.b64_decode(it.public_key) }.getOrNull()
                }
            val pq_identity_raw = resolved_bundle.pq_kem_public_key
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { RatchetCrypto.b64_decode(it) }.getOrNull() }

            val signs_pq = bundle_signs_pq_identity(
                signature_covers_pq_identity || account_binding != null,
                pq_identity_raw,
            )
            if (required_identity == null) {
                val pq_dropped = signed_pq_identity_dropped(
                    identity_pins.is_pq_signature_seen(recipient_email, conversation_id),
                    signs_pq,
                )
                if (pq_dropped && HandshakeFloorSwitch.enforced) {
                    throw HandshakeFloorRefusedException(recipient_email)
                }
                if (pq_dropped || bundle_below_signed_key_policy(X3dh.require_signed_ratchet_keys, signs_pq)) {
                    throw UnverifiedPrekeyBundleException(recipient_email)
                }
            }
            if (signs_pq) runCatching { identity_pins.record_pq_signature_seen(recipient_email, conversation_id) }

            val negotiated_x3dh_version = X3dh.negotiated_sender_version(
                resolved_bundle.x3dh_max_version,
                identity_pins.highest_advertised_x3dh_version(recipient_email, conversation_id),
            )
            val remembered_version = HandshakeFloor.version_to_remember(
                HandshakeFloorSwitch.enforced,
                account_binding != null,
                signs_pq,
                negotiated_x3dh_version,
            )
            if (remembered_version != null) {
                runCatching {
                    identity_pins.record_advertised_x3dh_version(recipient_email, conversation_id, remembered_version)
                }
            }

            val one_time_prekey_pair = resolved_bundle.ec_one_time_prekey
                ?.takeIf { opk ->
                    account_binding == null || HandshakeV5.verify_one_time_prekey(
                        resolved_bundle.signing_public_key,
                        HandshakeV5.KIND_EC,
                        opk.key_id,
                        opk.public_key,
                        opk.signature,
                    )
                }
                ?.let {
                    runCatching { it.key_id to RatchetCrypto.b64_decode(it.public_key) }.getOrNull()
                }

            if (local_bundle == null && negotiated_x3dh_version >= X3dh.VERSION_TRANSCRIPT_BOUND) {
                val offered = (resolved_bundle.x3dh_max_version ?: 0) >= X3dh.VERSION_ONE_TIME_BOUND &&
                    X3dh.usable_one_time_prekey(one_time_prekey_pair) != null
                val verdict = judge_one_time_prekey_offer(
                    store = identity_pins,
                    peer_tag = one_time_prekey_peer_tag(recipient_identity_raw),
                    offered = offered,
                    now_ms = System.currentTimeMillis(),
                )
                if (verdict == OneTimePrekeyVerdict.WITHHELD && !without_one_time) {
                    throw OneTimePrekeyWithheldException(recipient_email)
                }
            }

            require_owner(recipient_email)
            val x3dh_result = X3dh.perform_sender(
                sender_identity_jwk = sender_identity_jwk,
                recipient_identity_raw = recipient_identity_raw,
                recipient_signed_prekey_raw = recipient_spk_raw,
                recipient_pq_prekey = pq_prekey_pair,
                recipient_pq_identity = pq_identity_raw,
                signature_covers_pq_identity = signature_covers_pq_identity,
                x3dh_version = negotiated_x3dh_version,
                recipient_one_time_prekey = one_time_prekey_pair,
                advertised_x3dh_version = resolved_bundle.x3dh_max_version,
                account_binding = account_binding,
            )
            if (HandshakeFloor.refuses_started_version(
                    HandshakeFloorSwitch.enforced,
                    x3dh_result.x3dh_version,
                    identity_pins.highest_advertised_x3dh_version(recipient_email, conversation_id),
                )
            ) {
                HandshakeFloor.discard_started(x3dh_result)
                throw HandshakeFloorRefusedException(recipient_email)
            }

            try {
                state = DoubleRatchet.init_sender(
                    conversation_id = conversation_id,
                    shared_secret = x3dh_result.shared_secret,
                    remote_signed_prekey_raw_b64 = resolved_bundle.signed_prekey,
                )
                ephemeral_b64 = RatchetCrypto.b64_encode(x3dh_result.ephemeral_public_raw)
                if (x3dh_result.pq_ciphertext != null && x3dh_result.pq_key_id != null) {
                    pq_ciphertext_b64 = RatchetCrypto.b64_encode(x3dh_result.pq_ciphertext!!)
                    pq_key_id = x3dh_result.pq_key_id
                }
                x3dh_version = x3dh_result.x3dh_version.takeIf { it > X3dh.VERSION_LEGACY }
                if (x3dh_result.x3dh_version >= X3dh.VERSION_ONE_TIME_BOUND) {
                    one_time_prekey_id = x3dh_result.one_time_prekey_id
                    signed_prekey_id = x3dh_result.signed_prekey_id
                }
                val post_quantum_signed = if (account_binding != null) {
                    pq_ciphertext_b64 != null && x3dh_result.pq_mode != X3dh.PqMode.NONE
                } else {
                    signature_covers_pq_identity &&
                        pq_ciphertext_b64 != null &&
                        x3dh_result.pq_mode == X3dh.PqMode.IDENTITY
                }
                post_quantum_status = if (post_quantum_signed) {
                    PostQuantumRecipientStatus.SUPPORTED
                } else {
                    unsigned_bundle_status(resolved_bundle, signature_covers_pq_identity || account_binding != null)
                }
                if (account_binding != null && x3dh_result.session_binding != null) {
                    initiator_fingerprint = HandshakeV5.fingerprint_to_hex(account_binding.initiator_fingerprint)
                    state.session_binding = RatchetCrypto.b64_encode(x3dh_result.session_binding)
                }
                state.bootstrap = BootstrapData(
                    ephemeral_key = ephemeral_b64!!,
                    pq_ciphertext = pq_ciphertext_b64,
                    pq_key_id = pq_key_id,
                    sender_identity_key = sender_identity_public,
                    recipient_identity_key = resolved_bundle.kem_identity_key,
                    recipient_pq_identity_key = resolved_bundle.pq_kem_public_key,
                    x3dh_version = x3dh_version,
                    one_time_prekey_id = one_time_prekey_id,
                    signed_prekey_id = signed_prekey_id,
                    initiator_fingerprint = initiator_fingerprint,
                    recipient_pq_signed = post_quantum_signed,
                )
            } finally {
                x3dh_result.shared_secret.fill(0)
            }
        } else {
            val boot = state.bootstrap!!
            ephemeral_b64 = boot.ephemeral_key
            pq_ciphertext_b64 = boot.pq_ciphertext
            pq_key_id = boot.pq_key_id
            x3dh_version = boot.x3dh_version
            if ((boot.x3dh_version ?: X3dh.VERSION_LEGACY) >= X3dh.VERSION_ONE_TIME_BOUND) {
                one_time_prekey_id = boot.one_time_prekey_id
                signed_prekey_id = boot.signed_prekey_id
            }
            if ((boot.x3dh_version ?: X3dh.VERSION_LEGACY) >= HandshakeV5.VERSION) {
                initiator_fingerprint = boot.initiator_fingerprint
            }
        }

        val recovery_keys = resolve_recovery_lane_keys(bundle, state.bootstrap)
            ?: return null
        if (!RecoveryLanePolicy.lane_matches_body(pq_ciphertext_b64 != null, recovery_keys)) {
            throw RecoveryLaneDowngradeException(recipient_email)
        }

        require_owner(recipient_email)
        val encrypted = DoubleRatchet.encrypt(state, body)
        val key_commitment = RatchetKeyCommitment.encode(encrypted.message_key)

        val recovery = try {
            seal_lane_with_heal(
                RatchetCrypto.b64_encode(encrypted.message_key),
                conversation_id,
                sender_identity_public,
                recipient_email,
                recovery_keys,
                sender_identity_jwk,
                RecoveryLane.Transcript(
                    dh_public = encrypted.header.dh_public,
                    previous_chain_length = encrypted.header.previous_chain_length,
                    message_number = encrypted.header.message_number,
                    nonce = RatchetCrypto.b64_encode(encrypted.nonce),
                    sent_at = System.currentTimeMillis(),
                ),
                heal_sender_jwk,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (changed: QueuedSendOwnerChangedException) {
            throw changed
        } catch (unavailable: RecipientLookupUnavailableException) {
            throw unavailable
        } catch (refused: RecipientLaneKeyRejectedException) {
            throw refused
        } catch (t: Throwable) {
            throw RecoveryLaneSealFailedException(recipient_email, t)
        } finally {
            encrypted.message_key.fill(0)
        }

        require_owner(recipient_email)
        state_store.save_replacing(loaded_state, state)
        require_owner(recipient_email)
        syncer.sync(conversation_id, state)

        val data = RatchetRecipientData(
            ephemeral_key = ephemeral_b64,
            header = encrypted.header,
            ciphertext = RatchetCrypto.b64_encode(encrypted.ciphertext),
            nonce = RatchetCrypto.b64_encode(encrypted.nonce),
            pq_ciphertext = pq_ciphertext_b64,
            pq_key_id = pq_key_id,
            x3dh_v = x3dh_version,
            opk_id = one_time_prekey_id,
            spk_id = signed_prekey_id,
            ifp = initiator_fingerprint.takeIf { (x3dh_version ?: X3dh.VERSION_LEGACY) >= HandshakeV5.VERSION },
            kc = key_commitment,
            recovery = recovery?.let {
                RecoveryLaneData(
                    v = it.v,
                    epk = it.epk,
                    kem_ct = it.kem_ct,
                    ciphertext = it.ciphertext,
                    nonce = it.nonce,
                    rid = it.rid,
                    sct = it.sct,
                    snonce = it.snonce,
                    t = it.t,
                    lk = it.lk,
                )
            },
        )
        return RecipientEncryption(
            data,
            post_quantum_status,
            state.bootstrap?.recipient_identity_key ?: state.remote_identity_key,
        )
    }

    private suspend fun seal_lane_with_heal(
        message_key: String,
        conversation_id: String,
        sender_identity_public: String,
        recipient_email: String,
        recipient: RecoveryLane.RecipientKeys,
        sender_identity_jwk: String,
        transcript: RecoveryLane.Transcript,
        heal_sender_jwk: suspend () -> String?,
    ): RecoveryLane.Data? {
        val lane_key = lane_key_store.fetch_recipient_lane_key(recipient.identity_public, recipient_email)
        require_owner(recipient_email)
        val lane_owner = lane_drop_owner { session_key_store.get_user_id() }
        if (lane_key != null) {
            identity_pins.pin_lane_key(recipient_email)
            RecoveryLaneDrops.note_key_present(lane_owner, recipient_email)
        } else {
            when (identity_pins.lane_key_pin(recipient_email)) {
                LaneSenderPin.UNPINNED -> Unit
                LaneSenderPin.PINNED -> {
                    RecoveryLaneDrops.note_drop(lane_owner, recipient_email)
                    return null
                }
                LaneSenderPin.UNREADABLE -> return null
            }
        }
        val seal = { identity_jwk: String ->
            if (lane_key != null) {
                RecoveryLaneKeyed.seal(message_key, conversation_id, sender_identity_public, identity_jwk, lane_key, transcript)
            } else {
                RecoveryLane.seal(message_key, conversation_id, sender_identity_public, recipient, identity_jwk, transcript)
            }
        }
        try {
            return seal(sender_identity_jwk)
        } catch (_: RecoveryLane.SenderKeyMissingException) {
        }
        val healed = heal_sender_jwk() ?: return null
        require_owner(recipient_email)
        return try {
            seal(healed)
        } catch (_: RecoveryLane.SenderKeyMissingException) {
            null
        }
    }

    private suspend fun healed_sender_jwk(
        sender_email: String,
        sender_identity_public: String,
        sender_identity_jwk: String,
    ): String? {
        val healed = try {
            sender_key_heal.heal()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
        if (!healed) return null
        val reloaded = try {
            address_directory.resolve_sender_identity(sender_email)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return null
        if (reloaded.identity_public != sender_identity_public || reloaded.identity_jwk == sender_identity_jwk) return null
        return reloaded.identity_jwk
    }

    private fun resolve_recovery_lane_keys(
        bundle: PrekeyBundleResponse?,
        bootstrap: BootstrapData?,
    ): RecoveryLane.RecipientKeys? {
        val identity_public = bundle?.kem_identity_key
            ?: bootstrap?.recipient_identity_key
            ?: return null
        if (identity_public.isBlank()) return null

        val pq_identity_public = RecoveryLanePolicy.lane_pq_identity_key(
            identity_public,
            bundle?.pq_kem_public_key,
            bootstrap,
        )

        return RecoveryLane.RecipientKeys(identity_public, pq_identity_public)
    }
}
