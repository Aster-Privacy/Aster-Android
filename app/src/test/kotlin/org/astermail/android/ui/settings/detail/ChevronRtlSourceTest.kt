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
import org.junit.Assert.assertTrue
import org.junit.Test

class ChevronRtlSourceTest {

    @Test
    fun `row arrows turn around in right to left languages`() {
        for (name in listOf("domain_list_section.kt", "dns_setup_records.kt", "billing_hero.kt")) {
            val lines = File("src/main/kotlin/org/astermail/android/ui/settings/detail/$name").readLines()
            val arrows = lines.indices.filter { "imageVector = TablerIcons.ChevronRight" in lines[it] }
            assertTrue(name, arrows.isNotEmpty())
            for (at in arrows) {
                assertTrue("$name:${at + 1}", lines.subList(at, at + 5).any { "mirror_in_rtl()" in it })
            }
        }
    }
}
