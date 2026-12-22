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

package org.astermail.android.mail_rules.sieve

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

const val MAX_EDITOR_CHARS = 2 * SieveLimits.SCRIPT_BYTES

private val any_line_break = Regex("\r\n?")

sealed interface ImportedScript {
    data class Text(val source: String) : ImportedScript
    data object TooLarge : ImportedScript
    data object Unreadable : ImportedScript
}

fun script_lf(text: String): String = text.removePrefix("\uFEFF").replace(any_line_break, "\n")

fun script_crlf(text: String): String = script_lf(text).replace("\n", "\r\n")

fun read_script(input: InputStream): ImportedScript {
    val bytes = ByteArray(SieveLimits.SCRIPT_BYTES + 1)
    var size = 0
    while (size < bytes.size) {
        val count = input.read(bytes, size, bytes.size - size)
        if (count < 0) break
        size += count
    }
    if (size > SieveLimits.SCRIPT_BYTES) return ImportedScript.TooLarge
    return try {
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, size)).toString()
        ImportedScript.Text(script_lf(text))
    } catch (_: CharacterCodingException) {
        ImportedScript.Unreadable
    }
}

fun script_line_range(source: String, line: Int): IntRange {
    var start = 0
    repeat(maxOf(line, 1) - 1) {
        val next = source.indexOf('\n', start)
        if (next < 0) return@repeat
        start = next + 1
    }
    val end = source.indexOf('\n', start).let { if (it < 0) source.length else it }
    return start..end
}
