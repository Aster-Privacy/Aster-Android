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

class RecoveryCodeFormatGuidanceTest {
    private val string_files = File("src/main/res")
        .listFiles()
        .orEmpty()
        .filter { it.name == "values" || it.name.startsWith("values-") }
        .map { File(it, "strings.xml") }
        .filter { it.isFile }

    private fun value_of(file: File, name: String): String =
        Regex("<string name=\"$name\">(.*?)</string>")
            .find(file.readText())
            ?.groupValues
            ?.get(1)
            .orEmpty()

    @Test
    fun placeholder_does_not_fix_the_number_of_groups() {
        assertTrue(string_files.size > 1)

        for (file in string_files) {
            assertEquals(
                file.parentFile?.name,
                "ASTER-XXXX-XXXX-…",
                value_of(file, "recovery_code_placeholder"),
            )
        }
    }

    @Test
    fun invalid_code_message_names_both_formats() {
        val three_groups = Regex("ASTER-XXXX-XXXX-XXXX(?!-XXXX)")

        for (file in string_files) {
            val message = value_of(file, "error_invalid_recovery_code")

            assertTrue(file.parentFile?.name, message.contains("ASTER-XXXX-XXXX-XXXX-XXXX"))
            assertTrue(file.parentFile?.name, three_groups.containsMatchIn(message))
        }
    }
}
