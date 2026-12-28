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

package org.astermail.android.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AliasLocalPartTest {

    private fun error(local_part: String, custom: Boolean = false, granted: Boolean = false) =
        alias_local_part_error(local_part, alias_local_part_min_length(custom, granted))

    @Test
    fun `short names report the minimum length`() {
        assertEquals(AliasLocalPartError.too_short, error("j"))
        assertEquals(AliasLocalPartError.too_short, error("jf"))
        assertEquals(AliasLocalPartError.too_short, error("7"))
        assertNull(error("jfk"))
    }

    @Test
    fun `short names pass with the grant or on a custom domain`() {
        assertNull(error("j", granted = true))
        assertNull(error("jf", granted = true))
        assertNull(error("j", custom = true))
        assertEquals(AliasLocalPartError.numeric_only, error("7", granted = true))
        assertEquals(AliasLocalPartError.too_short, error("", granted = true))
    }

    @Test
    fun `long names report the maximum length`() {
        assertNull(error("a".repeat(64)))
        assertEquals(AliasLocalPartError.too_long, error("a".repeat(65)))
    }

    @Test
    fun `unsupported characters and edges report invalid characters`() {
        assertEquals(AliasLocalPartError.invalid_chars, error("a b"))
        assertEquals(AliasLocalPartError.invalid_chars, error(".abc"))
        assertEquals(AliasLocalPartError.invalid_chars, error("abc-"))
    }

    @Test
    fun `double dots report their own message`() {
        assertEquals(AliasLocalPartError.consecutive_dots, error("a..b"))
    }

    @Test
    fun `digits alone report their own message`() {
        assertEquals(AliasLocalPartError.numeric_only, error("12345"))
    }
}
