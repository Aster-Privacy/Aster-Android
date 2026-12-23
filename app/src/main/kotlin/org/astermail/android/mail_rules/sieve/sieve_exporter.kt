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

import org.astermail.android.api.mail_rules.Action
import org.astermail.android.api.mail_rules.AddressOp
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.api.mail_rules.NumericOp
import org.astermail.android.api.mail_rules.ReadState
import org.astermail.android.api.mail_rules.TextOp
import org.astermail.android.mail_rules.nfc

enum class SkippedRuleReason { OFF, UNSUPPORTED }

data class SkippedRule(val name: String, val reason: SkippedRuleReason)

data class SieveExport(
    val source: String,
    val exported_count: Int,
    val skipped: List<SkippedRule>,
)

private const val MAX_CASE_VARIANTS = 16
private const val MAX_SIZE = Int.MAX_VALUE.toLong()
private const val FILLED_KEY = "\"?*\""

private class NoSieveForm : Exception()

private class FlagChange(val flag: String, val add: Boolean)

private class RuleOutcome(val flags: List<FlagChange>, val folder: String?, val trash: Boolean)

private class ExportedRule(val name: String, val test: String, val outcome: RuleOutcome)

private fun has_bare_line_break(value: String): Boolean = value.indices.any { i ->
    (value[i] == '\r' && value.getOrNull(i + 1) != '\n') ||
        (value[i] == '\n' && value.getOrNull(i - 1) != '\r')
}

private fun escape(value: String, special: String): String = buildString {
    for (char in value) {
        if (char in special) append('\\')
        append(char)
    }
}

private fun quote(value: String): String {
    if ('\u0000' in value || has_bare_line_break(value) || utf8_length(value) > SieveLimits.STRING_BYTES) {
        throw NoSieveForm()
    }
    return "\"${escape(value, "\"\\")}\""
}

private fun quote_list(values: List<String>): String =
    values.singleOrNull()?.let(::quote) ?: values.joinToString(", ", "[", "]", transform = ::quote)

private fun glob_literal(value: String): String = escape(value, "*?\\")

private fun any_of(tests: List<String>): String =
    tests.singleOrNull() ?: "anyof (${tests.joinToString(", ")})"

private fun for_each_chunk(values: List<String>, build: (String) -> String): List<String> =
    values.chunked(SieveLimits.LIST_ENTRIES).map { build(quote_list(it)) }

private fun code_points(value: String): List<String> =
    value.codePoints().toArray().map { String(Character.toChars(it)) }

private fun case_variants(value: String, case_sensitive: Boolean): List<String> {
    val normalized = nfc(value)
    if (case_sensitive) return listOf(normalized)
    var variants = listOf("")
    for (char in code_points(normalized)) {
        val lower = char.lowercase()
        val upper = lower.uppercase()
        val forms = when {
            char.codePointAt(0) <= 0x7F && lower.codePointAt(0) <= 0x7F -> listOf(char)
            upper != lower && upper.lowercase() == lower -> listOf(lower, upper)
            else -> listOf(lower)
        }
        variants = variants.flatMap { start -> forms.map { start + it } }
        if (variants.size > MAX_CASE_VARIANTS) throw NoSieveForm()
    }
    return variants
}

private fun comparator(case_sensitive: Boolean): String =
    if (case_sensitive) " :comparator \"i;octet\"" else ""

private fun text_test(subject: String, op: TextOp, value: String, case_sensitive: Boolean): String {
    when (op) {
        TextOp.IS_NOT -> return "not ${text_test(subject, TextOp.IS, value, case_sensitive)}"
        TextOp.DOES_NOT_CONTAIN -> return "not ${text_test(subject, TextOp.CONTAINS, value, case_sensitive)}"
        else -> Unit
    }
    if (op == TextOp.IS_EMPTY || (op == TextOp.IS && value.isEmpty())) {
        return "not header :matches $subject $FILLED_KEY"
    }
    if (value.isEmpty()) throw NoSieveForm()
    val suffix = comparator(case_sensitive)
    val keys = case_variants(value, case_sensitive)
    return when (op) {
        TextOp.IS -> "header :is$suffix $subject ${quote_list(keys)}"
        TextOp.CONTAINS -> "header :contains$suffix $subject ${quote_list(keys)}"
        TextOp.STARTS_WITH -> "header :matches$suffix $subject ${quote_list(keys.map { "${glob_literal(it)}*" })}"
        TextOp.ENDS_WITH -> "header :matches$suffix $subject ${quote_list(keys.map { "*${glob_literal(it)}" })}"
        else -> throw NoSieveForm()
    }
}

