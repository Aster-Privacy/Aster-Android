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

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountDatePatternTest {

    @After
    fun reset() {
        AsterTimePreferences.set_account_date_format(null)
    }

    @Test
    fun `iso format keeps the year on dates from this year`() {
        AsterTimePreferences.set_account_date_format("YYYY-MM-DD")
        assertEquals("yyyy-MM-dd", account_date_pattern("MMMd"))
        assertEquals("yyyy-MM-dd", account_date_pattern("yMMMd"))
        assertEquals("yyyy-MM-dd HH:mm", account_date_pattern("MMMdHm"))
        assertEquals("yyyy-MM-dd h:mm a", account_date_pattern("yMMMdhm"))
    }

    @Test
    fun `day first format drops the year only for this year`() {
        AsterTimePreferences.set_account_date_format("DD/MM/YYYY")
        assertEquals("d MMM", account_date_pattern("MMMd"))
        assertEquals("d MMM yyyy", account_date_pattern("yMMMd"))
        assertEquals("d MMM HH:mm", account_date_pattern("MMMdHm"))
    }

    @Test
    fun `month first format drops the year only for this year`() {
        AsterTimePreferences.set_account_date_format("MM/DD/YYYY")
        assertEquals("MMM d", account_date_pattern("MMMd"))
        assertEquals("MMM d, yyyy", account_date_pattern("yMMMd"))
        assertEquals("MMM d h:mm a", account_date_pattern("MMMdhm"))
    }

    @Test
    fun `no preference and time only skeletons use the device pattern`() {
        assertNull(account_date_pattern("MMMd"))
        AsterTimePreferences.set_account_date_format("YYYY-MM-DD")
        assertNull(account_date_pattern("hm"))
        assertNull(account_date_pattern("EEE"))
    }

    private fun december_eighth(): Long {
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        calendar.clear()
        calendar.set(2026, Calendar.DECEMBER, 8, 9, 30)
        return calendar.timeInMillis
    }

    private fun format_short(preference: String, locale: Locale): String {
        val pattern = date_pattern_for(preference, "MMMd")!!
        val format = SimpleDateFormat(pattern, locale)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(december_eighth())
    }

    @Test
    fun `month first shows an abbreviated month in en_US`() {
        assertEquals("Dec 8", format_short(DATE_FORMAT_MONTH_FIRST, Locale.US))
    }

    @Test
    fun `day first shows an abbreviated month in en_GB`() {
        assertEquals("8 Dec", format_short(DATE_FORMAT_DAY_FIRST, Locale.UK))
    }

    @Test
    fun `day first shows a localized month name in German`() {
        val formatted = format_short(DATE_FORMAT_DAY_FIRST, Locale.GERMANY)
        assertTrue(formatted.startsWith("8 Dez"))
    }

    @Test
    fun `short dates never render as numeric month and day`() {
        val numeric = Regex("""^\d{1,2}/\d{1,2}$""")
        for (locale in listOf(Locale.US, Locale.UK, Locale.GERMANY)) {
            for (preference in listOf(DATE_FORMAT_MONTH_FIRST, DATE_FORMAT_DAY_FIRST)) {
                assertFalse(numeric.matches(format_short(preference, locale)))
            }
        }
    }

    @Test
    fun `iso preference formats the same in every locale`() {
        for (locale in listOf(Locale.US, Locale.UK, Locale.GERMANY)) {
            assertEquals("2026-12-08", format_short(DATE_FORMAT_YEAR_FIRST, locale))
        }
    }
}
