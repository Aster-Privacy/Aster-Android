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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import org.astermail.android.R
import org.astermail.android.mail.clamp_subject
import org.astermail.android.mail.is_reportable
import org.astermail.android.mail.is_system_mail
import org.astermail.android.security.EmailAuthVerdict
import org.astermail.android.security.SenderTrustMessage
import org.astermail.android.security.summarize_email_authentication
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.astermail.android.util.clip_units
import org.astermail.android.mail.thread_card_preview

@Immutable
data class Email(
    val id: String,
    val sender_name: String,
    val sender_email: String,
    val subject: String,
    val preview: String,
    val received_at: Long,
    val is_read: Boolean,
    val is_starred: Boolean,
    val has_attachment: Boolean,
    val label_colors: List<Color> = emptyList(),
    val label_names: List<String> = emptyList(),
    val label_icons: List<String> = emptyList(),
    val is_encrypted: Boolean = true,
    val trackers_blocked: Int = 0,
    val thread_id: String = id,
    val is_pinned: Boolean = false,
    val thread_message_count: Int = 1,
    val size_bytes: Long = 0,
    val category: String = "primary",
    val category_pinned: Boolean = false,
    val received_on: String? = null,
    val routing_token: String? = null,
    val display_sender_name: String? = null,
    val display_sender_email: String? = null,
    val folder_chip: list_folder_chip? = null,
    val is_external: Boolean = false,
    val system_origin: Boolean = false,
    val send_status: String? = null,
    val send_error: String? = null,
    val trust_message: SenderTrustMessage? = null,
    val has_unseen_reaction: Boolean = false,
    val is_trashed: Boolean = false,
    val outgoing_recipients: List<String> = emptyList(),
    val outgoing_addresses: List<String> = emptyList(),
    val is_placeholder: Boolean = false,
    val outgoing_avatar: Pair<String, String>? = null,
)

@Immutable
data class list_folder_chip(
    val name: String,
    val icon: String,
    val color: Color,
)

@Immutable
data class ThreadRow(
    val thread_id: String,
    val newest: Email,
    val message_count: Int,
    val has_unread: Boolean,
    val has_encrypted: Boolean,
    val total_trackers: Int,
    val has_attachment: Boolean,
    val is_starred: Boolean,
    val is_pinned: Boolean = false,
    val label_colors: List<Color>,
    val label_names: List<String> = emptyList(),
    val label_icons: List<String> = emptyList(),
    val participants: List<Pair<String, String>> = emptyList(),
    val folder_chip: list_folder_chip? = null,
    val has_unseen_reaction: Boolean = false,
    val sender_checks: List<SenderTrustMessage> = emptyList(),
)

fun thread_open_target_id(thread: ThreadRow): String = thread.newest.id

data class ThreadCountCorrection(val claimed: Int, val loaded: Int)

fun thread_count_correction_for(
    claimed: Int,
    loaded_ids: List<String>,
    load_limit: Int?,
): ThreadCountCorrection? {
    val loaded = loaded_ids.distinct().size
    if (loaded < 1) return null
    if (load_limit != null && loaded >= load_limit) return null
    return ThreadCountCorrection(claimed = claimed.coerceAtLeast(1), loaded = loaded)
}

fun corrected_thread_count(api_count: Int, correction: ThreadCountCorrection?): Int =
    if (correction != null && correction.claimed == api_count && correction.loaded >= 1) {
        correction.loaded
    } else {
        api_count
    }

fun thread_row_count(
    api_count: Int,
    distinct_messages: Int,
    correction: ThreadCountCorrection?,
): Int = maxOf(corrected_thread_count(api_count, correction), distinct_messages, 1)

fun group_by_thread(
    emails: List<Email>,
    count_corrections: Map<String, ThreadCountCorrection> = emptyMap(),
): List<ThreadRow> {
    val seen_threads = linkedMapOf<String, MutableList<Email>>()
    val seen_ids = HashSet<String>(emails.size)
    for (e in emails) {
        if (!seen_ids.add(e.id)) continue
        seen_threads.getOrPut(e.thread_id) { mutableListOf() }.add(e)
    }
    val combined = mutableListOf<ThreadRow>()
    for ((tid, msgs) in seen_threads) {
        val newest = msgs.maxByOrNull { it.received_at } ?: continue
        val api_count = msgs.maxOf { it.thread_message_count }
        val count = thread_row_count(api_count, msgs.size, count_corrections[tid])
        val any_unread = msgs.any { !it.is_read }
        val any_enc = msgs.any { it.is_encrypted }
        val trackers = msgs.sumOf { it.trackers_blocked }
        val any_attach = msgs.any { it.has_attachment }
        val any_star = msgs.any { it.is_starred }
        val any_pinned = msgs.any { it.is_pinned }
        val labels = mutableListOf<Color>()
        val names = mutableListOf<String>()
        val icons = mutableListOf<String>()
        val seen_labels = mutableSetOf<String>()
        msgs.forEach { msg ->
            msg.label_names.indices.forEach { i ->
                val name = msg.label_names[i]
                if (seen_labels.add(name)) {
                    names.add(name)
                    labels.add(msg.label_colors.getOrElse(i) { default_label_color })
                    icons.add(msg.label_icons.getOrElse(i) { "" })
                }
            }
        }
        val ordered_senders = msgs.sortedByDescending { it.received_at }
            .filterNot { it.is_placeholder }
            .map {
                displayed_sender_name(it.display_sender_name, it.sender_name) to
                    displayed_sender_email(it.display_sender_email, it.sender_email)
            }
        val seen_emails = mutableSetOf<String>()
        val distinct_participants = mutableListOf<Pair<String, String>>()
        for ((nm, em) in ordered_senders) {
            val key = em.lowercase().ifBlank { nm.lowercase() }
            if (key.isBlank()) continue
            if (seen_emails.add(key)) distinct_participants.add(nm to em)
        }
        combined.add(
            ThreadRow(
                thread_id = tid,
                newest = newest,
                message_count = count,
                has_unread = any_unread,
                has_encrypted = any_enc,
                total_trackers = trackers,
                has_attachment = any_attach,
                is_starred = any_star,
                is_pinned = any_pinned,
                label_colors = labels,
                label_names = names,
                label_icons = icons,
                participants = distinct_participants,
                folder_chip = newest.folder_chip,
                has_unseen_reaction = msgs.any { it.has_unseen_reaction },
                sender_checks = if (distinct_participants.size > 1) msgs.mapNotNull { it.trust_message } else emptyList(),
            ),
        )
    }
    return combined
}

