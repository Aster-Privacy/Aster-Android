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

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import org.astermail.android.api.mail_rules.AddressOp
import org.astermail.android.api.mail_rules.AttachmentNameOp
import org.astermail.android.api.mail_rules.AuthResult
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.DateOp
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.api.mail_rules.NumericOp
import org.astermail.android.api.mail_rules.SealedRuleItem
import org.astermail.android.api.mail_rules.TextOp
import org.json.JSONArray
import org.json.JSONObject

private const val SECONDS_PER_DAY = 86_400L

private val forward_subject_prefixes = listOf(
    "fwd:", "fw:", "forward:", "wg:", "tr:", "rv:", "enc:", "doorst:", "vl:", "vb:", "ilt:", "pd:",
    "inoltro:", "\u8f6c\u53d1:", "\u8f49\u5bc4:", "\u8ee2\u9001:", "\uc804\ub2ec:",
)

private val calendar_extensions = listOf(".ics", ".ical", ".ifb")

enum class LocalAuthResult { PASS, FAIL, NONE }

data class LocalRuleInput(
    val from: String = "",
    val reply_to: List<String> = emptyList(),
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val subject: String = "",
    val body_text: String = "",
    val headers: Map<String, String> = emptyMap(),
    val has_attachment: Boolean = false,
    val attachment_names: List<String>? = emptyList(),
    val attachment_sizes: List<Long> = emptyList(),
    val total_size: Long = 0,
    val spam_score: Double? = null,
    val date_received_ms: Long? = null,
    val dkim_result: LocalAuthResult? = null,
    val spf_result: LocalAuthResult? = null,
    val dmarc_result: LocalAuthResult? = null,
)

private fun address_regex_ok(op: AddressOp, value: String): Boolean =
    op != AddressOp.MATCHES_REGEX || rule_regex_is_evaluable(value)

private fun text_regex_ok(op: TextOp, value: String): Boolean =
    op != TextOp.MATCHES_REGEX || rule_regex_is_evaluable(value)

fun condition_supports_local_evaluation(condition: Condition): Boolean = when (condition) {
    is Condition.And -> condition.conditions.all(::condition_supports_local_evaluation)
    is Condition.Or -> condition.conditions.all(::condition_supports_local_evaluation)
    is Condition.Not -> condition_supports_local_evaluation(condition.condition)
    is Condition.Unsupported -> false
    is Condition.From -> address_regex_ok(condition.op, condition.value)
    is Condition.ReplyTo -> address_regex_ok(condition.op, condition.value)
    is Condition.To -> address_regex_ok(condition.op, condition.value)
    is Condition.Cc -> address_regex_ok(condition.op, condition.value)
    is Condition.Bcc -> address_regex_ok(condition.op, condition.value)
    is Condition.AnyRecipient -> address_regex_ok(condition.op, condition.value)
    is Condition.Subject -> text_regex_ok(condition.op, condition.value)
    is Condition.Body -> text_regex_ok(condition.op, condition.value)
    is Condition.Header -> text_regex_ok(condition.op, condition.value)
    is Condition.ListId -> text_regex_ok(condition.op, condition.value)
    is Condition.AttachmentName ->
        condition.op != AttachmentNameOp.MATCHES_REGEX || rule_regex_is_evaluable(condition.value)
    else -> true
}

private fun condition_uses_attachment_names(condition: Condition): Boolean = when (condition) {
    is Condition.And -> condition.conditions.any(::condition_uses_attachment_names)
    is Condition.Or -> condition.conditions.any(::condition_uses_attachment_names)
    is Condition.Not -> condition_uses_attachment_names(condition.condition)
    is Condition.AttachmentName, is Condition.HasCalendarInvite -> true
    else -> false
}

fun local_input_is_complete(rule: MailRule, input: LocalRuleInput): Boolean =
    input.attachment_names != null || rule.conditions.none(::condition_uses_attachment_names)

fun rule_supports_local_evaluation(rule: MailRule): Boolean =
    rule.conditions.isNotEmpty() && rule.conditions.all(::condition_supports_local_evaluation)

private fun attachment_name_matches(
    name: String,
    op: AttachmentNameOp,
    value: String,
    case_sensitive: Boolean,
): Boolean {
    if (op == AttachmentNameOp.MATCHES_REGEX) return rule_regex_matches(value, case_sensitive, name)
    val needle = fold_case(value, case_sensitive)
    if (needle.isEmpty()) return false
    val haystack = fold_case(name, case_sensitive)
    return if (op == AttachmentNameOp.CONTAINS) haystack.contains(needle) else haystack.endsWith(needle)
}

