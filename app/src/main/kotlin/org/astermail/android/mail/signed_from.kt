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

package org.astermail.android.mail

import org.astermail.android.crypto.PgpSignatureStatus

private val address_pattern = Regex("^[^\\s<>,;:\"]+@[^\\s<>,;:\"]+$")
private val bracketed_pattern = Regex("<([^<>]*)>\\s*$")
private val header_end = Regex("\\r?\\n\\r?\\n")
private val header_fold = Regex("\\r?\\n[ \\t]+")
private val content_type_line = Regex("^content-type\\s*:", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
private val from_line = Regex("^from[ \\t]*:(.*)$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
private val subject_line = Regex("^subject[ \\t]*:(.*)$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

private fun header_address(value: String): String? {
    val trimmed = value.trim()
    val address = (bracketed_pattern.find(trimmed)?.groupValues?.get(1) ?: trimmed).trim()
    return address.takeIf { address_pattern.matches(it) }?.lowercase(java.util.Locale.ROOT)
}

private fun signed_header_block(entity: String): String? {
    val text = entity.removePrefix("\uFEFF")
    val end = header_end.find(text)?.range?.first ?: text.length
    val headers = header_fold.replace(text.substring(0, end), " ")
    return headers.takeIf { content_type_line.containsMatchIn(it) }
}

fun signed_from_differs(entity: String, sender_email: String): Boolean {
    val expected = header_address(sender_email) ?: return false
    val headers = signed_header_block(entity) ?: return false
    return from_line.findAll(headers).any { match ->
        val address = header_address(match.groupValues[1])
        address != null && address != expected
    }
}

fun signed_headers_cover(entity: String, sender_email: String?, subject: String?): Boolean {
    val expected = sender_email?.let { header_address(it) } ?: return false
    val shown = subject?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val headers = signed_header_block(entity) ?: return false
    val senders = from_line.findAll(headers).map { header_address(it.groupValues[1]) }.toList()
    if (senders.isEmpty() || senders.any { it != expected }) return false
    val subjects = subject_line.findAll(headers)
        .map { MimeAttachmentExtractor.decode_encoded_words(it.groupValues[1].trim()).trim() }
        .toList()
    return subjects.isNotEmpty() && subjects.all { it == shown }
}

fun is_signed_only(
    pgp_signature: PgpSignatureStatus,
    signed_details_covered: Boolean,
    is_external: Boolean,
    item_type: String,
): Boolean = is_external &&
    item_type == "received" &&
    pgp_signature == PgpSignatureStatus.VALID &&
    !signed_details_covered