fun flat_thread_rows(emails: List<Email>): List<ThreadRow> = emails.map { e ->
    ThreadRow(
        thread_id = e.id,
        newest = e,
        message_count = 1,
        has_unread = !e.is_read,
        has_encrypted = e.is_encrypted,
        total_trackers = e.trackers_blocked,
        has_attachment = e.has_attachment,
        is_starred = e.is_starred,
        is_pinned = e.is_pinned,
        label_colors = e.label_colors,
        label_names = e.label_names,
        label_icons = e.label_icons,
        participants = listOf(
            displayed_sender_name(e.display_sender_name, e.sender_name) to
                displayed_sender_email(e.display_sender_email, e.sender_email),
        ),
        folder_chip = e.folder_chip,
        has_unseen_reaction = e.has_unseen_reaction,
    )
}

data class MessageAttachment(
    val id: String,
    val filename: String,
    val content_type: String,
    val size_bytes: Long,
    val encrypted_data: String? = null,
    val data_nonce: String? = null,
    val session_key: String? = null,
    val content_id: String? = null,
    val mail_item_id: String? = null,
    val seq_num: Int? = null,
    val is_unverified: Boolean = false,
)

data class ThreadMessage(
    val id: String,
    val sender_name: String,
    val sender_email: String,
    val to_label: String,
    val to_addresses: List<String> = emptyList(),
    val cc_addresses: List<String> = emptyList(),
    val bcc_addresses: List<String> = emptyList(),
    val timestamp: Long,
    val body: String,
    val body_html: String? = null,
    val is_encrypted: Boolean = true,
    val trackers_blocked: Int = 0,
    val is_read: Boolean = true,
    val preview: String = body.clip_units(80),
    val attachments: List<MessageAttachment> = emptyList(),
    val raw_headers: List<Pair<String, String>> = emptyList(),
    val is_undecryptable: Boolean = false,
    val is_sealed_to_missing_keys: Boolean = false,
    val display_sender_name: String? = null,
    val display_sender_email: String? = null,
    val is_body_pending: Boolean = false,
    val item_type: String = "received",
    val spf_result: String? = null,
    val dkim_result: String? = null,
    val dmarc_result: String? = null,
    val sender_verified_domain: String? = null,
    val is_external: Boolean = false,
    val system_origin: Boolean = false,
    val has_recipient_key: Boolean? = null,
    val pgp_encrypted: Boolean = false,
    val pgp_signature: org.astermail.android.crypto.PgpSignatureStatus =
        org.astermail.android.crypto.PgpSignatureStatus.NONE,
    val send_status: String? = null,
    val send_error: String? = null,
    val trust_message: SenderTrustMessage? = null,
    val pending_send_at_ms: Long? = null,
    val sent_encryption_scope: org.astermail.android.crypto.SentEncryptionScope? = null,
    val is_trashed: Boolean = false,
    val e2e_verified: Boolean = false,
    val signed_sender_name: String? = null,
    val own_sealed: Boolean = false,
    val body_plain_fallback: String? = null,
    val routing_token: String? = null,
)

val ThreadMessage.is_own_copy: Boolean
    get() = item_type == "sent" || item_type == "scheduled"

val ThreadMessage.can_report_phishing: Boolean
    get() = org.astermail.android.mail.is_reportable_item_type(item_type)

val ThreadMessage.is_system_mail: Boolean
    get() = org.astermail.android.mail.is_report_exempt(
        system_origin,
        is_external,
        sender_email,
        trust_message?.sender_verification,
    )

class ReportTarget(
    val sender_email: String?,
    val allows_report: Boolean = true,
    val item_id: String? = null,
)

fun offers_spam_toggle(target: ReportTarget?, is_spam: Boolean): Boolean =
    target != null && (is_spam || target.allows_report)

fun offers_phishing_report(target: ReportTarget?): Boolean = target?.allows_report == true

