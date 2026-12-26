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

import org.astermail.android.ui.mail.MessageAttachment

object DecryptedMimeAttachments {

    const val ID_PREFIX = "mime:"
    private const val MAX_STORED_MESSAGES = 50
    private const val MAX_STORED_BYTES = 128L * 1024 * 1024
    private const val MAX_LISTED_MESSAGES = 500
    private const val MAX_VERSION_PART_BYTES = 64L

    private val listings = object : LinkedHashMap<String, List<MessageAttachment>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<MessageAttachment>>?,
        ): Boolean = size > MAX_LISTED_MESSAGES
    }

    private val store = LinkedHashMap<String, List<MimeAttachmentPart>>(16, 0.75f, true)

    private val read_without_files = object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > MAX_LISTED_MESSAGES
    }

    private val signed_parts_only = object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > MAX_LISTED_MESSAGES
    }

    fun set_signed_parts_only(mail_item_id: String?, parts_only: Boolean) {
        if (mail_item_id.isNullOrBlank()) return
        synchronized(store) {
            if (parts_only) signed_parts_only[mail_item_id] = true else signed_parts_only.remove(mail_item_id)
        }
    }

    fun uses_signed_parts_only(mail_item_id: String): Boolean =
        synchronized(store) { signed_parts_only.containsKey(mail_item_id) }

    fun keep_from_plaintext(mail_item_id: String?, plaintext: String, plaintext_bytes: ByteArray? = null) {
        if (mail_item_id.isNullOrBlank()) return
        val parts = if (plaintext_bytes != null) {
            MimeAttachmentExtractor.extract(plaintext_bytes)
        } else {
            MimeAttachmentExtractor.extract(plaintext)
        }
        if (parts.isEmpty()) {
            synchronized(store) { read_without_files[mail_item_id] = true }
            return
        }
        put(mail_item_id, parts)
    }

    fun put(mail_item_id: String, parts: List<MimeAttachmentPart>) {
        synchronized(store) {
            store[mail_item_id] = parts
            read_without_files.remove(mail_item_id)
            listings[mail_item_id] = describe(mail_item_id, parts)
            var total = store.values.sumOf { list -> list.sumOf { it.data.size.toLong() } }
            val iterator = store.entries.iterator()
            while (store.size > 1 && (store.size > MAX_STORED_MESSAGES || total > MAX_STORED_BYTES)) {
                val oldest = iterator.next()
                if (oldest.key == mail_item_id) continue
                total -= oldest.value.sumOf { it.data.size.toLong() }
                iterator.remove()
            }
        }
    }

    fun has(mail_item_id: String): Boolean = synchronized(store) { listings.containsKey(mail_item_id) }

    fun attachments_for(mail_item_id: String): List<MessageAttachment> =
        synchronized(store) { listings[mail_item_id] }.orEmpty()

    fun merge_into(
        mail_item_id: String,
        server: List<MessageAttachment>,
    ): List<MessageAttachment> {
        val local = attachments_for(mail_item_id)
        val from_server = server.filterNot { is_local(it.id) }
        if (local.isEmpty()) {
            val was_read = synchronized(store) { read_without_files.containsKey(mail_item_id) }
            return if (was_read) from_server.filterNot { is_wrapper_row(it) } else from_server
        }
        return from_server.filterNot { is_wrapper_row(it) } + local
    }

    fun reconcile(
        shown: Map<String, List<MessageAttachment>>,
        mail_item_ids: Collection<String>,
    ): Map<String, List<MessageAttachment>> {
        val updates = mail_item_ids.distinct().mapNotNull { id ->
            val current = shown[id].orEmpty()
            val next = merge_into(id, current.filterNot { is_local(it.id) })
            if (next == current) null else id to next
        }
        return if (updates.isEmpty()) shown else shown + updates
    }

    fun is_local(attachment_id: String): Boolean = attachment_id.startsWith(ID_PREFIX)

    fun owned_by(attachment_id: String, mail_item_id: String?): Boolean =
        is_local(attachment_id) && !mail_item_id.isNullOrBlank() && mail_item_id_of(attachment_id) == mail_item_id

    fun is_listed_for(mail_item_id: String, attachment: MessageAttachment): Boolean =
        owned_by(attachment.id, mail_item_id) &&
            attachment.mail_item_id == mail_item_id &&
            attachments_for(mail_item_id).any { it.id == attachment.id }

    fun bytes_for(attachment_id: String): ByteArray? {
        if (!is_local(attachment_id)) return null
        val mail_item_id = mail_item_id_of(attachment_id)
        val index = attachment_id.substringAfterLast(':').toIntOrNull() ?: return null
        val parts = synchronized(store) { store[mail_item_id] } ?: return null
        return parts.getOrNull(index)?.data?.copyOf()
    }

    suspend fun load(
        attachment_id: String,
        restore: suspend (String) -> Unit,
    ): Pair<MessageAttachment, ByteArray>? {
        if (attachment_for(attachment_id) == null) return null
        val bytes = bytes_for(attachment_id) ?: run {
            restore(mail_item_id_of(attachment_id))
            bytes_for(attachment_id)
        } ?: return null
        val attachment = attachment_for(attachment_id) ?: return null
        return attachment to bytes
    }

    fun attachment_for(attachment_id: String): MessageAttachment? {
        if (!is_local(attachment_id)) return null
        val mail_item_id = mail_item_id_of(attachment_id)
        return attachments_for(mail_item_id).firstOrNull { it.id == attachment_id }
    }

    fun clear() {
        synchronized(store) {
            store.clear()
            listings.clear()
            read_without_files.clear()
            signed_parts_only.clear()
        }
    }

    private fun describe(mail_item_id: String, parts: List<MimeAttachmentPart>): List<MessageAttachment> =
        parts.mapIndexed { index, part ->
            MessageAttachment(
                id = attachment_id(mail_item_id, index),
                filename = part.filename,
                content_type = part.content_type,
                size_bytes = part.data.size.toLong(),
                content_id = part.content_id,
                mail_item_id = mail_item_id,
            )
        }

    private fun is_wrapper_row(attachment: MessageAttachment): Boolean {
        val type = attachment.content_type.trim().lowercase(java.util.Locale.ROOT)
        if (type == "application/pgp-encrypted") return true
        return when (attachment.filename.trim().lowercase(java.util.Locale.ROOT)) {
            "encrypted.asc" -> type == "application/octet-stream"
            "version.txt" -> attachment.size_bytes in 1..MAX_VERSION_PART_BYTES
            else -> false
        }
    }

    private fun mail_item_id_of(attachment_id: String): String =
        attachment_id.removePrefix(ID_PREFIX).substringBeforeLast(':')

    private fun attachment_id(mail_item_id: String, index: Int): String =
        "$ID_PREFIX$mail_item_id:$index"
}
