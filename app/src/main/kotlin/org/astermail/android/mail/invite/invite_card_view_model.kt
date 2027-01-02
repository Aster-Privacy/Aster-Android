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


package org.astermail.android.mail.invite

import android.content.Context
import android.util.Base64
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.R
import org.astermail.android.api.send.ExternalAttachmentPayload
import org.astermail.android.localized_api_error
import org.astermail.android.mail.E2eEncryptionException
import org.astermail.android.mail.EncryptionRequiredException
import org.astermail.android.mail.ExternalKeyChangedException
import org.astermail.android.mail.ExternalKeyPinUnavailableException
import org.astermail.android.mail.MailRepository
import org.astermail.android.mail.ratchet.PostQuantumUnavailableException
import org.astermail.android.mail.ratchet.RatchetIdentityPinException
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.mail.MessageAttachment

private const val invite_answer_prefs = "aster_invite_answers"

enum class invite_load_state { idle, loading, none, ready }

data class invite_card_input(
    val email_id: String,
    val sender_email: String?,
    val body: String?,
    val html: String?,
    val attachments: List<MessageAttachment>,
    val item_type: String,
    val is_external: Boolean,
    val system_origin: Boolean,
    val dmarc_result: String?,
    val timestamp: Long,
    val sender_identity_mismatch: Boolean,
    val e2e_verified: Boolean,
    val routing_token: String? = null,
    val recipients: List<String> = emptyList(),
) {
    val key: String
        get() = listOf(
            email_id,
            sender_email.orEmpty(),
            body?.hashCode()?.toString().orEmpty(),
            html?.hashCode()?.toString().orEmpty(),
            attachments.joinToString(",") { it.id },
            item_type,
            sender_identity_mismatch.toString(),
            e2e_verified.toString(),
        ).joinToString("|")
}

data class invite_identity_context(
    val self_email: String,
    val self_name: String?,
    val options: List<invite_sender_option>,
    val own: invite_own_addresses,
    val catch_all_enabled: Boolean,
    val routing_tokens: Map<String, String> = emptyMap(),
    val identities_incomplete: Boolean = false,
)

data class invite_key_review(
    val account: String,
    val contact: String,
    val fingerprint: String,
    val kind: org.astermail.android.mail.ratchet.AccountKeyReviewKind =
        org.astermail.android.mail.ratchet.AccountKeyReviewKind.UNCONFIRMED,
)

data class invite_card_state(
    val load: invite_load_state = invite_load_state.idle,
    val email_id: String = "",
    val sender_email: String? = null,
    val message: itip_message? = null,
    val event: invite_stored_event? = null,
    val series: invite_stored_event? = null,
    val provenance: invite_provenance = untrusted_provenance,
    val sender_proven: Boolean = false,
    val is_own_copy: Boolean = false,
    val calendar_ok: Boolean = false,
    val stored_answer: invite_answer? = null,
    val optimistic: String? = null,
    val calendar_note: Boolean = false,
    val is_busy: Boolean = false,
    @StringRes val reply_note: Int? = null,
    val pending_response: String? = null,
    val compare_contact: String? = null,
    val key_review: invite_key_review? = null,
    val routing_token: String? = null,
    val recipients: List<String> = emptyList(),
    val chosen_sender: String? = null,
)

fun invite_card_state.reply_identity_for(context: invite_identity_context): invite_reply_identity? {
    val current = message ?: return null
    return reply_identity(
        context.options,
        invite_reply_addresses(current, event),
        context.self_email,
        context.self_name,
        context.own,
        context.catch_all_enabled,
        routed_address = routing_token?.let { context.routing_tokens[it.trim()] },
        recipients = recipients,
        chosen = chosen_sender,
        identities_incomplete = context.identities_incomplete,
    )
}

fun invite_card_state.view(context: invite_identity_context): invite_view? {
    val message = message ?: return null
    return derive_invite_view(
        invite_view_input(
            message = message,
            event = event,
            series = series,
            provenance = provenance,
            is_own_copy = is_own_copy,
            stored_answer = stored_answer,
            optimistic = optimistic,
            sender_email = sender_email,
            self_email = context.self_email,
            own = context.own,
        ),
    )
}

@StringRes
fun invite_response_label(response: String): Int = when (response) {
    attendee_response.accepted -> R.string.itip_attendee_accepted
    attendee_response.tentative -> R.string.itip_attendee_tentative
    attendee_response.declined -> R.string.itip_attendee_declined
    else -> R.string.itip_attendee_pending
}