fun block_sender_offered(
    messages: List<ThreadMessage>,
    item: org.astermail.android.mail.InboxItem?,
    sender_email: String?,
): Boolean {
    val theirs = messages.filter { it.sender_email.equals(sender_email, ignoreCase = true) }
    if (theirs.isNotEmpty()) return theirs.any { !it.is_system_mail }
    return item == null || !item.is_system_mail || !item.sender_email.equals(sender_email, ignoreCase = true)
}

fun block_sender_target(
    messages: List<ThreadMessage>,
    item: org.astermail.android.mail.InboxItem?,
): String? {
    val candidate = if (messages.isNotEmpty()) {
        messages.lastOrNull { !it.is_own_copy && can_block_address(it.sender_email) && !it.is_system_mail }?.sender_email
    } else {
        item?.takeIf { it.is_reportable }?.sender_email
    }
    return candidate?.takeIf { can_block_address(it) }
}

private fun can_block_address(raw: String?): Boolean =
    org.astermail.android.settings.normalize_block_sender(raw)
        ?.let { !it.is_domain && !org.astermail.android.settings.is_aster_system_sender(it.value) } == true

fun system_row_keys(emails: List<Email>, grouping_enabled: Boolean): Set<String> =
    emails.groupBy { if (grouping_enabled) it.thread_id.ifBlank { it.id } else it.id }
        .filterValues { group -> group.all { org.astermail.android.mail.is_system_mail(it.system_origin, it.is_external) } }
        .keys

fun thread_report_target(
    messages: List<ThreadMessage>,
    opened_id: String,
    item: org.astermail.android.mail.InboxItem?,
    folder: String,
): ReportTarget? {
    val folder_reportable = org.astermail.android.mail.folder_offers_report_actions(folder)
    if (messages.isNotEmpty()) {
        val received = messages.filter { it.can_report_phishing }
        if (received.isEmpty()) return null
        val opened = messages.firstOrNull { it.id == opened_id }
        if (!folder_reportable && opened != null && !opened.can_report_phishing) return null
        val reportable = received.lastOrNull { !it.is_system_mail }
            ?: return ReportTarget(received.last().sender_email, allows_report = false)
        return ReportTarget(
            reportable.sender_email,
            item_id = if (opened?.is_system_mail == true) reportable.id else null,
        )
    }
    if (item != null) {
        val item_type = item.raw_item.item_type ?: item.raw_item.metadata?.item_type
        if (!org.astermail.android.mail.is_reportable_item_type(item_type)) return null
        return ReportTarget(item.sender_email, allows_report = !item.is_system_mail)
    }
    return if (folder_reportable) ReportTarget(null) else null
}

fun message_report_target(message: ThreadMessage?): ReportTarget? =
    message?.takeIf { it.can_report_phishing }
        ?.let { ReportTarget(it.sender_email, allows_report = !it.is_system_mail) }

val ThreadMessage.has_end_to_end_pgp: Boolean
    get() = pgp_body_end_to_end(pgp_encrypted, pgp_signature, is_external, item_type)

val ThreadMessage.is_e2e_encrypted: Boolean
    get() {
        if (sent_encryption_scope != null || has_end_to_end_pgp) return true
        if (item_type == "draft") return own_sealed
        if (is_own_copy && org.astermail.android.mail.is_optimistic_send_id(id)) {
            val recipients = to_addresses + cc_addresses + bcc_addresses
            return own_sealed && recipients.all { org.astermail.android.mail.is_internal_recipient(it) }
        }
        return org.astermail.android.crypto.SentEncryptionEvidenceRules.shows_end_to_end(
            scope = null,
            is_external = is_external,
            has_recipient_key = has_recipient_key == true,
            e2e_verified = e2e_verified,
        )
    }

val ThreadMessage.reaches_outside_with_pgp: Boolean
    get() = sent_encryption_scope == org.astermail.android.crypto.SentEncryptionScope.OUTSIDE

val ThreadMessage.shows_pgp_label: Boolean
    get() = has_end_to_end_pgp || reaches_outside_with_pgp

val ThreadMessage.expects_verified_attachments: Boolean
    get() = is_e2e_encrypted || pgp_signature == org.astermail.android.crypto.PgpSignatureStatus.INVALID

fun attachment_shows_unverified(msg: ThreadMessage, attachment: MessageAttachment): Boolean =
    attachment.is_unverified && msg.expects_verified_attachments

enum class SenderAuthStatus { verified, failed, unknown }

private val aster_sender_domains = listOf("@astermail.org", "@aster.cx", "@aster.me")

fun is_aster_system_address(email: String): Boolean {
    val address = email.trim().lowercase()
    if (aster_sender_domains.none { address.endsWith(it) }) return false
    return is_system_local_part(address)
}

fun is_aster_system_sender(msg: ThreadMessage): Boolean =
    msg.system_origin && !msg.is_external && is_aster_system_address(msg.sender_email)

fun is_aster_system_sender(email: Email): Boolean =
    email.system_origin && !email.is_external && is_aster_system_address(email.sender_email)

private fun same_address(shown: String, actual: String): Boolean =
    shown.trim().lowercase() == actual.trim().lowercase()