private fun domain_keys(value: String): List<String> = value
    .split { it == ',' || it == ';' || it.isWhitespace() || it == '\uFEFF' }
    .map { it.removePrefix("@").removePrefix("*.") }
    .filter { it.isNotEmpty() }
    .flatMap { case_variants(it, false) }
    .map(::glob_literal)
    .flatMap { listOf(it, "*.$it") }

private fun String.split(separates: (Char) -> Boolean): List<String> {
    val parts = mutableListOf(StringBuilder())
    for (char in this) {
        if (separates(char)) parts.add(StringBuilder()) else parts.last().append(char)
    }
    return parts.map { it.toString() }
}

private fun positive_address_test(
    headers: List<String>,
    op: AddressOp,
    value: String,
    case_sensitive: Boolean,
): String {
    val subject = quote_list(headers)
    val suffix = comparator(case_sensitive)
    if (op == AddressOp.MATCHES_DOMAIN) {
        val keys = domain_keys(value)
        if (keys.isEmpty()) throw NoSieveForm()
        return any_of(for_each_chunk(keys) { "address :matches :domain $subject $it" })
    }
    if (op == AddressOp.IS) {
        val entries = value.split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .flatMap { case_variants(it, case_sensitive) }
        if (entries.isEmpty() || "@" in entries) throw NoSieveForm()
        val (domains, addresses) = entries.partition { it.startsWith("@") }
        return any_of(
            for_each_chunk(addresses) { "address :is$suffix $subject $it" } +
                for_each_chunk(domains.map { it.drop(1) }) { "address :is$suffix :domain $subject $it" },
        )
    }
    if (value.isEmpty()) throw NoSieveForm()
    val keys = case_variants(value, case_sensitive)
    return when (op) {
        AddressOp.CONTAINS -> "header :contains$suffix $subject ${quote_list(keys)}"
        AddressOp.STARTS_WITH -> "address :matches$suffix $subject ${quote_list(keys.map { "${glob_literal(it)}*" })}"
        AddressOp.ENDS_WITH -> "address :matches$suffix $subject ${quote_list(keys.map { "*${glob_literal(it)}" })}"
        else -> throw NoSieveForm()
    }
}

private fun address_test(
    headers: List<String>,
    op: AddressOp,
    value: String,
    case_sensitive: Boolean?,
): String {
    val positive = when (op) {
        AddressOp.IS_NOT -> AddressOp.IS
        AddressOp.DOES_NOT_CONTAIN -> AddressOp.CONTAINS
        AddressOp.DOES_NOT_MATCH_DOMAIN -> AddressOp.MATCHES_DOMAIN
        else -> null
    }
    if (positive != null) return "not ${address_test(headers, positive, value, case_sensitive)}"
    val exact = case_sensitive == true
    val direct = positive_address_test(headers, op, value, exact)
    if (headers != listOf("reply-to")) return direct
    val fallback = positive_address_test(listOf("from"), op, value, exact)
    return "anyof ($direct, allof (not header :matches \"reply-to\" $FILLED_KEY, $fallback))"
}

private fun condition_test(condition: Condition, required: MutableSet<String>): String = when (condition) {
    is Condition.And -> group_test("allof", condition.conditions, required)
    is Condition.Or -> group_test("anyof", condition.conditions, required)
    is Condition.Not -> "not ${condition_test(condition.condition, required)}"
    is Condition.From -> address_test(listOf("from"), condition.op, condition.value, condition.case_sensitive)
    is Condition.ReplyTo -> address_test(listOf("reply-to"), condition.op, condition.value, condition.case_sensitive)
    is Condition.To -> address_test(listOf("to"), condition.op, condition.value, condition.case_sensitive)
    is Condition.Cc -> address_test(listOf("cc"), condition.op, condition.value, condition.case_sensitive)
    is Condition.AnyRecipient ->
        address_test(listOf("to", "cc"), condition.op, condition.value, condition.case_sensitive)
    is Condition.Subject ->
        text_test("\"subject\"", condition.op, condition.value, condition.case_sensitive == true)
    is Condition.ListId ->
        text_test("\"list-id\"", condition.op, condition.value, condition.case_sensitive == true)
    is Condition.Header -> {
        if (condition.name.isEmpty() || condition.name.any { it !in '!'..'~' || it == ':' }) throw NoSieveForm()
        text_test(quote(condition.name), condition.op, condition.value, condition.case_sensitive == true)
    }
    is Condition.Body -> body_test(condition, required)
    is Condition.HasListId -> "${if (condition.`is`) "" else "not "}header :matches \"list-id\" $FILLED_KEY"
    is Condition.TotalSize -> size_test(condition)
    else -> throw NoSieveForm()
}

