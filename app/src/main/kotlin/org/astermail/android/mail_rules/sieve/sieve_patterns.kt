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

import org.astermail.android.api.mail_rules.AddressOp
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.TextOp
import org.astermail.android.mail_rules.MAX_RULE_REGEX_BYTES
import org.astermail.android.mail_rules.nfc

internal enum class SieveMatchType { IS, CONTAINS, MATCHES }

internal enum class SieveComparator { ASCII_CASEMAP, OCTET }

internal enum class SieveAddressPart { ALL, LOCALPART, DOMAIN, USER, DETAIL }

internal enum class SieveAddressField { FROM, TO, CC, BCC, REPLY_TO }

internal sealed interface SieveTextTarget {
    data class Header(val name: String) : SieveTextTarget
    data object Body : SieveTextTarget
}

private sealed interface PatternPart {
    data class Text(val text: String) : PatternPart
    data class Run(val octets: Int, val open: Boolean) : PatternPart
}

private const val REGEX_SYNTAX = "\\^$.*+?()[]{}|"
private const val MAX_COUNTED_OCTETS = 5
private const val JS_SPACE = "\\t-\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
private val wide_characters = listOf("[\\x80-\\u07FF]", "[\\u0800-\\uFFFF]", "[^\\x00-\\uFFFF]")
private val one_octet = mapOf(
    "." to "[\\x00-\\x7F]",
    "[^+]" to "[\\x00-*,-\\x7F]",
    "[^@]" to "[\\x00-?A-\\x7F]",
)
private val plain_address = Regex("[^$JS_SPACE,;<>@\"]+@[^$JS_SPACE,;<>@\"]+")
private val plain_domain = Regex("[^$JS_SPACE,;<>@\"]+")
private val any_text = PatternPart.Run(0, true)

private fun count_open(parts: List<PatternPart>): Int =
    parts.count { it is PatternPart.Run && it.open }

private fun exactly(octets: Int, one: String): String {
    if (octets == 0) return ""
    val choices = listOf(one_octet.getValue(one) + exactly(octets - 1, one)) +
        wide_characters.take(octets - 1).mapIndexed { i, wide -> wide + exactly(octets - i - 2, one) }
    return if (choices.size == 1) choices[0] else choices.joinToString("|", "(?:", ")")
}

private fun at_least(octets: Int, one: String): String {
    if (octets <= 0) return "$one*"
    if (octets == 1) return "$one+"
    val choices = listOf(one_octet.getValue(one) + at_least(octets - 1, one)) +
        wide_characters.mapIndexed { i, wide -> wide + at_least(octets - i - 2, one) }
    return choices.joinToString("|", "(?:", ")")
}

private fun parse_pattern(match: SieveMatchType, key: String): List<PatternPart> {
    if (match == SieveMatchType.IS) return if (key.isEmpty()) emptyList() else listOf(PatternPart.Text(key))
    if (match == SieveMatchType.CONTAINS) {
        return if (key.isEmpty()) listOf(any_text) else listOf(any_text, PatternPart.Text(key), any_text)
    }
    val parts = mutableListOf<PatternPart>()
    val text = StringBuilder()
    fun end_text() {
        if (text.isNotEmpty()) parts += PatternPart.Text(text.toString())
        text.clear()
    }
    var i = 0
    while (i < key.length) {
        val c = key[i]
        if (c == '\\' && i + 1 < key.length) {
            text.append(key[++i])
        } else if (c != '?' && c != '*') {
            text.append(c)
        } else {
            end_text()
            val run = parts.lastOrNull() as? PatternPart.Run
            if (run != null) parts.removeAt(parts.lastIndex)
            val known = run ?: PatternPart.Run(0, false)
            parts += if (c == '*') known.copy(open = true) else known.copy(octets = known.octets + 1)
        }
        i++
    }
    end_text()
    return parts
}

private fun escape_text(text: String, fold_ascii: Boolean): String = buildString {
    for (c in text) {
        if (fold_ascii && (c in 'a'..'z' || c in 'A'..'Z')) {
            append('[').append(c.lowercaseChar()).append(c.uppercaseChar()).append(']')
        } else {
            if (c in REGEX_SYNTAX) append('\\')
            append(c)
        }
    }
}

