//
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
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program.  If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.mail

import org.astermail.android.R
import org.astermail.android.ui.mail.AsterTimePreferences
import org.astermail.android.ui.mail.DATE_FORMAT_YEAR_FIRST
import org.astermail.android.ui.mail.format_exact_datetime
import org.astermail.android.ui.mail.message_date_label
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.util.Locale

class ExactMessageTimeTest {

    private val saved_locale = Locale.getDefault()

    @After
    fun reset() {
        Locale.setDefault(saved_locale)
        AsterTimePreferences.set_account_time_format(null)
        AsterTimePreferences.set_account_time_zone(null)
        AsterTimePreferences.set_account_date_format(null)
    }

    private fun apply(time_format: String) {
        Locale.setDefault(Locale.US)
        AsterTimePreferences.set_account_date_format(DATE_FORMAT_YEAR_FIRST)
        AsterTimePreferences.set_account_time_zone("America/New_York")
        AsterTimePreferences.set_account_time_format(time_format)
    }

    @Test
    fun exact_time_has_seconds_and_zone() {
        apply("24h")

        assertEquals("2026-12-27 09:49:12 EST", 1_798_382_952_000L.format_exact_datetime())
        assertNotEquals(1_798_382_952_000L.format_exact_datetime(), 1_798_382_981_000L.format_exact_datetime())
    }

    @Test
    fun date_row_says_sent_or_received() {
        assertEquals(R.string.sent, message_date_label("sent"))
        assertEquals(R.string.received, message_date_label("received"))
        assertEquals(R.string.date, message_date_label("draft"))
    }
}