private fun header_value(input: LocalRuleInput, name: String): String =
    input.headers[name] ?: input.headers[name.lowercase(Locale.ROOT)] ?: ""

private fun lower_header(input: LocalRuleInput, name: String): String = input.headers[name] ?: ""

private fun integer_matches(actual: Long, op: NumericOp, value: Long): Boolean = when (op) {
    NumericOp.GREATER_THAN -> actual > value
    NumericOp.LESS_THAN -> actual < value
    NumericOp.EQUALS -> actual == value
}

private fun float_matches(actual: Double, op: NumericOp, value: Double): Boolean = when (op) {
    NumericOp.GREATER_THAN -> actual > value
    NumericOp.LESS_THAN -> actual < value
    NumericOp.EQUALS -> {
        val tolerance = maxOf(maxOf(Math.abs(actual), Math.abs(value)) * 1e-6, 1e-6)
        Math.abs(actual - value) <= tolerance
    }
}

private fun date_matches(received_ms: Long, op: DateOp, days: Long, now_ms: Long): Boolean {
    if (days < 0) return false
    val age_secs = (now_ms - received_ms) / 1000
    val threshold = days * SECONDS_PER_DAY
    return if (op == DateOp.OLDER_THAN_DAYS) age_secs > threshold else age_secs < threshold
}

fun is_forward_subject(subject: String): Boolean {
    val trimmed = subject.trimStart()
    if (trimmed.isEmpty()) return false
    val end = if (trimmed.codePointCount(0, trimmed.length) > 10) trimmed.offsetByCodePoints(0, 10) else trimmed.length
    val head = trimmed.substring(0, end).lowercase(Locale.ROOT)
    return forward_subject_prefixes.any { head.startsWith(it) }
}

private fun has_calendar_invite(input: LocalRuleInput): Boolean {
    if (header_value(input, "content-type").lowercase(Locale.ROOT).contains("text/calendar")) return true
    return input.attachment_names.orEmpty().any { name ->
        val lower = name.lowercase(Locale.ROOT)
        calendar_extensions.any { lower.endsWith(it) }
    }
}

private fun auth_matches(actual: LocalAuthResult?, value: AuthResult): Boolean = when (actual) {
    null -> value == AuthResult.MISSING
    LocalAuthResult.PASS -> value == AuthResult.PASS
    LocalAuthResult.FAIL -> value == AuthResult.FAIL
    LocalAuthResult.NONE -> value == AuthResult.NONE
}

private fun unique_recipient_count(input: LocalRuleInput): Long =
    (input.to + input.cc + input.bcc).map { extract_addr_spec(it).lowercase(Locale.ROOT) }.toSet().size.toLong()

fun local_condition_matches(condition: Condition, input: LocalRuleInput, now_ms: Long): Boolean = when (condition) {
    is Condition.And -> condition.conditions.all { local_condition_matches(it, input, now_ms) }
    is Condition.Or -> condition.conditions.any { local_condition_matches(it, input, now_ms) }
    is Condition.Not -> !local_condition_matches(condition.condition, input, now_ms)
    is Condition.Unsupported -> false
    is Condition.From ->
        address_matches(input.from, condition.op, condition.value, condition.case_sensitive ?: false)
    is Condition.ReplyTo ->
        any_address_matches(input.reply_to, condition.op, condition.value, condition.case_sensitive ?: false)
    is Condition.To ->
        any_address_matches(input.to, condition.op, condition.value, condition.case_sensitive ?: false)
    is Condition.Cc ->
        any_address_matches(input.cc, condition.op, condition.value, condition.case_sensitive ?: false)
    is Condition.Bcc ->
        any_address_matches(input.bcc, condition.op, condition.value, condition.case_sensitive ?: false)
    is Condition.AnyRecipient -> any_address_matches(
        input.to + input.cc + input.bcc,
        condition.op,
        condition.value,
        condition.case_sensitive ?: false,
    )
    is Condition.Subject ->
        text_matches(input.subject, condition.op, condition.value, condition.case_sensitive ?: false)
    is Condition.Body ->
        text_matches(input.body_text, condition.op, condition.value, condition.case_sensitive ?: false)
    is Condition.ListId ->
        text_matches(lower_header(input, "list-id"), condition.op, condition.value, condition.case_sensitive ?: false)
    is Condition.Header -> text_matches(
        header_value(input, condition.name),
        condition.op,
        condition.value,
        condition.case_sensitive ?: false,
    )
    is Condition.AttachmentName -> input.attachment_names.orEmpty().any {
        attachment_name_matches(it, condition.op, condition.value, condition.case_sensitive ?: false)
    }
    is Condition.HasAttachment -> input.has_attachment == condition.`is`
    is Condition.HasListId -> lower_header(input, "list-id").isNotBlank() == condition.`is`
    is Condition.IsReply -> (
        lower_header(input, "in-reply-to").isNotBlank() || lower_header(input, "references").isNotBlank()
        ) == condition.`is`
    is Condition.IsForward -> is_forward_subject(input.subject) == condition.`is`
    is Condition.IsAutoSubmitted -> {
        val value = lower_header(input, "auto-submitted").trim().lowercase(Locale.ROOT)
        (value.isNotEmpty() && value != "no") == condition.`is`
    }
    is Condition.HasCalendarInvite -> has_calendar_invite(input) == condition.`is`
    is Condition.AttachmentSize -> when {
        condition.op == NumericOp.EQUALS -> input.attachment_sizes.any { it == condition.value }
        input.attachment_sizes.isEmpty() -> false
        else -> integer_matches(input.attachment_sizes.max(), condition.op, condition.value)
    }
    is Condition.TotalSize -> integer_matches(input.total_size, condition.op, condition.value)
    is Condition.RecipientCount -> integer_matches(unique_recipient_count(input), condition.op, condition.value)
    is Condition.SpamScore -> input.spam_score?.let { float_matches(it, condition.op, condition.value) } ?: false
    is Condition.DateReceived ->
        input.date_received_ms?.let { date_matches(it, condition.op, condition.value, now_ms) } ?: false
    is Condition.DkimResult -> auth_matches(input.dkim_result, condition.value)
    is Condition.SpfResult -> auth_matches(input.spf_result, condition.value)
    is Condition.DmarcResult -> auth_matches(input.dmarc_result, condition.value)
}

