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

package org.astermail.android.export

import org.astermail.android.mail.DecryptedEnvelope
import org.astermail.android.mail.html_to_plain_text

private val HEADER_BREAKS = Regex("[\\p{Cntrl}\\u0085\\u2028\\u2029]+")
private val ADDRESS_BREAKS = Regex("[\\p{Cntrl}\\s\\u0085\\u2028\\u2029<>]+")
private val MBOX_SEPARATOR = Regex("(^|\n)(>*From )")

internal fun clean_header_value(value: String): String = value.replace(HEADER_BREAKS, " ").trim()

internal fun format_export_address(name: String, email: String): String {
    val clean_email = email.replace(ADDRESS_BREAKS, "")
    val clean_name = clean_header_value(name)
    if (clean_name.isEmpty()) return clean_email
    val escaped = clean_name.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"$escaped\" <$clean_email>"
}

internal fun escape_mbox_body(body: String): String = body.replace(MBOX_SEPARATOR, "$1>$2")

private fun export_date(created_at: String?, env: DecryptedEnvelope): String =
    clean_header_value(env.sent_at ?: created_at ?: "")

private fun export_body(env: DecryptedEnvelope): String =
    env.body_text.ifBlank { html_to_plain_text(env.body_html ?: "") }

private fun StringBuilder.append_headers(id: String, date: String, env: DecryptedEnvelope) {
    append("From: ${format_export_address(env.from_name, env.from_email)}\n")
    val to = env.to.joinToString(", ") { (name, email) -> format_export_address(name, email) }
    if (to.isNotBlank()) append("To: $to\n")
    val cc = env.cc.joinToString(", ") { (name, email) -> format_export_address(name, email) }
    if (cc.isNotBlank()) append("Cc: $cc\n")
    append("Subject: ${clean_header_value(env.subject)}\n")
    if (date.isNotBlank()) append("Date: $date\n")
    append("Message-ID: <${id.replace(ADDRESS_BREAKS, "")}@astermail.org>\n")
}

internal fun format_mbox(id: String, created_at: String?, env: DecryptedEnvelope): String {
    val sender = env.from_email.replace(ADDRESS_BREAKS, "").ifBlank { "unknown@astermail.org" }
    val date = export_date(created_at, env)
    return buildString {
        append("From $sender $date\n")
        append_headers(id, date, env)
        append("Content-Type: text/plain; charset=utf-8\n\n")
        append(escape_mbox_body(export_body(env)))
        append("\n\n")
    }
}

internal fun format_eml(id: String, created_at: String?, env: DecryptedEnvelope): String {
    val date = export_date(created_at, env)
    return buildString {
        append_headers(id, date, env)
        append("MIME-Version: 1.0\n")
        append("Content-Type: text/plain; charset=utf-8\n\n")
        append(export_body(env))
        append("\n")
    }
}
