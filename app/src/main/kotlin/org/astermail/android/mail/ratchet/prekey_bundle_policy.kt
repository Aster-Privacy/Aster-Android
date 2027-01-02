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

object PrekeyBundlePolicy {
    const val require_verified_prekey_bundle: Boolean = true
}

class RecipientEntryMissingException(
    recipient: String?,
) : RatchetEncryptionException(recipient, "no prekey bundle available for recipient")

class RecipientEntryWithheldException(
    recipient: String?,
) : RatchetEncryptionException(recipient, "no prekey bundle available for a known recipient")

class RecipientLookupUnavailableException(
    recipient: String?,
    cause: Throwable? = null,
) : RatchetEncryptionException(recipient, "recipient lookup unavailable", cause)

class RecipientLaneKeyRejectedException(
    recipient: String?,
) : RatchetEncryptionException(recipient, "recipient lane key record refused")

class RecoveryLaneSealFailedException(
    recipient: String?,
    cause: Throwable?,
) : RatchetEncryptionException(recipient, "recovery lane could not be sealed", cause)

class OwnAddressBundleMissingException(
    recipient: String?,
) : RatchetEncryptionException(recipient, "no prekey bundle available for recipient")

class OwnAddressBundleRefusedException(
    recipient: String?,
) : RatchetEncryptionException(recipient, "own address prekey bundle refused")

class UnverifiedPrekeyBundleException(
    recipient: String?,
) : RatchetEncryptionException(recipient, "recipient prekey bundle is not verified")

class RecipientPublicKeyMissingException(
    val recipients: List<String>,
) : Exception("no public key for ${recipients.joinToString(", ")}")

class RecipientRouteUnconfirmedException(
    val recipients: List<String>,
) : Exception("delivery route not confirmed for ${recipients.joinToString(", ")}")

class PgpFallbackSealException(message: String) : Exception(message)

const val OWNER_KEY_SEND_PIN_WINDOW_MS = 10L * 60L * 1000L

fun owner_key_pinned_during_send(pinned_at: Long?, now_ms: Long): Boolean =
    pinned_at != null && now_ms >= pinned_at && now_ms - pinned_at < OWNER_KEY_SEND_PIN_WINDOW_MS

fun prekey_bundle_needs_pgp_fallback(
    require_verified: Boolean,
    result: PrekeyBindingResult,
    pinned_owner: String?,
    served_owner: String?,
): Boolean {
    if (!require_verified) return false
    return when (result) {
        PrekeyBindingResult.UNSIGNED_LEGACY -> owner_key_trusted(pinned_owner, served_owner)
        PrekeyBindingResult.UNVERIFIABLE -> pinned_owner.isNullOrBlank()
        else -> false
    }
}

fun bundle_signs_pq_identity(signature_covers_pq_identity: Boolean, pq_identity_raw: ByteArray?): Boolean =
    signature_covers_pq_identity && pq_identity_raw?.size == X3dh.ML_KEM_768_EK_LEN

fun signed_pq_identity_dropped(pq_signed_seen: Boolean, signs_pq: Boolean): Boolean = pq_signed_seen && !signs_pq

fun bundle_below_signed_key_policy(require_signed_keys: Boolean, signs_pq: Boolean): Boolean =
    require_signed_keys && !signs_pq

const val OWNER_PIN_SEPARATOR = '|'

fun owner_pin_conflicted(pin: String?): Boolean = pin?.contains(OWNER_PIN_SEPARATOR) == true

fun account_binding_trusted(trust: DirectoryTrust): Boolean = trust == DirectoryTrust.ACCOUNT

fun post_quantum_status_with_floor(
    status: PostQuantumRecipientStatus,
    pq_signed_seen: Boolean,
): PostQuantumRecipientStatus = if (pq_signed_seen) PostQuantumRecipientStatus.DOWNGRADED else status

fun responder_pq_identity_targets(published: List<ByteArray>): List<ByteArray?> =
    if (published.isEmpty()) listOf(null) else published

fun owner_key_trusted(pinned_owner: String?, served_owner: String?): Boolean {
    if (pinned_owner.isNullOrBlank()) return true
    return !served_owner.isNullOrBlank() && served_owner.equals(pinned_owner, ignoreCase = true)
}