fun system_avatar_authenticated(email: Email): Boolean =
    is_aster_system_sender(email) &&
        same_address(displayed_sender_email(email.display_sender_email, email.sender_email), email.sender_email)

fun system_avatar_authenticated(msg: ThreadMessage): Boolean =
    is_aster_system_sender(msg) &&
        same_address(displayed_sender_email(msg.display_sender_email, msg.sender_email), msg.sender_email)

fun sender_auth_status(msg: ThreadMessage): SenderAuthStatus {
    if (msg.item_type != "received") return SenderAuthStatus.unknown
    return when (summarize_email_authentication(msg.spf_result, msg.dkim_result, msg.dmarc_result)?.verdict) {
        EmailAuthVerdict.authenticated -> SenderAuthStatus.verified
        EmailAuthVerdict.failed -> SenderAuthStatus.failed
        else -> SenderAuthStatus.unknown
    }
}

internal val default_label_color = Color(0xFF3B82F6)

@Composable
fun folder_display_name(folder_id: String): String {
    if (org.astermail.android.mail.is_all_mail_folder(folder_id)) {
        return stringResource(R.string.folder_all_mail)
    }
    return when (folder_id) {
        "inbox" -> stringResource(R.string.folder_inbox)
        "sent" -> stringResource(R.string.folder_sent)
        "drafts" -> stringResource(R.string.folder_drafts)
        "trash" -> stringResource(R.string.folder_trash)
        "spam" -> stringResource(R.string.folder_spam)
        "archive" -> stringResource(R.string.folder_archive)
        "starred" -> stringResource(R.string.folder_starred)
        "all" -> stringResource(R.string.folder_all_mail)
        "scheduled" -> stringResource(R.string.folder_scheduled)
        "snoozed" -> stringResource(R.string.folder_snoozed)
        "contacts" -> stringResource(R.string.folder_contacts)
        "subscriptions" -> stringResource(R.string.folder_subscriptions)
        else -> stringResource(R.string.folder_inbox)
    }
}

private val iso_timestamp_parser: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }
}

private fun parse_iso_timestamp(raw: String): Long = try {
    iso_timestamp_parser.get()!!.parse(raw.take(19))?.time ?: 0L
} catch (_: Throwable) {
    0L
}

fun current_tag_token(folder: String): String? =
    folder.takeIf { it.startsWith("tag:") }?.removePrefix("tag:")?.takeIf { it.isNotEmpty() }

fun inbox_item_to_email(
    item: org.astermail.android.mail.InboxItem,
    tags: List<org.astermail.android.api.tags.TagItem> = emptyList(),
    folder_chip: list_folder_chip? = null,
    context: android.content.Context? = null,
    hidden_tag_token: String? = null,
): Email {
    val ts = parse_iso_timestamp(item.timestamp)
    val unknown_sender_label = context?.getString(org.astermail.android.R.string.unknown) ?: "Unknown"
    val no_subject_label = context?.getString(org.astermail.android.R.string.no_subject) ?: "(no subject)"
    val display_name = item.sender_name.ifBlank {
        item.sender_email.substringBefore('@').ifBlank { unknown_sender_label }
    }
    val matched_tags = tags.filter {
        it.tag_token in item.tag_tokens && it.encrypted_name.isNotBlank() && it.tag_token != hidden_tag_token
    }
    return Email(
        id = item.id,
        thread_id = item.thread_token?.takeIf { it.isNotBlank() } ?: item.id,
        thread_message_count = item.thread_message_count.coerceAtLeast(1),
        sender_name = display_name,
        sender_email = item.sender_email,
        subject = item.subject.ifBlank { no_subject_label },
        preview = inbox_row_preview(item),
        received_at = ts,
        is_read = item.is_read,
        is_starred = item.is_starred,
        has_attachment = item.has_attachments,
        is_encrypted = item.is_encrypted,
        trackers_blocked = 0,
        is_pinned = item.raw_item.metadata?.is_pinned ?: false,
        size_bytes = item.raw_item.metadata?.size_bytes ?: 0L,
        label_colors = matched_tags.map { tag ->
            try { tag.encrypted_color?.let { Color(android.graphics.Color.parseColor(it)) } }
            catch (_: Throwable) { null } ?: default_label_color
        },
        label_names = matched_tags.map { it.encrypted_name },
        label_icons = matched_tags.map { it.encrypted_icon.orEmpty() },
        category = item.category,
        category_pinned = org.astermail.android.mail.is_category_pinned(item),
        received_on = item.received_on,
        routing_token = item.routing_token,
        display_sender_name = item.display_sender_name,
        display_sender_email = item.display_sender_email,
        folder_chip = folder_chip,
        is_external = item.raw_item.is_external,
        system_origin = item.raw_item.system_origin,
        send_status = item.raw_item.send_status,
        send_error = item.raw_item.send_error,
        trust_message = inbox_item_trust_message(item),
        has_unseen_reaction = item.has_unseen_reaction,
        is_trashed = item.is_trashed,
        outgoing_recipients = outgoing_row_recipients(
            item.raw_item.item_type ?: item.raw_item.metadata?.item_type,
            item.recipient_names,
            item.to_addresses,
            null,
        ),
        outgoing_addresses = item.recipient_addresses,
        is_placeholder = org.astermail.android.mail.is_placeholder_row(item),
        outgoing_avatar = outgoing_row_avatar(
            item.raw_item.item_type ?: item.raw_item.metadata?.item_type,
            item.recipient_names,
            item.to_addresses,
            item.sender_email,
        ),
    )
}

