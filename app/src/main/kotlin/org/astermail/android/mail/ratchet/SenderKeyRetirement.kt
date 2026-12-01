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

import org.astermail.android.api.ratchet.RatchetIdentityHistoryEntry
import java.time.OffsetDateTime

enum class SenderKeyStanding { CURRENT, IN_WINDOW, RETIRED, UNDATED, UNLISTED, UNAVAILABLE }

object SenderKeyRetirement {
    const val RETIREMENT_GRACE_US: Long = 10L * 60L * 1_000_000L

    fun published_at_us(value: String?): Long? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val instant = OffsetDateTime.parse(text).toInstant()
            Math.addExact(Math.multiplyExact(instant.epochSecond, 1_000_000L), instant.nano / 1_000L)
        }.getOrNull()
    }

    fun retired_at_us(identity_key: String, entries: List<RatchetIdentityHistoryEntry>): Long? {
        val own = entries.filter { it.kem_identity_key == identity_key }
        if (own.isEmpty()) return null
        val last_seen = own.map { published_at_us(it.last_published_at) ?: return null }.maxOrNull() ?: return null
        val successor = entries
            .filter { !it.kem_identity_key.isNullOrBlank() && it.kem_identity_key != identity_key }
            .mapNotNull { published_at_us(it.first_published_at) }
            .filter { it >= last_seen }
            .minOrNull()
        return successor ?: last_seen
    }

    fun first_published_at_us(identity_key: String, entries: List<RatchetIdentityHistoryEntry>): Long? {
        val own = entries.filter { it.kem_identity_key == identity_key }
        if (own.isEmpty()) return null
        return own.map { published_at_us(it.first_published_at) ?: return null }.minOrNull()
    }

    fun history_standing(
        identity_key: String,
        entries: List<RatchetIdentityHistoryEntry>,
        received_at_us: Long?,
    ): SenderKeyStanding {
        if (entries.none { it.kem_identity_key == identity_key }) return SenderKeyStanding.UNLISTED
        val retired_at = retired_at_us(identity_key, entries) ?: return SenderKeyStanding.UNDATED
        val first_seen = first_published_at_us(identity_key, entries) ?: return SenderKeyStanding.UNDATED
        if (received_at_us == null) return SenderKeyStanding.UNDATED
        val opens_at = runCatching { Math.subtractExact(first_seen, RETIREMENT_GRACE_US) }.getOrDefault(Long.MIN_VALUE)
        if (received_at_us < opens_at) return SenderKeyStanding.RETIRED
        val closes_at = runCatching { Math.addExact(retired_at, RETIREMENT_GRACE_US) }.getOrDefault(Long.MAX_VALUE)
        return if (received_at_us <= closes_at) SenderKeyStanding.IN_WINDOW else SenderKeyStanding.RETIRED
    }

    fun current_standing(
        identity_key: String,
        entries: List<RatchetIdentityHistoryEntry>,
        received_at_us: Long,
    ): SenderKeyStanding {
        val first_seen = runCatching { first_published_at_us(identity_key, entries) }.getOrNull()
            ?: return SenderKeyStanding.CURRENT
        val opens_at = runCatching { Math.subtractExact(first_seen, RETIREMENT_GRACE_US) }.getOrDefault(Long.MIN_VALUE)
        return if (received_at_us < opens_at) SenderKeyStanding.RETIRED else SenderKeyStanding.CURRENT
    }

    fun confirms(standing: SenderKeyStanding?): Boolean =
        standing == SenderKeyStanding.CURRENT || standing == SenderKeyStanding.IN_WINDOW

    fun is_retired(standing: SenderKeyStanding?): Boolean =
        standing == SenderKeyStanding.RETIRED || standing == SenderKeyStanding.UNDATED
}
