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

package org.astermail.android.mail.invite

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor

object itip_method {
    const val request = "REQUEST"
    const val cancel = "CANCEL"
    const val reply = "REPLY"
    val all = listOf(request, cancel, reply)
}

data class itip_parsed_event(
    val title: String,
    val description: String,
    val location: String,
    val starts_at: String,
    val ends_at: String,
    val is_all_day: Boolean,
    val status: String,
    val attendees: List<calendar_attendee>,
    val recurrence: recurrence_rule?,
    val recurrence_exceptions: List<String>,
    val availability: String,
    val visibility: String,
    val conference_url: String,
    val reminder_minutes: Int?,
    val uid: String?,
    val recurrence_id: String?,
)

data class itip_message(
    val method: String,
    val event: itip_parsed_event,
    val attendees: List<calendar_attendee>,
    val organizer: calendar_attendee?,
    val sequence: Int,
    val uid: String?,
    val recurrence_id: String?,
)

data class itip_party(
    val email: String,
    val display_name: String? = null,
)

data class itip_event(
    val id: String,
    val recurrence_master_id: String? = null,
    val title: String,
    val description: String = "",
    val location: String = "",
    val starts_at: String,
    val ends_at: String,
    val is_all_day: Boolean = false,
    val status: String = event_status.confirmed,
    val availability: String = event_availability.busy,
    val visibility: String = event_visibility.default,
    val conference_url: String = "",
    val reminder_minutes: Int? = null,
    val attendees: List<calendar_attendee> = emptyList(),
    val recurrence: recurrence_rule? = null,
    val recurrence_exceptions: List<String> = emptyList(),
    val uid: String? = null,
    val recurrence_id: String? = null,
)

class itip_event_source(val event: itip_parsed_event, val block: String)

const val itip_mime_base = "text/calendar"
const val itip_attachment_name = "invite.ics"
const val itip_max_text_chars = 2 * 1024 * 1024

private const val itip_max_import_events = 2000
private const val itip_max_import_text = 20 * 1024 * 1024
private const val itip_max_attendees = 200
private const val itip_max_exceptions = 500
private const val itip_max_extra_dates = 500
private const val itip_max_uid_length = 255
private const val itip_min_year = 1900
private const val itip_max_year = 2200
private const val itip_default_duration_ms = 60L * 60L * 1000L
private const val itip_max_reminder_minutes = 40320
private const val itip_day_ms = 86_400_000L
private const val itip_max_occurrence_span_ms = 366L * itip_day_ms
private const val itip_max_interval = 365
private const val itip_max_count = 10_000
private const val itip_max_set_pos = 366
private const val itip_max_line_octets = 75
private const val itip_default_week_start = 1

private val itip_weekday_codes = listOf("SU", "MO", "TU", "WE", "TH", "FR", "SA")
private val itip_frequencies = setOf(
    recurrence_frequency.daily,
    recurrence_frequency.weekly,
    recurrence_frequency.monthly,
    recurrence_frequency.yearly,
)

private const val itip_js_ws_class = "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
private val itip_js_ws_run = Regex("[$itip_js_ws_class]+")
private val itip_horizontal_space = Regex("[\\t\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")
private val itip_control_chars = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F-\\u009F]")
private val itip_bidi_chars = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u2069\\uFEFF\\uFFF9-\\uFFFB]")
private val itip_ascii_controls = Regex("[\\u0000-\\u001F\\u007F]")
private val itip_mailto_strip = Regex("[$itip_js_ws_class\\u0000-\\u001F\\u007F]")
private val itip_crlf = Regex("\\r\\n?")
private val itip_newline_spaces = Regex(" ?\\n ?")
private val itip_excess_newlines = Regex("\\n{3,}")
private val itip_any_newline = Regex("\\r\\n|\\r|\\n|\\u0085|\\u2028|\\u2029")
private val itip_output_controls = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")
private val itip_unescape_pattern = Regex("\\\\([\\\\;,nN])")
private val itip_param_strip = Regex("[\"\\u0000-\\u001F\\u007F\\u0085\\u2028\\u2029]")
private val itip_param_needs_quote = Regex("[;,:]")
private val itip_unfold_pattern = Regex("(?:\\r\\n|\\r|\\n)[ \\t]")
private val itip_line_split = Regex("\\r\\n|\\r|\\n")
private val itip_header_unsafe = Regex("[\\u0000-\\u001F\\u007F-\\u009F\\u2028\\u2029]+")
private const val itip_email_forbidden = "\":<>(),;[]\\"
private val itip_date_only = Regex("(\\d{4})(\\d{2})(\\d{2})")
private val itip_full_stamp = Regex("(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})(Z?)")
private val itip_eight_digits = Regex("\\d{8}")
private val itip_duration = Regex("([+-])?P(?:(\\d+)W)?(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?")
private val itip_sequence_digits = Regex("\\d{1,9}")
private val itip_uid_unsafe = Regex("[\\r\\n;]")
private val itip_uid_strip = Regex("[^A-Za-z0-9-]")
private val itip_by_day = Regex("([+-]?\\d{1,2})?([A-Za-z]{2})")
private val itip_until_strip = Regex("[^0-9TZ]")
private val itip_iso_local = Regex("(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d{1,9}))?)?")
private val itip_iso_date = Regex("(\\d{4})-(\\d{2})-(\\d{2})")
private val itip_iso_formatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

private val itip_partstat_to_response = mapOf(
    "ACCEPTED" to attendee_response.accepted,
    "DECLINED" to attendee_response.declined,
    "TENTATIVE" to attendee_response.tentative,
    "NEEDS-ACTION" to attendee_response.needs_action,
)

val itip_response_to_partstat = mapOf(
    attendee_response.accepted to "ACCEPTED",
    attendee_response.declined to "DECLINED",
    attendee_response.tentative to "TENTATIVE",
    attendee_response.needs_action to "NEEDS-ACTION",
)

private val itip_export_status = mapOf(
    "tentative" to "TENTATIVE",
    "confirmed" to "CONFIRMED",
    "cancelled" to "CANCELLED",
)

private val itip_export_class = mapOf(
    "public" to "PUBLIC",
    "private" to "PRIVATE",
    "confidential" to "CONFIDENTIAL",
)

private val itip_text_limits = mapOf(
    "title" to 500,
    "description" to 8000,
    "location" to 1000,
    "display_name" to 200,
    "email" to 320,
    "uid" to 255,
)

private val itip_zone_index: Map<String, String> by lazy {
    ZoneId.getAvailableZoneIds().associateBy { it.lowercase(Locale.ROOT) }
}

private fun itip_is_js_ws(c: Char): Boolean = when (c) {
    '\t', '\n', '\u000B', '\u000C', '\r', ' ', ' ', ' ', ' ', ' ', ' ', ' ', '　', '﻿' -> true
    else -> c in ' '..' '
}

fun itip_js_trim(value: String): String = value.trim { itip_is_js_ws(it) }

private fun itip_js_trim_end(value: String): String = value.trimEnd { itip_is_js_ws(it) }

private fun itip_js_trim_start(value: String): String = value.trimStart { itip_is_js_ws(it) }