const val OWN_ADDRESS_BUNDLE_MISSING_WARNING =
    "the sending address has no published prekey bundle, so the copy for that address was left out of the message"

const val ONE_TIME_PREKEY_WITHHELD_WARNING =
    "a recipient server sent no one-time prekey, so the message was sealed with the signed prekey alone and has downgraded forward secrecy for its first reply"

suspend fun seal_internal_body(
    recipients: List<String>,
    allow_non_post_quantum: Boolean,
    seal_ratchet: suspend (without_one_time: Boolean) -> String?,
    seal_pgp: suspend () -> String,
    warn: (String) -> Unit = {},
    is_known_recipient: suspend (String) -> Boolean = { false },
    current_identities: suspend () -> Map<String, String> = { emptyMap() },
    refuses_classical: suspend (String) -> Boolean = { false },
): String? {
    return try {
        try {
            try {
                seal_ratchet(false)
            } catch (withheld: OneTimePrekeyWithheldException) {
                seal_ratchet(false)
            }
        } catch (withheld: OneTimePrekeyWithheldException) {
            warn(ONE_TIME_PREKEY_WITHHELD_WARNING)
            seal_ratchet(true)
        }
    } catch (e: RatchetEncryptionException) {
        if (
            e !is UnverifiedPrekeyBundleException &&
            e !is RecipientEntryMissingException &&
            e !is RecoveryLaneDowngradeException &&
            e !is RecoveryLaneSealFailedException
        ) {
            throw e
        }
        refuse_known_recipients(recipients, is_known_recipient, e)
        recipients.firstOrNull { refuses_classical(it) }?.let { throw HandshakeFloorRefusedException(it) }
        val consent = if (allow_non_post_quantum) current_post_quantum_consent() else null
        val shown = if (consent == null) {
            recipients.associate { consent_recipient_key(it) to NO_BUNDLE_IDENTITY }
        } else {
            fallback_identities(recipients, current_identities())
        }
        val uncovered = recipients.filterNot { recipient ->
            consent?.covers(recipient, shown[consent_recipient_key(recipient)]) == true
        }
        if (uncovered.isNotEmpty()) {
            throw PostQuantumUnavailableException(
                uncovered,
                uncovered.associate { consent_recipient_key(it) to (shown[consent_recipient_key(it)] ?: NO_BUNDLE_IDENTITY) },
                unverified = uncovered,
            )
        }
        seal_pgp()
    }
}

private suspend fun refuse_known_recipients(
    recipients: List<String>,
    is_known_recipient: suspend (String) -> Boolean,
    refusal: RatchetEncryptionException,
) {
    var review: AccountKeyReviewException? = null
    for (recipient in recipients) {
        val known = try {
            is_known_recipient(recipient)
        } catch (e: AccountKeyReviewException) {
            review = review ?: e
            false
        }
        if (known) throw refusal
    }
    review?.let { throw it }
}

internal fun fallback_identities(
    recipients: List<String>,
    evaluated: Map<String, String>,
): Map<String, String> {
    val normalized = evaluated.entries
        .filter { it.value.isNotBlank() }
        .associate { consent_recipient_key(it.key) to it.value }
    return recipients.associate { recipient ->
        val key = consent_recipient_key(recipient)
        key to (normalized[key] ?: NO_BUNDLE_IDENTITY)
    }
}

