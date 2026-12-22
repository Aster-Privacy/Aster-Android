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

import kotlinx.coroutines.delay

internal val thread_unavailable_retry_delays_ms = listOf(3_000L, 10_000L, 30_000L)

internal fun ThreadMessageDecrypted.is_content_unavailable(): Boolean =
    is_body_pending && needs_thread_envelope_refill(raw_item)

internal fun ThreadMessageDecrypted.has_verified_content_over(other: ThreadMessageDecrypted): Boolean =
    e2e_verified && !other.e2e_verified && has_readable_body() && other.has_readable_body() &&
        (body_text != other.body_text || body_html != other.body_html || subject != other.subject)

private fun ThreadMessageDecrypted.with_state_of(incoming: ThreadMessageDecrypted): ThreadMessageDecrypted = copy(
    is_read = incoming.is_read,
    is_trashed = incoming.is_trashed,
    raw_item = raw_item.copy(
        send_status = incoming.raw_item.send_status,
        send_error = incoming.raw_item.send_error,
        is_read = incoming.raw_item.is_read,
        is_starred = incoming.raw_item.is_starred,
        is_trashed = incoming.raw_item.is_trashed,
        reactions = incoming.raw_item.reactions,
    ),
)

internal fun opened_message_subject(messages: List<ThreadMessageDecrypted>, opened_id: String): String? =
    messages.firstOrNull { it.id == opened_id }
        ?.takeIf { it.has_readable_body() && !it.is_pgp_placeholder }
        ?.subject
        ?.ifBlank { null }

internal fun keep_loaded_row(earlier: ThreadMessageDecrypted, incoming: ThreadMessageDecrypted): ThreadMessageDecrypted {
    if (earlier.has_verified_content_over(incoming)) return earlier.with_state_of(incoming)
    if (!incoming.is_content_unavailable()) {
        return if (earlier.has_readable_body() && !incoming.has_readable_body()) earlier else incoming
    }
    if (!earlier.is_body_pending) return earlier.copy(is_read = incoming.is_read, is_trashed = incoming.is_trashed)
    if (incoming.sender_name.isNotBlank() || incoming.sender_email.isNotBlank()) return incoming
    return incoming.copy(
        sender_name = earlier.sender_name,
        sender_email = earlier.sender_email,
        display_sender_name = earlier.display_sender_name,
        display_sender_email = earlier.display_sender_email,
        subject = incoming.subject.ifBlank { earlier.subject },
    )
}

internal fun retain_loaded_rows(
    shown: List<ThreadMessageDecrypted>,
    incoming: List<ThreadMessageDecrypted>,
): List<ThreadMessageDecrypted> {
    val shown_by_id = shown.associateBy { it.id }
    return incoming.map { message -> shown_by_id[message.id]?.let { keep_loaded_row(it, message) } ?: message }
}

internal fun retain_loaded_item(shown: InboxItem?, incoming: InboxItem): InboxItem {
    if (shown == null || shown.id != incoming.id) return incoming
    if (!incoming.is_envelope_missing || shown.is_envelope_missing) return incoming
    return shown.copy(
        is_read = incoming.is_read,
        is_starred = incoming.is_starred,
        is_trashed = incoming.is_trashed,
        is_archived = incoming.is_archived,
        is_spam = incoming.is_spam,
    )
}

internal fun is_complete_thread_response(item: InboxItem, messages: List<ThreadMessageDecrypted>): Boolean =
    !item.is_envelope_missing && messages.none { it.is_content_unavailable() }

internal suspend fun retry_unavailable_thread_rows(pending: () -> Set<String>, attempt: suspend () -> Unit) {
    for (wait in thread_unavailable_retry_delays_ms) {
        delay(wait)
        if (pending().isEmpty()) return
        attempt()
    }
}
