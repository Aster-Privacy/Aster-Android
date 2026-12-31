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

package org.astermail.android

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class GermanSignUpWordingTest {

    private val informal = Regex(
        "(?<!\\p{L})(du|dir|dich|dein\\p{L}*|wähle|verwende|bewahre)(?!\\p{L})",
        RegexOption.IGNORE_CASE,
    )

    private fun texts(folder: String): Map<String, String> {
        val files = File("src/main/res/$folder").listFiles { f -> f.extension == "xml" }.orEmpty()
        val found = mutableMapOf<String, String>()
        for (file in files) {
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                .documentElement.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val node = nodes.item(i) as Element
                found[node.getAttribute("name")] = node.textContent
            }
        }
        return found
    }

    @Test
    fun `german sign-up speaks formally on every page`() {
        val sign_up = texts("values-de").filterKeys {
            it.startsWith("onboarding_") || it.startsWith("setup_") || it == "recovery_codes_only_way"
        }
        assertTrue("onboarding_address_label" in sign_up)
        val hits = sign_up.filterValues { informal.containsMatchIn(it) }.map { "${it.key}: ${it.value}" }
        assertEquals(emptyList<String>(), hits)
    }
}
