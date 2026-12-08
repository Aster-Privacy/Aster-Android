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

import java.text.Normalizer
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

const val MAX_RULE_REGEX_BYTES = 512

private const val REGEX_CACHE_MAX = 256
private const val REGEX_STEP_BUDGET = 5_000_000L

private val leading_inline_flags = Regex("""^\(\?([a-zA-Z]+)\)""")
private val server_unsupported_syntax = Regex("""(?:^|[^\\])(?:\\\\)*(?:\(\?<?[=!]|\\[1-9]|\\k<)""")

private object MissingPattern

private val regex_cache = object : LinkedHashMap<String, Any>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?): Boolean =
        size > REGEX_CACHE_MAX
}

private class RegexBudgetExceeded : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

private class BudgetedText(
    private val text: CharSequence,
    private val counter: LongArray,
) : CharSequence {
    override val length: Int get() = text.length

    override fun get(index: Int): Char {
        counter[0] += 1
        if (counter[0] > REGEX_STEP_BUDGET) throw RegexBudgetExceeded()
        return text[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        BudgetedText(text.subSequence(startIndex, endIndex), counter)

    override fun toString(): String = text.toString()
}

private fun utf8_length(value: String): Int = value.toByteArray(Charsets.UTF_8).size

internal fun nfc(value: String): String =
    if (Normalizer.isNormalized(value, Normalizer.Form.NFC)) value
    else Normalizer.normalize(value, Normalizer.Form.NFC)

private fun build_rule_regex(pattern: String, case_sensitive: Boolean): Pattern? {
    var body = pattern
    var insensitive = !case_sensitive
    var dot_all = false
    var multi_line = false
    val inline = leading_inline_flags.find(body)
    if (inline != null) {
        for (flag in inline.groupValues[1]) {
            when (flag) {
                'i' -> insensitive = true
                's' -> dot_all = true
                'm' -> multi_line = true
                else -> return null
            }
        }
        body = body.substring(inline.value.length)
    }
    var flags = Pattern.UNICODE_CHARACTER_CLASS
    if (insensitive) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
    if (dot_all) flags = flags or Pattern.DOTALL
    if (multi_line) flags = flags or Pattern.MULTILINE
    return try {
        Pattern.compile(body, flags)
    } catch (_: PatternSyntaxException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun pattern_is_rejected(pattern: String): Boolean =
    pattern.isEmpty() || utf8_length(pattern) > MAX_RULE_REGEX_BYTES ||
        server_unsupported_syntax.containsMatchIn(pattern)

fun compile_rule_regex(pattern: String, case_sensitive: Boolean): Pattern? {
    if (pattern_is_rejected(pattern)) return null
    val key = (if (case_sensitive) "1" else "0") + pattern
    synchronized(regex_cache) {
        val cached = regex_cache[key]
        if (cached != null) return cached as? Pattern
    }
    val built = build_rule_regex(pattern, case_sensitive)
    synchronized(regex_cache) { regex_cache[key] = built ?: MissingPattern }
    return built
}

fun rule_regex_matches(pattern: String, case_sensitive: Boolean, text: String): Boolean {
    val regex = compile_rule_regex(pattern, case_sensitive) ?: return false
    return try {
        regex.matcher(BudgetedText(nfc(text), LongArray(1))).find()
    } catch (_: RegexBudgetExceeded) {
        false
    } catch (_: StackOverflowError) {
        false
    }
}

fun rule_regex_is_evaluable(pattern: String): Boolean {
    if (pattern_is_rejected(pattern)) return true
    return compile_rule_regex(pattern, false) != null
}