@StringRes
private fun invite_toast_message(kind: invite_toast_kind): Int = when (kind) {
    invite_toast_kind.save_failed -> R.string.itip_invite_save_failed
    invite_toast_kind.added -> R.string.itip_invite_added_toast
    invite_toast_kind.declined -> R.string.itip_invite_declined_toast
    invite_toast_kind.removed -> R.string.itip_invite_card_removed_toast
    invite_toast_kind.reply_sent -> R.string.itip_invite_card_reply_sent
    invite_toast_kind.calendar_failed -> R.string.itip_invite_card_calendar_failed
    invite_toast_kind.reply_address_unavailable -> R.string.itip_invite_card_reply_address_unavailable
    invite_toast_kind.reply_send_failed -> R.string.itip_invite_card_reply_send_failed
}

internal fun shown_invite_toast(
    kind: invite_toast_kind?,
    reply_limited: Boolean,
    asks_first: Boolean,
): invite_toast_kind? =
    kind?.takeUnless { it == invite_toast_kind.reply_send_failed && (reply_limited || asks_first) }

internal fun invite_reply_failure_text(context: Context, failure: Throwable, fallback: String): String {
    val causes = generateSequence(failure) { it.cause }.take(8).toList()
    causes.filterIsInstance<PostQuantumUnavailableException>().firstOrNull()?.let { refusal ->
        val (message, addresses) = when {
            refusal.downgraded.isNotEmpty() -> R.string.post_quantum_downgrade_message to refusal.downgraded
            refusal.unverified.isNotEmpty() -> R.string.post_quantum_unverified_message to refusal.unverified
            else -> R.string.post_quantum_unavailable_message to refusal.recipients
        }
        return fallback + " " + context.getString(message, addresses.joinToString(", "))
    }
    val explained = failure is EncryptionRequiredException || failure is E2eEncryptionException ||
        failure is ExternalKeyChangedException || failure is ExternalKeyPinUnavailableException ||
        causes.any { it is RatchetIdentityPinException }
    if (explained && !failure.message.isNullOrBlank() && failure !is RatchetIdentityPinException) {
        return failure.message.orEmpty()
    }
    return localized_api_error(context, failure, fallback)
}

private fun invite_party_label(party: itip_party): String {
    val name = party.display_name?.let { itip_js_trim(it) }.orEmpty()
    return if (name.isNotEmpty()) "$name <${party.email}>" else party.email
}

private fun invite_escape_html(value: String): String = buildString(value.length) {
    for (c in value) {
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            '\n' -> append("<br>")
            else -> append(c)
        }
    }
}

private fun decode_invite_bytes(bytes: ByteArray): String {
    val text = String(bytes, Charsets.UTF_8)
    return if (text.startsWith('\uFEFF')) text.substring(1) else text
}

