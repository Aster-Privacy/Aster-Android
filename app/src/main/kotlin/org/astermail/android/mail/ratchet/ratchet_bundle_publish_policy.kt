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

import org.astermail.android.crypto.AccountKey

sealed class RatchetBootstrapOutcome {
    object Published : RatchetBootstrapOutcome()
    object AlreadyPublished : RatchetBootstrapOutcome()
    data class Deferred(val reason: String) : RatchetBootstrapOutcome()
    data class Failed(val reason: String) : RatchetBootstrapOutcome()
    object InFlight : RatchetBootstrapOutcome()
    object OwnerChanged : RatchetBootstrapOutcome()

    val bundle_confirmed: Boolean
        get() = this == Published || this == AlreadyPublished
}

data class PublishedRatchetBundleView(
    val identity_public_b64: String?,
    val signed_prekey_public_b64: String?,
    val pq_identity_public_b64: String?,
    val signed_prekey_signature: String? = null,
)

fun published_bundle_needs_signature(published: PublishedRatchetBundleView?): Boolean {
    val signature = published?.signed_prekey_signature ?: return false
    return !PrekeyBindingVerifier.is_pgp_signature(signature)
}

fun published_binding_covers_keys(
    signature: String?,
    identity_public_b64: String,
    signed_prekey_public_b64: String,
    pq_identity_public_b64: String,
): Boolean {
    if (signature.isNullOrBlank()) return false
    val armored = PrekeyBindingVerifier.decode_signature_field(signature) ?: return false
    val expected = PrekeyBindingSigner.canonical_binding_v2(
        identity_public_b64,
        signed_prekey_public_b64,
        pq_identity_public_b64,
    )
    return armored.lineSequence().any { it.trimEnd('\r') == expected }
}

fun published_binding_signed_by_retired_key(
    published: PublishedRatchetBundleView?,
    identity_key: String?,
    previous_keys: List<String>,
): Boolean {
    val signature = published?.signed_prekey_signature?.let(PrekeyBindingVerifier::decode_signature_field) ?: return false
    val kem_identity_key = published.identity_public_b64 ?: return false
    val signed_prekey = published.signed_prekey_public_b64 ?: return false
    if (identity_key.isNullOrBlank()) return false
    fun signed_by(armored_private_key: String): Boolean {
        val public_key = AccountKey.public_key_armored(armored_private_key) ?: return false
        return PrekeyBindingVerifier.verify(
            signature,
            public_key,
            kem_identity_key,
            signed_prekey,
            published.pq_identity_public_b64,
        ) == PrekeyBindingResult.VERIFIED
    }
    if (signed_by(identity_key)) return false
    return previous_keys.distinct().any { it != identity_key && signed_by(it) }
}

fun published_bundle_needs_resign(
    published: PublishedRatchetBundleView?,
    identity_public_b64: String,
    signed_prekey_public_b64: String,
    pq_identity_public_b64: String,
    resign_already_attempted: Boolean,
): Boolean {
    if (published_bundle_needs_signature(published)) return true
    if (resign_already_attempted) return false
    return !published_binding_covers_keys(
        published?.signed_prekey_signature,
        identity_public_b64,
        signed_prekey_public_b64,
        pq_identity_public_b64,
    )
}

fun published_bundle_matches_local(
    published: PublishedRatchetBundleView?,
    identity_public_b64: String,
    signed_prekey_public_b64: String,
    pq_identity_public_b64: String,
): Boolean {
    if (published == null) return false
    if (published.pq_identity_public_b64.isNullOrBlank()) return false
    return published.identity_public_b64 == identity_public_b64 &&
        published.signed_prekey_public_b64 == signed_prekey_public_b64 &&
        published.pq_identity_public_b64 == pq_identity_public_b64
}

fun local_pq_identity_ready(pq_identity_secret_b64: String?, pq_identity_public_b64: String?): Boolean =
    !pq_identity_secret_b64.isNullOrBlank() && !pq_identity_public_b64.isNullOrBlank()

fun ratchet_bootstrap_retry_delay_ms(attempt: Int): Long {
    val exponent = attempt.coerceIn(0, RATCHET_BOOTSTRAP_MAX_EXPONENT)
    return (RATCHET_BOOTSTRAP_BASE_DELAY_MS shl exponent).coerceAtMost(RATCHET_BOOTSTRAP_MAX_DELAY_MS)
}

const val RATCHET_REPAIR_WAIT_MS: Long = 10L * 60 * 1000

class RepairWait {
    private data class Refused(val user_id: String, val vault_nonce: String?, val at_ms: Long)

    @Volatile private var refused: Refused? = null

    fun start(user_id: String, vault_nonce: String?, now_ms: Long) {
        refused = Refused(user_id, vault_nonce, now_ms)
    }

    fun clear() {
        refused = null
    }

    fun is_waiting(user_id: String, vault_nonce: String?, now_ms: Long): Boolean {
        val last = refused ?: return false
        return last.user_id == user_id &&
            last.vault_nonce == vault_nonce &&
            now_ms - last.at_ms in 0 until RATCHET_REPAIR_WAIT_MS
    }
}

const val RATCHET_BOOTSTRAP_BASE_DELAY_MS: Long = 5_000L
const val RATCHET_BOOTSTRAP_MAX_DELAY_MS: Long = 5L * 60 * 1000
const val RATCHET_BOOTSTRAP_FOREGROUND_DEBOUNCE_MS: Long = 30_000L
private const val RATCHET_BOOTSTRAP_MAX_EXPONENT: Int = 10
