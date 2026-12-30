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

package org.astermail.android.ui.compose

import kotlin.coroutines.cancellation.CancellationException
import org.astermail.android.api.send.ExternalAttachmentPayload
import org.astermail.android.mail.DRAFT_MAX_ATTACHMENT_COUNT
import org.astermail.android.mail.DRAFT_MAX_SIZE_BYTES
import org.astermail.android.mail.DraftAttachmentLoad
import org.astermail.android.mail.DraftAttachmentProblem
import org.astermail.android.mail.encrypted_draft_length

internal fun load_draft_attachments(
    items: List<AttachmentItem>,
    read: (AttachmentItem) -> ByteArray?,
): DraftAttachmentLoad {
    if (items.isEmpty()) return DraftAttachmentLoad()
    if (items.size > DRAFT_MAX_ATTACHMENT_COUNT) return DraftAttachmentLoad(problem = DraftAttachmentProblem.TooMany)
    val estimated_base64 = items.sumOf { it.size.coerceAtLeast(0L) } * 4L / 3L
    if (encrypted_draft_length(estimated_base64) > DRAFT_MAX_SIZE_BYTES) {
        return DraftAttachmentLoad(problem = DraftAttachmentProblem.TooLarge)
    }
    var problem: DraftAttachmentProblem? = null
    val payloads = items.mapNotNull { item ->
        val payload = try {
            read(item)?.let { bytes ->
                ExternalAttachmentPayload(
                    data = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
                    filename = item.name,
                    content_type = item.mime_type,
                    size_bytes = bytes.size.toLong(),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (payload == null && problem == null) problem = DraftAttachmentProblem.Unreadable(item.name)
        payload
    }
    return DraftAttachmentLoad(payloads, problem)
}

internal fun DraftAttachmentLoad.would_drop_saved_file(existing_draft_id: String?): Boolean =
    problem is DraftAttachmentProblem.Unreadable && !existing_draft_id.isNullOrBlank()

internal fun <T> not_yet_attached(listed: List<T>, attached_names: List<String>, name_of: (T) -> String): List<T> {
    val unmatched = attached_names.toMutableList()
    return listed.filterNot { unmatched.remove(name_of(it)) }
}
