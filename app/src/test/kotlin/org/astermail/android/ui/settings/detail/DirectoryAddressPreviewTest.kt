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

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryAddressPreviewTest {

    @Test
    fun preview_puts_a_dot_before_the_key_and_the_domain_after_the_at_sign() {
        assertEquals("anything.apple1234g@astermail.org", directory_address("apple1234g", "astermail.org"))
    }

    @Test
    fun preview_uses_the_selected_domain() {
        assertEquals("anything.shop@aster.cx", directory_address("shop", "aster.cx"))
    }

    @Test
    fun no_locale_carries_the_old_example_that_dropped_the_separators() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val offenders = res.listFiles { f -> f.isDirectory && f.name.startsWith("values") }.orEmpty()
            .map { File(it, "strings.xml") }
            .filter { it.isFile && it.readText().contains("anything%1\$s%2\$s") }
            .map { it.parentFile.name }
        assertTrue("broken directory example in $offenders", offenders.isEmpty())
    }
}