suspend fun seal_pgp_for_recipients(
    recipients: List<String>,
    own_public_key: String?,
    fetch_public_key: suspend (String) -> String?,
    is_owner_key_trusted: (String, String) -> Boolean,
    require_compared: (String) -> Unit,
    require_usable_key: suspend (String, String) -> Unit,
    can_encrypt_to: (String) -> Boolean,
    encrypt_and_sign: (List<String>) -> String?,
): String {
    val keys = ArrayList<String>()
    val missing = ArrayList<String>()
    val seen = HashSet<String>()
    for (recipient in recipients) {
        if (!seen.add(trim_lookup_address(recipient).lowercase(java.util.Locale.ROOT))) continue
        val key = fetch_public_key(recipient)?.takeIf { it.isNotBlank() && can_encrypt_to(it) }
        if (key == null) {
            missing.add(recipient)
            continue
        }
        if (!is_owner_key_trusted(recipient, key)) {
            throw RecipientKeyUntrustedException(recipient, "recipient key is not trusted")
        }
        require_compared(recipient)
        require_usable_key(recipient, key)
        if (key !in keys) keys.add(key)
    }
    if (missing.isNotEmpty()) throw RecipientPublicKeyMissingException(missing)
    if (keys.isEmpty()) throw RecipientPublicKeyMissingException(recipients)
    val own = own_public_key?.takeIf { it.isNotBlank() && can_encrypt_to(it) }
        ?: throw PgpFallbackSealException("sender public key unavailable")
    if (own !in keys) keys.add(own)
    return encrypt_and_sign(keys) ?: throw PgpFallbackSealException("pgp encryption failed")
}

private fun is_lookup_space(c: Char): Boolean = when (c.code) {
    in 0x09..0x0D, 0x20, 0x85, 0xA0, 0x1680, in 0x2000..0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000 -> true
    else -> false
}

fun trim_lookup_address(address: String): String = address.trim(::is_lookup_space)

fun recipient_lookup_address(email: String): String {
    val normalized = trim_lookup_address(email).lowercase(java.util.Locale.ROOT)
    val at = normalized.lastIndexOf('@')
    if (at < 0) return normalized
    val base = normalized.substring(0, at).substringBefore('+')
    if (base.isEmpty()) return normalized
    return base + normalized.substring(at)
}

fun recipient_lookup_username(address: String): String {
    val normalized = trim_lookup_address(address).lowercase(java.util.Locale.ROOT)
    val at = normalized.lastIndexOf('@')
    if (at < 0) return ""
    return normalized.substring(0, at).substringBefore('+')
}

fun downgraded_bundle_refused(remembered_x3dh_version: Int): Boolean =
    remembered_x3dh_version >= HandshakeV5.VERSION

enum class AccountKeyStanding { PROVEN, APPROVED, UNPROVEN }

suspend fun require_usable_account_key(pins: RatchetIdentityPinStore, recipient: String, served: String?) {
    when (pins.account_key_standing(recipient, served.orEmpty())) {
        AccountKeyStanding.PROVEN -> Unit
        AccountKeyStanding.APPROVED -> note_account_key_use(recipient, served.orEmpty())
        AccountKeyStanding.UNPROVEN -> throw AccountKeyReviewException(recipient, served.orEmpty())
    }
}

enum class AttachmentKeyVerdict { ALLOWED, UNCONFIRMED, CHANGED, COMPARISON_REQUIRED }

suspend fun attachment_key_verdict(
    pins: RatchetIdentityPinStore,
    recipient: String,
    served: String?,
    known_contact: Boolean,
): AttachmentKeyVerdict {
    val owner_pin = pins.owner_key_pin(recipient)?.takeIf { it.isNotBlank() }
    val expected = owner_pin ?: pins.attachment_key_pin(recipient)?.takeIf { it.isNotBlank() }
    if (expected == null) {
        if (known_contact) return AttachmentKeyVerdict.UNCONFIRMED
        if (pins.requires_comparison(recipient, account_key_only = true)) {
            return AttachmentKeyVerdict.COMPARISON_REQUIRED
        }
        served?.let { pins.save_attachment_key_if_absent(recipient, it) }
        return AttachmentKeyVerdict.ALLOWED
    }
    if (owner_key_trusted(expected, served)) {
        return if (pins.requires_comparison(recipient, account_key_only = true)) {
            AttachmentKeyVerdict.COMPARISON_REQUIRED
        } else {
            AttachmentKeyVerdict.ALLOWED
        }
    }
    if (owner_pin != null) return AttachmentKeyVerdict.CHANGED
    val is_open = served != null && pins.account_key_standing(recipient, served) == AccountKeyStanding.UNPROVEN
    return if (is_open) AttachmentKeyVerdict.ALLOWED else AttachmentKeyVerdict.UNCONFIRMED
}