fun inbox_row_preview(item: org.astermail.android.mail.InboxItem): String {
    val preview = org.astermail.android.mail.strip_leading_css(strip_html_simple(item.preview))
    if (preview.isNotBlank() || org.astermail.android.mail.is_placeholder_row(item)) return preview
    return item.subject
}

fun avatar_identity(email: Email, shown_name: String, shown_email: String): Pair<String, String> =
    if (email.is_placeholder) "" to "" else email.outgoing_avatar ?: (shown_name to shown_email)

fun thread_avatar_participants(email: Email, shown: List<Pair<String, String>>): List<Pair<String, String>> =
    email.outgoing_avatar?.let { listOf(it) } ?: shown

fun inbox_item_trust_message(item: org.astermail.android.mail.InboxItem): SenderTrustMessage? {
    val item_type = item.raw_item.item_type ?: item.raw_item.metadata?.item_type
    if (item_type != "received" || item.is_undecryptable) return null
    return SenderTrustMessage(
        sender_name = item.sender_name,
        sender_email = item.sender_email,
        display_sender_name = item.display_sender_name,
        display_sender_email = item.display_sender_email,
        spf_result = item.raw_item.spf_result,
        dkim_result = item.raw_item.dkim_result,
        dmarc_result = item.raw_item.dmarc_result,
        sender_aligned = item.raw_item.sender_aligned,
        sender_verified = item.raw_item.sender_verified,
        sender_verified_domain = item.raw_item.sender_verified_domain,
        is_external = item.raw_item.is_external,
        sender_verification = item.sender_verification,
    )
}

fun thread_message_trust_message(msg: org.astermail.android.mail.ThreadMessageDecrypted): SenderTrustMessage? {
    if ((msg.raw_item.item_type ?: "received") != "received" || msg.is_undecryptable) return null
    return SenderTrustMessage(
        sender_name = msg.sender_name,
        sender_email = msg.sender_email,
        display_sender_name = msg.display_sender_name,
        display_sender_email = msg.display_sender_email,
        reply_to = org.astermail.android.security.reply_to_header_value(msg.raw_headers),
        spf_result = msg.raw_item.spf_result,
        dkim_result = msg.raw_item.dkim_result,
        dmarc_result = msg.raw_item.dmarc_result,
        sender_aligned = msg.raw_item.sender_aligned,
        sender_verified = msg.raw_item.sender_verified,
        sender_verified_domain = msg.raw_item.sender_verified_domain,
        is_external = msg.raw_item.is_external,
        sender_verification = msg.sender_verification,
    )
}

internal class thread_body_parts(
    val timestamp: Long,
    val body_html: String?,
    val body: String,
    val preview: String,
    val body_plain_fallback: String?,
)

internal fun thread_body_parts_of(msg: org.astermail.android.mail.ThreadMessageDecrypted): thread_body_parts {
    val ts = parse_iso_timestamp(msg.sealed_sent_at ?: msg.timestamp)
    if (msg.is_undecryptable || msg.is_body_pending) {
        return thread_body_parts(ts, null, "", "", null)
    }
    val html = select_display_html(msg.body_text, msg.body_html)
    val display_body = select_display_body(msg.body_text, html)
    val plain_fallback = if (display_body.isBlank() && !html.isNullOrBlank()) {
        org.astermail.android.mail.html_to_plain_text(html)
    } else {
        null
    }
    return thread_body_parts(
        timestamp = ts,
        body_html = html,
        body = display_body,
        preview = thread_card_preview(html, display_body).clip_units(80),
        body_plain_fallback = plain_fallback,
    )
}

fun thread_message_to_mock(msg: org.astermail.android.mail.ThreadMessageDecrypted): ThreadMessage =
    thread_message_from_parts(msg, thread_body_parts_of(msg))

