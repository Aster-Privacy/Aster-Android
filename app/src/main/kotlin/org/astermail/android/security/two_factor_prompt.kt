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

package org.astermail.android.security

import java.time.Instant
import java.time.OffsetDateTime

const val two_factor_prompt_min_account_age_ms: Long = 24L * 60 * 60 * 1000
const val two_factor_prompt_first_snooze_ms: Long = 14L * 24 * 60 * 60 * 1000
const val two_factor_prompt_permanent_snooze_ms: Long = 253402300799000L

data class TwoFactorPromptSignals(
    val created_at_ms: Long?,
    val totp_enabled: Boolean?,
    val hardware_key_count: Int?,
)

fun parse_account_created_at_ms(raw: String?): Long? {
    if (raw.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
}

fun should_show_two_factor_prompt(
    now_ms: Long,
    created_at_ms: Long?,
    totp_enabled: Boolean?,
    hardware_key_count: Int?,
    snoozed_until_ms: Long,
): Boolean {
    if (created_at_ms == null || totp_enabled == null || hardware_key_count == null) return false
    if (now_ms - created_at_ms < two_factor_prompt_min_account_age_ms) return false
    if (totp_enabled) return false
    if (hardware_key_count > 0) return false
    return snoozed_until_ms < now_ms
}

fun next_two_factor_snooze(now_ms: Long, current_snoozed_until_ms: Long): Long =
    if (current_snoozed_until_ms == 0L) now_ms + two_factor_prompt_first_snooze_ms
    else two_factor_prompt_permanent_snooze_ms
