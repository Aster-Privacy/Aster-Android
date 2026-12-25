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

import org.astermail.android.BuildConfig

object HandshakeFloorSwitch {
    @Volatile
    var enforced_override: Boolean? = null

    val enforced: Boolean
        get() = enforced_override ?: BuildConfig.ENFORCE_REMEMBERED_HANDSHAKE_FLOOR
}

object MinimumHandshakeSwitch {
    @Volatile
    var enforced_override: Boolean? = null

    @Volatile
    var since_ms_override: Long? = null

    val enforced: Boolean
        get() = enforced_override ?: BuildConfig.ENFORCE_MINIMUM_HANDSHAKE_VERSION

    val since_ms: Long
        get() = since_ms_override ?: BuildConfig.MINIMUM_HANDSHAKE_SINCE_MS

    val active: Boolean
        get() = enforced && since_ms > 0L
}

object MinimumHandshake {
    const val VERSION = HandshakeV5.VERSION

    fun refuses_opening(
        version: Int?,
        received_at_us: Long?,
        enforced: Boolean = MinimumHandshakeSwitch.enforced,
        since_ms: Long = MinimumHandshakeSwitch.since_ms,
    ): Boolean = applies(received_at_us, enforced, since_ms) &&
        (version ?: X3dh.VERSION_LEGACY) < VERSION

    fun refuses_recovery_copy(
        header_version: Int?,
        received_at_us: Long?,
        enforced: Boolean = MinimumHandshakeSwitch.enforced,
        since_ms: Long = MinimumHandshakeSwitch.since_ms,
    ): Boolean = applies(received_at_us, enforced, since_ms) &&
        (header_version ?: X3dh.VERSION_LEGACY) < HandshakeV5.HEADER_VERSION_BOUND

    private fun applies(received_at_us: Long?, enforced: Boolean, since_ms: Long): Boolean =
        enforced && since_ms > 0L && received_at_us != null && received_at_us / 1_000L >= since_ms
}

class HandshakeFloorRefusedException(
    recipient: String?,
) : RatchetEncryptionException(recipient, "recipient keys no longer meet the remembered handshake version")

object HandshakeFloor {
    fun minimum_first_contact_version(enforced: Boolean): Int =
        if (enforced) X3dh.VERSION_TRANSCRIPT_BOUND else X3dh.VERSION_LEGACY

    fun refuses_started_version(enforced: Boolean, started: Int, remembered: Int): Boolean =
        enforced && started < minOf(remembered, X3dh.READ_VERSION_MAX)

    fun version_to_remember(
        enforced: Boolean,
        account_bound: Boolean,
        pq_covered: Boolean,
        negotiated: Int,
    ): Int? = when {
        !enforced -> if (account_bound) HandshakeV5.VERSION else negotiated
        account_bound && pq_covered -> HandshakeV5.VERSION
        else -> null
    }

    fun refuses_classical(enforced: Boolean, is_own: Boolean, pq_signed_seen: Boolean): Boolean =
        enforced && !is_own && pq_signed_seen

    fun accepts_replacement_entry(enforced: Boolean, owner_pin: OwnerPinStatus?): Boolean =
        owner_pin == OwnerPinStatus.OK || (!enforced && owner_pin == OwnerPinStatus.FIRST)

    fun discard_started(result: X3dh.SenderResult) {
        result.shared_secret.fill(0)
        result.session_binding?.fill(0)
        result.pq_ciphertext?.fill(0)
        result.ephemeral_public_raw.fill(0)
    }
}