internal fun thread_message_from_parts(
    msg: org.astermail.android.mail.ThreadMessageDecrypted,
    parts: thread_body_parts,
): ThreadMessage {
    val ts = parts.timestamp
    val html = parts.body_html
    val display_body = parts.body
    return ThreadMessage(
        id = msg.id,
        sender_name = msg.sender_name.ifBlank { msg.sender_email.substringBefore('@') },
        sender_email = msg.sender_email,
        to_label = msg.to_label,
        to_addresses = msg.to_addresses,
        cc_addresses = msg.cc_addresses,
        bcc_addresses = msg.bcc_addresses,
        timestamp = ts,
        body = display_body,
        body_html = html,
        is_encrypted = msg.is_encrypted,
        trackers_blocked = 0,
        is_read = msg.is_read,
        preview = parts.preview,
        body_plain_fallback = parts.body_plain_fallback,
        raw_headers = msg.raw_headers,
        is_undecryptable = msg.is_undecryptable,
        is_sealed_to_missing_keys = msg.is_sealed_to_missing_keys,
        display_sender_name = msg.display_sender_name,
        display_sender_email = msg.display_sender_email,
        is_body_pending = msg.is_body_pending,
        item_type = msg.raw_item.item_type ?: "received",
        spf_result = msg.raw_item.spf_result,
        dkim_result = msg.raw_item.dkim_result,
        dmarc_result = msg.raw_item.dmarc_result,
        sender_verified_domain = if (msg.raw_item.sender_verified == true) msg.raw_item.sender_verified_domain?.takeIf { it.isNotBlank() } else null,
        is_external = msg.raw_item.is_external ?: false,
        system_origin = msg.raw_item.system_origin ?: false,
        has_recipient_key = msg.raw_item.has_recipient_key,
        pgp_encrypted = msg.pgp_encrypted,
        pgp_signature = msg.pgp_signature,
        signed_sender_name = msg.signed_sender_name,
        send_status = msg.raw_item.send_status,
        send_error = msg.raw_item.send_error,
        trust_message = thread_message_trust_message(msg),
        pending_send_at_ms = msg.pending_send_at_ms,
        sent_encryption_scope = msg.sent_encryption_scope,
        is_trashed = msg.is_trashed,
        e2e_verified = msg.e2e_verified,
        own_sealed = msg.own_sealed,
        routing_token = msg.raw_item.routing_token?.takeIf { (msg.raw_item.item_type ?: "received") == "received" },
        attachments = optimistic_message_attachments(msg),
    )
}

internal fun optimistic_message_attachments(msg: org.astermail.android.mail.ThreadMessageDecrypted): List<MessageAttachment> {
    val pending_id = org.astermail.android.mail.optimistic_send_pending_id(msg.id) ?: return emptyList()
    return msg.draft_attachments.mapIndexed { index, file ->
        MessageAttachment(
            id = org.astermail.android.mail.optimistic_attachment_id(pending_id, index),
            filename = file.name,
            content_type = file.mime_type,
            size_bytes = file.size_bytes,
        )
    }
}

private const val PGP_ARMOR_MARKER = "-----BEGIN PGP"

internal fun select_display_html(body_text: String, body_html: String?): String? {
    if (body_html.isNullOrBlank()) return null
    val text_was_decrypted = body_text.isNotBlank() && !body_text.contains(PGP_ARMOR_MARKER)
    if (!text_was_decrypted) return body_html
    val html_adds_nothing = body_html.contains(PGP_ARMOR_MARKER) || org.astermail.android.mail.html_shows_nothing(body_html)
    return if (html_adds_nothing) null else body_html
}

private val PATCH_MARKER = Regex("^(?:diff --git |@@ -\\d)", RegexOption.MULTILINE)

internal fun select_display_body(body_text: String, html: String?): String = when {
    body_text.isBlank() && html != null -> org.astermail.android.mail.html_to_plain_text(html)
    body_text.contains(PGP_ARMOR_MARKER) || PATCH_MARKER.containsMatchIn(body_text) -> body_text
    org.astermail.android.mail.looks_like_html_body(body_text) -> org.astermail.android.mail.html_to_plain_text(body_text)
    html != null && org.astermail.android.mail.has_leading_css(body_text) -> org.astermail.android.mail.html_to_plain_text(html)
    html != null && is_flattened_copy_of(body_text, html) -> org.astermail.android.mail.html_to_plain_text(html)
    else -> body_text
}

private fun is_flattened_copy_of(body_text: String, html: String): Boolean =
    !body_text.contains('\n') && body_text == org.astermail.android.mail.strip_body_html(html)

fun thread_message_with_attachments(
    msg: ThreadMessage,
    attachments: List<MessageAttachment>,
): ThreadMessage {
    return msg.copy(
        attachments = attachments.map { attachment ->
            val shows_unverified = attachment_shows_unverified(msg, attachment)
            if (attachment.is_unverified == shows_unverified) attachment
            else attachment.copy(is_unverified = shows_unverified)
        },
    )
}

private val re_strip_style = Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE)
private val re_strip_script = Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE)
private val re_strip_br = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val re_strip_tag = Regex("<[^>]+>")
private val re_strip_blank_lines = Regex("\\n{3,}")
private val re_strip_spaces = Regex("[ \\t]+")

private fun strip_html_simple(text: String): String {
    if (text.indexOf('<') < 0 && text.indexOf('&') < 0) {
        return text.replace(re_strip_blank_lines, "\n\n").replace(re_strip_spaces, " ").trim()
    }
    var t = text
    t = t.replace(re_strip_style, "")
    t = t.replace(re_strip_script, "")
    t = t.replace(re_strip_br, "\n")
    t = t.replace(re_strip_tag, "")
    t = t.replace("&nbsp;", " ")
    t = t.replace("&amp;", "&")
    t = t.replace("&lt;", "<")
    t = t.replace("&gt;", ">")
    t = t.replace("&quot;", "\"")
    t = t.replace("&#39;", "'")
    t = t.replace(re_strip_blank_lines, "\n\n")
    t = t.replace(re_strip_spaces, " ")
    return t.trim()
}

object AsterTimePreferences {
    @Volatile
    var use_24h: Boolean = false
        private set

    private val generation_state = androidx.compose.runtime.mutableIntStateOf(0)

    var generation: Int
        get() = generation_state.intValue
        private set(value) {
            generation_state.intValue = value
        }

    @Volatile
    var time_zone: TimeZone? = null
        private set