private fun itip_upper(value: String): String = value.uppercase(Locale.ROOT)

private fun itip_lower(value: String): String = value.lowercase(Locale.ROOT)

private fun itip_ascii_upper(c: Char): Char = if (c in 'a'..'z') (c.code - 0x20).toChar() else c

private fun itip_ascii_starts_with(text: String, at: Int, upper_needle: String): Boolean {
    if (at < 0 || text.length - at < upper_needle.length) return false
    for (offset in upper_needle.indices) {
        if (itip_ascii_upper(text[at + offset]) != upper_needle[offset]) return false
    }
    return true
}

private fun itip_ascii_index_of(text: String, upper_needle: String, from: Int): Int {
    var index = from.coerceAtLeast(0)
    val last = text.length - upper_needle.length
    while (index <= last) {
        if (itip_ascii_starts_with(text, index, upper_needle)) return index
        index += 1
    }
    return -1
}

private fun itip_parse_int(raw: String): Double {
    val text = itip_js_trim_start(raw)
    var index = 0
    var sign = 1.0
    if (index < text.length && (text[index] == '+' || text[index] == '-')) {
        if (text[index] == '-') sign = -1.0
        index += 1
    }
    val start = index
    while (index < text.length && text[index] in '0'..'9') index += 1
    if (index == start) return Double.NaN
    return sign * text.substring(start, index).toBigDecimal().toDouble()
}

private fun itip_is_integer(value: Double): Boolean = !value.isNaN() && !value.isInfinite() && floor(value) == value

private fun itip_digits(value: String): Double = if (value.isEmpty()) 0.0 else value.toBigDecimal().toDouble()

fun itip_zone(value: String?): ZoneId? {
    if (value.isNullOrEmpty()) return null
    val canonical = itip_zone_index[itip_lower(value)] ?: return null
    return runCatching { ZoneId.of(canonical) }.getOrNull()
}

fun itip_is_valid_time_zone(value: String?): Boolean = itip_zone(value) != null

internal fun itip_iso(epoch_ms: Long): String = itip_iso_formatter.format(Instant.ofEpochMilli(epoch_ms))

fun itip_parse_date(value: String?, local_zone: ZoneId): Long? {
    if (value == null) return null
    val text = itip_js_trim(value)
    if (text.isEmpty()) return null
    runCatching { return Instant.parse(text).toEpochMilli() }
    runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
    itip_iso_date.matchEntire(text)?.let { match ->
        return runCatching {
            LocalDate.of(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3].toInt())
                .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }.getOrNull()
    }
    itip_iso_local.matchEntire(text)?.let { match ->
        return runCatching {
            val nanos = match.groupValues[7].takeIf { it.isNotEmpty() }?.padEnd(9, '0')?.toInt() ?: 0
            val local = LocalDateTime.of(
                match.groupValues[1].toInt(),
                match.groupValues[2].toInt(),
                match.groupValues[3].toInt(),
                match.groupValues[4].toInt(),
                match.groupValues[5].toInt(),
                match.groupValues[6].takeIf { it.isNotEmpty() }?.toInt() ?: 0,
                nanos,
            )
            ZonedDateTime.ofLocal(local, local_zone, null).toInstant().toEpochMilli()
        }.getOrNull()
    }
    return null
}

private fun itip_js_year(year: Int): Int = if (year in 0..99) 1900 + year else year

private fun itip_lenient_wall(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, millis: Int): LocalDateTime =
    LocalDateTime.of(itip_js_year(year), 1, 1, 0, 0)
        .plusMonths((month - 1).toLong())
        .plusDays((day - 1).toLong())
        .plusHours(hour.toLong())
        .plusMinutes(minute.toLong())
        .plusSeconds(second.toLong())
        .plusNanos(millis.toLong() * 1_000_000L)

private fun itip_local_date(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, millis: Int, zone: ZoneId): Long =
    ZonedDateTime.ofLocal(itip_lenient_wall(year, month, day, hour, minute, second, millis), zone, null).toInstant().toEpochMilli()

