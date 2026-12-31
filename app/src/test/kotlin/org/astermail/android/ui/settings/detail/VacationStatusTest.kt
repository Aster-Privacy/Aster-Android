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

package org.astermail.android.ui.settings.detail

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class VacationStatusTest {

    private val today = LocalDate.of(2027, 1, 10)

    private fun status(start: String?, end: String?, enabled: Boolean = true) =
        vacation_status_on(enabled, start, end, today)

    @Test
    fun `a reply whose last day was yesterday has ended`() {
        assertEquals(vacation_status.ended, status("2027-01-05", "2027-01-09"))
    }

    @Test
    fun `a reply that starts tomorrow is scheduled`() {
        assertEquals(vacation_status.scheduled, status("2027-01-11", null))
    }

    @Test
    fun `the first and the last day are active`() {
        assertEquals(vacation_status.active, status("2027-01-10", "2027-01-12"))
        assertEquals(vacation_status.active, status("2027-01-05", "2027-01-10"))
    }

    @Test
    fun `missing or unreadable dates do not limit the reply`() {
        assertEquals(vacation_status.active, status(null, null))
        assertEquals(vacation_status.active, status("soon", "2027-02-31"))
    }

    @Test
    fun `a reply that is switched off is off on any date`() {
        assertEquals(vacation_status.off, status("2027-01-05", "2027-01-09", enabled = false))
    }
}