internal class PatternCompiler(
    match: SieveMatchType,
    key: String,
    comparator: SieveComparator,
    private val line: Int,
) {
    private val parts: List<PatternPart>
    private val fold_ascii: Boolean
    private val case_sensitive: Boolean

    init {
        val normalized = nfc(key)
        parts = parse_pattern(match, normalized)
        val counted = parts.maxOfOrNull { (it as? PatternPart.Run)?.octets ?: 0 } ?: 0
        val exact_case = counted > 0 || normalized.any { it > '\u007F' }
        if (counted > MAX_COUNTED_OCTETS) fail(SieveProblemCode.PATTERN_TOO_COMPLEX)
        fold_ascii = exact_case && comparator == SieveComparator.ASCII_CASEMAP
        case_sensitive = exact_case || comparator == SieveComparator.OCTET
    }

    fun text_condition(target: SieveTextTarget): Condition {
        val operator = plain_operator()
        if (operator != null && !fold_ascii) return text_leaf(target, operator, literal_text())
        if (parts == listOf(any_text)) return text_leaf(target, TextOp.MATCHES_REGEX, "^")
        val open_start = parts.firstOrNull() == any_text
        val open_end = parts.lastOrNull() == any_text
        val inner = parts.subList(if (open_start) 1 else 0, parts.size - if (open_end) 1 else 0)
        val last = inner.lastOrNull()
        val open_tail = last is PatternPart.Run && last.open
        check_cost(
            count_open(inner) + (if (open_start) 1 else 0) - (if (open_tail) 1 else 0),
            if (target == SieveTextTarget.Body) 1 else SieveLimits.WILDCARDS,
        )
        val source = (if (open_start) "" else "^") + source_of(inner, ".") + (if (open_end) "" else "$")
        return text_leaf(target, TextOp.MATCHES_REGEX, regex(source))
    }

    fun address_condition(field: SieveAddressField, part: SieveAddressPart): Condition? {
        if (parts.isEmpty()) {
            return if (part == SieveAddressPart.DETAIL) {
                address_leaf(field, AddressOp.MATCHES_REGEX, "^[^+]*\\+@[^@]*$")
            } else {
                null
            }
        }
        if (parts.size == 1 && parts[0] is PatternPart.Text && !fold_ascii) {
            val text = literal_text()
            if (part == SieveAddressPart.ALL && plain_address.matches(text)) {
                return address_leaf(field, AddressOp.IS, text)
            }
            if (part == SieveAddressPart.DOMAIN && plain_domain.matches(text)) {
                return address_leaf(field, AddressOp.IS, "@$text")
            }
        }
        val texts = parts.filterIsInstance<PatternPart.Text>()
        if (part == SieveAddressPart.USER && texts.any { '+' in it.text }) return null
        if (part == SieveAddressPart.DOMAIN && texts.any { '@' in it.text }) return null
        check_cost(count_open(parts) - 1, SieveLimits.WILDCARDS)
        val only_any = parts == listOf(any_text)
        val body = source_of(
            parts,
            when (part) {
                SieveAddressPart.USER -> "[^+]"
                SieveAddressPart.DOMAIN -> "[^@]"
                else -> "."
            },
        )
        val source = when (part) {
            SieveAddressPart.ALL -> if (only_any) "." else "^$body$"
            SieveAddressPart.LOCALPART -> if (only_any) "@" else "^$body@[^@]*$"
            SieveAddressPart.DOMAIN -> if (only_any) "@" else "@$body$"
            SieveAddressPart.USER -> if (only_any) "@" else "^$body(?:\\+.*)?@[^@]*$"
            SieveAddressPart.DETAIL -> "^[^+]*\\+$body@[^@]*$"
        }
        return address_leaf(field, AddressOp.MATCHES_REGEX, regex(source))
    }

    private fun plain_operator(): TextOp? = when {
        parts.size == 1 && parts[0] is PatternPart.Text -> TextOp.IS
        parts.size == 3 && parts[0] == any_text && parts[1] is PatternPart.Text && parts[2] == any_text ->
            TextOp.CONTAINS
        parts.size == 2 && parts[0] is PatternPart.Text && parts[1] == any_text -> TextOp.STARTS_WITH
        parts.size == 2 && parts[0] == any_text && parts[1] is PatternPart.Text -> TextOp.ENDS_WITH
        else -> null
    }

    private fun literal_text(): String =
        parts.filterIsInstance<PatternPart.Text>().joinToString("") { it.text }

    private fun source_of(parts: List<PatternPart>, one: String): String = parts.joinToString("") {
        when (it) {
            is PatternPart.Text -> escape_text(it.text, fold_ascii)
            is PatternPart.Run -> if (it.open) at_least(it.octets, one) else exactly(it.octets, one)
        }
    }

    private fun regex(source: String): String {
        val pattern = if (has_bare_dot(source)) "(?s)$source" else source
        if (utf8_length(pattern) > MAX_RULE_REGEX_BYTES) {
            fail(
                if (parts.any { it is PatternPart.Run && it.octets > 1 }) {
                    SieveProblemCode.PATTERN_TOO_COMPLEX
                } else {
                    SieveProblemCode.VALUE_TOO_LONG
                },
            )
        }
        return pattern
    }

    private fun has_bare_dot(source: String): Boolean {
        var i = 0
        while (i < source.length) {
            if (source[i] == '.') return true
            i += if (source[i] == '\\') 2 else 1
        }
        return false
    }

    private fun check_cost(cost: Int, allowed: Int) {
        if (cost > allowed) fail(SieveProblemCode.PATTERN_TOO_COMPLEX)
    }

    private fun fail(code: SieveProblemCode): Nothing = throw SieveError(code, line)

    private fun text_leaf(target: SieveTextTarget, op: TextOp, value: String): Condition = when (target) {
        is SieveTextTarget.Header -> Condition.Header(target.name, op, value, case_sensitive)
        SieveTextTarget.Body -> Condition.Body(op, value, case_sensitive)
    }

    private fun address_leaf(field: SieveAddressField, op: AddressOp, value: String): Condition = when (field) {
        SieveAddressField.FROM -> Condition.From(op, value, case_sensitive)
        SieveAddressField.TO -> Condition.To(op, value, case_sensitive)
        SieveAddressField.CC -> Condition.Cc(op, value, case_sensitive)
        SieveAddressField.BCC -> Condition.Bcc(op, value, case_sensitive)
        SieveAddressField.REPLY_TO -> Condition.ReplyTo(op, value, case_sensitive)
    }
}

internal fun header_present(name: String, pattern: String = "^"): Condition =
    Condition.Header(name, TextOp.MATCHES_REGEX, pattern, false)
