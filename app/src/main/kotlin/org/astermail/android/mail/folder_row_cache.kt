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

import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemMetadata
import org.astermail.android.storage.search.FolderRowEntity

const val folder_cache_row_limit = 120
const val folder_cache_persist_debounce_ms = 600L

private fun join_tokens(values: List<String>): String? =
    values.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.joinToString(",")

private fun split_tokens(value: String?): List<String> =
    value?.split(",")?.filter { it.isNotBlank() }.orEmpty()

fun folder_cache_rows(
    folder: String,
    items: List<InboxItem>,
    cached_at: Long,
    limit: Int = folder_cache_row_limit,
): List<FolderRowEntity> {
    val seen = HashSet<String>()
    val rows = ArrayList<FolderRowEntity>(minOf(items.size, limit))
    for (item in items) {
        if (rows.size >= limit) break
        if (folder == "sent" && item.is_moved_out_of_sent) continue
        if (item.id.isBlank() || item.is_envelope_missing || item.is_decrypt_pending ||
            !seen.add(item.id)
        ) {
            continue
        }
        val blank = item.is_pgp_placeholder
        rows.add(
            FolderRowEntity(
                folder = folder,
                id = item.id,
                position = rows.size,
                thread_token = item.thread_token,
                thread_message_count = item.thread_message_count,
                sender_name = if (blank) "" else item.sender_name,
                sender_email = if (blank) "" else item.sender_email,
                subject = if (blank) "" else item.subject,
                preview = if (blank) "" else item.preview,
                timestamp = item.timestamp,
                is_read = item.is_read,
                is_starred = item.is_starred,
                is_encrypted = item.is_encrypted,
                has_attachments = item.has_attachments,
                attachment_count = item.raw_item.attachment_count ?: 0,
                is_trashed = item.is_trashed,
                is_archived = item.is_archived,
                is_spam = item.is_spam,
                is_pinned = item.raw_item.metadata?.is_pinned ?: (item.raw_item.is_pinned == true),
                labels = join_tokens(item.labels).orEmpty(),
                tag_tokens = join_tokens(item.tag_tokens),
                category = item.category,
                received_on = item.received_on,
                display_sender_name = item.display_sender_name.takeUnless { blank },
                display_sender_email = item.display_sender_email.takeUnless { blank },
                to_addresses = join_tokens(item.to_addresses),
                routing_token = item.routing_token,
                item_type = item.raw_item.item_type,
                is_external = item.raw_item.is_external,
                system_origin = item.raw_item.system_origin,
                has_recipient_key = item.raw_item.has_recipient_key,
                cached_at = cached_at,
                spf_result = item.raw_item.spf_result,
                dkim_result = item.raw_item.dkim_result,
                dmarc_result = item.raw_item.dmarc_result,
                sender_aligned = item.raw_item.sender_aligned,
                sender_verified = item.raw_item.sender_verified,
                sender_verified_domain = item.raw_item.sender_verified_domain,
                sender_verification = item.sender_verification,
                has_unseen_reaction = item.has_unseen_reaction,
                moved_from_sent = item.raw_item.moved_from_sent,
            ),
        )
    }
    return rows
}

fun FolderRowEntity.to_inbox_item(): InboxItem = InboxItem(
    id = id,
    thread_token = thread_token,
    thread_message_count = thread_message_count,
    sender_name = sender_name,
    sender_email = sender_email,
    subject = subject,
    preview = preview,
    timestamp = timestamp,
    is_read = is_read,
    is_starred = is_starred,
    is_encrypted = is_encrypted,
    has_attachments = has_attachments,
    is_trashed = is_trashed,
    is_archived = is_archived,
    is_spam = is_spam,
    labels = split_tokens(labels),
    tag_tokens = split_tokens(tag_tokens),
    category = category,
    received_on = received_on,
    display_sender_name = display_sender_name,
    display_sender_email = display_sender_email,
    to_addresses = split_tokens(to_addresses),
    routing_token = routing_token,
    sender_verification = sender_verification,
    has_unseen_reaction = has_unseen_reaction,
    raw_item = MailItem(
        id = id,
        item_type = item_type,
        is_external = is_external,
        system_origin = system_origin,
        has_recipient_key = has_recipient_key,
        thread_token = thread_token,
        routing_token = routing_token,
        thread_message_count = thread_message_count,
        tag_tokens = split_tokens(tag_tokens),
        message_ts = timestamp,
        is_read = is_read,
        is_starred = is_starred,
        is_trashed = is_trashed,
        is_archived = is_archived,
        is_spam = is_spam,
        is_pinned = is_pinned,
        has_attachments = has_attachments,
        attachment_count = attachment_count,
        spf_result = spf_result,
        dkim_result = dkim_result,
        dmarc_result = dmarc_result,
        sender_aligned = sender_aligned,
        sender_verified = sender_verified,
        sender_verified_domain = sender_verified_domain,
        has_unseen_reaction = has_unseen_reaction.takeIf { it },
        moved_from_sent = moved_from_sent,
        metadata = MailItemMetadata(
            is_read = is_read,
            is_starred = is_starred,
            is_pinned = is_pinned,
            is_trashed = is_trashed,
            is_archived = is_archived,
            is_spam = is_spam,
            has_attachments = has_attachments,
            attachment_count = attachment_count,
            message_ts = timestamp,
            item_type = item_type,
            category = category,
        ),
    ),
)

