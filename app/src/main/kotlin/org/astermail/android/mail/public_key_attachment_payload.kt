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

package org.astermail.android.mail

import org.astermail.android.api.send.ExternalAttachmentPayload
import org.astermail.android.crypto.PUBLIC_KEY_MIME_TYPE
import org.astermail.android.crypto.PublicKeyExport

private const val MAX_ATTACHMENTS_PER_SEND = 50

fun PublicKeyExport.to_attachment_payload(): ExternalAttachmentPayload = ExternalAttachmentPayload(
    data = java.util.Base64.getEncoder().encodeToString(bytes),
    filename = filename,
    content_type = PUBLIC_KEY_MIME_TYPE,
    size_bytes = bytes.size.toLong(),
)

fun with_public_key_attachment(
    attachments: List<ExternalAttachmentPayload>,
    export: PublicKeyExport?,
): List<ExternalAttachmentPayload> {
    if (export == null || attachments.size >= MAX_ATTACHMENTS_PER_SEND) return attachments
    val payload = export.to_attachment_payload()
    val present = attachments.any { it.filename == payload.filename && it.size_bytes == payload.size_bytes }
    return if (present) attachments else attachments + payload
}

fun wants_public_key(choice: Boolean?, preference: Boolean?): Boolean = (choice ?: preference) == true

fun carried_public_key_choice(choice: Boolean?, attaching: Boolean): Boolean? = when {
    attaching -> true
    choice == false -> false
    else -> null
}