@HiltViewModel
class invite_card_view_model @Inject constructor(
    private val calendar: invite_calendar_service,
    private val mail_repository: MailRepository,
    private val session_key_store: SessionKeyStore,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(invite_card_state())
    val state: StateFlow<invite_card_state> = _state.asStateFlow()

    private val answers: invite_answers by lazy {
        invite_answers(shared_prefs_answer_storage(context.getSharedPreferences(invite_answer_prefs, Context.MODE_PRIVATE)))
    }

    @Volatile
    private var identity = invite_identity_context("", null, emptyList(), invite_own_addresses(), false)
    private var loaded_key: String? = null
    private var load_job: Job? = null
    private var generation = 0L
    private var applied_reply: String? = null
    private var busy = false

    fun set_identity(value: invite_identity_context) {
        identity = value
    }

    private fun account_id(): String = session_key_store.get_user_id().orEmpty()

    private fun answer_target(message: itip_message) =
        invite_answer_target(
            account_id = account_id(),
            uid = message.uid,
            recurrence_id = message.recurrence_id,
            organizer = message.organizer?.email,
        )

    private fun toast(kind: invite_toast_kind, failure: Throwable? = null) {
        val text = context.getString(invite_toast_message(kind))
        app_toast.show(if (failure == null) text else invite_reply_failure_text(context, failure, text))
    }

    fun load(input: invite_card_input) {
        val key = input.key + "|" + identity.self_email
        if (key == loaded_key) return
        loaded_key = key
        load_job?.cancel()
        generation += 1
        val token = generation
        applied_reply = null
        busy = false
        val itip_attachments = input.attachments.filter { is_itip_attachment(it.filename, it.content_type) }
        val candidate = itip_attachments.isNotEmpty()
        _state.value = invite_card_state(
            load = if (candidate) invite_load_state.loading else invite_load_state.idle,
            email_id = input.email_id,
            sender_email = input.sender_email,
            routing_token = input.routing_token,
            recipients = input.recipients,
        )
        if (!candidate) return
        load_job = viewModelScope.launch {
            val parsed = read_message(itip_attachments, input)
            if (token != generation) return@launch
            if (parsed == null) {
                _state.update { it.copy(load = invite_load_state.none) }
                return@launch
            }
            val provenance = mail_item_provenance(
                invite_mail_facts(
                    item_type = input.item_type,
                    is_external = input.is_external,
                    system_origin = if (input.system_origin) "system" else null,
                    dmarc_result = input.dmarc_result,
                    created_at = itip_iso(input.timestamp),
                ),
                sender_identity_mismatch = input.sender_identity_mismatch,
            )
            val available = invite_guard { calendar.calendar_available() } ?: false
            val answer = invite_guard { withContext(Dispatchers.IO) { answers.read(answer_target(parsed)) } }
            var event: invite_stored_event? = null
            var series: invite_stored_event? = null
            if (available) {
                val own = identity.own
                val found = invite_guard {
                    calendar.with_session(write = false) { session ->
                        val store = invite_store(session, own)
                        val matched = store.find_message_event(parsed)
                        matched to (if (matched == null) store.find_series_master(parsed) else null)
                    }
                }
                event = found?.first
                series = found?.second
            }
            if (token != generation) return@launch
            _state.update {
                it.copy(
                    load = invite_load_state.ready,
                    message = parsed,
                    event = event,
                    series = series,
                    provenance = provenance,
                    sender_proven = invite_sender_proven(input.e2e_verified, input.is_external, input.sender_email),
                    is_own_copy = input.item_type == "sent",
                    calendar_ok = available,
                    stored_answer = answer,
                )
            }
            apply_incoming_reply(token)
        }
    }

    private suspend fun read_message(attachments: List<MessageAttachment>, input: invite_card_input): itip_message? {
        for (attachment in attachments.take(max_invite_attachments)) {
            if (attachment.size_bytes > max_invite_source_chars) continue
            val bytes = invite_guard {
                withContext(Dispatchers.IO) { mail_repository.download_attachment(attachment.id, attachment.mail_item_id, attachment.seq_num).getOrNull()?.second }
            } ?: continue
            if (bytes.size > max_invite_source_chars) continue
            val parsed = invite_guard {
                withContext(Dispatchers.Default) { parse_itip_message(decode_invite_bytes(bytes)) }
            }
            bytes.fill(0)
            if (parsed != null) return parsed
        }
        return null
    }

    private suspend fun apply_incoming_reply(token: Long) {
        val current = _state.value
        val message = current.message ?: return
        if (current.load != invite_load_state.ready || message.method != itip_method.reply || !current.calendar_ok) return
        val proven_sender = invite_proven_sender(current)
        val key = "${current.email_id}:${proven_sender.orEmpty()}"
        if (applied_reply == key) return
        applied_reply = key
        val event = current.event
        if (event == null) {
            _state.update { it.copy(reply_note = R.string.itip_invite_card_reply_no_event) }
            return
        }
        if (reply_from_sender(message, event.blob, proven_sender) == null) {
            _state.update { it.copy(reply_note = R.string.itip_invite_card_reply_unmatched) }
            return
        }
        val own = identity.own
        val self_email = identity.self_email
        val updated = invite_guard {
            calendar.with_session(write = true) { session ->
                invite_store(session, own).apply_reply(message, event, proven_sender, self_email, current.provenance.received_at)
            }
        }
        if (token != generation) return
        _state.update {
            when {
                updated == null -> it.copy(reply_note = R.string.itip_invite_save_failed)
                updated === event -> it.copy(reply_note = R.string.itip_invite_card_reply_unchanged)
                else -> it.copy(event = updated, reply_note = R.string.itip_invite_card_reply_recorded)
            }
        }
    }

    fun auto_add(mode: String) {
        val current = _state.value
        val ctx = identity
        if (busy || ctx.self_email.isEmpty() || !invite_should_auto_add(mode, current, ctx)) return
        val message = current.message ?: return
        val view = current.view(ctx) ?: return
        val reply_identity = current.reply_identity_for(ctx) ?: return
        busy = true
        val token = generation
        val request = invite_respond_request(
            next = null,
            message = message,
            event = null,
            series = current.series,
            previous = null,
            identity = reply_identity,
            self_email = ctx.self_email,
            own = ctx.own,
            trusted_sender = view.trusted_sender,
            calendar_ok = true,
        )
        val target = answer_target(message)
        _state.update { it.copy(is_busy = true) }
        viewModelScope.launch {
            val outcome = invite_guard {
                calendar.with_session(write = true) { session ->
                    run_invite_respond(request, invite_store(session, ctx.own), ::send_reply) {}
                }
            }
            val added = outcome?.event
            var answer: invite_answer? = null
            if (added != null) {
                invite_guard {
                    withContext(Dispatchers.IO) { answers.write(target, attendee_response.needs_action, message.sequence) }
                }
                answer = invite_answer(attendee_response.needs_action, message.sequence, System.currentTimeMillis())
            }
            busy = false
            if (token == generation) {
                _state.update {
                    if (added != null) it.copy(is_busy = false, event = added, stored_answer = answer) else it.copy(is_busy = false)
                }
                if (added != null) toast(invite_toast_kind.added)
            }
        }
    }

    fun choose_sender(email: String) {
        _state.update { it.copy(chosen_sender = email) }
    }

    fun close_comparison() {
        _state.update { it.copy(compare_contact = null) }
    }

    fun close_key_review() {
        _state.update { it.copy(key_review = null) }
    }

    fun approve_reviewed_key() {
        val review = _state.value.key_review ?: return
        val response = compared_response ?: return
        val token = generation
        close_key_review()
        viewModelScope.launch {
            val approved = mail_repository.approve_account_key(review.account, review.contact, review.fingerprint)
            if (token != generation) return@launch
            if (!approved) {
                app_toast.show(context.getString(R.string.send_key_check_failed))
                return@launch
            }
            compared_response = null
            respond(response, confirmed = true)
        }
    }

    fun retry_compared_reply() {
        val response = compared_response ?: return
        compared_response = null
        respond(response, confirmed = true)
    }

    fun cancel_pending() {
        _state.update { it.copy(pending_response = null) }
    }

    fun respond(next: String?, confirmed: Boolean = false) {
        val current = _state.value
        val message = current.message ?: return
        val ctx = identity
        val self_email = ctx.self_email
        if (busy || self_email.isEmpty() || current.load != invite_load_state.ready) return
        val view = current.view(ctx) ?: return
        if (next != null && view.own_response == next) return
        if (next != null && view.confirm_before_reply && !confirmed) {
            _state.update { it.copy(pending_response = next) }
            return
        }
        val reply_identity = current.reply_identity_for(ctx) ?: return
        busy = true
        val token = generation
        _state.update {
            if (next != null) {
                it.copy(pending_response = null, is_busy = true, optimistic = next, calendar_note = false)
            } else {
                it.copy(pending_response = null, is_busy = true)
            }
        }
        val request = invite_respond_request(
            next = next,
            message = message,
            event = current.event,
            series = current.series,
            previous = view.own_response,
            identity = reply_identity,
            self_email = self_email,
            own = ctx.own,
            trusted_sender = view.trusted_sender,
            calendar_ok = current.calendar_ok,
        )
        val target = answer_target(message)
        val account = account_id()
        viewModelScope.launch {
            val remember: suspend (String) -> Unit = { response ->
                invite_guard { withContext(Dispatchers.IO) { answers.write(target, response, message.sequence) } }
                if (token == generation) {
                    _state.update { it.copy(stored_answer = invite_answer(response, message.sequence, System.currentTimeMillis())) }
                }
            }
            val outcome = try {
                val in_session = if (current.calendar_ok) {
                    calendar.with_session(write = true) { session ->
                        run_invite_respond(request, invite_store(session, ctx.own), ::send_reply, remember)
                    }
                } else {
                    null
                }
                in_session ?: run_invite_respond(request, null, ::send_reply, remember)
            } catch (t: kotlinx.coroutines.CancellationException) {
                busy = false
                throw t
            } catch (_: Throwable) {
                invite_respond_outcome(invite_toast_kind.save_failed, null, false, true, null, false)
            }
            busy = false
            if (token == generation) {
                _state.update {
                    var next_state = it.copy(is_busy = false)
                    if (outcome.replace_event) next_state = next_state.copy(event = outcome.event)
                    if (outcome.roll_back) next_state = next_state.copy(optimistic = null)
                    if (outcome.calendar_note) next_state = next_state.copy(calendar_note = true)
                    next_state
                }
            }
            val contact = org.astermail.android.mail.comparison_contact_of(outcome.failure)
                ?.takeIf { token == generation }
            val review = org.astermail.android.mail.key_review_of(outcome.failure)
                ?.takeIf { token == generation && it.fingerprint.isNotBlank() && !it.recipient.isNullOrBlank() }
            shown_invite_toast(outcome.toast, reply_limited, contact != null || review != null)
                ?.let { toast(it, outcome.failure) }
            reply_limited = false
            if (contact != null) {
                compared_response = next
                _state.update { it.copy(compare_contact = contact) }
            } else if (review != null) {
                compared_response = next
                _state.update {
                    it.copy(
                        key_review = invite_key_review(
                            account,
                            review.recipient.orEmpty(),
                            review.fingerprint,
                            review.kind,
                        ),
                    )
                }
            }
        }
    }

    fun remove() {
        val current = _state.value
        val message = current.message ?: return
        val event = current.event ?: return
        val view = current.view(identity) ?: return
        if (busy || view.foreign_update || message.method != itip_method.cancel) return
        busy = true
        val token = generation
        val own = identity.own
        _state.update { it.copy(is_busy = true) }
        viewModelScope.launch {
            val removed = invite_guard {
                calendar.with_session(write = true) { session -> invite_store(session, own).remove_event(event) }
            } == true
            busy = false
            if (token == generation) {
                _state.update { if (removed) it.copy(is_busy = false, event = null) else it.copy(is_busy = false) }
            }
            toast(if (removed) invite_toast_kind.removed else invite_toast_kind.save_failed)
        }
    }

    fun cancel_sync() {
        val current = _state.value
        val message = current.message ?: return
        val view = current.view(identity) ?: return
        val target = view.target ?: return
        val event = current.event
        val done = if (event != null) event.blob.status == event_status.cancelled else view.instance_cancelled
        if (busy || done) return
        busy = true
        val token = generation
        val own = identity.own
        _state.update { it.copy(is_busy = true) }
        viewModelScope.launch {
            val updated = invite_guard {
                calendar.with_session(write = true) { session ->
                    invite_store(session, own).apply_cancel(message, target, view.trusted_sender)
                }
            }
            busy = false
            if (token == generation) {
                _state.update {
                    when {
                        updated == null -> it.copy(is_busy = false)
                        event != null -> it.copy(is_busy = false, event = updated)
                        else -> it.copy(is_busy = false, series = updated)
                    }
                }
            }
            if (updated == null) toast(invite_toast_kind.save_failed)
        }
    }

    private var compared_response: String? = null
    private var reply_limited = false

    private suspend fun send_reply(request: invite_reply_request): Boolean {
        reply_limited = org.astermail.android.api.SendingLimitBus.block_send()
        if (reply_limited) return false
        val ics = withContext(Dispatchers.Default) {
            build_itip_reply(
                event = request.event,
                organizer = request.organizer,
                attendee = request.attendee,
                response = request.response,
                sequence = request.sequence,
                generated_at = itip_iso(System.currentTimeMillis()),
            )
        } ?: return false
        val title = itip_js_trim(request.event.title).ifEmpty { context.getString(R.string.itip_untitled_event) }
        val range = format_invite_range(context, request.event.starts_at, request.event.ends_at, request.event.is_all_day)
        val label = context.getString(invite_response_label(request.response))
        val body = context.getString(R.string.itip_invite_body_reply, invite_party_label(request.attendee), label, title) +
            "\n\n" + context.getString(R.string.itip_invite_body_when, range)
        val bytes = ics.toByteArray(Charsets.UTF_8)
        val result = withContext(Dispatchers.IO) {
            mail_repository.send_email(
                to = listOf(request.organizer.email),
                subject = itip_header_text(context.getString(R.string.itip_invite_reply_subject, label, title, range)),
                body_html = invite_escape_html(body),
                sender_email = request.sender?.email,
                sender_display_name = request.attendee.display_name?.let { itip_header_text(it) }?.ifEmpty { null },
                attachments = listOf(
                    ExternalAttachmentPayload(
                        data = Base64.encodeToString(bytes, Base64.NO_WRAP),
                        filename = itip_attachment_name,
                        content_type = itip_mime_type(itip_method.reply),
                        size_bytes = bytes.size.toLong(),
                    ),
                ),
                sender_alias_hash = request.sender?.address_hash,
            )
        }
        val failure = result.exceptionOrNull()
        reply_limited = org.astermail.android.is_sending_limited(failure)
        if (failure != null && failure !is kotlinx.coroutines.CancellationException) throw failure
        return result.getOrNull()?.success == true
    }
}