private fun itip_utc_date(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long =
    itip_lenient_wall(year, month, day, hour, minute, second, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

private fun itip_offset_ms(zone: ZoneId, instant_ms: Long): Long =
    zone.rules.getOffset(Instant.ofEpochMilli(instant_ms)).totalSeconds * 1000L

private fun itip_zoned_wall_to_utc(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, zone: ZoneId): Long {
    val wall_as_utc = itip_utc_date(year, month, day, hour, minute, second)
    val first = itip_offset_ms(zone, wall_as_utc)
    return wall_as_utc - itip_offset_ms(zone, wall_as_utc - first)
}

fun sanitize_calendar_text(value: String?, kind: String): String {
    if (value.isNullOrEmpty()) return ""
    val limit = itip_text_limits[kind] ?: return ""
    var text = value.take(limit * 4)
    text = Normalizer.normalize(text, Normalizer.Form.NFC)
    text = itip_crlf.replace(text, "\n")
    text = itip_control_chars.replace(text, "")
    text = itip_bidi_chars.replace(text, "")
    text = if (kind == "description") {
        val spaced = itip_horizontal_space.replace(text, " ")
        itip_excess_newlines.replace(itip_newline_spaces.replace(spaced, "\n"), "\n\n")
    } else {
        itip_js_ws_run.replace(text, " ")
    }
    text = itip_js_trim(text)
    return if (text.length > limit) itip_js_trim_end(text.take(limit)) else text
}

fun sanitize_calendar_email(value: String?): String {
    var text = sanitize_calendar_text(value, "email")
    if (itip_ascii_starts_with(text, 0, "MAILTO:")) text = text.substring(7)
    text = itip_js_trim(text)
    if (text.isEmpty() || text.length > 320) return ""
    var raw = itip_js_trim(value ?: "")
    if (itip_ascii_starts_with(raw, 0, "MAILTO:")) raw = raw.substring(7)
    raw = itip_js_trim(raw)
    val unsafe = raw.any { it in itip_email_forbidden || itip_is_js_ws(it) || it.code < 0x20 || it.code in 0x7F..0x9F } ||
        text.any { it in itip_email_forbidden || itip_is_js_ws(it) }
    if (unsafe) return ""
    val at = text.indexOf('@')
    if (!(at > 0 && at == text.lastIndexOf('@') && at < text.length - 1)) return ""
    if (itip_ascii_domain(text.substring(at + 1)) == null) return ""
    return text
}

fun safe_http_url(value: String?): String? {
    if (value == null) return null
    val trimmed = itip_js_trim(value)
    if (trimmed.isEmpty() || trimmed.length > 2048) return null
    if (itip_ascii_controls.containsMatchIn(trimmed)) return null
    return try {
        val uri = java.net.URI(trimmed)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)
        if ((scheme != "http" && scheme != "https") || host.isNullOrEmpty()) {
            null
        } else {
            val default_port = if (scheme == "https") 443 else 80
            val builder = StringBuilder()
            builder.append(scheme).append("://")
            uri.rawUserInfo?.let { builder.append(it).append('@') }
            builder.append(host)
            if (uri.port != -1 && uri.port != default_port) builder.append(':').append(uri.port)
            val path = uri.rawPath
            builder.append(if (path.isNullOrEmpty()) "/" else path)
            uri.rawQuery?.let { builder.append('?').append(it) }
            uri.rawFragment?.let { builder.append('#').append(it) }
            builder.toString()
        }
    } catch (_: Exception) {
        null
    }
}

fun response_from_partstat(value: String?): String =
    itip_partstat_to_response[itip_upper(itip_js_trim(value ?: ""))] ?: attendee_response.needs_action

fun escape_ics_text(value: String): String {
    val escaped = itip_output_controls.replace(value, "").replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
    return itip_any_newline.replace(escaped, "\\\\n")
}

private fun unescape_ics_text(value: String): String = itip_unescape_pattern.replace(value) { match ->
    val escaped = match.groupValues[1]
    if (escaped == "n" || escaped == "N") "\n" else escaped
}

private fun quote_param_value(value: String): String {
    val cleaned = itip_param_strip.replace(value, "")
    return if (itip_param_needs_quote.containsMatchIn(cleaned)) "\"$cleaned\"" else cleaned
}

private fun mailto_value(email: String): String = "mailto:" + itip_mailto_strip.replace(email, "")

private fun index_outside_quotes(text: String, target: Char, from: Int): Int {
    var quoted = false
    var index = from
    while (index < text.length) {
        val c = text[index]
        if (c == '"') {
            quoted = !quoted
        } else if (c == target && !quoted) {
            return index
        }
        index += 1
    }
    return -1
}

private fun split_outside_quotes(text: String, separator: Char): List<String> {
    val parts = mutableListOf<String>()
    var cursor = 0
    while (cursor <= text.length) {
        val next = index_outside_quotes(text, separator, cursor)
        if (next == -1) {
            parts.add(text.substring(cursor))
            break
        }
        parts.add(text.substring(cursor, next))
        cursor = next + 1
    }
    return parts
}

fun parse_ics_params(raw: String): Map<String, String> {
    val params = LinkedHashMap<String, String>()
    for (chunk in split_outside_quotes(raw, ';')) {
        val equals = chunk.indexOf('=')
        if (equals == -1) continue
        var value = itip_js_trim(chunk.substring(equals + 1))
        if (value.startsWith("\"")) value = value.substring(1)
        if (value.endsWith("\"")) value = value.substring(0, value.length - 1)
        params[itip_upper(itip_js_trim(chunk.substring(0, equals)))] = value
    }
    return params
}

private class itip_property(val name: String, val params: Map<String, String>, val value: String)

private fun split_property_line(line: String): itip_property? {
    val colon = index_outside_quotes(line, ':', 0)
    if (colon == -1) return null
    val head = line.substring(0, colon)
    val semicolon = index_outside_quotes(head, ';', 0)
    val name = itip_upper(itip_js_trim(if (semicolon == -1) head else head.substring(0, semicolon)))
    val params = if (semicolon == -1) emptyMap() else parse_ics_params(head.substring(semicolon + 1))
    return itip_property(name, params, line.substring(colon + 1))
}

private fun utf8_octets_of(code_point: Int): Int = when {
    code_point < 0x80 -> 1
    code_point < 0x800 -> 2
    code_point < 0x10000 -> 3
    else -> 4
}

fun fold_ics_line(line: String): String {
    var total = 0
    var index = 0
    while (index < line.length) {
        val cp = line.codePointAt(index)
        total += utf8_octets_of(cp)
        index += Character.charCount(cp)
    }
    if (total <= itip_max_line_octets) return line
    val parts = mutableListOf<String>()
    val current = StringBuilder()
    var current_octets = 0
    index = 0
    while (index < line.length) {
        val cp = line.codePointAt(index)
        val count = Character.charCount(cp)
        val octets = utf8_octets_of(cp)
        if (current_octets + octets > itip_max_line_octets) {
            parts.add(current.toString())
            current.setLength(0)
            current.append(' ')
            current_octets = 1
        }
        current.append(line, index, index + count)
        current_octets += octets
        index += count
    }
    parts.add(current.toString())
    return parts.joinToString("\r\n")
}

private fun pad(value: Int, length: Int): String = value.toString().padStart(length, '0')

private fun date_digits(t: ZonedDateTime): String = "${pad(t.year, 4)}${pad(t.monthValue, 2)}${pad(t.dayOfMonth, 2)}"

private fun time_digits(t: ZonedDateTime): String = "${pad(t.hour, 2)}${pad(t.minute, 2)}${pad(t.second, 2)}"

fun to_utc_stamp(iso: String, local_zone: ZoneId = ZoneId.systemDefault()): String {
    val ms = itip_parse_date(iso, local_zone) ?: return ""
    val t = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC)
    return "${date_digits(t)}T${time_digits(t)}Z"
}

private fun to_date_stamp(iso: String, local_zone: ZoneId): String {
    val ms = itip_parse_date(iso, local_zone) ?: return ""
    return date_digits(Instant.ofEpochMilli(ms).atZone(local_zone))
}

private fun to_zoned_stamp(iso: String, zone: ZoneId, local_zone: ZoneId): String {
    val ms = itip_parse_date(iso, local_zone) ?: return ""
    val t = Instant.ofEpochMilli(ms).atZone(zone)
    return "${date_digits(t)}T${time_digits(t)}"
}

private fun stamp_value(iso: String, is_all_day: Boolean, time_zone: String?, local_zone: ZoneId): String {
    val zone = itip_zone(time_zone)
    return when {
        is_all_day -> to_date_stamp(iso, local_zone)
        zone != null -> to_zoned_stamp(iso, zone, local_zone)
        else -> to_utc_stamp(iso, local_zone)
    }
}

private fun stamp_property(name: String, iso: String, is_all_day: Boolean, time_zone: String?, local_zone: ZoneId): String? {
    val value = stamp_value(iso, is_all_day, time_zone, local_zone)
    if (value.isEmpty()) return null
    if (is_all_day) return "$name;VALUE=DATE:$value"
    return if (!time_zone.isNullOrEmpty()) "$name;TZID=$time_zone:$value" else "$name:$value"
}

private fun stamp_list_property(name: String, values: List<String>, is_all_day: Boolean, time_zone: String?, local_zone: ZoneId): String? {
    val stamps = values.map { stamp_value(it, is_all_day, time_zone, local_zone) }.filter { it.isNotEmpty() }
    if (stamps.isEmpty()) return null
    val joined = stamps.joinToString(",")
    if (is_all_day) return "$name;VALUE=DATE:$joined"
    return if (!time_zone.isNullOrEmpty()) "$name;TZID=$time_zone:$joined" else "$name:$joined"
}

private fun to_exclusive_date_stamp(iso: String, local_zone: ZoneId): String {
    val ms = itip_parse_date(iso, local_zone) ?: return ""
    val local = Instant.ofEpochMilli(ms).atZone(local_zone).toLocalDateTime().plusDays(1)
    return date_digits(ZonedDateTime.ofLocal(local, local_zone, null))
}

