//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//


package org.astermail.android.ui.guard

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class GuardPasskeyWordingTest {

    private val res_dir = File("src/main/res")

    private fun string_in(locale: File, file: String, name: String): String? =
        Regex("<string name=\"$name\">(.*?)</string>").find(File(locale, file).readText())?.groupValues?.get(1)

    @Test
    fun the_passkey_button_uses_the_sign_in_wording_in_every_language() {
        val locales = res_dir.listFiles().orEmpty()
            .filter { it.name.startsWith("values-") && File(it, "strings_guard.xml").exists() }
            .sortedBy { it.name }
        assertEquals(15, locales.size)
        val expected = locales.associate { it.name to string_in(it, "strings.xml", "totp_use_passkey") }
        expected.forEach { (locale, wording) -> assertNotNull(locale, wording) }
        assertEquals(expected, locales.associate { it.name to string_in(it, "strings_guard.xml", "guard_passkey_use") })
    }
}
