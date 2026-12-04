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

package org.astermail.android.ui.compose

import org.astermail.android.ui.mail.MessageAttachment
import org.astermail.android.ui.mail.inline_reference_key

data class ForwardAttachmentPlan(
    val carried: List<MessageAttachment>,
    val dropped: List<String>,
)

fun plan_forward_attachments(
    listed: List<MessageAttachment>,
    inline_references: Set<String>,
    existing_count: Int,
    existing_bytes: Long,
    max_count: Int,
    max_file_bytes: Long,
    max_total_bytes: Long,
): ForwardAttachmentPlan {
    val carried = mutableListOf<MessageAttachment>()
    val dropped = mutableListOf<String>()
    var running_count = existing_count
    var running_bytes = existing_bytes
    for (attachment in listed) {
        val reference = inline_reference_key(attachment.content_id)
        if (reference.isNotBlank() && reference in inline_references) continue
        val fits = attachment.size_bytes <= max_file_bytes &&
            running_bytes + attachment.size_bytes <= max_total_bytes &&
            running_count < max_count
        if (!fits) {
            dropped.add(attachment.filename)
            continue
        }
        carried.add(attachment)
        running_count += 1
        running_bytes += attachment.size_bytes
    }
    return ForwardAttachmentPlan(carried, dropped)
}

fun is_embedded_in_quote(content_type: String, content_id: String?, bytes: ByteArray, quoted_html: String): Boolean {
    if (content_id.isNullOrBlank() || bytes.isEmpty()) return false
    if (!content_type.startsWith("image/", ignoreCase = true)) return false
    val marker = ";base64," + java.util.Base64.getEncoder().encodeToString(bytes)
    var start = quoted_html.indexOf(marker)
    while (start >= 0) {
        val next = quoted_html.getOrNull(start + marker.length)
        if (next == null || !(next.isLetterOrDigit() || next == '+' || next == '/' || next == '=')) return true
        start = quoted_html.indexOf(marker, start + 1)
    }
    return false
}
