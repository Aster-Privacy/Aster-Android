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

package org.astermail.android.auth

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInDomainTextTest {

    private val names = listOf("error_sign_in_domain_unsupported", "error_unsupported_email_domain")

    @Test
    fun `each address ending error names every ending in every language`() {
        val files = File("src/main/res").listFiles().orEmpty()
            .filter { it.name.startsWith("values") }
            .map { File(it, "strings.xml") }
            .filter { it.exists() && it.readText().contains("name=\"cancel\"") }
        assertTrue(files.size >= 16)
        for (file in files) {
            val content = file.readText()
            for (name in names) {
                val text = Regex("<string name=\"$name\">(.*?)</string>").find(content)?.groupValues?.get(1).orEmpty()
                val missing = SignInAddress.domains.filterNot { text.contains(it) }
                assertEquals("${file.path} $name", emptyList<String>(), missing)
            }
        }
    }
}
