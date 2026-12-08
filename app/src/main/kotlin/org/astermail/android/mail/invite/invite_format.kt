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

import android.content.Context
import android.text.format.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private const val invite_date_skeleton = "EEEMMMdyyyy"
private const val invite_range_separator = " - "

private fun invite_locale(context: Context): Locale =
    context.resources.configuration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()

private fun invite_formatter(locale: Locale, skeleton: String, zone: ZoneId, timed: Boolean): DateTimeFormatter =
    try {
        val formatter = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).withZone(zone)
        formatter.format(Instant.EPOCH)
        formatter
    } catch (_: Exception) {
        val fallback = if (timed) {
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        } else {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        }
        fallback.withLocale(locale).withZone(zone)
    }

fun format_invite_range(context: Context, starts_at: String, ends_at: String, is_all_day: Boolean): String {
    val zone = ZoneId.systemDefault()
    val start = itip_parse_date(starts_at, ZoneOffset.UTC) ?: return ""
    val end = itip_parse_date(ends_at, ZoneOffset.UTC) ?: start
    val locale = invite_locale(context)
    return try {
        if (is_all_day) {
            val formatter = invite_formatter(locale, invite_date_skeleton, zone, false)
            val first = formatter.format(Instant.ofEpochMilli(start))
            val inclusive_end = end - 1
            if (inclusive_end <= start) return first
            val last = formatter.format(Instant.ofEpochMilli(inclusive_end))
            return if (last != first) first + invite_range_separator + last else first
        }
        val hour = if (DateFormat.is24HourFormat(context)) "Hmm" else "hmm"
        val formatter = invite_formatter(locale, invite_date_skeleton + hour + "z", zone, true)
        val first = formatter.format(Instant.ofEpochMilli(start))
        val last = formatter.format(Instant.ofEpochMilli(end))
        if (last == first) first else first + invite_range_separator + last
    } catch (_: Exception) {
        ""
    }
}

data class invite_badge(val month: String, val day: String)

fun invite_date_badge(context: Context, starts_at: String): invite_badge {
    val start = itip_parse_date(starts_at, ZoneOffset.UTC) ?: return invite_badge("", "")
    val zone = ZoneId.systemDefault()
    val locale = invite_locale(context)
    val moment = Instant.ofEpochMilli(start).atZone(zone)
    return try {
        invite_badge(
            month = DateTimeFormatter.ofPattern("MMM", locale).format(moment),
            day = moment.dayOfMonth.toString(),
        )
    } catch (_: Exception) {
        invite_badge("", moment.dayOfMonth.toString())
    }
}
