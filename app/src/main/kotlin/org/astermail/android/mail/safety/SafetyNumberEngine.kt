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

package org.astermail.android.mail.safety

import org.astermail.android.mail.ratchet.IdentityProofStatus
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import org.astermail.android.mail.ratchet.trim_lookup_address

enum class SafetyNumberState {
    UNVERIFIED,
    VERIFIED,
    CHANGED,
}

enum class SafetyNumberComparison {
    SAVED,
    UNCONFIRMABLE,
    FAILED,
}

enum class SafetyNumberHold {
    NONE,
    COMPARE,
    REMOVE,
}

enum class SafetyNumberAction {
    SEND_AGAIN,
    COMPARE,
    REMOVE,
}

fun safety_number_actions(
    view: SafetyNumberView?,
    is_held: Boolean,
    can_remove: Boolean,
    from_send: Boolean,
): List<SafetyNumberAction> = when {
    from_send && !is_held -> listOf(SafetyNumberAction.SEND_AGAIN)
    is_held && view?.can_compare != true -> listOf(SafetyNumberAction.REMOVE)
    is_held -> listOf(SafetyNumberAction.COMPARE, SafetyNumberAction.REMOVE)
    view == null -> if (can_remove) listOf(SafetyNumberAction.REMOVE) else emptyList()
    view.state == SafetyNumberState.VERIFIED -> listOf(SafetyNumberAction.REMOVE)
    can_remove -> listOf(SafetyNumberAction.COMPARE, SafetyNumberAction.REMOVE)
    else -> listOf(SafetyNumberAction.COMPARE)
}

data class SafetyNumberRecord(
    val own_fingerprint: String,
    val contact_fingerprint: String,
    val verified_at: Long,
)

sealed interface SafetyNumberRecordRead {
    data object Absent : SafetyNumberRecordRead
    data class Found(val record: SafetyNumberRecord) : SafetyNumberRecordRead
    data object Unreadable : SafetyNumberRecordRead
}

sealed interface SafetyNumberContactPin {
    data object Absent : SafetyNumberContactPin
    data class Found(val fingerprint: String) : SafetyNumberContactPin
    data object Unreadable : SafetyNumberContactPin
}

data class SafetyNumberPublishedKey(
    val armored_public_key: String,
    val internal: Boolean,
)

data class SafetyNumberView(
    val email: String,
    val groups: List<String>,
    val state: SafetyNumberState,
    val own_fingerprint: String,
    val contact_fingerprint: String,
    val unpinned_key: String?,
    val can_compare: Boolean = true,
)

interface SafetyNumberSource {
    fun contact_pin(email: String): SafetyNumberContactPin
    suspend fun pin_contact_key_if_absent(email: String, fingerprint: String): Boolean
    fun read_record(email: String): SafetyNumberRecordRead
    suspend fun write_record(email: String, record: SafetyNumberRecord): Boolean
    suspend fun delete_record(email: String): Boolean
    suspend fun own_fingerprint(): String?
    fun cached_own_fingerprint(): String?
    suspend fun published_key(email: String): SafetyNumberPublishedKey?
    fun fingerprint_of(armored_public_key: String): String?
    fun identity_status(email: String, owner_fingerprint: String): IdentityProofStatus
    suspend fun confirm_identity(
        email: String,
        owner_fingerprint: String,
        user_confirmed: Boolean = false,
    ): IdentityProofStatus
    fun has_pending_change(email: String): Boolean = false
    fun requires_comparison(email: String): Boolean = false
    fun now(): Long
}

class SafetyNumberEngine(private val source: SafetyNumberSource) {

