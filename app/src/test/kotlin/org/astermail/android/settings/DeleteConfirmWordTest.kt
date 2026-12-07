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
package org.astermail.android.settings

import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteConfirmWordTest {

    @Test
    fun `german word matches in any case`() {
        assertTrue(matches_delete_confirm_word("LÖSCHEN", "LÖSCHEN"))
        assertTrue(matches_delete_confirm_word("löschen", "LÖSCHEN"))
        assertTrue(matches_delete_confirm_word("Löschen", "LÖSCHEN"))
    }

    @Test
    fun `decomposed umlaut matches the composed word`() {
        assertTrue(matches_delete_confirm_word("LÖSCHEN", "LÖSCHEN"))
        assertTrue(matches_delete_confirm_word("löschen", "LÖSCHEN"))
    }

    @Test
    fun `turkish dotted capital matches lower and plain forms`() {
        assertTrue(matches_delete_confirm_word("SİL", "SİL"))
        assertTrue(matches_delete_confirm_word("sil", "SİL"))
        assertTrue(matches_delete_confirm_word("SIL", "SİL"))
        assertTrue(matches_delete_confirm_word("sil".uppercase(Locale.forLanguageTag("tr")), "SİL"))
        assertTrue(matches_delete_confirm_word("SİL".lowercase(Locale.forLanguageTag("tr")), "SİL"))
        assertTrue(matches_delete_confirm_word("SİL".lowercase(Locale.ROOT), "SİL"))
    }

    @Test
    fun `hindi word matches`() {
        assertTrue(matches_delete_confirm_word("हटाएं", "हटाएं"))
        assertTrue(matches_delete_confirm_word("  हटाएं ", "हटाएं"))
        assertFalse(matches_delete_confirm_word("हटा", "हटाएं"))
    }

    @Test
    fun `english word matches in any case`() {
        assertTrue(matches_delete_confirm_word("DELETE", "DELETE"))
        assertTrue(matches_delete_confirm_word("delete", "DELETE"))
        assertTrue(matches_delete_confirm_word("Delete", "DELETE"))
    }

    @Test
    fun `english word works in every locale`() {
        for (word in listOf("LÖSCHEN", "ELIMINAR", "SUPPRIMER", "हटाएं", "SİL", "DELETE")) {
            assertTrue(word, matches_delete_confirm_word("DELETE", word))
            assertTrue(word, matches_delete_confirm_word("delete", word))
        }
    }

    @Test
    fun `surrounding whitespace is ignored`() {
        assertTrue(matches_delete_confirm_word("  löschen\n", "LÖSCHEN"))
        assertTrue(matches_delete_confirm_word("\tdelete ", "LÖSCHEN"))
    }

    @Test
    fun `other text does not match`() {
        assertFalse(matches_delete_confirm_word("", "LÖSCHEN"))
        assertFalse(matches_delete_confirm_word("   ", "LÖSCHEN"))
        assertFalse(matches_delete_confirm_word("LÖSCHE", "LÖSCHEN"))
        assertFalse(matches_delete_confirm_word("DELET", "LÖSCHEN"))
        assertFalse(matches_delete_confirm_word("DELETE ME", "LÖSCHEN"))
        assertFalse(matches_delete_confirm_word("sıl", "SİL"))
    }
}