private fun all_day_inclusive_end(exclusive_end_ms: Long, local_zone: ZoneId): Long {
    val last = Instant.ofEpochMilli(exclusive_end_ms - 1).atZone(local_zone).toLocalDate()
    return ZonedDateTime.ofLocal(LocalDateTime.of(last, LocalTime.of(23, 59, 59, 999_000_000)), local_zone, null)
        .toInstant().toEpochMilli()
}

fun export_uid(event: itip_event): String {
    val stored = itip_js_trim(event.uid ?: "")
    if (stored.isNotEmpty() && !itip_uid_unsafe.containsMatchIn(stored)) return stored
    val cleaned = itip_uid_strip.replace(event.recurrence_master_id ?: event.id, "")
    return (cleaned.ifEmpty { "event" }) + "@aster.calendar"
}

private fun reminder_trigger(raw_minutes: Int): String {
    val minutes = raw_minutes.coerceIn(0, itip_max_reminder_minutes)
    if (minutes <= 0) return "PT0S"
    if (minutes % 1440 == 0) return "-P${minutes / 1440}D"
    if (minutes % 60 == 0) return "-PT${minutes / 60}H"
    return "-PT${minutes}M"
}

private fun parse_duration(value: String): Double? {
    val match = itip_duration.matchEntire(itip_upper(itip_js_trim(value))) ?: return null
    val g = match.groupValues
    val sign = if (g[1] == "-") -1.0 else 1.0
    val total = ((itip_digits(g[2]) * 7 + itip_digits(g[3])) * 24 * 60 * 60 +
        itip_digits(g[4]) * 60 * 60 + itip_digits(g[5]) * 60 + itip_digits(g[6])) * 1000
    if (total > itip_max_occurrence_span_ms) return null
    return sign * total
}

private fun attendee_line(attendee: calendar_attendee, rsvp: Boolean): String {
    val partstat = itip_response_to_partstat[attendee.response] ?: "NEEDS-ACTION"
    val display = attendee.display_name
    val name = if (!display.isNullOrEmpty()) ";CN=${quote_param_value(display)}" else ""
    val role = if (attendee.is_organizer) ";ROLE=CHAIR" else ""
    val rsvp_param = if (rsvp) ";RSVP=TRUE" else ""
    return "ATTENDEE$name;PARTSTAT=$partstat$role$rsvp_param:${mailto_value(attendee.email)}"
}

fun build_vevent_lines(
    event: itip_event,
    stamp: String,
    organizer: calendar_attendee?,
    attendees: List<calendar_attendee>?,
    sequence: Int?,
    status: String? = null,
    rsvp: Boolean = false,
    include_alarm: Boolean = true,
    local_zone: ZoneId = ZoneId.systemDefault(),
): List<String>? {
    val is_detached = !event.recurrence_id.isNullOrEmpty()
    val recurrence = event.recurrence
    val time_zone = recurrence?.time_zone?.takeIf { itip_is_valid_time_zone(it) }
    val start = stamp_property("DTSTART", event.starts_at, event.is_all_day, time_zone, local_zone)
    val end = if (event.is_all_day) {
        to_exclusive_date_stamp(event.ends_at, local_zone).takeIf { it.isNotEmpty() }?.let { "DTEND;VALUE=DATE:$it" }
    } else {
        stamp_property("DTEND", event.ends_at, false, time_zone, local_zone)
    }
    if (start == null || end == null) return null
    val lines = mutableListOf("BEGIN:VEVENT")
    lines.add("UID:${export_uid(event)}")
    lines.add("DTSTAMP:$stamp")
    if (sequence != null && sequence >= 0) lines.add("SEQUENCE:$sequence")
    lines.add(start)
    lines.add(end)
    if (is_detached) {
        stamp_property("RECURRENCE-ID", event.recurrence_id ?: "", event.is_all_day, null, local_zone)?.let { lines.add(it) }
    }
    if (recurrence != null && !is_detached) {
        lines.add("RRULE:${itip_rule_to_rrule(recurrence, event.is_all_day, local_zone)}")
        stamp_list_property("EXDATE", event.recurrence_exceptions, event.is_all_day, time_zone, local_zone)?.let { lines.add(it) }
        stamp_list_property("RDATE", recurrence.extra_dates ?: emptyList(), event.is_all_day, time_zone, local_zone)?.let { lines.add(it) }
    }
    lines.add("SUMMARY:${escape_ics_text(event.title)}")
    if (event.description.isNotEmpty()) lines.add("DESCRIPTION:${escape_ics_text(event.description)}")
    if (event.location.isNotEmpty()) lines.add("LOCATION:${escape_ics_text(event.location)}")
    itip_export_status[status ?: event.status]?.let { lines.add("STATUS:$it") }
    lines.add("TRANSP:${if (event.availability == event_availability.free) "TRANSPARENT" else "OPAQUE"}")
    itip_export_class[event.visibility]?.let { lines.add("CLASS:$it") }
    if (event.conference_url.isNotEmpty()) lines.add("URL:${escape_ics_text(event.conference_url)}")
    val reminder = event.reminder_minutes
    if (include_alarm && reminder != null) {
        lines.add("BEGIN:VALARM")
        lines.add("ACTION:DISPLAY")
        lines.add("DESCRIPTION:${escape_ics_text(event.title)}")
        lines.add("TRIGGER:${reminder_trigger(reminder)}")
        lines.add("END:VALARM")
    }
    if (organizer != null) {
        val display = organizer.display_name
        val name = if (!display.isNullOrEmpty()) ";CN=${quote_param_value(display)}" else ""
        lines.add("ORGANIZER$name:${mailto_value(organizer.email)}")
    }
    for (attendee in attendees ?: event.attendees) lines.add(attendee_line(attendee, rsvp))
    lines.add("END:VEVENT")
    return lines
}

private fun clamp_int_list(values: List<Int>?, min: Int, max: Int, allow_zero: Boolean): List<Int> =
    (values ?: emptyList()).filter { it in min..max && (allow_zero || it != 0) }.distinct().sorted()

private fun normalize_iso_list(values: List<String>?, limit: Int, local_zone: ZoneId): List<String> {
    val seen = LinkedHashSet<String>()
    for (raw in values ?: emptyList()) {
        itip_parse_date(raw, local_zone)?.let { seen.add(itip_iso(it)) }
    }
    return seen.sorted().take(limit)
}

