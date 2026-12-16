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

package org.astermail.android.ui.compose

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class compose_draft_owner_test {

    private val source = File("src/main/kotlin/org/astermail/android/ui/compose/compose_screen.kt")
        .readText()
        .replace("\r\n", "\n")

    private fun call_bodies(call: String): List<String> {
        val bodies = mutableListOf<String>()
        var from = 0
        while (true) {
            val start = source.indexOf(call, from)
            if (start < 0) break
            var depth = 0
            var index = start + call.length - 1
            while (index < source.length) {
                when (source[index]) {
                    '(' -> depth += 1
                    ')' -> {
                        depth -= 1
                        if (depth == 0) break
                    }
                }
                index += 1
            }
            bodies.add(source.substring(start, index + 1))
            from = index + 1
        }
        return bodies
    }

    @Test
    fun every_compose_draft_save_carries_the_compose_account() {
        val saves = call_bodies("mail_vm.save_draft(") + call_bodies("mail_vm.save_draft_and_finish(")
        assertEquals(2, saves.size)
        saves.forEach { assertTrue(it, it.contains("send_owner = compose_owner")) }
    }

    @Test
    fun the_compose_account_is_captured_once_when_compose_opens() {
        assertTrue(source.contains("val compose_owner = remember { mail_vm.lane_account() }"))
        val owner_at = source.indexOf("val compose_owner = remember")
        val first_save = listOf("mail_vm.save_draft(", "mail_vm.save_draft_and_finish(")
            .map { source.indexOf(it) }
            .filter { it >= 0 }
            .min()
        assertTrue(owner_at in 0 until first_save)
    }
}
