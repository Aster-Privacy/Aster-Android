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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualTranslationTest {

    private fun step(
        is_translated: Boolean = false,
        has_kept: Boolean = false,
        known: String? = null,
    ) = manual_translation_step_for(is_translated, has_kept, known, "en")

    @Test
    fun `a detected language is translated without asking`() {
        assertEquals(manual_translation_step.translate_from("de"), step(known = "de"))
    }

    @Test
    fun `an unknown language asks for the message language`() {
        assertEquals(manual_translation_step.pick_language, step())
        assertEquals(manual_translation_step.pick_language, step(known = "en"))
    }

    @Test
    fun `a finished translation comes back`() {
        assertEquals(manual_translation_step.show_kept, step(has_kept = true, known = "de"))
    }

    @Test
    fun `a visible translation can use another message language`() {
        assertEquals(
            manual_translation_step.pick_language,
            step(is_translated = true, has_kept = true, known = "de"),
        )
    }

    @Test
    fun `the language list leaves out the target`() {
        val codes = translation_source_options("en").map { it.first }

        assertFalse(codes.contains("en"))
        assertTrue(codes.containsAll(listOf("de", "fr", "ja", "zh")))
        assertEquals(13, codes.size)
    }
}