fun itip_normalize_recurrence(value: recurrence_rule?, local_zone: ZoneId = ZoneId.systemDefault()): recurrence_rule? {
    if (value == null || value.frequency !in itip_frequencies) return null
    val by_weekday = if (value.frequency == recurrence_frequency.daily) emptyList() else clamp_int_list(value.by_weekday, 0, 6, true)
    val by_month_day = if (value.frequency == recurrence_frequency.monthly || value.frequency == recurrence_frequency.yearly) {
        clamp_int_list(value.by_month_day, -31, 31, false)
    } else {
        emptyList()
    }
    val by_month = if (value.frequency == recurrence_frequency.yearly) clamp_int_list(value.by_month, 1, 12, true) else emptyList()
    val by_set_pos = if (by_weekday.isNotEmpty() || by_month_day.isNotEmpty() || by_month.isNotEmpty()) {
        clamp_int_list(value.by_set_pos, -itip_max_set_pos, itip_max_set_pos, false)
    } else {
        emptyList()
    }
    val until = value.until?.takeIf { it.isNotEmpty() && itip_parse_date(it, local_zone) != null }
    val week_start = value.week_start?.takeIf { it in 0..6 && it != itip_default_week_start }
    val extra_dates = normalize_iso_list(value.extra_dates, itip_max_extra_dates, local_zone)
    return recurrence_rule(
        frequency = value.frequency,
        interval = value.interval.coerceIn(1, itip_max_interval),
        by_weekday = by_weekday,
        count = if (until != null) null else value.count?.coerceIn(1, itip_max_count),
        until = until,
        by_month_day = by_month_day.ifEmpty { null },
        by_month = by_month.ifEmpty { null },
        by_set_pos = by_set_pos.ifEmpty { null },
        week_start = week_start,
        extra_dates = extra_dates.ifEmpty { null },
        time_zone = value.time_zone?.takeIf { itip_is_valid_time_zone(it) },
    )
}

private fun format_until(until: String, all_day: Boolean, local_zone: ZoneId): String? {
    val ms = itip_parse_date(until, local_zone) ?: return null
    if (all_day) return date_digits(Instant.ofEpochMilli(ms).atZone(local_zone))
    return itip_iso(ms).replace("-", "").replace(":", "").substringBefore(".") + "Z"
}

fun itip_rule_to_rrule(rule: recurrence_rule, all_day: Boolean, local_zone: ZoneId = ZoneId.systemDefault()): String {
    val normalized = itip_normalize_recurrence(rule, local_zone) ?: return ""
    val parts = mutableListOf("FREQ=${itip_upper(normalized.frequency)}")
    if (normalized.interval > 1) parts.add("INTERVAL=${normalized.interval}")
    normalized.by_month?.let { parts.add("BYMONTH=${it.joinToString(",")}") }
    normalized.by_month_day?.let { parts.add("BYMONTHDAY=${it.joinToString(",")}") }
    if (normalized.by_weekday.isNotEmpty()) parts.add("BYDAY=${normalized.by_weekday.joinToString(",") { itip_weekday_codes[it] }}")
    normalized.by_set_pos?.let { parts.add("BYSETPOS=${it.joinToString(",")}") }
    normalized.count?.let { parts.add("COUNT=$it") }
    normalized.until?.let { until -> format_until(until, all_day, local_zone)?.let { parts.add("UNTIL=$it") } }
    normalized.week_start?.let { parts.add("WKST=${itip_weekday_codes[it]}") }
    return parts.joinToString(";")
}

private fun parse_int_list(raw: String?): List<Double> {
    if (raw.isNullOrEmpty()) return emptyList()
    return raw.split(",").map { itip_parse_int(itip_js_trim(it)) }.filter { itip_is_integer(it) }
}

private fun to_int_list(values: List<Double>): List<Int> =
    values.filter { it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }.map { it.toInt() }

private class by_day_parts(val weekdays: List<Int>, val ordinals: List<Double>, val plain_count: Int)

private fun parse_by_day(raw: String?): by_day_parts {
    val weekdays = mutableListOf<Int>()
    val ordinals = mutableListOf<Double>()
    var plain = 0
    if (raw.isNullOrEmpty()) return by_day_parts(weekdays, ordinals, plain)
    for (chunk in raw.split(",")) {
        val match = itip_by_day.matchEntire(itip_js_trim(chunk)) ?: continue
        val code = match.groupValues[2].map { itip_ascii_upper(it) }.joinToString("")
        val weekday = itip_weekday_codes.indexOf(code)
        if (weekday < 0) continue
        weekdays.add(weekday)
        if (match.groupValues[1].isNotEmpty()) ordinals.add(itip_parse_int(match.groupValues[1])) else plain += 1
    }
    return by_day_parts(weekdays, ordinals, plain)
}

fun itip_parse_until(raw: String, local_zone: ZoneId = ZoneId.systemDefault()): String? {
    val compact = itip_until_strip.replace(itip_upper(itip_js_trim(raw)), "")
    itip_date_only.matchEntire(compact)?.let { m ->
        val g = m.groupValues
        return runCatching { itip_iso(itip_local_date(g[1].toInt(), g[2].toInt(), g[3].toInt(), 23, 59, 59, 999, local_zone)) }.getOrNull()
    }
    val m = itip_full_stamp.matchEntire(compact) ?: return null
    val g = m.groupValues
    return runCatching {
        val ms = if (g[7] == "Z") {
            itip_utc_date(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
        } else {
            itip_local_date(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt(), 0, local_zone)
        }
        itip_iso(ms)
    }.getOrNull()
}

fun itip_rrule_to_rule(value: String, local_zone: ZoneId = ZoneId.systemDefault()): recurrence_rule? {
    if (value.isEmpty()) return null
    val fields = LinkedHashMap<String, String>()
    for (chunk in value.split(";")) {
        val index = chunk.indexOf('=')
        if (index > 0) fields[itip_upper(itip_js_trim(chunk.substring(0, index)))] = itip_js_trim(chunk.substring(index + 1))
    }
    var freq = itip_lower(fields["FREQ"] ?: "")
    if (freq !in itip_frequencies) return null
    val until = fields["UNTIL"]?.takeIf { it.isNotEmpty() }?.let { itip_parse_until(it, local_zone) }
    val by_day = parse_by_day(fields["BYDAY"])
    val explicit_set_pos = parse_int_list(fields["BYSETPOS"])
    val by_month_day = parse_int_list(fields["BYMONTHDAY"])
    val by_month = parse_int_list(fields["BYMONTH"])
    val interval = itip_parse_int(fields["INTERVAL"] ?: "1")
    val has_ordinals = by_day.ordinals.isNotEmpty() && (freq == "monthly" || freq == "yearly")
    var by_weekday = by_day.weekdays
    var by_set_pos = explicit_set_pos
    if (freq == "daily" && by_weekday.isNotEmpty()) {
        val interval_above_one = !interval.isNaN() && !interval.isInfinite() && interval > 1
        if (interval_above_one || by_month_day.isNotEmpty() || by_month.isNotEmpty() || explicit_set_pos.isNotEmpty()) return null
        freq = "weekly"
    }
    if (freq == "daily" && (by_month_day.isNotEmpty() || by_month.isNotEmpty())) return null
    if (freq == "weekly" && (by_month_day.isNotEmpty() || by_month.isNotEmpty())) return null
    if (freq == "monthly" && by_month.isNotEmpty()) return null
    if (freq == "daily" && explicit_set_pos.isNotEmpty()) return null
    if (has_ordinals) {
        val first = by_day.weekdays.firstOrNull() ?: return null
        val single = by_day.weekdays.all { it == first }
        if (by_day.plain_count > 0 || !single || explicit_set_pos.isNotEmpty() || by_month_day.isNotEmpty() ||
            (freq == "yearly" && by_month.size > 1)
        ) {
            return null
        }
        by_weekday = listOf(first)
        by_set_pos = by_day.ordinals.map { if (it == 0.0) 0.0 else it }.distinct()
    }
    val wkst = fields["WKST"]
    val week_start = if (!wkst.isNullOrEmpty()) itip_weekday_codes.indexOf(itip_upper(itip_js_trim(wkst))) else -1
    val count_raw = if (fields.containsKey("COUNT")) itip_parse_int(fields["COUNT"] ?: "0") else Double.NaN
    val interval_value = if (interval.isNaN() || interval.isInfinite()) 1 else floor(interval).coerceIn(1.0, itip_max_interval.toDouble()).toInt()
    val count_value = if (count_raw.isNaN() || count_raw.isInfinite()) null else floor(count_raw).coerceIn(1.0, itip_max_count.toDouble()).toInt()
    return itip_normalize_recurrence(
        recurrence_rule(
            frequency = freq,
            interval = interval_value,
            by_weekday = by_weekday,
            count = count_value,
            until = until,
            by_month_day = to_int_list(by_month_day),
            by_month = to_int_list(by_month),
            by_set_pos = to_int_list(by_set_pos),
            week_start = week_start.takeIf { it >= 0 },
        ),
        local_zone,
    )
}

fun unfold_ics(text: String): String = itip_unfold_pattern.replace(text, "")

private fun is_multiline_terminator(c: Char): Boolean = c == '\n' || c == '\r' || c == ' ' || c == ' '

private fun is_ics_line_break(c: Char): Boolean = c == '\n' || c == '\r'

private fun resolve_tzid(value: String?): String? {
    if (value == null) return null
    var trimmed = itip_js_trim(value)
    if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
        val inner = trimmed.substring(1, trimmed.length - 1)
        if (inner.none { is_multiline_terminator(it) }) trimmed = inner
    }
    trimmed = itip_js_trim(trimmed)
    if (trimmed.isEmpty()) return null
    if (itip_is_valid_time_zone(trimmed)) return trimmed
    return invite_windows_zones[itip_lower(trimmed)]
}

