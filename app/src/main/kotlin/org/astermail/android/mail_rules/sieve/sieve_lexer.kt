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

internal enum class SieveTokenKind { IDENTIFIER, TAG, STRING, NUMBER, SYMBOL, END }

internal class SieveToken(
    val kind: SieveTokenKind,
    val line: Int,
    val text: String = "",
    val value: Long = 0,
)

private const val SYMBOLS = "(){}[],;"
private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
private const val MAX_NUMBER_DIGITS = 16
private val identifier_pattern = Regex("[A-Za-z_][A-Za-z0-9_]*")
private val number_pattern = Regex("([0-9]+)([KMGkmg]?)")
private val multi_line_start = Regex("[tT][eE][xX][tT]:[ \\t]*(?:#[^\\r\\n]*)?\\r?\\n")

private fun find_invalid_character(source: String): Int {
    var i = 0
    while (i < source.length) {
        val c = source[i]
        if (c == '\u0000' || c.isLowSurrogate()) return i
        if (c.isHighSurrogate()) {
            if (i + 1 >= source.length || !source[i + 1].isLowSurrogate()) return i
            i++
        }
        i++
    }
    return -1
}

private fun read_number(digits: String, quantifier: String): Long? {
    val significant = digits.trimStart('0').ifEmpty { "0" }
    if (significant.length > MAX_NUMBER_DIGITS) return null
    val factor = when (quantifier.lowercase()) {
        "k" -> 1024L
        "m" -> 1024L * 1024
        "g" -> 1024L * 1024 * 1024
        else -> 1L
    }
    val base = significant.toLong()
    return if (base > MAX_SAFE_INTEGER / factor) null else base * factor
}

internal fun tokenize_sieve(input: String): List<SieveToken> =
    SieveLexer(input.removePrefix("\uFEFF")).tokenize()

private class SieveLexer(private val source: String) {
    private val tokens = mutableListOf<SieveToken>()
    private var index = 0
    private var line = 1

    fun tokenize(): List<SieveToken> {
        if (source.length > SieveLimits.SCRIPT_BYTES || utf8_length(source) > SieveLimits.SCRIPT_BYTES) {
            throw SieveError(SieveProblemCode.SCRIPT_TOO_LARGE, 1)
        }
        val invalid = find_invalid_character(source)
        if (invalid >= 0) {
            throw SieveError(
                SieveProblemCode.INVALID_CHARACTER,
                source.substring(0, invalid).count { it == '\n' } + 1,
            )
        }
        while (index < source.length) read_next()
        tokens += SieveToken(SieveTokenKind.END, line)
        return tokens
    }

    private fun read_next() {
        val c = source[index]
        when {
            c == '\n' -> {
                line++
                index++
            }
            c == ' ' || c == '\t' || c == '\r' -> index++
            c == '#' -> index = source.indexOf('\n', index).let { if (it < 0) source.length else it }
            source.startsWith("/*", index) -> {
                val end = source.indexOf("*/", index + 2)
                if (end < 0) throw SieveError(SieveProblemCode.UNCLOSED_COMMENT, line)
                line += source.substring(index, end).count { it == '\n' }
                index = end + 2
            }
            c == '"' -> read_quoted()
            c in SYMBOLS -> {
                tokens += SieveToken(SieveTokenKind.SYMBOL, line, c.toString())
                index++
            }
            else -> read_word(c == ':')
        }
    }

    private fun read_word(is_tag: Boolean) {
        val multi_line = multi_line_start.matchAt(source, index)
        if (multi_line != null) {
            read_multi_line(multi_line.value.length)
            return
        }
        val number = number_pattern.matchAt(source, index)
        if (number != null) {
            val value = read_number(number.groupValues[1], number.groupValues[2])
            index += number.value.length
            if (value == null || identifier_pattern.matchAt(source, index) != null) {
                throw SieveError(SieveProblemCode.INVALID_NUMBER, line)
            }
            tokens += SieveToken(SieveTokenKind.NUMBER, line, value = value)
            return
        }
        val start = index + if (is_tag) 1 else 0
        val identifier = identifier_pattern.matchAt(source, start)
            ?: throw SieveError(
                SieveProblemCode.UNEXPECTED_TEXT,
                line,
                String(Character.toChars(source.codePointAt(index))),
            )
        tokens += SieveToken(
            if (is_tag) SieveTokenKind.TAG else SieveTokenKind.IDENTIFIER,
            line,
            identifier.value.lowercase(),
        )
        index = start + identifier.value.length
    }

    private fun push_string(text: String, at: Int) {
        if (utf8_length(text) > SieveLimits.STRING_BYTES) {
            throw SieveError(SieveProblemCode.STRING_TOO_LONG, at)
        }
        tokens += SieveToken(SieveTokenKind.STRING, at, text)
    }

    private fun read_quoted() {
        val start_line = line
        val text = StringBuilder()
        index++
        while (index < source.length && source[index] != '"') {
            if (source[index] == '\\') index++
            if (index >= source.length) break
            if (source[index] == '\n') line++
            text.append(source[index++])
        }
        if (index >= source.length) throw SieveError(SieveProblemCode.UNCLOSED_STRING, start_line)
        index++
        push_string(text.toString(), start_line)
    }

    private fun read_multi_line(header_length: Int) {
        val start_line = line
        val text = StringBuilder()
        index += header_length
        line++
        while (true) {
            val end = source.indexOf('\n', index)
            val stop = if (end < 0) source.length else end
            val row = source.substring(index, stop).removeSuffix("\r")
            if (row == ".") {
                index = stop
                break
            }
            if (end < 0) throw SieveError(SieveProblemCode.UNCLOSED_STRING, start_line)
            text.append(row.removePrefix(".")).append("\r\n")
            index = end + 1
            line++
        }
        push_string(text.toString(), start_line)
    }
}
