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

enum class IdentityPinDecision {
    PIN_FIRST,
    KEEP,
    FLAG_DRIFT,
}

enum class OwnerKeyDecision {
    ACCEPT,
    PIN_FIRST,
    UNAVAILABLE,
    UNTRUSTED,
}

enum class IdentitySighting {
    CHAINED,
    BOOTSTRAP,
    RECOVERY_LANE,
}

enum class SenderIdentityContinuity {
    KNOWN,
    NEW,
    CHANGED,
}

enum class SavedKeyState {
    ABSENT,
    FOUND,
    CONFLICT,
    UNREADABLE,
}

enum class SavedKeyCheck {
    FIRST,
    MATCH,
    CHANGED,
    UNREADABLE,
}

data class EntryEndorsementBasis(
    val endorsers: List<String>,
    val account_fingerprints: List<String>,
)

object RatchetIdentityPinRules {

    private const val account_prefix = "acct/"

    const val max_retired_identities = 32

    fun retire_fingerprints(
        retired_fingerprints: List<String>,
        pinned_fingerprint: String?,
        replaced_fingerprints: List<String?>,
    ): List<String> {
        val pinned = pinned_fingerprint?.takeIf { it.isNotBlank() }
        return merge_remembered(listOf(retired_fingerprints, replaced_fingerprints.filterNotNull()), Int.MAX_VALUE)
            .filter { it != pinned }
            .takeLast(max_retired_identities)
    }

    fun has_identity_history(
        rooted: Boolean,
        confirmed: Boolean,
        retired_fingerprints: List<String>,
        rotated: Boolean = false,
    ): Boolean =
        rooted || confirmed || rotated || retired_fingerprints.isNotEmpty()

    fun entry_endorsement_basis(
        pinned_fingerprint: String?,
        remembered_fingerprints: List<String>,
        retired_fingerprints: List<String>,
        has_history: Boolean,
        candidate_fingerprint: String?,
    ): EntryEndorsementBasis? {
        if (candidate_fingerprint.isNullOrBlank()) return null
        if (candidate_fingerprint in retired_fingerprints) return null
        val pinned = pinned_fingerprint?.takeIf { it.isNotBlank() }
        if (pinned != null) {
            return EntryEndorsementBasis(
                endorsers = listOf(pinned),
                account_fingerprints = if (has_history) emptyList() else listOf(pinned),
            )
        }
        val known = remembered_fingerprints.filter { it.isNotBlank() && it !in retired_fingerprints }.distinct()
        if (known.isEmpty()) return null
        return EntryEndorsementBasis(
            endorsers = known,
            account_fingerprints = if (has_history) emptyList() else known,
        )
    }

    fun records_identity(sighting: IdentitySighting, bootstrap_already_accepted: Boolean): Boolean = when (sighting) {
        IdentitySighting.CHAINED -> false
        IdentitySighting.BOOTSTRAP -> !bootstrap_already_accepted
        IdentitySighting.RECOVERY_LANE -> false
    }

    fun decide(stored_fingerprint: String?, current_fingerprint: String): IdentityPinDecision = when {
        stored_fingerprint.isNullOrBlank() -> IdentityPinDecision.PIN_FIRST
        stored_fingerprint == current_fingerprint -> IdentityPinDecision.KEEP
        else -> IdentityPinDecision.FLAG_DRIFT
    }

    fun decide_owner_key(
        pinned_fingerprint: String?,
        served_fingerprint: String?,
        binding: PrekeyBindingResult,
    ): OwnerKeyDecision = when {
        binding == PrekeyBindingResult.INVALID -> OwnerKeyDecision.UNTRUSTED
        pinned_fingerprint.isNullOrBlank() ->
            if (binding == PrekeyBindingResult.VERIFIED && !served_fingerprint.isNullOrBlank()) {
                OwnerKeyDecision.PIN_FIRST
            } else {
                OwnerKeyDecision.ACCEPT
            }
        served_fingerprint.isNullOrBlank() -> OwnerKeyDecision.UNAVAILABLE
        !served_fingerprint.equals(pinned_fingerprint, ignoreCase = true) -> OwnerKeyDecision.UNTRUSTED
        binding == PrekeyBindingResult.VERIFIED -> OwnerKeyDecision.ACCEPT
        else -> OwnerKeyDecision.UNTRUSTED
    }

    fun check_saved_key(
        state: SavedKeyState,
        saved_fingerprint: String?,
        served_fingerprint: String?,
    ): SavedKeyCheck = when {
        served_fingerprint.isNullOrBlank() -> SavedKeyCheck.UNREADABLE
        state == SavedKeyState.UNREADABLE -> SavedKeyCheck.UNREADABLE
        state == SavedKeyState.CONFLICT -> SavedKeyCheck.CHANGED
        state == SavedKeyState.ABSENT || saved_fingerprint.isNullOrBlank() -> SavedKeyCheck.FIRST
        saved_fingerprint.equals(served_fingerprint, ignoreCase = true) -> SavedKeyCheck.MATCH
        else -> SavedKeyCheck.CHANGED
    }

