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

    private fun translated_locales(): List<File> = res_dir.listFiles().orEmpty()
        .filter { it.name.startsWith("values-") && File(it, "strings_guard.xml").exists() }
        .sortedBy { it.name }

    @Test
    fun the_passkey_button_uses_the_sign_in_wording_in_every_language() {
        val locales = translated_locales()
        assertEquals(15, locales.size)
        val expected = locales.associate { it.name to string_in(it, "strings.xml", "totp_use_passkey") }
        expected.forEach { (locale, wording) -> assertNotNull(locale, wording) }
        assertEquals(expected, locales.associate { it.name to string_in(it, "strings_guard.xml", "guard_passkey_use") })
    }

    @Test
    fun every_passkey_message_is_translated_in_every_language() {
        val names = listOf(
            "guard_passkey_use",
            "guard_changes_skip_passkey",
            "guard_passkey_interrupted",
            "guard_passkey_none",
            "guard_passkey_unavailable",
            "guard_passkey_wrong_account",
            "guard_passkey_account_changed",
            "guard_passkey_expired",
            "guard_passkey_failed",
        )
        val english = names.associateWith { requireNotNull(string_in(File(res_dir, "values"), "strings_guard.xml", it)) { it } }
        val locales = translated_locales()
        assertEquals(15, locales.size)
        val untranslated = locales.flatMap { locale ->
            names.filter { name ->
                val wording = string_in(locale, "strings_guard.xml", name)?.trim()
                wording.isNullOrEmpty() || wording.equals(english.getValue(name).trim(), ignoreCase = true)
            }.map { "${locale.name}/$it" }
        }
        assertEquals(emptyList<String>(), untranslated)
    }
}
