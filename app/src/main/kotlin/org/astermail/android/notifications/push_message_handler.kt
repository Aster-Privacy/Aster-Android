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

package org.astermail.android.notifications

import android.content.Context
import dagger.hilt.android.EntryPointAccessors
import org.astermail.android.mail.ReactionFrame
import org.astermail.android.mail.safe_display_text
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

enum class PushResult { Shown, NeedsFetch, Ignore }

private const val max_alert_field_length = 96

private const val PUSH_AVATAR_GRACE_MS = 500L

internal fun sanitize_alert_field(raw: String): String {
    val collapsed = raw
        .filter { it.code in 0x20..0x7e || it.code > 0xa0 }
        .replace(Regex("\\s+"), " ")
        .trim()
    return if (collapsed.length > max_alert_field_length) {
        collapsed.take(max_alert_field_length)
    } else {
        collapsed
    }
}

internal fun push_forwarding_auth(payload: JSONObject): org.astermail.android.ui.mail.ForwardingAuthResults? {
    val auth = org.astermail.android.ui.mail.ForwardingAuthResults(
        dkim_result = payload.optString("dkim_result", "").ifBlank { null },
        dmarc_result = payload.optString("dmarc_result", "").ifBlank { null },
        sender_aligned = if (payload.has("sender_aligned")) payload.optBoolean("sender_aligned", false) else null,
    )
    return auth.takeIf { it.dkim_result != null || it.dmarc_result != null || it.sender_aligned != null }
}

internal fun push_received_at(payload: JSONObject): String? =
    payload.optString("created_at", "").trim().takeIf { it.isNotEmpty() }

private fun signal_mail_refresh(context: Context) {
    runCatching {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            MailPollingWorker.MailRepositoryEntryPoint::class.java,
        ).mail_repository().signal_new_mail()
    }
}

fun handle_reaction_changed(context: Context, frame: ReactionFrame) {
    signal_mail_refresh(context)
    if (!frame.clears_unseen) return
    MailPollingWorker.clear_reaction_notifications(
        context,
        frame.thread_token,
        listOfNotNull(frame.target_mail_item_id),
    )
}

fun handle_reaction_added(context: Context, frame: ReactionFrame): PushResult {
    signal_mail_refresh(context)
    if (MailPollingWorker.is_quiet_hours_now(context)) return PushResult.Ignore
    if (
        !MailPollingWorker.is_notify_new_email(context) &&
        !MailPollingWorker.is_notify_replies(context)
    ) {
        return PushResult.Ignore
    }
    val target = frame.target_mail_item_id ?: return PushResult.NeedsFetch
    val entry = try {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            MailPollingWorker.MailRepositoryEntryPoint::class.java,
        )
    } catch (_: Throwable) {
        return PushResult.NeedsFetch
    }
    val app_lock_hides = runCatching { entry.app_lock_store().hides_notification_content() }.getOrDefault(true)
    val is_locked = org.astermail.android.security.LockdownStore.is_enabled(context) || app_lock_hides
    if (!is_locked) {
        if (MailPollingWorker.protected_folder_tokens(context)?.isEmpty() != true) return PushResult.NeedsFetch
        if (MailPollingWorker.muted_folder_tokens(context).isNotEmpty()) return PushResult.NeedsFetch
        if (MailPollingWorker.muted_notification_categories(context).isNotEmpty()) return PushResult.NeedsFetch
    }
    val keys = listOf(
        MailPollingWorker.reaction_claim_key(frame.thread_token, target),
        MailPollingWorker.reaction_claim_key(null, target),
    ).distinct()
    val claimed = keys.map { MailPollingWorker.claim_item_notification(context, it) }
    if (claimed.any { !it }) return PushResult.Ignore
    if (!MailPollingWorker.show_reaction(context, target, opens_target = !is_locked)) {
        keys.forEach { MailPollingWorker.release_item_notification(context, it) }
        return PushResult.Ignore
    }
    return PushResult.Shown
}

fun post_push_generic(
    context: Context,
    item_id: String,
    show: () -> Boolean = { MailPollingWorker.show_generic(context, 1) },
): PushResult {
    if (!MailPollingWorker.claim_push_generic(context, item_id)) return PushResult.Ignore
    if (show()) {
        MailPollingWorker.note_push_notification_posted(context)
    } else if (item_id.isNotBlank()) {
        MailPollingWorker.release_item_notification(context, item_id)
    }
    return PushResult.Shown
}

