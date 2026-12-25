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

package org.astermail.android.ui.auth

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class SignedOutLinksTest {
    private fun source(name: String): String {
        val relative = "src/main/kotlin/org/astermail/android/$name"
        return listOf(File(relative), File("app/$relative")).first { it.exists() }.readText()
    }

    @Test
    fun sign_up_terms_and_privacy_open_through_the_shared_function() {
        val text = source("MainActivity.kt")
        listOf("on_terms_click" to "SITE_TERMS_URL", "on_privacy_click" to "SITE_PRIVACY_URL").forEach { (click, link) ->
            val pattern = Regex("""$click = \{\s*org\.astermail\.android\.ui\.common\.open_external_url\(context, $link\)""")
            assertTrue(click, pattern.containsMatchIn(text))
        }
    }

    @Test
    fun link_addresses_can_be_shown_while_signed_out() {
        val pattern = Regex("""if \(!is_signed_in_state\) org\.astermail\.android\.ui\.mail\.mail_link_host\(""")
        assertTrue(pattern.containsMatchIn(source("MainActivity.kt")))
    }

    @Test
    fun link_addresses_can_be_shown_in_the_compose_window() {
        assertTrue(source("ComposeActivity.kt").contains("ui.mail.mail_link_host("))
    }
}