    fun signature_trusted(check: SavedKeyCheck?): Boolean =
        check == SavedKeyCheck.FIRST || check == SavedKeyCheck.MATCH

    fun stored_continuity(
        remembered_fingerprints: List<String>?,
        pinned_fingerprint: String?,
        pin_readable: Boolean,
        current_fingerprint: String?,
        retired_fingerprints: List<String> = emptyList(),
    ): SenderIdentityContinuity {
        if (current_fingerprint.isNullOrBlank()) return SenderIdentityContinuity.NEW
        if (current_fingerprint in retired_fingerprints) return SenderIdentityContinuity.CHANGED
        if (remembered_fingerprints != null && pin_readable) {
            return continuity(remembered_fingerprints, pinned_fingerprint, current_fingerprint, retired_fingerprints)
        }
        val known = remembered_fingerprints.orEmpty().contains(current_fingerprint) ||
            pinned_fingerprint == current_fingerprint
        return if (known) SenderIdentityContinuity.KNOWN else SenderIdentityContinuity.CHANGED
    }

    fun outgoing_outcome(
        remembered_fingerprints: List<String>?,
        pinned_fingerprint: String?,
        current_fingerprint: String?,
        retired_fingerprints: List<String> = emptyList(),
    ): IdentityPinOutcome {
        if (current_fingerprint.isNullOrBlank()) return IdentityPinOutcome.CHANGED
        if (current_fingerprint in retired_fingerprints) return IdentityPinOutcome.CHANGED
        val pinned = pinned_fingerprint?.takeIf { it.isNotBlank() }
        if (pinned != null) {
            return if (pinned == current_fingerprint) IdentityPinOutcome.UNCHANGED else IdentityPinOutcome.CHANGED
        }
        val remembered = remembered_fingerprints ?: return IdentityPinOutcome.CHANGED
        return if ((remembered.isEmpty() && retired_fingerprints.isEmpty()) || current_fingerprint in remembered) {
            IdentityPinOutcome.FIRST_CONTACT
        } else {
            IdentityPinOutcome.CHANGED
        }
    }

    fun merge_remembered(lists: List<List<String>>, limit: Int): List<String> =
        lists.flatten().filter { it.isNotBlank() }.asReversed().distinct().asReversed().takeLast(limit)

    fun continuity(
        remembered_fingerprints: List<String>,
        pinned_fingerprint: String?,
        current_fingerprint: String?,
        retired_fingerprints: List<String> = emptyList(),
    ): SenderIdentityContinuity {
        if (current_fingerprint.isNullOrBlank()) return SenderIdentityContinuity.NEW
        if (current_fingerprint in retired_fingerprints) return SenderIdentityContinuity.CHANGED
        if (current_fingerprint in remembered_fingerprints) return SenderIdentityContinuity.KNOWN
        val pinned = pinned_fingerprint?.takeIf { it.isNotBlank() }
        if (pinned == current_fingerprint) return SenderIdentityContinuity.KNOWN
        return if (remembered_fingerprints.isNotEmpty() || pinned != null || retired_fingerprints.isNotEmpty()) {
            SenderIdentityContinuity.CHANGED
        } else {
            SenderIdentityContinuity.NEW
        }
    }

    fun remember_fingerprint(remembered_fingerprints: List<String>, fingerprint: String, limit: Int): List<String> =
        (remembered_fingerprints.filter { it != fingerprint } + fingerprint).takeLast(limit)

    fun pq_prekey_accepts(consumed_by_ephemeral_key: String?, ephemeral_key: String): Boolean =
        consumed_by_ephemeral_key.isNullOrBlank() || consumed_by_ephemeral_key == ephemeral_key

    fun scoped_key(account_id: String?, legacy_key: String): String {
        val scope = account_id?.trim().orEmpty()
        return if (scope.isEmpty()) legacy_key else "$account_prefix$scope/$legacy_key"
    }

    fun is_account_scoped(key: String): Boolean = key.startsWith(account_prefix)

    fun account_key_prefix(account_id: String): String = "$account_prefix${account_id.trim()}/"

    fun belongs_to_account(key: String, account_id: String): Boolean =
        account_id.isNotBlank() && key.startsWith(account_key_prefix(account_id))

    const val signed_at_skew_ms: Long = 60L * 60L * 1000L

    fun is_rolled_back_bundle(
        stored_digest: String?,
        stored_signed_at: Long?,
        keys_digest: String,
        signed_at: Long,
        now_ms: Long,
    ): Boolean =
        !stored_digest.isNullOrEmpty() &&
            stored_signed_at != null &&
            stored_digest != keys_digest &&
            signed_at + signed_at_skew_ms < minOf(stored_signed_at, now_ms)

    fun ec_prekey_accepts(consumer: String?, ephemeral_key_b64: String): Boolean =
        consumer.isNullOrBlank() || consumer == ephemeral_key_b64
}