private fun show_sign_in_alert(context: Context, push: sign_in_alert_push): PushResult =
    handle_sign_in_alert_push(
        push = push,
        claim = { NotificationDedupe.claim_event(context, it) },
        seen = { NotificationDedupe.has_event(context, it) },
        note = {
            NotificationDedupe.note_sign_in_alert(context, it.session_id, it.time)
            replace_guard_notice_mail(context)
        },
        enqueue = {
            LoginAlertNotifier.enqueue(
                context = context,
                session_id = it.session_id,
                device = it.device,
                browser = it.browser,
                location = it.location,
                time = it.time,
            )
        },
    )

private fun replace_guard_notice_mail(context: Context) {
    val taken = NotificationDedupe.take_system_mail(context)
    if (taken.isNotEmpty()) MailPollingWorker.cancel_notification_ids(context, taken)
}

private fun handle_guard_notice_mail(context: Context, item_id: String, guard_payload: JSONObject): PushResult {
    signal_mail_refresh(context)
    MailPollingWorker.claim_item_notification(context, item_id)
    val result = org.astermail.android.guard.handle_guard_push(
        payload = guard_payload,
        known_accounts = { guard_known_accounts(context) },
        claim = { NotificationDedupe.claim_event(context, it) },
        enqueue = { LoginAlertNotifier.enqueue_guard(context, it) },
        marks = NotificationDedupe.guard_marks(context),
        replace_notice_mail = { replace_guard_notice_mail(context) },
    )
    NotificationDedupe.clear_guard_notice_mark(context)
    return result
}

internal const val MAIL_READ_PUSH_TYPE = "mail_read"
internal const val MAX_READ_PUSH_ITEM_IDS = 100

internal fun read_elsewhere_item_ids(payload: JSONObject): List<String> {
    val raw = payload.optJSONArray("item_ids") ?: return emptyList()
    val limit = minOf(raw.length(), MAX_READ_PUSH_ITEM_IDS)
    return (0 until limit)
        .map { raw.optString(it) }
        .filter { MailPollingWorker.is_valid_notified_item_id(it) }
        .distinct()
}

internal fun read_elsewhere_notification_ids(
    item_ids: List<String>,
    shown: Map<String, Int>,
): Set<Int> = item_ids.mapNotNull { shown[it] }.toSet()

internal fun handle_read_elsewhere_push(context: Context, payload: JSONObject): PushResult {
    val item_ids = read_elsewhere_item_ids(payload)
    if (item_ids.isEmpty()) {
        MailPollingWorker.enqueue_reconcile(context)
        return PushResult.Ignore
    }
    val stale = read_elsewhere_notification_ids(item_ids, MailPollingWorker.active_message_item_ids(context))
    if (stale.isNotEmpty()) MailPollingWorker.cancel_notification_ids(context, stale)
    return PushResult.Ignore
}

internal fun is_mutation_wake(type: String, reason: String): Boolean =
    type == "wake" && reason == "mutation"