    @Volatile
    private var last_day_stamp: Long = day_stamp(System.currentTimeMillis())

    private fun day_stamp(now_ms: Long): Long {
        val calendar = account_calendar().apply { timeInMillis = now_ms }
        return calendar.get(Calendar.YEAR) * 1000L + calendar.get(Calendar.DAY_OF_YEAR)
    }

    @Synchronized
    fun note_clock(now_ms: Long = System.currentTimeMillis()) {
        val stamp = day_stamp(now_ms)
        if (stamp == last_day_stamp) return
        last_day_stamp = stamp
        generation += 1
    }

    @Volatile
    private var device_use_24h: Boolean = false

    @Volatile
    private var account_time_format: String? = null

    @Volatile
    var account_date_format: String? = null
        private set

    @Volatile
    var relative_dates: Boolean = true
        private set

    @Synchronized
    fun set_use_24h(value: Boolean) {
        device_use_24h = value
        apply_resolved_use_24h()
    }

    @Synchronized
    fun set_account_time_format(value: String?) {
        val normalized = when (value) {
            "12h", "24h" -> value
            else -> null
        }
        if (normalized == account_time_format) return
        account_time_format = normalized
        apply_resolved_use_24h()
    }

    @Synchronized
    fun set_account_date_format(value: String?) {
        val normalized = when (value) {
            DATE_FORMAT_MONTH_FIRST, DATE_FORMAT_DAY_FIRST, DATE_FORMAT_YEAR_FIRST -> value
            else -> null
        }
        if (normalized == account_date_format) return
        account_date_format = normalized
        generation += 1
    }

    @Volatile
    var account_week_start: Int? = null
        private set

    @Synchronized
    fun set_account_week_start(value: String?) {
        account_week_start = WeekStart.day_of_week(value)
    }

    fun first_day_of_week(): Int = WeekStart.resolve(account_week_start, account_calendar().firstDayOfWeek)

    @Synchronized
    fun set_account_relative_dates(value: Boolean) {
        if (value == relative_dates) return
        relative_dates = value
        generation += 1
    }

    @Synchronized
    fun set_account_time_zone(value: String?) {
        val resolved = resolve_time_zone(value)
        if (resolved?.id == time_zone?.id) return
        time_zone = resolved
        generation += 1
    }

    fun account_calendar(): Calendar {
        return time_zone?.let { Calendar.getInstance(it) } ?: Calendar.getInstance()
    }

    fun account_zone_id(): java.time.ZoneId {
        return time_zone?.toZoneId() ?: java.time.ZoneId.systemDefault()
    }

    private fun resolve_time_zone(value: String?): TimeZone? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "auto") return null
        if (!TimeZone.getAvailableIDs().contains(trimmed)) return null
        return TimeZone.getTimeZone(trimmed)
    }

    private fun apply_resolved_use_24h() {
        val resolved = when (account_time_format) {
            "24h" -> true
            "12h" -> false
            else -> device_use_24h
        }
        if (resolved == use_24h) return
        use_24h = resolved
        generation += 1
    }
}

private class cached_date_format(
    val generation: Int,
    val locale: Locale,
    val format: SimpleDateFormat,
)

private val time_of_day_holder = ThreadLocal<cached_date_format>()
private val weekday_holder = ThreadLocal<cached_date_format>()
private val short_date_holder = ThreadLocal<cached_date_format>()
private val long_date_holder = ThreadLocal<cached_date_format>()
private val full_datetime_holder = ThreadLocal<cached_date_format>()
private val short_datetime_holder = ThreadLocal<cached_date_format>()

private fun localized_format(
    holder: ThreadLocal<cached_date_format>,
    skeleton_12h: String,
    skeleton_24h: String,
): SimpleDateFormat {
    val locale = Locale.getDefault()
    val generation = AsterTimePreferences.generation
    val cached = holder.get()
    if (cached != null && cached.generation == generation && cached.locale == locale) {
        return cached.format
    }
    val skeleton = if (AsterTimePreferences.use_24h) skeleton_24h else skeleton_12h
    val pattern = display_date_pattern(locale, skeleton, AsterTimePreferences.account_date_format)
    val format = SimpleDateFormat(pattern, locale)
    AsterTimePreferences.time_zone?.let { format.timeZone = it }
    holder.set(cached_date_format(generation, locale, format))
    return format
}

internal fun account_date_pattern(skeleton: String): String? =
    date_pattern_for(AsterTimePreferences.account_date_format, skeleton)

internal fun date_pattern_for(preference: String?, skeleton: String): String? {
    if (preference == null || !skeleton.contains("d")) return null
    val with_year = skeleton.startsWith("y")
    val date_part = when (preference) {
        DATE_FORMAT_YEAR_FIRST -> "yyyy-MM-dd"
        DATE_FORMAT_DAY_FIRST -> if (with_year) "d MMM yyyy" else "d MMM"
        else -> if (with_year) "MMM d, yyyy" else "MMM d"
    }
    val time_part = when {
        skeleton.endsWith("hm") -> " h:mm a"
        skeleton.endsWith("Hm") -> " HH:mm"
        else -> ""
    }
    return date_part + time_part
}

