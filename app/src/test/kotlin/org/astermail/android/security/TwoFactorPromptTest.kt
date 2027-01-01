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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TwoFactorPromptTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private fun eligible(
        created_at_ms: Long? = now - 2 * day,
        totp_enabled: Boolean? = false,
        hardware_key_count: Int? = 0,
        snoozed_until_ms: Long = 0,
    ) = should_show_two_factor_prompt(now, created_at_ms, totp_enabled, hardware_key_count, snoozed_until_ms)

    @Test
    fun hides_for_an_account_under_two_days_old() {
        assertFalse(eligible(created_at_ms = now - 2 * day + 1))
    }

    @Test
    fun shows_for_an_account_exactly_two_days_old() {
        assertTrue(eligible(created_at_ms = now - 2 * day))
    }

    @Test
    fun hides_when_totp_is_on() {
        assertFalse(eligible(totp_enabled = true))
    }

    @Test
    fun hides_when_a_hardware_key_is_registered() {
        assertFalse(eligible(hardware_key_count = 1))
    }

    @Test
    fun hides_while_snoozed_into_the_future() {
        assertFalse(eligible(snoozed_until_ms = now + 1))
    }

    @Test
    fun shows_again_once_the_snooze_expires() {
        assertTrue(eligible(snoozed_until_ms = now - 1))
    }

    @Test
    fun hides_when_created_at_is_missing() {
        assertFalse(eligible(created_at_ms = null))
    }

    @Test
    fun hides_when_a_status_request_failed() {
        assertFalse(eligible(totp_enabled = null))
        assertFalse(eligible(hardware_key_count = null))
    }

    @Test
    fun first_snooze_lasts_fourteen_days() {
        assertEquals(now + 1_209_600_000L, next_two_factor_snooze(now, 0))
    }

    @Test
    fun second_snooze_is_permanent() {
        assertEquals(253402300799000L, next_two_factor_snooze(now, now - 1))
    }

    @Test
    fun parses_rfc3339_created_at() {
        assertEquals(1_700_000_000_000L, parse_account_created_at_ms("2023-11-14T22:13:20Z"))
        assertEquals(1_700_000_000_000L, parse_account_created_at_ms("2023-11-14T22:13:20.000000+00:00"))
    }

    @Test
    fun unparseable_created_at_is_null() {
        assertNull(parse_account_created_at_ms("yesterday"))
        assertNull(parse_account_created_at_ms(null))
        assertNull(parse_account_created_at_ms(""))
    }
}