fun handle_push_payload(context: Context, payload: String): PushResult {
    val obj = JSONObject(payload)
    val type = obj.optString("type")
    if (type == "test") {
        MailPollingWorker.show_generic(context, 1)
        return PushResult.Shown
    }
    parse_login_alert_push(obj)?.let { return show_sign_in_alert(context, it) }
    if (type == LOGIN_ALERT_PUSH_TYPE) return PushResult.Ignore
    if (type == org.astermail.android.guard.GUARD_PUSH_TYPE) {
        return org.astermail.android.guard.handle_guard_push(
            payload = obj,
            known_accounts = { guard_known_accounts(context) },
            claim = { NotificationDedupe.claim_event(context, it) },
            enqueue = { LoginAlertNotifier.enqueue_guard(context, it) },
            marks = NotificationDedupe.guard_marks(context),
            replace_notice_mail = { replace_guard_notice_mail(context) },
        )
    }
    if (type == MAIL_READ_PUSH_TYPE) return handle_read_elsewhere_push(context, obj)
    if (type != "new_mail" && type != "wake") return PushResult.Ignore
    sign_in_notice_push(obj)?.let { push ->
        signal_mail_refresh(context)
        MailPollingWorker.claim_item_notification(context, obj.optString("item_id", ""))
        return show_sign_in_alert(context, push)
    }
    org.astermail.android.guard.guard_notice_payload(obj)?.let { guard_payload ->
        return handle_guard_notice_mail(context, obj.optString("item_id", ""), guard_payload)
    }
    runCatching {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            MailPollingWorker.MailRepositoryEntryPoint::class.java,
        ).mail_repository().signal_new_mail()
    }
    if (is_mutation_wake(type, obj.optString("reason"))) return PushResult.Ignore
    if (MailPollingWorker.is_quiet_hours_now(context)) return PushResult.Ignore
    if (
        !MailPollingWorker.is_notify_new_email(context) &&
        !MailPollingWorker.is_notify_replies(context)
    ) {
        return PushResult.Ignore
    }
    val entry = try {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            MailPollingWorker.MailRepositoryEntryPoint::class.java,
        )
    } catch (_: Throwable) {
        return PushResult.NeedsFetch
    }
    val app_lock_hides = runCatching { entry.app_lock_store().hides_notification_content() }.getOrDefault(true)
    if (org.astermail.android.security.LockdownStore.is_enabled(context) || app_lock_hides) {
        val pushed_item_id = obj.optString("item_id", "")
        if (runCatching { entry.mail_repository().keys_locked() }.getOrDefault(false)) {
            return post_push_generic(context, pushed_item_id)
        }
        if (
            MailPollingWorker.locked_push_needs_fetch(
                MailPollingWorker.muted_notification_categories(context),
                MailPollingWorker.muted_folder_tokens(context),
            )
        ) {
            return PushResult.NeedsFetch
        }
        return post_push_generic(context, pushed_item_id)
    }
    if (type == "wake") return PushResult.NeedsFetch
    if (MailPollingWorker.protected_folder_tokens(context)?.isEmpty() != true) {
        return PushResult.NeedsFetch
    }
    if (MailPollingWorker.muted_folder_tokens(context).isNotEmpty()) {
        return PushResult.NeedsFetch
    }
    if (MailPollingWorker.muted_notification_categories(context).isNotEmpty()) {
        return PushResult.NeedsFetch
    }
    val item_id = obj.optString("item_id", "")
    if (item_id.isBlank()) return PushResult.NeedsFetch
    if (MailPollingWorker.was_item_notified(context, item_id)) {
        return PushResult.Ignore
    }
    val encrypted_envelope = obj.optString("encrypted_envelope", "").takeIf { it.isNotBlank() }
        ?: return PushResult.NeedsFetch
    val envelope_nonce = obj.optString("envelope_nonce", "").takeIf { it.isNotBlank() }
    val repo = entry.mail_repository()
    val envelope = repo.decrypt_envelope_public(
        encrypted_envelope,
        envelope_nonce,
        item_id,
        allow_external_pgp = org.astermail.android.crypto.ExternalPgpKeyCodec.allows_item_type(
            obj.optString("item_type", "").ifBlank { null },
        ),
        received_at = push_received_at(obj),
    )
        ?: return PushResult.NeedsFetch
    if (envelope.is_undecryptable) return PushResult.NeedsFetch
    if (
        NotificationDedupe.is_sign_in_alert_mail(
            NotificationDedupe.sign_in_marker(context),
            envelope.from_email,
            envelope.sent_at.orEmpty(),
        ) ||
        NotificationDedupe.claim_guard_notice_mail(context, envelope.from_email)
    ) {
        MailPollingWorker.claim_item_notification(context, item_id)
        return PushResult.Ignore
    }
    if (!MailPollingWorker.is_envelope_notifiable_by_type(context, envelope)) {
        return PushResult.Ignore
    }
    val forwarding = push_forwarding_auth(obj)?.let { auth ->
        org.astermail.android.ui.mail.resolve_forwarding_display(
            envelope.from_email,
            envelope.raw_headers,
            auth,
        )
    }
    val shown_email = forwarding?.display_sender_email ?: envelope.from_email
    runCatching {
        runBlocking {
            warm_saved_names(org.astermail.android.security.SenderTrustStore::contacts_ready) {
                entry.notification_contacts().get().warm_sender_trust()
            }
        }
    }
    val trust_context = org.astermail.android.security.SenderTrustStore.context.value
    val shown_name = org.astermail.android.security.notification_sender_name(
        forwarding?.display_sender_name ?: envelope.from_name,
        shown_email,
        trust_context.own_addresses,
        trust_context.contacts,
    )
    val trust_message = push_trust_message(
        item_type = obj.optString("item_type", "").ifBlank { null },
        is_external = if (obj.has("is_external")) obj.optBoolean("is_external", true) else null,
        sender_name = envelope.from_name,
        sender_email = envelope.from_email,
        display_sender_name = forwarding?.display_sender_name,
        display_sender_email = forwarding?.display_sender_email,
        sender_verification = envelope.sender_verification,
    )
    val sender = safe_display_text(push_sender_name(trust_message, shown_name.ifBlank { shown_email }))
    val subject = safe_display_text(envelope.subject)
    if (sender.isBlank() || subject.isBlank()) return PushResult.NeedsFetch
    val notification_id = if (item_id.isNotBlank()) {
        MailPollingWorker.message_notification_id(item_id.hashCode())
    } else {
        MailPollingWorker.message_notification_id(System.currentTimeMillis().toInt())
    }
    if (!MailPollingWorker.claim_item_notification(context, item_id)) {
        return PushResult.Ignore
    }
    val shown = runCatching {
        MailPollingWorker.show_message(
            context = context,
            sender = sender,
            subject = subject,
            preview = repo.notification_preview(envelope),
            message_id = notification_id,
            item_id = item_id,
            sender_email = envelope.from_email,
            system_mail = org.astermail.android.mail.is_system_mail(
                obj.optBoolean("system_origin", false),
                obj.optBoolean("is_external", true),
            ),
            large_icon = push_large_icon(
                context = context,
                repo = repo,
                entry = entry,
                trust_message = trust_message,
                shown_email = shown_email,
                shown_name = sender,
            ),
        )
    }.isSuccess
    if (!shown) {
        MailPollingWorker.release_item_notification(context, item_id)
        return PushResult.NeedsFetch
    }
    MailPollingWorker.note_push_notification_posted(context)
    if (push_needs_sender_check(trust_message, shown_name, shown_email)) {
        MailPollingWorker.enqueue_upgrade(context, item_id)
    }
    return PushResult.Shown
}

