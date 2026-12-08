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

import java.text.Normalizer
import java.util.Locale

const val delete_confirm_universal_word = "DELETE"

private val combining_diacritics = Regex("[\u0300-\u036F]")

private fun fold_confirm_text(value: String): String {
    val composed = Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
    val decomposed = Normalizer.normalize(composed, Normalizer.Form.NFD)
    val stripped = combining_diacritics.replace(decomposed, "")
    return Normalizer.normalize(stripped, Normalizer.Form.NFC).lowercase(Locale.ROOT)
}

private fun confirm_word_equals(typed: String, expected: String): Boolean {
    val typed_nfc = Normalizer.normalize(typed.trim(), Normalizer.Form.NFC)
    val expected_nfc = Normalizer.normalize(expected.trim(), Normalizer.Form.NFC)
    if (expected_nfc.isEmpty() || typed_nfc.isEmpty()) return false
    if (typed_nfc.lowercase(Locale.ROOT) == expected_nfc.lowercase(Locale.ROOT)) return true
    return fold_confirm_text(typed_nfc) == fold_confirm_text(expected_nfc)
}

fun matches_delete_confirm_word(typed: String, localized_word: String): Boolean =
    confirm_word_equals(typed, localized_word) || confirm_word_equals(typed, delete_confirm_universal_word)
