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

class DomainWordingTest {
    private val files = listOf("strings_domains.xml", "strings_import_control.xml")
    private val same_everywhere = setOf(
        "domain_health_check_mx",
        "domain_health_check_spf",
        "domain_health_check_dkim",
        "domain_health_check_dmarc",
        "dns_field_ttl_label",
    )
    private val shared_words = setOf("Host", "Port", "Tag", "Text", "Type")

    private fun strings(folder: String, file: String): Map<String, String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$folder/$file")).documentElement
        val nodes = root.getElementsByTagName("string")
        return (0 until nodes.length).associate { i ->
            val node = nodes.item(i) as Element
            node.getAttribute("name") to node.textContent
        }
    }

    @Test
    fun domain_and_import_text_is_translated_in_every_language() {
        val folders = File("src/main/res").listFiles { f -> File(f, files[0]).exists() && f.name != "values" }.orEmpty()
        assertTrue(folders.size >= 15)
        val untranslated = files.flatMap { file ->
            val english = strings("values", file)
                .filterKeys { it !in same_everywhere && !it.endsWith("_placeholder") }
                .filterValues { it !in shared_words }
            folders.flatMap { folder ->
                val table = strings(folder.name, file)
                english.filter { (name, text) -> table[name] == null || table[name] == text }.keys.map { "${folder.name}/$it" }
            }
        }
        assertEquals(emptyList<String>(), untranslated)
    }
}