private fun parse_stamp(value: String, time_zone: String?, local_zone: ZoneId): Long? {
    val trimmed = itip_js_trim(value)
    itip_date_only.matchEntire(trimmed)?.let { m ->
        val g = m.groupValues
        val year = g[1].toInt()
        if (year !in itip_min_year..itip_max_year) return null
        return runCatching { itip_local_date(year, g[2].toInt(), g[3].toInt(), 0, 0, 0, 0, local_zone) }.getOrNull()
    }
    val m = itip_full_stamp.matchEntire(trimmed) ?: return null
    val g = m.groupValues
    val year = g[1].toInt()
    if (year !in itip_min_year..itip_max_year) return null
    return runCatching {
        val zone = itip_zone(time_zone)
        when {
            g[7] == "Z" -> itip_utc_date(year, g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
            zone != null -> itip_zoned_wall_to_utc(year, g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt(), zone)
            else -> itip_local_date(year, g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt(), 0, local_zone)
        }
    }.getOrNull()
}

private fun parse_status(value: String): String = when (itip_upper(itip_js_trim(value))) {
    "TENTATIVE" -> event_status.tentative
    "CANCELLED" -> event_status.cancelled
    else -> event_status.confirmed
}

private fun parse_visibility(value: String): String = when (itip_upper(itip_js_trim(value))) {
    "PUBLIC" -> event_visibility.public
    "PRIVATE", "CONFIDENTIAL" -> event_visibility.private
    else -> event_visibility.default
}

private fun parse_block(block: String, local_zone: ZoneId): itip_parsed_event? {
    var title = ""
    var description = ""
    var location = ""
    var status = event_status.confirmed
    var starts: Long? = null
    var ends: Long? = null
    var is_all_day = false
    var recurrence: recurrence_rule? = null
    var availability = event_availability.busy
    var visibility = event_visibility.default
    var conference_url = ""
    var reminder_minutes: Int? = null
    var in_alarm = false
    var uid: String? = null
    var recurrence_id: Long? = null
    var start_time_zone: String? = null
    var duration_ms: Double? = null
    val exception_dates = mutableListOf<String>()
    val extra_dates = mutableListOf<String>()
    val attendees = mutableListOf<calendar_attendee>()
    val seen = HashSet<String>()

    for (line in block.split(itip_line_split)) {
        val property = split_property_line(line) ?: continue
        val name = property.name
        val params = property.params
        val value = property.value
        if (name == "BEGIN" && itip_upper(itip_js_trim(value)) == "VALARM") {
            in_alarm = true
            continue
        }
        if (name == "END" && itip_upper(itip_js_trim(value)) == "VALARM") {
            in_alarm = false
            continue
        }
        if (in_alarm) {
            if (name == "TRIGGER" && reminder_minutes == null && params["VALUE"] != "DATE-TIME") {
                val offset = parse_duration(value)
                if (offset != null && offset <= 0) {
                    reminder_minutes = minOf(floor(-offset / 60000.0 + 0.5), itip_max_reminder_minutes.toDouble()).toInt()
                }
            }
            continue
        }
        when (name) {
            "UID" -> {
                val cleaned = itip_js_trim(itip_ascii_controls.replace(itip_control_chars.replace(unescape_ics_text(value), ""), ""))
                uid = if (cleaned.isNotEmpty()) cleaned.take(itip_max_uid_length) else null
            }
            "SUMMARY" -> title = sanitize_calendar_text(unescape_ics_text(value), "title")
            "DESCRIPTION" -> description = sanitize_calendar_text(unescape_ics_text(value), "description")
            "LOCATION" -> location = sanitize_calendar_text(unescape_ics_text(value), "location")
            "STATUS" -> status = parse_status(value)
            "TRANSP" -> availability = if (itip_upper(itip_js_trim(value)) == "TRANSPARENT") event_availability.free else event_availability.busy
            "CLASS" -> visibility = parse_visibility(value)
            "URL" -> conference_url = safe_http_url(unescape_ics_text(value)) ?: ""
            "DTSTART" -> {
                val zone = resolve_tzid(params["TZID"])
                starts = parse_stamp(value, zone, local_zone)
                if (params["VALUE"] == "DATE" || itip_eight_digits.matches(itip_js_trim(value))) is_all_day = true
                if (!itip_upper(itip_js_trim(value)).endsWith("Z") && zone != null) start_time_zone = zone
            }
            "DTEND" -> ends = parse_stamp(value, resolve_tzid(params["TZID"]), local_zone)
            "DURATION" -> duration_ms = parse_duration(value)
            "RECURRENCE-ID" -> recurrence_id = parse_stamp(value, resolve_tzid(params["TZID"]), local_zone)
            "RRULE" -> recurrence = itip_rrule_to_rule(value, local_zone)
            "EXDATE", "RDATE" -> {
                val target = if (name == "EXDATE") exception_dates else extra_dates
                val limit = if (name == "EXDATE") itip_max_exceptions else itip_max_extra_dates
                val zone = resolve_tzid(params["TZID"])
                for (entry in value.split(",")) {
                    if (target.size >= limit) break
                    parse_stamp(itip_js_trim(entry).split("/")[0], zone, local_zone)?.let { target.add(itip_iso(it)) }
                }
            }
            "ATTENDEE", "ORGANIZER" -> {
                val email = sanitize_calendar_email(value)
                val key = normalize_email(email)
                if (name == "ORGANIZER" && email.isNotEmpty() && key in seen) {
                    val index = attendees.indexOfFirst { normalize_email(it.email) == key }
                    if (index >= 0) attendees[index] = attendees[index].copy(is_organizer = true)
                }
                if (email.isNotEmpty() && key !in seen && attendees.size < itip_max_attendees) {
                    seen.add(key)
                    val cn = params["CN"]?.let { decode_param_caret(it) }
                    attendees.add(
                        calendar_attendee(
                            email = email,
                            display_name = if (!cn.isNullOrEmpty()) sanitize_calendar_text(unescape_ics_text(cn), "display_name") else null,
                            response = response_from_partstat(params["PARTSTAT"]),
                            is_organizer = name == "ORGANIZER",
                        ),
                    )
                }
            }
        }
    }

    val start_ms = starts ?: return null
    val duration = duration_ms
    val fallback = if (duration != null && duration > 0) duration.toLong() else itip_default_duration_ms
    val resolved_end = ends ?: (start_ms + fallback)
    val base_end = when {
        resolved_end <= start_ms -> start_ms + itip_default_duration_ms
        resolved_end - start_ms > itip_max_occurrence_span_ms -> start_ms + itip_max_occurrence_span_ms
        else -> resolved_end
    }
    val final_end = if (is_all_day) all_day_inclusive_end(base_end, local_zone) else base_end
    val rule = recurrence?.let { current ->
        var next = current
        if (extra_dates.isNotEmpty()) next = next.copy(extra_dates = extra_dates.toList())
        val zone = start_time_zone
        if (zone != null && !is_all_day) next = next.copy(time_zone = zone)
        next
    }
    return itip_parsed_event(
        title = title,
        description = description,
        location = location,
        starts_at = itip_iso(start_ms),
        ends_at = itip_iso(final_end),
        is_all_day = is_all_day,
        status = status,
        attendees = attendees.toList(),
        recurrence = rule,
        recurrence_exceptions = exception_dates.toList(),
        availability = availability,
        visibility = visibility,
        conference_url = conference_url,
        reminder_minutes = reminder_minutes,
        uid = uid,
        recurrence_id = recurrence_id?.let { itip_iso(it) },
    )
}

private fun find_ics_blocks(text: String, name: String, limit: Int): List<String> {
    val blocks = mutableListOf<String>()
    val begin_token = "BEGIN:$name"
    val end_token = "END:$name"
    var cursor = 0
    while (blocks.size < limit) {
        val begin = itip_ascii_index_of(text, begin_token, cursor)
        if (begin == -1) break
        val end = itip_ascii_index_of(text, end_token, begin + begin_token.length)
        if (end == -1) break
        val stop = end + end_token.length
        blocks.add(text.substring(begin, stop))
        cursor = stop
    }
    return blocks
}

fun parse_ics_event_sources(text: String, local_zone: ZoneId = ZoneId.systemDefault()): List<itip_event_source> {
    if (text.length > itip_max_import_text) return emptyList()
    val blocks = find_ics_blocks(unfold_ics(text), "VEVENT", itip_max_import_events)
    if (blocks.isEmpty()) return emptyList()
    val parsed = blocks.mapNotNull { block -> parse_block(block, local_zone)?.let { itip_event_source(it, block) } }
    val masters = HashMap<String, Int>()
    val overrides = HashSet<String>()
    val events = mutableListOf<itip_event_source>()
    for (source in parsed) {
        val event = source.event
        val uid = event.uid
        if (uid == null) {
            if (event.recurrence_id == null) events.add(source)
            continue
        }
        if (event.recurrence_id == null && !masters.containsKey(uid)) {
            masters[uid] = events.size
            events.add(source)
        }
    }
    for (source in parsed) {
        val uid = source.event.uid ?: continue
        val rid = source.event.recurrence_id ?: continue
        if (!overrides.add("$uid\u0000$rid")) continue
        val master_index = masters[uid]
        if (master_index != null) {
            val master_source = events[master_index]
            val master = master_source.event
            if (master.recurrence != null && rid !in master.recurrence_exceptions && master.recurrence_exceptions.size < itip_max_exceptions) {
                events[master_index] = itip_event_source(master.copy(recurrence_exceptions = master.recurrence_exceptions + rid), master_source.block)
            }
        }
        events.add(source)
    }
    return events
}

fun normalize_email(value: String): String {
    val text = itip_lower(itip_js_trim(value))
    val at = text.lastIndexOf('@')
    if (at <= 0 || at == text.length - 1) return text
    val domain = text.substring(at + 1)
    if (domain.all { it.code < 0x80 }) return text
    val ascii = itip_ascii_domain(domain) ?: return text
    return text.substring(0, at + 1) + ascii
}

private fun itip_ascii_domain(domain: String): String? = try {
    val ascii = java.net.IDN.toASCII(domain, java.net.IDN.USE_STD3_ASCII_RULES)
    if (ascii.isEmpty() || ascii.length > 253 || ascii.startsWith(".") || ascii.contains("..")) null else itip_lower(ascii)
} catch (_: Exception) {
    null
}

fun decode_param_caret(value: String): String {
    if (value.indexOf('^') == -1) return value
    val out = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        val c = value[index]
        val next = if (index + 1 < value.length) value[index + 1] else null
        if (c == '^' && (next == 'n' || next == 'N')) {
            out.append('\n')
            index += 2
        } else if (c == '^' && next == '^') {
            out.append('^')
            index += 2
        } else if (c == '^' && next == '\'') {
            out.append('"')
            index += 2
        } else {
            out.append(c)
            index += 1
        }
    }
    return out.toString()
}