fun evaluate_rule_locally(rule: MailRule, input: LocalRuleInput, now_ms: Long): Boolean {
    if (rule.conditions.isEmpty()) return false
    return if (rule.match_mode == MatchMode.ANY) {
        rule.conditions.any { local_condition_matches(it, input, now_ms) }
    } else {
        rule.conditions.all { local_condition_matches(it, input, now_ms) }
    }
}

fun parse_local_auth_result(value: String?): LocalAuthResult? =
    when (value?.lowercase(Locale.ROOT)) {
        "pass" -> LocalAuthResult.PASS
        "fail", "temperror", "temp_error", "permerror", "perm_error" -> LocalAuthResult.FAIL
        "none" -> LocalAuthResult.NONE
        else -> null
    }

private fun envelope_string(value: Any?): String = value as? String ?: ""

private fun envelope_address_value(value: Any?): String? {
    val raw = when (value) {
        is String -> value
        is JSONObject -> envelope_string(value.opt("email")).ifEmpty { envelope_string(value.opt("address")) }
        else -> ""
    }
    return raw.trim().takeIf { it.isNotEmpty() }
}

private fun envelope_addresses(value: Any?): List<String> = when (value) {
    is JSONArray -> (0 until value.length()).mapNotNull { envelope_address_value(value.opt(it)) }
    null, JSONObject.NULL -> emptyList()
    else -> listOfNotNull(envelope_address_value(value))
}

private fun whole_size(value: Any?): Long? = when (value) {
    is Int -> value.toLong()
    is Long -> value
    is Double -> if (value % 1.0 == 0.0 && !value.isInfinite()) value.toLong() else null
    is Float -> if (value % 1.0f == 0.0f && !value.isInfinite()) value.toLong() else null
    else -> null
}

private class EnvelopeAttachments(val names: List<String>?, val sizes: List<Long>)

private fun envelope_attachments(
    envelope: JSONObject,
    has_attachments: Boolean,
    fallback_sizes: List<Long>,
): EnvelopeAttachments {
    val listed = listOf(envelope.opt("attachments"), envelope.opt("attachment_keys"))
        .firstOrNull { it is JSONArray && it.length() > 0 } as JSONArray?
        ?: return EnvelopeAttachments(
            names = if (has_attachments) null else emptyList(),
            sizes = if (has_attachments) fallback_sizes else emptyList(),
        )
    val names = ArrayList<String>()
    val sizes = ArrayList<Long>()
    var names_known = true
    for (index in 0 until listed.length()) {
        val record = listed.opt(index) as? JSONObject
        val name = envelope_string(record?.opt("name")).ifEmpty { envelope_string(record?.opt("filename")) }
        val raw_size = record?.opt("size")?.takeUnless { it == JSONObject.NULL } ?: record?.opt("size_bytes")
        val size = whole_size(raw_size) ?: 0L
        if (name.isEmpty()) names_known = false
        if (name.isNotEmpty() || size > 0) {
            names.add(name)
            sizes.add(size)
        }
    }
    return EnvelopeAttachments(
        names = if (names_known) names else null,
        sizes = if (sizes.isNotEmpty()) sizes else if (has_attachments) fallback_sizes else emptyList(),
    )
}

