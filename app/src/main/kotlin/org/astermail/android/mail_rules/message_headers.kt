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
package org.astermail.android.mail_rules

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Base64
import java.util.Locale
import org.astermail.android.api.mail_rules.TextOp

data class HeaderEntry(val name: String, val value: String)

private val encoded_word = Regex("""=\?([^?\p{Cc} ]+)\?([bBqQ])\?([^?]*)\?=""")
private val linear_whitespace = Regex("""[ \t\r\n]*""")
private val base64_text = Regex("""[A-Za-z0-9+/]*""")

private val web_charset_names = mapOf(
    "us-ascii" to "windows-1252",
    "ascii" to "windows-1252",
    "iso-8859-1" to "windows-1252",
    "latin1" to "windows-1252",
    "iso-8859-9" to "windows-1254",
    "iso-8859-11" to "x-windows-874",
    "tis-620" to "x-windows-874",
    "gb2312" to "GB18030",
    "gbk" to "GB18030",
    "shift_jis" to "windows-31j",
    "euc-kr" to "x-windows-949",
    "ks_c_5601-1987" to "x-windows-949",
)

private class DecodedWord(val charset: Charset, val bytes: ByteArray)

private fun header_charset(name: String): Charset? {
    val plain = name.substringBefore('*')
    return sequenceOf(web_charset_names[plain.lowercase(Locale.ROOT)], plain)
        .filterNotNull()
        .firstNotNullOfOrNull { runCatching { Charset.forName(it) }.getOrNull() }
}

private fun decode_base64_bytes(text: String): ByteArray? {
    val body = text.trimEnd('=')
    if (!base64_text.matches(body) || body.length % 4 == 1) return null
    return runCatching { Base64.getDecoder().decode(body) }.getOrNull()
}

private fun hex_digit(byte: Byte): Int = Character.digit(byte.toInt().toChar(), 16)

private fun decode_quoted_bytes(text: String): ByteArray {
    val source = text.toByteArray(Charsets.UTF_8)
    val out = ByteArrayOutputStream(source.size)
    var index = 0
    while (index < source.size) {
        val current = source[index]
        val high = if (current == '='.code.toByte() && index + 2 < source.size) hex_digit(source[index + 1]) else -1
        val low = if (high >= 0) hex_digit(source[index + 2]) else -1
        if (low >= 0) {
            out.write(high * 16 + low)
            index += 3
        } else {
            out.write(if (current == '_'.code.toByte()) ' '.code else current.toInt())
            index += 1
        }
    }
    return out.toByteArray()
}

private fun decode_word(match: MatchResult): DecodedWord? {
    val (name, encoding, text) = match.destructured
    val charset = header_charset(name) ?: return null
    val bytes = if (encoding.equals("b", ignoreCase = true)) decode_base64_bytes(text) else decode_quoted_bytes(text)
    return bytes?.let { DecodedWord(charset, it) }
}

fun decode_header_text(input: String): String {
    if (!input.contains("=?")) return input
    val out = StringBuilder()
    val pending = ByteArrayOutputStream()
    var pending_charset: Charset? = null
    var cursor = 0
    fun flush() {
        pending_charset?.let { out.append(String(pending.toByteArray(), it)) }
        pending.reset()
        pending_charset = null
    }
    for (match in encoded_word.findAll(input)) {
        val word = decode_word(match) ?: continue
        val gap = input.substring(cursor, match.range.first)
        if (pending_charset == null || !linear_whitespace.matches(gap)) {
            flush()
            out.append(gap)
        }
        if (pending_charset != word.charset) flush()
        pending_charset = word.charset
        pending.write(word.bytes, 0, word.bytes.size)
        cursor = match.range.last + 1
    }
    flush()
    return out.append(input, cursor, input.length).toString()
}

fun split_address_list(value: String): List<String> {
    val parts = mutableListOf<String>()
    var start = 0
    var quoted = false
    var comment_depth = 0
    var index = 0
    while (index < value.length) {
        val c = value[index]
        when {
            c == '\\' && (quoted || comment_depth > 0) -> index += 1
            c == '"' && comment_depth == 0 -> quoted = !quoted
            c == '(' && !quoted -> comment_depth += 1
            c == ')' && !quoted -> comment_depth = maxOf(0, comment_depth - 1)
            c == ',' && !quoted && comment_depth == 0 -> {
                parts.add(value.substring(start, index))
                start = index + 1
            }
        }
        index += 1
    }
    val complete = !quoted && comment_depth == 0
    val entries = if (complete) parts + value.substring(start) else value.split(",")
    return entries.map { it.trim() }.filter { it.isNotEmpty() }
}

fun collect_header_values(entries: List<HeaderEntry>): Map<String, List<String>> =
    entries.filter { it.name.isNotEmpty() }
        .groupBy({ it.name.lowercase(Locale.ROOT) }, { decode_header_text(it.value) })

fun collect_reply_to(entries: List<HeaderEntry>, from_fallback: String): List<String> =
    entries.filter { it.name.lowercase(Locale.ROOT) == "reply-to" }
        .flatMap { split_address_list(it.value) }
        .map(::decode_header_text)
        .ifEmpty { listOf(from_fallback).filter { it.isNotEmpty() } }

fun header_values(headers: Map<String, List<String>>, name: String): List<String> =
    headers[name] ?: headers[name.lowercase(Locale.ROOT)] ?: emptyList()

fun header_first(headers: Map<String, List<String>>, name: String): String =
    header_values(headers, name).firstOrNull().orEmpty()

fun header_values_match(values: List<String>, op: TextOp, value: String, case_sensitive: Boolean): Boolean {
    val all_empty = values.all { it.isEmpty() }
    fun any(candidate: TextOp): Boolean = values.any { text_matches(it, candidate, value, case_sensitive) }
    return when {
        op == TextOp.IS_EMPTY -> all_empty
        value.isEmpty() && op == TextOp.IS -> all_empty
        value.isEmpty() && op == TextOp.IS_NOT -> !all_empty
        op == TextOp.IS_NOT -> !any(TextOp.IS)
        op == TextOp.DOES_NOT_CONTAIN -> !any(TextOp.CONTAINS)
        else -> any(op)
    }
}
