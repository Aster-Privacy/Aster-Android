// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.mail

import java.util.Calendar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test

class RowTimeDayRolloverTest {

    @Before
    fun use_utc() {
        AsterTimePreferences.set_account_time_zone("UTC")
    }

    @After
    fun reset() {
        AsterTimePreferences.set_account_time_zone(null)
    }

    private fun utc_ms(day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2031, Calendar.MARCH, day, hour, minute, 0)
        }.timeInMillis

    @Test
    fun `row time labels recompute after the calendar day changes`() {
        AsterTimePreferences.note_clock(utc_ms(10, 23, 50))
        val before_midnight = AsterTimePreferences.generation
        AsterTimePreferences.note_clock(utc_ms(11, 7, 58))
        assertNotEquals(before_midnight, AsterTimePreferences.generation)
    }

    @Test
    fun `row time labels stay cached within the same day`() {
        AsterTimePreferences.note_clock(utc_ms(12, 6, 3))
        val morning = AsterTimePreferences.generation
        AsterTimePreferences.note_clock(utc_ms(12, 21, 40))
        assertEquals(morning, AsterTimePreferences.generation)
    }
}