internal fun display_date_pattern(locale: Locale, skeleton: String, preference: String?): String =
    date_pattern_for(preference, skeleton)
        ?: android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)

const val DATE_FORMAT_MONTH_FIRST = "MM/DD/YYYY"
const val DATE_FORMAT_DAY_FIRST = "DD/MM/YYYY"
const val DATE_FORMAT_YEAR_FIRST = "YYYY-MM-DD"

private val quoted_date_text = Regex("'[^']*'")

internal fun device_date_format(locale: Locale): String {
    val order = display_date_pattern(locale, "yMMMd", null)
        .replace(quoted_date_text, "")
        .filter { it in "yMLd" }
    return when {
        order.startsWith("y") -> DATE_FORMAT_YEAR_FIRST
        order.startsWith("d") -> DATE_FORMAT_DAY_FIRST
        else -> DATE_FORMAT_MONTH_FIRST
    }
}

fun date_format_sample(preference: String, locale: Locale, millis: Long): String {
    val format = SimpleDateFormat(display_date_pattern(locale, "MMMd", preference), locale)
    AsterTimePreferences.time_zone?.let { format.timeZone = it }
    return format.format(Date(millis))
}

private fun time_of_day_format() = localized_format(time_of_day_holder, "hm", "Hm")

private fun weekday_format() = localized_format(weekday_holder, "EEE", "EEE")

private fun short_date_format() = localized_format(short_date_holder, "MMMd", "MMMd")

private fun long_date_format() = localized_format(long_date_holder, "yMMMd", "yMMMd")

private fun short_datetime_format() =
    localized_format(short_datetime_holder, "MMMdhm", "MMMdHm")

private fun full_datetime_format() =
    localized_format(full_datetime_holder, "yMMMdhm", "yMMMdHm")

private fun start_of_day_millis(source: Calendar): Long {
    val start = source.clone() as Calendar
    start.set(Calendar.HOUR_OF_DAY, 0)
    start.set(Calendar.MINUTE, 0)
    start.set(Calendar.SECOND, 0)
    start.set(Calendar.MILLISECOND, 0)
    return start.timeInMillis
}

private fun calendar_days_between(from: Calendar, to: Calendar): Int {
    val span = start_of_day_millis(to) - start_of_day_millis(from)
    return Math.round(span / 86_400_000.0).toInt()
}

fun Long.format_relative_time(yesterday_label: String = "Yesterday"): String {
    val now = AsterTimePreferences.account_calendar()
    val then = AsterTimePreferences.account_calendar()
        .apply { timeInMillis = this@format_relative_time }
    val same_year = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
    val same_day = same_year && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    if (!AsterTimePreferences.relative_dates) {
        val absolute = if (same_year) short_date_format() else long_date_format()
        return absolute.format(Date(this))
    }
    if (same_day) {
        return time_of_day_format().format(Date(this))
    }
    val yesterday = AsterTimePreferences.account_calendar()
        .apply { add(Calendar.DAY_OF_YEAR, -1) }
    val is_yesterday = yesterday.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        yesterday.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    if (is_yesterday) return yesterday_label
    val diff_days = calendar_days_between(then, now)
    if (diff_days in 2..6) {
        return weekday_format().format(Date(this))
    }
    val formatter = if (same_year) short_date_format() else long_date_format()
    return formatter.format(Date(this))
}

fun Long.format_message_time(yesterday_label: String = "Yesterday"): String {
    if (AsterTimePreferences.relative_dates) return format_relative_time(yesterday_label)
    val now = AsterTimePreferences.account_calendar()
    val then = AsterTimePreferences.account_calendar().apply { timeInMillis = this@format_message_time }
    val formatter = if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR)) short_datetime_format()
        else full_datetime_format()
    return formatter.format(Date(this))
}

fun Long.format_full_datetime(): String {
    return full_datetime_format().format(Date(this))
}

internal fun exact_date_pattern(locale: Locale, use_24h: Boolean, preference: String?): String {
    val date = date_pattern_for(preference, "yMMMd")
        ?: return android.text.format.DateFormat.getBestDateTimePattern(
            locale,
            if (use_24h) "yMMMdHmsz" else "yMMMdhmsz",
        )
    return date + if (use_24h) " HH:mm:ss z" else " h:mm:ss a z"
}

fun Long.format_exact_datetime(): String {
    val locale = Locale.getDefault()
    val pattern = exact_date_pattern(locale, AsterTimePreferences.use_24h, AsterTimePreferences.account_date_format)
    val format = SimpleDateFormat(pattern, locale)
    AsterTimePreferences.time_zone?.let { format.timeZone = it }
    return format.format(Date(this))
}

fun Long.format_long_date(): String {
    return long_date_format().format(Date(this))
}

fun subject_prefix(original: String, mode: String): String {
    val trimmed = original.trim()
    return clamp_subject(
        when (mode) {
            "forward" -> if (trimmed.startsWith("Fwd:", ignoreCase = true)) trimmed else "Fwd: $trimmed"
            else -> if (trimmed.startsWith("Re:", ignoreCase = true)) trimmed else "Re: $trimmed"
        },
    )
}

data class ComposePrefill(
    val to_chips: List<String>,
    val subject: String,
    val body: String,
    val cc_chips: List<String> = emptyList(),
)
