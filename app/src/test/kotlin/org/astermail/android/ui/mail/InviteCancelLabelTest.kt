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

package org.astermail.android.ui.mail

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class InviteCancelLabelTest {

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
    fun `the cancel button never reads like the canceled status`() {
        val folders = File("src/main/res").listFiles { f -> File(f, "strings_itip.xml").exists() }.orEmpty().map { it.name }
        assertTrue(folders.size >= 16)
        for (folder in folders) {
            val found = texts(folder)
            val button = found["itip_invite_card_mark_canceled"]
            assertTrue(folder, !button.isNullOrBlank())
            assertNotEquals(folder, found["itip_invite_card_canceled_chip"], button)
        }
    }
}