fun itip_header_text(value: String?): String = itip_js_trim(itip_header_unsafe.replace(value ?: "", " "))

private fun party_name(party: itip_party): String? = itip_js_trim(party.display_name ?: "").ifEmpty { null }

private fun organizer_attendee(organizer: itip_party): calendar_attendee = calendar_attendee(
    email = itip_js_trim(organizer.email),
    display_name = party_name(organizer),
    response = attendee_response.accepted,
    is_organizer = true,
)

private fun wrap_calendar(method: String, vevent: List<String>): String {
    val lines = listOf(
        "BEGIN:VCALENDAR",
        "VERSION:2.0",
        "PRODID:-//Aster//Aster Calendar//EN",
        "CALSCALE:GREGORIAN",
        "METHOD:$method",
    ) + vevent + "END:VCALENDAR"
    return lines.joinToString("\r\n") { fold_ics_line(it) } + "\r\n"
}

private fun guest_list(event: itip_event, organizer: itip_party, subset: List<calendar_attendee>?): List<calendar_attendee> {
    val organizer_key = normalize_email(organizer.email)
    return (subset ?: event.attendees)
        .filter { normalize_email(it.email) != organizer_key }
        .map { it.copy(is_organizer = false) }
}

fun build_itip_request(
    event: itip_event,
    organizer: itip_party,
    sequence: Int,
    generated_at: String,
    attendees: List<calendar_attendee>? = null,
    local_zone: ZoneId = ZoneId.systemDefault(),
): String? {
    val vevent = build_vevent_lines(
        event,
        to_utc_stamp(generated_at, local_zone),
        organizer = organizer_attendee(organizer),
        attendees = guest_list(event, organizer, attendees),
        sequence = sequence,
        rsvp = true,
        include_alarm = false,
        local_zone = local_zone,
    ) ?: return null
    return wrap_calendar(itip_method.request, vevent)
}

