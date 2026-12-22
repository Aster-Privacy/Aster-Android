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

class PortugueseWordingTest {

    private val cipher_words = Regex("(?<!\\p{L})(de)?cifr(ar|a|am|aram|agem|ad[oa]s?)(?!\\p{L})", RegexOption.IGNORE_CASE)
    private val compose_actions = listOf(
        "compose",
        "compose_task_label",
        "compose_email_hint",
        "compose_from_selected_alias",
        "compose_from_selected_alias_info_title",
        "compose_separate_window",
    )

    private fun strings(folder: String): Map<String, String> {
        val found = mutableMapOf<String, String>()
        val files = File("src/main/res/$folder").listFiles { f -> f.extension == "xml" }.orEmpty()
        assertTrue(folder, files.isNotEmpty())
        for (file in files) {
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            for (tag in listOf("string", "item")) {
                val nodes = root.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val node = nodes.item(i) as Element
                    val name = node.getAttribute("name").ifEmpty {
                        "${(node.parentNode as Element).getAttribute("name")}[$i]"
                    }
                    found[name] = node.textContent
                }
            }
        }
        return found
    }

    private fun assert_absent(folder: String, pattern: Regex) {
        val hits = strings(folder).filterValues { pattern.containsMatchIn(it) }.map { "${it.key}: ${it.value}" }
        assertEquals(hits.joinToString("\n"), 0, hits.size)
    }

    private fun assert_compose_verb(folder: String, verb: String) {
        val table = strings(folder)
        for (key in compose_actions) {
            assertEquals("$folder/$key", verb, table[key]?.substringBefore(" "))
        }
    }

    @Test
    fun `european portuguese says encriptar`() {
        assert_absent("values-pt", cipher_words)
        assert_absent("values-pt", Regex("criptograf(ia|ar|ad[oa]s?)(?!\\p{L})", RegexOption.IGNORE_CASE))
    }

    @Test
    fun `brazilian portuguese says criptografar`() {
        assert_absent("values-pt-rBR", cipher_words)
        assert_absent("values-pt-rBR", Regex("encripta", RegexOption.IGNORE_CASE))
    }

    @Test
    fun `each country keeps its download verb`() {
        assert_absent("values-pt", Regex("(?<!\\p{L})baix(ar|e|em|ad[oa]s?|ando)(?!\\p{L})", RegexOption.IGNORE_CASE))
        assert_absent("values-pt-rBR", Regex("(?<!\\p{L})descarreg", RegexOption.IGNORE_CASE))
    }

    @Test
    fun `each country keeps its compose verb`() {
        assert_compose_verb("values-pt", "Compor")
        assert_compose_verb("values-pt-rBR", "Redigir")
    }
}