private val rfc2822_date = Regex(
    "^(?:[A-Za-z]{3},\\s*)?(\\d{1,2})\\s+([A-Za-z]{3})\\s+(\\d{2,4})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\s*([+-]\\d{4}|[A-Za-z]+)",
)

private val month_names = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

private val zone_hours = mapOf(
    "gmt" to 0, "ut" to 0, "utc" to 0, "z" to 0,
    "est" to -5, "edt" to -4, "cst" to -6, "cdt" to -5,
    "mst" to -7, "mdt" to -6, "pst" to -8, "pdt" to -7,
)

internal fun parse_header_date_ms(value: String?): Long? {
    val match = rfc2822_date.find(value?.trim().orEmpty()) ?: return null
    val groups = match.groupValues
    val month = month_names.indexOf(groups[2].lowercase(Locale.ROOT)) + 1
    if (month == 0) return null
    val raw_year = groups[3].toInt()
    val year = when (groups[3].length) {
        2 -> if (raw_year < 50) 2000 + raw_year else 1900 + raw_year
        3 -> 1900 + raw_year
        else -> raw_year
    }
    val zone = groups[7]
    val offset_seconds = if (zone.startsWith("+") || zone.startsWith("-")) {
        val sign = if (zone[0] == '-') -1 else 1
        sign * (zone.substring(1, 3).toInt() * 3600 + zone.substring(3, 5).toInt() * 60)
    } else {
        (zone_hours[zone.lowercase(Locale.ROOT)] ?: 0) * 3600
    }
    return runCatching {
        OffsetDateTime.of(
            year,
            month,
            groups[1].toInt(),
            groups[4].toInt(),
            groups[5].toInt(),
            groups[6].ifEmpty { "0" }.toInt(),
            0,
            ZoneOffset.ofTotalSeconds(offset_seconds),
        ).toInstant().toEpochMilli()
    }.getOrNull()
}

private fun parse_timestamp_ms(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
}

fun local_input_from_envelope(
    envelope: JSONObject,
    item: SealedRuleItem,
    body_text_override: String? = null,
): LocalRuleInput {
    val from = envelope_address_value(envelope.opt("from"))
        ?: envelope_address_value(envelope.opt("from_email"))
        ?: ""
    val headers = LinkedHashMap<String, String>()
    val raw_headers = envelope.opt("raw_headers") as? JSONArray
    if (raw_headers != null) {
        for (index in 0 until raw_headers.length()) {
            val header = raw_headers.opt(index) as? JSONObject ?: continue
            val name = envelope_string(header.opt("name")).lowercase(Locale.ROOT)
            if (name.isNotEmpty() && name !in headers) headers[name] = envelope_string(header.opt("value"))
        }
    }
    val reply_to_raw = headers["reply-to"].orEmpty()
    val reply_to = if (reply_to_raw.isNotBlank()) {
        reply_to_raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    } else if (from.isNotEmpty()) {
        listOf(from)
    } else {
        emptyList()
    }
    val attachments = envelope_attachments(envelope, item.has_attachments, item.attachment_sizes)
    val body_text = body_text_override?.takeIf { it.isNotEmpty() }
        ?: envelope_string(envelope.opt("body_text")).ifEmpty { envelope_string(envelope.opt("text_body")) }
    return LocalRuleInput(
        from = from,
        reply_to = reply_to,
        to = envelope_addresses(envelope.opt("to")),
        cc = envelope_addresses(envelope.opt("cc")),
        bcc = envelope_addresses(envelope.opt("bcc")),
        subject = envelope_string(envelope.opt("subject")),
        body_text = body_text,
        headers = headers,
        has_attachment = item.has_attachments,
        attachment_names = attachments.names,
        attachment_sizes = attachments.sizes,
        total_size = item.size_bytes ?: 0L,
        spam_score = item.spam_score,
        date_received_ms = parse_header_date_ms(headers["date"]) ?: parse_timestamp_ms(item.message_ts),
        dkim_result = parse_local_auth_result(item.dkim_result),
        spf_result = parse_local_auth_result(item.spf_result),
        dmarc_result = parse_local_auth_result(item.dmarc_result),
    )
}
