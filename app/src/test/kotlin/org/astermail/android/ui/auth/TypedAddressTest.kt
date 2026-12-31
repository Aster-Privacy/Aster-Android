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

package org.astermail.android.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TypedAddressTest {

    @Test
    fun `a name without an at sign stays a plain name`() {
        val read = read_typed_address("Lucas.Meyer1")

        assertEquals("lucas.meyer1", read.text)
        assertEquals("lucas.meyer1", read.name)
        assertNull(read.domain)
    }

    @Test
    fun `typing a full address letter by letter keeps the name and the ending apart`() {
        var shown = ""
        "lucas@gmail.com".forEach { letter -> shown = read_typed_address(shown + letter).text }

        val read = read_typed_address(shown)
        assertEquals("lucas@gmail.com", shown)
        assertEquals("lucas", read.name)
        assertEquals("gmail.com", read.domain)
    }

    @Test
    fun `an at sign on its own leaves an empty ending`() {
        val read = read_typed_address("lucas@")

        assertEquals("lucas@", read.text)
        assertEquals("lucas", read.name)
        assertEquals("", read.domain)
    }

    @Test
    fun `a pasted address gives its name and ending in lowercase`() {
        val read = read_typed_address("  Lucas@Aster.me ")

        assertEquals("lucas", read.name)
        assertEquals("aster.me", read.domain)
    }

    @Test
    fun `double dots and a leading dot are cleaned up`() {
        assertEquals("lucas.meyer", clean_address_name(".lucas..meyer"))
        assertEquals("lucas.meyer", clean_address_name("Lucas_...meyer!"))
    }

    @Test
    fun `a name stops at forty characters`() {
        assertEquals("a".repeat(40), read_typed_address("a".repeat(55)).name)
        assertEquals("a".repeat(40), read_typed_address("a".repeat(55) + "@aster.me").name)
    }

    @Test
    fun `a message under a box loses only its final period`() {
        assertEquals("Already taken. Choose another", as_field_hint("Already taken. Choose another."))
        assertEquals("3 \u6587\u5b57\u4ee5\u4e0a", as_field_hint("3 \u6587\u5b57\u4ee5\u4e0a\u3002"))
        assertEquals("This alias is taken", as_field_hint("This alias is taken"))
    }
}