    fun read_state(raw_email: String): SafetyNumberState? {
        val email = normalize_email(raw_email) ?: return null
        return try {
            val record = when (val read = source.read_record(email)) {
                SafetyNumberRecordRead.Absent -> return SafetyNumberState.UNVERIFIED
                SafetyNumberRecordRead.Unreadable -> return null
                is SafetyNumberRecordRead.Found -> read.record
            }
            val pinned = when (val pin = source.contact_pin(email)) {
                SafetyNumberContactPin.Absent -> return SafetyNumberState.UNVERIFIED
                SafetyNumberContactPin.Unreadable -> return null
                is SafetyNumberContactPin.Found -> normalize_fingerprint(pin.fingerprint) ?: return null
            }
            val own = source.cached_own_fingerprint()?.let { normalize_fingerprint(it) }
                ?: normalize_fingerprint(record.own_fingerprint)
                ?: return null
            state_of(email, record, own, pinned)
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun check_state(raw_email: String): SafetyNumberState? {
        val shown = read_state(raw_email)
        val email = normalize_email(raw_email) ?: return shown
        if (shown != null && !(shown == SafetyNumberState.CHANGED && source.has_pending_change(email))) return shown
        return guarded {
            val pin = source.contact_pin(email) as? SafetyNumberContactPin.Found ?: return@guarded null
            val pinned = normalize_fingerprint(pin.fingerprint) ?: return@guarded null
            if (source.confirm_identity(email, pinned) == IdentityProofStatus.UNSIGNED) {
                SafetyNumberState.CHANGED
            } else {
                read_state(email)
            }
        }
    }

    suspend fun load(raw_email: String): SafetyNumberView? {
        val email = normalize_email(raw_email) ?: return null
        return guarded {
            val published = source.published_key(email) ?: return@guarded null
            if (published.armored_public_key.isBlank() || !published.internal) return@guarded null
            val own = source.own_fingerprint()?.let { normalize_fingerprint(it) } ?: return@guarded null
            val pinned = when (val pin = source.contact_pin(email)) {
                SafetyNumberContactPin.Absent -> null
                SafetyNumberContactPin.Unreadable -> return@guarded null
                is SafetyNumberContactPin.Found -> normalize_fingerprint(pin.fingerprint) ?: return@guarded null
            }
            val contact = pinned
                ?: source.fingerprint_of(published.armored_public_key)?.let { normalize_fingerprint(it) }
                ?: return@guarded null
            val own_bytes = SafetyNumber.hex_fingerprint_bytes(own) ?: return@guarded null
            val contact_bytes = SafetyNumber.hex_fingerprint_bytes(contact) ?: return@guarded null
            val record = when (val read = source.read_record(email)) {
                SafetyNumberRecordRead.Absent -> null
                SafetyNumberRecordRead.Unreadable -> return@guarded null
                is SafetyNumberRecordRead.Found -> read.record
            }
            val unconfirmed = source.identity_status(email, contact) != IdentityProofStatus.CONFIRMED
            val checked = if (record != null && (unconfirmed || source.has_pending_change(email))) {
                guarded { source.confirm_identity(email, contact) }
            } else {
                null
            }
            val state = state_of(email, record, own, contact)
                ?: SafetyNumberState.CHANGED.takeIf { checked == IdentityProofStatus.UNSIGNED || is_held(email) }
                ?: return@guarded null
            SafetyNumberView(
                email = email,
                groups = SafetyNumber.compute(own_bytes, contact_bytes),
                state = state,
                own_fingerprint = own,
                contact_fingerprint = contact,
                unpinned_key = if (pinned == null) published.armored_public_key else null,
                can_compare = !is_unconfirmable(checked),
            )
        }
    }

    suspend fun mark_verified(view: SafetyNumberView): Boolean = compare(view) == SafetyNumberComparison.SAVED

    suspend fun compare(view: SafetyNumberView): SafetyNumberComparison {
        var proof: IdentityProofStatus? = null
        val saved = save_comparison(view) { proof = it }
        return when {
            saved -> SafetyNumberComparison.SAVED
            is_unconfirmable(proof) -> SafetyNumberComparison.UNCONFIRMABLE
            else -> SafetyNumberComparison.FAILED
        }
    }

    fun is_held(raw_email: String): Boolean {
        val email = normalize_email(raw_email) ?: return false
        return runCatching { source.requires_comparison(email) }.getOrDefault(true)
    }

    suspend fun check_hold(raw_email: String): SafetyNumberHold {
        val email = normalize_email(raw_email) ?: return SafetyNumberHold.NONE
        if (!is_held(email)) return SafetyNumberHold.NONE
        val proof = guarded {
            (source.contact_pin(email) as? SafetyNumberContactPin.Found)
                ?.let { normalize_fingerprint(it.fingerprint) }
                ?.let { source.confirm_identity(email, it) }
        }
        return when {
            !is_held(email) -> SafetyNumberHold.NONE
            is_unconfirmable(proof) -> SafetyNumberHold.REMOVE
            else -> SafetyNumberHold.COMPARE
        }
    }

    private fun is_unconfirmable(proof: IdentityProofStatus?): Boolean =
        proof == IdentityProofStatus.UNSIGNED || proof == IdentityProofStatus.UNPUBLISHED

    fun is_record_unreadable(raw_email: String): Boolean {
        val email = normalize_email(raw_email) ?: return false
        return runCatching { source.read_record(email) }.getOrNull() == SafetyNumberRecordRead.Unreadable
    }

    private suspend fun save_comparison(
        view: SafetyNumberView,
        on_proof: (IdentityProofStatus) -> Unit,
    ): Boolean = guarded {
        if (view.unpinned_key != null) {
            val served = source.fingerprint_of(view.unpinned_key)?.let { normalize_fingerprint(it) }
            if (served != view.contact_fingerprint) return@guarded false
            if (!source.pin_contact_key_if_absent(view.email, served)) return@guarded false
        }
        val pinned = when (val pin = source.contact_pin(view.email)) {
            is SafetyNumberContactPin.Found -> normalize_fingerprint(pin.fingerprint)
            else -> null
        }
        if (pinned == null || pinned != view.contact_fingerprint) return@guarded false
        if (source.has_pending_change(view.email)) {
            on_proof(source.confirm_identity(view.email, pinned, user_confirmed = true))
            if (source.has_pending_change(view.email)) return@guarded false
        }
        val own = source.own_fingerprint()?.let { normalize_fingerprint(it) }
        if (own == null || own != view.own_fingerprint) return@guarded false
        if (source.identity_status(view.email, pinned) != IdentityProofStatus.CONFIRMED &&
            source.confirm_identity(view.email, pinned).also(on_proof) != IdentityProofStatus.CONFIRMED
        ) {
            return@guarded false
        }
        source.write_record(
            view.email,
            SafetyNumberRecord(
                own_fingerprint = view.own_fingerprint,
                contact_fingerprint = view.contact_fingerprint,
                verified_at = source.now(),
            ),
        )
    } ?: false

    suspend fun clear(raw_email: String): Boolean {
        val email = normalize_email(raw_email) ?: return false
        return guarded { source.delete_record(email) } ?: false
    }

    private fun state_of(
        email: String,
        record: SafetyNumberRecord?,
        own: String,
        contact: String,
    ): SafetyNumberState? {
        if (record == null) return SafetyNumberState.UNVERIFIED
        val same = normalize_fingerprint(record.own_fingerprint) == own &&
            normalize_fingerprint(record.contact_fingerprint) == contact
        if (!same || source.has_pending_change(email)) return SafetyNumberState.CHANGED
        return SafetyNumberState.VERIFIED.takeIf {
            source.identity_status(email, contact) == IdentityProofStatus.CONFIRMED
        }
    }

    private suspend fun <T> guarded(block: suspend () -> T?): T? = try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Throwable) {
        null
    }

    companion object {
        fun normalize_email(email: String): String? =
            trim_lookup_address(email).lowercase(Locale.ROOT).takeIf { it.isNotEmpty() && it.contains('@') }

        fun normalize_fingerprint(fingerprint: String): String? =
            fingerprint.filterNot { it.isWhitespace() || it == ':' }
                .uppercase(Locale.ROOT)
                .takeIf { it.isNotEmpty() }
    }
}