fun folder_cache_prune_ids(cached_ids: List<String>, keep_ids: List<String>): List<String> {
    val keep = keep_ids.toHashSet()
    return cached_ids.filterNot { keep.contains(it) }.distinct()
}

fun folder_cache_should_persist(
    items_empty: Boolean,
    is_loading: Boolean,
    initial: Boolean,
    has_error: Boolean,
): Boolean = if (!items_empty) true else !is_loading && !initial && !has_error

enum class CategorySignatureAction { keep, reload, reset }

fun category_signature_action(stored: String?, signature: String, changed: Boolean): CategorySignatureAction =
    when {
        stored != signature -> CategorySignatureAction.reset
        changed -> CategorySignatureAction.reload
        else -> CategorySignatureAction.keep
    }

fun folder_cache_should_warm(items_empty: Boolean, whole_scope: Boolean): Boolean =
    !items_empty || whole_scope

fun folder_cache_layout_signature(
    grouping: Boolean,
    list_order: String?,
    custom_categories: Int,
): String = listOf(
    if (grouping) "g1" else "g0",
    "o" + (list_order ?: "desc"),
    "c" + custom_categories.toString(16),
).joinToString(":")

fun folder_cache_layout_grouping(signature: String?): Boolean? =
    when (signature?.substringBefore(":")) {
        "g1" -> true
        "g0" -> false
        else -> null
    }

fun folder_cache_layout_order(signature: String?): String? =
    signature
        ?.split(":")
        ?.firstOrNull { it.startsWith("o") }
        ?.removePrefix("o")
        ?.takeIf { it.isNotBlank() && it != "desc" }

fun folder_cache_skeleton_allowed(cache_pending: Boolean, cached_count: Int): Boolean =
    !cache_pending && cached_count == 0

fun folder_cache_apply_overrides(
    items: List<InboxItem>,
    read_override: (String) -> Boolean?,
    star_override: (String) -> Boolean?,
): List<InboxItem> = items.map { item ->
    val read = read_override(item.id)
    val starred = star_override(item.id)
    var updated = item
    if (read != null && read != updated.is_read) updated = updated.copy(is_read = read)
    if (starred != null && starred != updated.is_starred) updated = updated.copy(is_starred = starred)
    updated
}

fun carry_decrypted_content(item: InboxItem, previous: InboxItem?): InboxItem {
    if (!lacks_content(item)) return item
    if (previous != null && previous.is_pgp_placeholder && item.is_envelope_missing) {
        return item.copy(
            sender_name = previous.sender_name,
            sender_email = previous.sender_email,
            subject = previous.subject,
            preview = previous.preview,
            is_undecryptable = false,
            is_envelope_missing = false,
            is_pgp_placeholder = true,
        )
    }
    if (previous == null || lacks_content(previous)) return item
    if (inbox_row_is_blank(previous)) return item
    return item.copy(
        sender_name = previous.sender_name,
        sender_email = previous.sender_email,
        subject = previous.subject,
        preview = previous.preview,
        category = previous.category,
        received_on = previous.received_on ?: item.received_on,
        display_sender_name = previous.display_sender_name,
        display_sender_email = previous.display_sender_email,
        to_addresses = previous.to_addresses,
        recipient_names = previous.recipient_names.ifEmpty { item.recipient_names },
        recipient_addresses = if (previous.recipient_names.isEmpty()) {
            item.recipient_addresses
        } else {
            previous.recipient_addresses
        },
        sender_verification = previous.sender_verification,
        is_encrypted = if (item.is_envelope_missing) previous.is_encrypted else item.is_encrypted,
        is_undecryptable = false,
        is_decrypt_pending = false,
        is_envelope_missing = false,
        is_pgp_placeholder = false,
    )
}