private fun body_test(condition: Condition.Body, required: MutableSet<String>): String {
    val negative = condition.op == TextOp.DOES_NOT_CONTAIN
    if ((!negative && condition.op != TextOp.CONTAINS) || condition.value.isEmpty()) throw NoSieveForm()
    val case_sensitive = condition.case_sensitive == true
    required.add("body")
    return "${if (negative) "not " else ""}body :contains${comparator(case_sensitive)} :text " +
        quote_list(case_variants(condition.value, case_sensitive))
}

private fun size_test(condition: Condition.TotalSize): String {
    val value = condition.value
    if (value !in 0..MAX_SIZE) throw NoSieveForm()
    return when (condition.op) {
        NumericOp.EQUALS -> "not anyof (size :over $value, size :under $value)"
        NumericOp.GREATER_THAN -> "size :over $value"
        NumericOp.LESS_THAN -> "size :under $value"
    }
}

private fun group_test(kind: String, conditions: List<Condition>, required: MutableSet<String>): String {
    if (conditions.isEmpty()) throw NoSieveForm()
    val tests = conditions.map { condition_test(it, required) }
    return tests.singleOrNull() ?: "$kind (${tests.joinToString(", ")})"
}

private fun rule_outcome(rule: MailRule, folder_name: (String) -> String?): RuleOutcome {
    val flags = mutableListOf<FlagChange>()
    var folder: String? = null
    var trash = false
    for (action in rule.actions) {
        when (action) {
            is Action.MoveTo -> folder = folder_name(action.folder_token) ?: throw NoSieveForm()
            is Action.MarkAs -> flags.add(FlagChange("\\Seen", action.value == ReadState.READ))
            is Action.Star -> flags.add(FlagChange("\\Flagged", true))
            is Action.Delete -> trash = true
            else -> throw NoSieveForm()
        }
    }
    if (!trash && folder == null && flags.isEmpty()) throw NoSieveForm()
    folder?.let(::quote)
    return RuleOutcome(flags, folder, trash)
}

internal fun comment_text(name: String): String {
    val spaced = buildString {
        for (char in code_points(name)) {
            val hidden = when (Character.getType(char.codePointAt(0)).toByte()) {
                Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
                else -> false
            }
            append(if (hidden || char[0].isWhitespace()) " " else char)
        }
    }
    return spaced.split(" ").filter { it.isNotEmpty() }.joinToString(" ")
}

fun export_rules_as_sieve(rules: List<MailRule>, folder_name: (String) -> String?): SieveExport {
    val skipped = mutableListOf<SkippedRule>()
    val required = sortedSetOf<String>()
    val parts = mutableListOf<ExportedRule>()
    for (rule in rules) {
        if (!rule.enabled) {
            skipped.add(SkippedRule(rule.name, SkippedRuleReason.OFF))
            continue
        }
        try {
            val needed = mutableSetOf<String>()
            val outcome = rule_outcome(rule, folder_name)
            val kind = if (rule.match_mode == MatchMode.ALL) "allof" else "anyof"
            val test = group_test(kind, rule.conditions, needed)
            required.addAll(needed)
            parts.add(ExportedRule(comment_text(rule.name), test, outcome))
        } catch (_: NoSieveForm) {
            skipped.add(SkippedRule(rule.name, SkippedRuleReason.UNSUPPORTED))
        }
    }
    if (parts.isEmpty()) return SieveExport("", 0, skipped)

    val lines = mutableListOf<String>()
    for (part in parts) {
        if (part.outcome.flags.isEmpty()) continue
        required.add("imap4flags")
        lines.add("# ${part.name}")
        lines.add("if ${part.test} {")
        part.outcome.flags.forEach { change ->
            lines.add("  ${if (change.add) "addflag" else "removeflag"} ${quote(change.flag)};")
        }
        lines.add("}")
        lines.add("")
    }

    val last_first = parts.asReversed()
    val destinations = last_first.filter { it.outcome.trash }.map { it to "Trash" } +
        last_first.filter { !it.outcome.trash }.mapNotNull { part -> part.outcome.folder?.let { part to it } }
    destinations.forEachIndexed { index, (part, folder) ->
        val keeps = is_inbox_name(folder)
        if (!keeps) required.add("fileinto")
        lines.add("${if (index == 0) "if" else "} elsif"} ${part.test} {")
        lines.add("  # ${part.name}")
        lines.add(if (keeps) "  keep;" else "  fileinto ${quote(folder)};")
    }
    if (destinations.isNotEmpty()) {
        lines.add("}")
        lines.add("")
    }
    val header = if (required.isEmpty()) {
        emptyList()
    } else {
        listOf("require [${required.joinToString(", ", transform = ::quote)}];", "")
    }
    return SieveExport((header + lines).joinToString("\r\n"), parts.size, skipped)
}
