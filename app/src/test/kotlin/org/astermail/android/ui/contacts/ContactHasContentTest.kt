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

package org.astermail.android.ui.contacts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactHasContentTest {
    private val empty_row = listOf(EditableEntry(type = "home"))

    @Test
    fun `a company alone is enough to save a contact`() {
        assertTrue(contact_has_content(name = "", company = "City Water", emails = empty_row, phones = empty_row))
    }

    @Test
    fun `a contact with nothing filled in cannot be saved`() {
        assertFalse(contact_has_content(name = " ", company = " ", emails = empty_row, phones = empty_row))
    }
}