private fun lacks_content(item: InboxItem): Boolean =
    item.is_undecryptable || item.is_envelope_missing || item.is_pgp_placeholder

fun folder_cache_carry_decrypted(items: List<InboxItem>, previous: List<InboxItem>): List<InboxItem> {
    if (previous.isEmpty() || items.none(::lacks_content)) return items
    val previous_by_id = previous.associateBy { it.id }
    val carried = items.map { item ->
        val previous_row = previous_by_id[item.id]
        val content = carry_decrypted_content(item, previous_row)
        if (content !== item || previous_row == null) return@map content
        carry_own_thread_content(item, previous_row)
    }
    if (carried.none(::awaits_thread_content)) return carried
    val listed_ids = carried.mapTo(HashSet()) { it.id }
    val previous_by_thread = HashMap<String, InboxItem>()
    previous.forEach { row ->
        val token = row.thread_token?.takeIf { it.isNotBlank() } ?: return@forEach
        if (row.id in listed_ids || !can_lend_thread_content(row)) return@forEach
        previous_by_thread.putIfAbsent(token, row)
    }
    if (previous_by_thread.isEmpty()) return carried
    return carried.map { carry_thread_content(it, previous_by_thread) }
}

private fun carry_own_thread_content(item: InboxItem, previous_row: InboxItem): InboxItem {
    if (!previous_row.is_thread_carried || previous_row.thread_token != item.thread_token) return item
    if (!awaits_thread_content(item) || !can_lend_thread_content(previous_row)) return item
    return carry_thread_content(item, mapOf(previous_row.thread_token.orEmpty() to previous_row))
}

private fun awaits_thread_content(item: InboxItem): Boolean =
    !item.thread_token.isNullOrBlank() && (item.is_envelope_missing || is_envelope_pending_row(item))

private fun can_lend_thread_content(row: InboxItem): Boolean =
    !row.is_undecryptable &&
        !row.is_pgp_placeholder &&
        (!row.is_envelope_missing || row.is_thread_carried) &&
        row.sender_name.isNotBlank() &&
        row.subject.isNotBlank() &&
        !inbox_row_is_blank(row)

fun carry_thread_content(item: InboxItem, previous_by_thread: Map<String, InboxItem>): InboxItem {
    if (!awaits_thread_content(item)) return item
    val previous = previous_by_thread[item.thread_token] ?: return item
    return item.copy(
        sender_name = previous.sender_name,
        sender_email = previous.sender_email,
        display_sender_name = previous.display_sender_name,
        display_sender_email = previous.display_sender_email,
        subject = previous.subject,
        preview = "",
        category = previous.category,
        is_thread_carried = true,
    )
}

fun inbox_row_is_blank(item: InboxItem): Boolean =
    item.sender_email.isBlank() && item.subject.isBlank() && item.preview.isBlank()

fun folder_cache_mark_placeholders(
    rows: List<InboxItem>,
    placeholder_sender: String,
    placeholder_subject: String,
    loading_text: String? = null,
): List<InboxItem> = rows.map { row ->
    when {
        loading_text != null && !row.is_undecryptable && (inbox_row_is_blank(row) || row.subject == loading_text && row.sender_name == loading_text) ->
            row.copy(
                sender_name = loading_text,
                subject = loading_text,
                is_decrypt_pending = true,
                is_envelope_missing = true,
            )
        !row.is_undecryptable && row.sender_name == placeholder_sender && row.subject == placeholder_subject ->
            if (loading_text != null) {
                row.copy(
                    sender_name = loading_text,
                    subject = loading_text,
                    is_undecryptable = true,
                    is_decrypt_pending = true,
                    is_envelope_settling = true,
                )
            } else {
                row.copy(is_undecryptable = true)
            }
        else -> row
    }
}
