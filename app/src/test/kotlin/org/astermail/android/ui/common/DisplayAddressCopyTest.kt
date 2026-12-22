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

package org.astermail.android.ui.common

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayAddressCopyTest {

    private fun resource_root(): File {
        var candidate = File("src/main/res")
        if (!candidate.isDirectory) candidate = File("app/src/main/res")
        return candidate
    }

    private fun strings_in(directory: File): Map<String, String> {
        val pattern = Regex("<string name=\"([^\"]+)\"[^>]*>([^<]*)</string>")
        val file = File(directory, "strings.xml")
        if (!file.isFile) return emptyMap()
        return pattern.findAll(file.readText()).associate { it.groupValues[1] to it.groupValues[2].trim() }
    }

    private fun locale_directories(root: File): List<File> =
        listOf(File(root, "values")) + (root.listFiles { file ->
            file.isDirectory && file.name.startsWith("values-") && file.name != "values-night" &&
                !file.name.matches(Regex("values-v\\d+"))
        } ?: emptyArray()).sortedBy { it.name }

    @Test
    fun descriptions_leave_the_sign_in_sentence_to_the_info_string() {
        val root = resource_root()
        assertTrue("resource root not found: ${root.absolutePath}", root.isDirectory)
        val directories = locale_directories(root)
        assertTrue(directories.size > 1)
        for (directory in directories) {
            val strings = strings_in(directory)
            val info = strings["display_address_info"]
            assertTrue("${directory.name} lacks display_address_info", !info.isNullOrBlank())
            for (key in listOf("display_address_description", "display_address_locked_description")) {
                val text = strings[key]
                assertTrue("${directory.name} lacks $key", !text.isNullOrBlank())
                assertFalse("${directory.name} $key still holds the sign-in sentence", text!!.contains(info!!))
                val sentence_ends = Regex("[.。।](\\s|$)").findAll(text).count()
                assertEquals("${directory.name} $key is not one sentence", 1, sentence_ends)
            }
        }
    }

    @Test
    fun info_explains_sign_in_and_plans_and_descriptions_stay_short() {
        val root = resource_root()
        for (directory in locale_directories(root)) {
            val strings = strings_in(directory)
            val info = strings["display_address_info"].orEmpty()
            for (term in listOf("Aster", "Supernova", "Family")) {
                assertTrue("${directory.name} info does not mention $term", info.contains(term))
            }
            for (key in listOf("display_address_description", "display_address_locked_description")) {
                val text = strings[key].orEmpty()
                assertTrue("${directory.name} $key is too long: ${text.length}", text.length <= 70)
            }
            assertTrue(
                "${directory.name} locked description does not name the plans",
                strings["display_address_locked_description"].orEmpty().let { it.contains("Supernova") && it.contains("Family") },
            )
        }
    }

    @Test
    fun account_line_names_the_aster_address() {
        val root = resource_root()
        assertEquals("Aster address: %1\$s", strings_in(File(root, "values"))["signs_in_as"])
        for (directory in locale_directories(root)) {
            val line = strings_in(directory)["signs_in_as"]
            assertTrue("${directory.name} lacks signs_in_as", !line.isNullOrBlank())
            assertTrue("${directory.name} signs_in_as lost its placeholder", line!!.contains("%1\$s"))
            assertTrue("${directory.name} signs_in_as does not name Aster", line.contains("Aster"))
        }
    }
}
