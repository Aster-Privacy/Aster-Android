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

package org.astermail.android.ui.mail

private val EMBEDDED_DATA_IMAGE_TAG =
    Regex("""<img\b[^>]*?\ssrc\s*=\s*["']?\s*data:image/""", RegexOption.IGNORE_CASE)

private val GENERATED_INLINE_CID = Regex(
    """img_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}@astermail\.org""",
    RegexOption.IGNORE_CASE,
)

internal const val INLINE_REFERENCE_SYNC_LIMIT = 4096

internal fun initial_inline_references(html: String): Set<String>? =
    if (html.length <= INLINE_REFERENCE_SYNC_LIMIT && !html.contains("cid:", ignoreCase = true)) emptySet() else null

internal fun initial_body_attachments(
    attachments: List<MessageAttachment>,
    body_html: String?,
    sent: Boolean,
): List<MessageAttachment>? {
    if (body_html.isNullOrEmpty()) return attachments
    val has_candidate = attachments.any {
        !it.is_unverified && it.content_type.startsWith("image/", ignoreCase = true)
    }
    if (!has_candidate) return attachments
    if (body_html.length > INLINE_REFERENCE_SYNC_LIMIT) return null
    return without_body_inline_attachments(attachments, body_html, sent)
}

internal fun without_body_inline_attachments(
    attachments: List<MessageAttachment>,
    body_html: String?,
    sent: Boolean,
): List<MessageAttachment> {
    if (body_html.isNullOrBlank() || attachments.isEmpty()) return attachments
    val referenced = inline_cid_references(body_html)
    val embeds_images = sent && EMBEDDED_DATA_IMAGE_TAG.containsMatchIn(body_html)
    if (referenced.isEmpty() && !embeds_images) return attachments
    val content_ids = attachments.flatMap { content_id_aliases(it) }.toSet()
    return attachments.filterNot { att ->
        if (att.is_unverified || !att.content_type.startsWith("image/", ignoreCase = true)) {
            false
        } else {
            val by_content_id = content_id_aliases(att).any { it in referenced }
            val by_filename = filename_aliases(att).any { it in referenced && it !in content_ids }
            val embedded = embeds_images &&
                GENERATED_INLINE_CID.matches(normalized_content_id(att.content_id))
            by_content_id || by_filename || embedded
        }
    }
}

private fun content_id_aliases(attachment: MessageAttachment): List<String> {
    val cid = inline_reference_key(attachment.content_id)
    return listOf(cid, cid.substringBefore('@')).filter { it.isNotBlank() }
}

private fun filename_aliases(attachment: MessageAttachment): List<String> {
    val name = attachment.filename.trim().lowercase()
    return listOf(name, name.substringBeforeLast('.')).filter { it.isNotBlank() }
}
