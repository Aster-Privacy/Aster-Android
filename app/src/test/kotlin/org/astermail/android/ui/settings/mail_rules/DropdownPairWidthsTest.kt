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

package org.astermail.android.ui.settings.mail_rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DropdownPairWidthsTest {
    @Test
    fun `short labels share the row equally`() {
        assertEquals(100 to 100, dropdown_pair_widths(available = 208, gap = 8, first = 60, second = 90))
    }

    @Test
    fun `a long label takes the width it needs`() {
        assertEquals(70 to 130, dropdown_pair_widths(available = 208, gap = 8, first = 60, second = 130))
        assertEquals(130 to 70, dropdown_pair_widths(available = 208, gap = 8, first = 130, second = 60))
    }

    @Test
    fun `labels that fill the row exactly stay on one line`() {
        assertEquals(80 to 120, dropdown_pair_widths(available = 208, gap = 8, first = 80, second = 120))
    }

    @Test
    fun `labels that do not fit together are stacked`() {
        assertNull(dropdown_pair_widths(available = 208, gap = 8, first = 81, second = 120))
    }
}
