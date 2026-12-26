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

private fun header_name(value: String): String {
    val bracketed = bracketed_pattern.find(value.trim()) ?: return ""
    val name = value.trim().substring(0, bracketed.range.first).trim().removeSurrounding("\"")
    return MimeAttachmentExtractor.decode_encoded_words(name.replace("\\\"", "\"")).trim()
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

fun signed_headers_cover(entity: String, sender_email: String?, subject: String?): String? {
    val expected = sender_email?.let { header_address(it) } ?: return null
    val shown = subject?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val headers = signed_header_block(entity) ?: return null
    val froms = from_line.findAll(headers).map { it.groupValues[1] }.toList()
    if (froms.isEmpty() || froms.any { header_address(it) != expected }) return null
    val subjects = subject_line.findAll(headers)
        .map { MimeAttachmentExtractor.decode_encoded_words(it.groupValues[1].trim()).trim() }
        .toList()
    if (subjects.isEmpty() || subjects.any { it != shown }) return null
    return froms.map { header_name(it) }.distinct().singleOrNull()
}

fun covered_sender_name(
    previous: String?,
    fields: PgpBodyFields,
    sealed_from_name: String?,
    sealed_subject: String?,
): String? {
    if (fields.separate_signed_html) return null
    if (previous != null) return previous
    return sealed_from_name?.takeIf { sealed_subject != null } ?: fields.signed_sender_name
}

fun is_signed_only(
    pgp_signature: PgpSignatureStatus,
    signed_sender_name: String?,
    sender_name: String,
    sender_email: String,
    display_sender_name: String?,
    display_sender_email: String?,
    is_external: Boolean,
    item_type: String,
): Boolean = is_external &&
    item_type == "received" &&
    pgp_signature == PgpSignatureStatus.VALID &&
    !shows_signed_sender(
        signed_sender_name,
        sender_email,
        display_sender_name ?: sender_name,
        display_sender_email ?: sender_email,
    )

private fun shows_signed_sender(
    signed_name: String?,
    signed_email: String,
    shown_name: String,
    shown_email: String,
): Boolean {
    if (signed_name == null) return false
    val address = header_address(shown_email) ?: return false
    if (address != header_address(signed_email)) return false
    val name = shown_name.trim()
    return name.isEmpty() ||
        name == signed_name ||
        name.equals(address, ignoreCase = true) ||
        name.equals(address.substringBefore('@'), ignoreCase = true)
}
