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

import android.app.Application
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DeviceDatePatternTest {

    private fun format_with_device_pattern(locale: Locale): String {
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        calendar.clear()
        calendar.set(2026, Calendar.DECEMBER, 8, 9, 30)
        val format = SimpleDateFormat(display_date_pattern(locale, "MMMd", null), locale)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(calendar.time)
    }

    @Test
    fun `device pattern puts the month first in en_US`() {
        assertEquals("Dec 8", format_with_device_pattern(Locale.US))
    }

    @Test
    fun `device pattern puts the day first in en_GB`() {
        assertEquals("8 Dec", format_with_device_pattern(Locale.UK))
    }

    @Test
    fun `device pattern uses the German month name`() {
        assertTrue(format_with_device_pattern(Locale.GERMANY).contains("Dez"))
    }

    @Test
    fun `the marked date format follows the device order`() {
        assertEquals(DATE_FORMAT_DAY_FIRST, device_date_format(Locale.GERMANY))
        assertEquals(DATE_FORMAT_DAY_FIRST, device_date_format(Locale.forLanguageTag("es-ES")))
        assertEquals(DATE_FORMAT_MONTH_FIRST, device_date_format(Locale.US))
        assertEquals(DATE_FORMAT_YEAR_FIRST, device_date_format(Locale.JAPAN))
    }

    @Test
    fun `account preference wins over the device locale`() {
        assertEquals("MMM d", display_date_pattern(Locale.UK, "MMMd", DATE_FORMAT_MONTH_FIRST))
        assertEquals("d MMM", display_date_pattern(Locale.US, "MMMd", DATE_FORMAT_DAY_FIRST))
    }
}
