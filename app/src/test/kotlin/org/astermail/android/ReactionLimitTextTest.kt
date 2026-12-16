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

class ReactionLimitTextTest {
    private val res_dir = File("src/main/res")

    private fun limit_texts(): Map<String, String> =
        res_dir.listFiles { f -> f.isDirectory && f.name.startsWith("values") }.orEmpty()
            .mapNotNull { dir ->
                val file = File(dir, "strings.xml").takeIf { it.exists() } ?: return@mapNotNull null
                val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                    .parse(file).getElementsByTagName("string")
                (0 until nodes.length).map { nodes.item(it) as Element }
                    .firstOrNull { it.getAttribute("name") == "cannot_react_limit" }
                    ?.let { dir.name to it.textContent.trim() }
            }.toMap()

    @Test
    fun the_limit_message_only_states_the_limit() {
        val texts = limit_texts()
        assertEquals("You can add up to two reactions to a message.", texts["values"])
        assertTrue(texts.size > 1)
        texts.forEach { (dir, text) ->
            val sentences = text.split(Regex("(?<=[.。।])")).filter { it.isNotBlank() }
            assertEquals("$dir: $text", 1, sentences.size)
        }
    }
}