fun build_itip_cancel(
    event: itip_event,
    organizer: itip_party,
    sequence: Int,
    generated_at: String,
    attendees: List<calendar_attendee>? = null,
    local_zone: ZoneId = ZoneId.systemDefault(),
): String? {
    val vevent = build_vevent_lines(
        event,
        to_utc_stamp(generated_at, local_zone),
        organizer = organizer_attendee(organizer),
        attendees = guest_list(event, organizer, attendees),
        sequence = sequence,
        status = event_status.cancelled,
        include_alarm = false,
        local_zone = local_zone,
    ) ?: return null
    return wrap_calendar(itip_method.cancel, vevent)
}

fun build_itip_reply(
    event: itip_event,
    organizer: itip_party,
    attendee: itip_party,
    response: String,
    sequence: Int,
    generated_at: String,
    local_zone: ZoneId = ZoneId.systemDefault(),
): String? {
    val replier = calendar_attendee(
        email = itip_js_trim(attendee.email),
        display_name = party_name(attendee),
        response = response,
        is_organizer = false,
    )
    val vevent = build_vevent_lines(
        event,
        to_utc_stamp(generated_at, local_zone),
        organizer = organizer_attendee(organizer),
        attendees = listOf(replier),
        sequence = sequence,
        include_alarm = false,
        local_zone = local_zone,
    ) ?: return null
    return wrap_calendar(itip_method.reply, vevent)
}

private fun scan_until(block: String, from: Int, stop: (Char) -> Boolean): Int {
    var index = from
    while (index < block.length && !stop(block[index])) index += 1
    return index
}

private fun scan_param_colon(block: String, from: Int): Int {
    var quoted = false
    var index = from
    while (index < block.length) {
        val c = block[index]
        if (is_ics_line_break(c)) return index
        if (c == '"') {
            quoted = !quoted
        } else if (c == ':' && !quoted) {
            return index
        }
        index += 1
    }
    return index
}

private class itip_line_match(val params: String, val value: String)

private fun find_property(block: String, upper_name: String): itip_line_match? {
    var line_start = 0
    while (line_start < block.length) {
        val at_line_start = line_start == 0 || is_ics_line_break(block[line_start - 1])
        if (at_line_start && itip_ascii_starts_with(block, line_start, upper_name)) {
            val params_start = line_start + upper_name.length
            var colon = -1
            if (params_start < block.length) {
                val marker = block[params_start]
                if (marker == ':') {
                    colon = params_start
                } else if (marker == ';') {
                    val end = scan_param_colon(block, params_start + 1)
                    if (end < block.length && block[end] == ':') colon = end
                }
            }
            if (colon != -1) {
                val value_end = scan_until(block, colon + 1) { is_ics_line_break(it) }
                return itip_line_match(block.substring(params_start, colon), block.substring(colon + 1, value_end))
            }
        }
        line_start += 1
    }
    return null
}

private fun read_property(block: String, upper_name: String): String? =
    find_property(block, upper_name)?.let { itip_js_trim(it.value) }

private fun read_method(unfolded: String): String? {
    val begin = itip_ascii_index_of(unfolded, "BEGIN:VEVENT", 0)
    val header = if (begin == -1) unfolded else unfolded.substring(0, begin)
    val value = read_property(header, "METHOD") ?: read_property(unfolded, "METHOD") ?: return null
    val upper = itip_upper(value)
    return itip_method.all.firstOrNull { it == upper }
}

private fun read_sequence(block: String): Int {
    val value = itip_js_trim(read_property(block, "SEQUENCE") ?: return 0)
    if (!itip_sequence_digits.matches(value)) return 0
    return value.toIntOrNull() ?: 0
}

private fun read_organizer(block: String): calendar_attendee? {
    val match = find_property(block, "ORGANIZER") ?: return null
    val params = parse_ics_params(match.params)
    val email = sanitize_calendar_email(match.value)
    if (email.isEmpty()) return null
    val display_name = sanitize_calendar_text(params["CN"]?.let { decode_param_caret(it) }, "display_name")
    return calendar_attendee(
        email = email,
        display_name = display_name.ifEmpty { null },
        response = attendee_response.accepted,
        is_organizer = true,
    )
}

fun parse_itip_message(text: String?, local_zone: ZoneId = ZoneId.systemDefault()): itip_message? {
    if (text.isNullOrEmpty() || text.length > itip_max_text_chars) return null
    return try {
        val method = read_method(unfold_ics(text)) ?: return null
        val sources = parse_ics_event_sources(text, local_zone)
        val first = sources.firstOrNull() ?: return null
        val parsed_event = first.event
        val override_ids = sources.drop(1)
            .filter { it.event.uid == parsed_event.uid }
            .mapNotNull { it.event.recurrence_id }
            .toSet()
        val event = if (parsed_event.recurrence_id == null && override_ids.isNotEmpty()) {
            parsed_event.copy(recurrence_exceptions = parsed_event.recurrence_exceptions.filter { it !in override_ids })
        } else {
            parsed_event
        }
        val organizer = read_organizer(first.block)
        val organizer_key = organizer?.let { normalize_email(it.email) } ?: ""
        val attendees = event.attendees
            .filter { normalize_email(it.email) != organizer_key }
            .map { it.copy(is_organizer = false) }
        itip_message(
            method = method,
            event = event,
            attendees = attendees,
            organizer = organizer,
            sequence = read_sequence(first.block),
            uid = event.uid,
            recurrence_id = event.recurrence_id,
        )
    } catch (_: Exception) {
        null
    } catch (_: StackOverflowError) {
        null
    }
}

fun is_itip_attachment(filename: String?, content_type: String?): Boolean {
    val type = itip_lower(itip_js_trim((content_type ?: "").substringBefore(';')))
    return type == itip_mime_base || type == "application/ics"
}

fun itip_mime_type(method: String): String = "$itip_mime_base; method=$method"

fun same_address(a: String, b: String): Boolean = normalize_email(a) == normalize_email(b)

fun find_attendee(attendees: List<calendar_attendee>, email: String): calendar_attendee? {
    val key = normalize_email(email)
    return attendees.firstOrNull { normalize_email(it.email) == key }
}

fun event_organizer_email(attendees: List<calendar_attendee>, organizer_email: String?): String? {
    val stored = itip_js_trim(organizer_email ?: "")
    if (stored.isNotEmpty()) return stored
    return attendees.firstOrNull { it.is_organizer }?.email
}

fun itip_next_sequence(sequence: Int?): Int = maxOf(0, sequence ?: 0) + 1