private fun push_large_icon(
    context: Context,
    repo: org.astermail.android.mail.MailRepository,
    entry: MailPollingWorker.MailRepositoryEntryPoint,
    trust_message: org.astermail.android.security.SenderTrustMessage?,
    shown_email: String,
    shown_name: String,
): android.graphics.Bitmap? = runCatching {
    val settings = notification_avatar_settings(context, runCatching { repo.cached_avatar_preferences() }.getOrNull())
    val offline = { NotificationAvatars.offline_icon(context, push_avatar_plan(shown_email, shown_name, settings)) }
    if (trust_message == null || !settings.show_pictures) return@runCatching offline()
    runBlocking {
        withTimeoutOrNull(NOTIFICATION_AVATAR_RUN_BUDGET_MS + PUSH_AVATAR_GRACE_MS) {
            val budget = NotificationAvatarBudget()
            prepare_sender_avatars(
                settings = settings,
                content_hidden = false,
                trust_budget = NotificationAvatarBudget(),
                picture_budget = budget,
                ready = org.astermail.android.security.SenderTrustStore::contacts_ready,
                warm = { entry.notification_contacts().get().warm_sender_trust() },
                prefetch = {
                    avatar_prefetch_email(trust_message, shown_email)?.let { email ->
                        org.astermail.android.mail.AsterProfileResolverHolder.shared?.resolve_pictures(listOf(email))
                    }
                },
            )
            val plan = runCatching {
                plan_notification_avatar(
                    notification_avatar_facts(
                        message = trust_message,
                        shown_email = shown_email,
                        shown_name = shown_name,
                        undecryptable = false,
                        system_sender = false,
                        settings = settings,
                        content_hidden = false,
                        trust_context = org.astermail.android.security.SenderTrustStore.context.value,
                        trust_context_ready = org.astermail.android.security.SenderTrustStore.contacts_ready(),
                    ),
                )
            }.getOrElse { push_avatar_plan(shown_email, shown_name, settings) }
            NotificationAvatars.large_icon(context, plan, budget)
        }
    } ?: offline()
}.getOrNull()

private fun guard_known_accounts(context: Context): List<String> =
    dagger.hilt.android.EntryPointAccessors.fromApplication(
        context.applicationContext,
        LoginAlertNotifier.GuardAlertEntryPoint::class.java,
    ).account_store().get_all().map { it.id }
