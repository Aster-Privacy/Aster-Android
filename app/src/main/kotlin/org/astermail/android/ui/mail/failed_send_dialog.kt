// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.mail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import org.astermail.android.R
import org.astermail.android.mail.MailViewModel
import org.astermail.android.mail.safety.SafetyNumberHold

@Composable
fun failed_send_dialog(mail_vm: MailViewModel) {
    val host_state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (!host_state.isAtLeast(Lifecycle.State.RESUMED)) return

    val send_problem by mail_vm.send_problem.collectAsStateWithLifecycle()
    val failed_send_count by mail_vm.failed_send_count.collectAsStateWithLifecycle()
    val failed_send_notice by mail_vm.failed_send_notice.collectAsStateWithLifecycle()
    val pending_identity_changes by mail_vm.identity_changes.collectAsStateWithLifecycle()
    val open_failed_send = failed_send_notice
    if (send_problem && open_failed_send != null) {
        val identity_change_pending = open_failed_send.reason == org.astermail.android.mail.SendFailureReason.IDENTITY_CHANGED &&
            org.astermail.android.mail.identity_change_pending_for(
                open_failed_send.recipients,
                pending_identity_changes.map { it.sender_email },
            )
        val route_recipients = open_failed_send.held_recipients.ifEmpty {
            val addresses = open_failed_send.recipients
            addresses.filter { org.astermail.android.mail.HostedRecipientDirectory.is_held(it) }
                .ifEmpty { addresses.filter { org.astermail.android.mail.HostedRecipientDirectory.is_routable(it) } }
        }
        val reason_text = when (open_failed_send.reason) {
            org.astermail.android.mail.SendFailureReason.POST_QUANTUM -> stringResource(R.string.outbox_failed_reason_post_quantum)
            org.astermail.android.mail.SendFailureReason.POST_QUANTUM_UNVERIFIED ->
                stringResource(R.string.outbox_failed_reason_post_quantum_unverified)
            org.astermail.android.mail.SendFailureReason.IDENTITY_CHANGED -> if (identity_change_pending) {
                stringResource(R.string.outbox_failed_reason_identity)
            } else {
                stringResource(R.string.outbox_failed_reason_identity_unverified)
            }
            org.astermail.android.mail.SendFailureReason.KEY_CHANGED -> stringResource(R.string.outbox_failed_reason_key_changed)
            org.astermail.android.mail.SendFailureReason.WEAK_PASSWORD -> stringResource(R.string.message_password_too_weak)
            org.astermail.android.mail.SendFailureReason.ENCRYPTION -> stringResource(R.string.outbox_failed_reason_encryption)
            org.astermail.android.mail.SendFailureReason.SENDER_REFUSED -> stringResource(R.string.outbox_failed_reason_sender_refused)
            org.astermail.android.mail.SendFailureReason.SENDING_DISABLED -> stringResource(R.string.error_alias_sending_disabled)
            org.astermail.android.mail.SendFailureReason.SENDING_LIMITED -> stringResource(R.string.sending_limited_title)
            org.astermail.android.mail.SendFailureReason.REJECTED -> stringResource(R.string.outbox_failed_reason_rejected)
            org.astermail.android.mail.SendFailureReason.CONNECTION -> stringResource(R.string.outbox_failed_reason_connection)
            org.astermail.android.mail.SendFailureReason.ATTACHMENT -> stringResource(R.string.outbox_failed_reason_attachment)
            org.astermail.android.mail.SendFailureReason.RECIPIENT_NOT_FOUND -> stringResource(
                R.string.recipient_not_on_aster,
                open_failed_send.recipients
                    .filter { org.astermail.android.mail.is_existence_checkable(it) }
                    .ifEmpty { open_failed_send.recipients }
                    .joinToString(", "),
            )
            org.astermail.android.mail.SendFailureReason.ROUTE_CHANGED ->
                stringResource(R.string.route_change_message, route_recipients.joinToString(", "))
            org.astermail.android.mail.SendFailureReason.KEY_REVIEW -> key_review_text(
                open_failed_send.held_recipients.firstOrNull().orEmpty(),
                open_failed_send.review_fingerprint.orEmpty(),
                open_failed_send.review_kind,
            )
            org.astermail.android.mail.SendFailureReason.KEY_UNCONFIRMED -> stringResource(
                R.string.outbox_failed_reason_key_unconfirmed,
                open_failed_send.held_recipients.ifEmpty { open_failed_send.recipients }.joinToString(", "),
            )
            org.astermail.android.mail.SendFailureReason.KEY_MISSING -> stringResource(
                R.string.recipient_key_unconfirmed,
                open_failed_send.held_recipients.ifEmpty { open_failed_send.recipients }.joinToString(", "),
            )
            org.astermail.android.mail.SendFailureReason.COMPARISON_REQUIRED -> stringResource(
                R.string.outbox_failed_reason_compare,
                open_failed_send.held_recipients.ifEmpty { open_failed_send.recipients }.joinToString(", "),
            )
            org.astermail.android.mail.SendFailureReason.OTHER -> stringResource(R.string.send_problem_failed_message)
        }
        val unsigned_text = if (identity_change_pending) {
            org.astermail.android.mail.unsigned_key_contacts(open_failed_send.recipients, pending_identity_changes)
                .map { "\n\n" + stringResource(R.string.identity_key_unsigned, it) }
                .joinToString("")
        } else {
            ""
        }
        val subject_text = open_failed_send.subject.ifBlank { stringResource(R.string.no_subject) }
        val shown_recipients = open_failed_send.recipients.take(3).joinToString(", ")
        val hidden_recipients = open_failed_send.recipients.size - 3
        val recipients_text = if (hidden_recipients > 0) "$shown_recipients +$hidden_recipients" else shown_recipients
        val detail_text = stringResource(R.string.outbox_failed_detail, subject_text, recipients_text)
        val waiting_text = if (open_failed_send.more_count > 0) {
            "\n\n" + stringResource(R.string.outbox_failed_waiting, open_failed_send.more_count)
        } else {
            ""
        }
        val failed_id = open_failed_send.id
        val compared_contact = open_failed_send.held_recipients.firstOrNull()
            ?.takeIf { open_failed_send.reason == org.astermail.android.mail.SendFailureReason.COMPARISON_REQUIRED }
        val reviewed_contact = open_failed_send.held_recipients.firstOrNull()
            ?.takeIf { open_failed_send.reason == org.astermail.android.mail.SendFailureReason.KEY_REVIEW }
        val reviewed_key = open_failed_send.review_fingerprint
        var compare_open by remember(failed_id) { mutableStateOf(false) }
        var hold by remember(failed_id) { mutableStateOf(SafetyNumberHold.COMPARE) }
        val safety_numbers = org.astermail.android.ui.safety.remember_safety_number_repository()
        val safety_revision by safety_numbers.revision.collectAsStateWithLifecycle()
        LaunchedEffect(failed_id, compared_contact, safety_revision) {
            if (compared_contact != null) hold = safety_numbers.check_hold(compared_contact)
        }
        val shown_reason = when {
            compared_contact == null || hold == SafetyNumberHold.COMPARE -> reason_text
            hold == SafetyNumberHold.REMOVE -> stringResource(R.string.safety_number_unbound_remove, compared_contact)
            else -> stringResource(R.string.send_problem_failed_message)
        }
        if (compare_open && compared_contact != null) {
            org.astermail.android.ui.safety.SafetyNumberDialog(
                email = compared_contact,
                name = "",
                on_dismiss = { compare_open = false },
                on_settled = { mail_vm.retry_failed_send(failed_id) },
            )
            return
        }
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { mail_vm.dismiss_failed_send(failed_id) },
            title = stringResource(
                if (open_failed_send.reason == org.astermail.android.mail.SendFailureReason.KEY_REVIEW) {
                    key_review_title(open_failed_send.review_kind)
                } else {
                    R.string.outbox_failed_title
                },
            ),
            message = shown_reason + unsigned_text + "\n\n" + detail_text + waiting_text,
            footer = {
                if (open_failed_send.reason == org.astermail.android.mail.SendFailureReason.KEY_REVIEW) {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.two_factor_prompt_later),
                        onClick = { mail_vm.dismiss_failed_send(failed_id) },
                    )
                } else {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.discard),
                        onClick = { mail_vm.discard_failed_send(failed_id) },
                    )
                }
                if (open_failed_send.reason == org.astermail.android.mail.SendFailureReason.POST_QUANTUM ||
                    open_failed_send.reason == org.astermail.android.mail.SendFailureReason.POST_QUANTUM_UNVERIFIED
                ) {
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.post_quantum_send_anyway),
                        onClick = { mail_vm.retry_failed_send(failed_id, allow_non_post_quantum = true) },
                    )
                } else if (reviewed_contact != null && !reviewed_key.isNullOrBlank()) {
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.key_review_confirm),
                        onClick = {
                            mail_vm.approve_account_key_and_retry(
                                failed_id,
                                open_failed_send.account,
                                reviewed_contact,
                                reviewed_key,
                            )
                        },
                    )
                } else if (identity_change_pending) {
                    val failed_recipients = open_failed_send.recipients
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.identity_trust_new_key),
                        onClick = { mail_vm.trust_new_keys_and_retry(failed_id, failed_recipients) },
                    )
                } else if (compared_contact != null && hold != SafetyNumberHold.NONE) {
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(
                            if (hold == SafetyNumberHold.REMOVE) R.string.safety_number else R.string.safety_number_compare,
                        ),
                        onClick = { compare_open = true },
                    )
                } else if (open_failed_send.reason == org.astermail.android.mail.SendFailureReason.ROUTE_CHANGED) {
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.route_change_confirm),
                        onClick = { mail_vm.accept_external_routes_and_retry(failed_id, route_recipients) },
                    )
                } else {
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.retry),
                        onClick = { mail_vm.retry_failed_send(failed_id) },
                    )
                }
            },
        )
    } else if (send_problem) {
        val has_failed = failed_send_count > 0
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { mail_vm.dismiss_send_problem() },
            title = stringResource(R.string.send_problem_title),
            message = if (has_failed) {
                stringResource(R.string.send_problem_failed_message)
            } else {
                stringResource(R.string.send_problem_message)
            },
            footer = {
                if (has_failed) {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.discard),
                        onClick = { mail_vm.discard_failed_sends() },
                    )
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.retry),
                        onClick = { mail_vm.retry_failed_sends() },
                    )
                } else {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.ok),
                        onClick = { mail_vm.dismiss_send_problem() },
                    )
                }
            },
        )
    }
}

fun key_review_title(kind: org.astermail.android.mail.ratchet.AccountKeyReviewKind): Int = when (kind) {
    org.astermail.android.mail.ratchet.AccountKeyReviewKind.UNCONFIRMED -> R.string.key_review_title
    org.astermail.android.mail.ratchet.AccountKeyReviewKind.FIRST_FILE -> R.string.key_review_first_files_title
    org.astermail.android.mail.ratchet.AccountKeyReviewKind.EARLIER_CONTACT -> R.string.key_review_earlier_contact_title
}

fun key_review_message(kind: org.astermail.android.mail.ratchet.AccountKeyReviewKind): Int = when (kind) {
    org.astermail.android.mail.ratchet.AccountKeyReviewKind.UNCONFIRMED -> R.string.key_review_message
    org.astermail.android.mail.ratchet.AccountKeyReviewKind.FIRST_FILE -> R.string.key_review_first_files_message
    org.astermail.android.mail.ratchet.AccountKeyReviewKind.EARLIER_CONTACT -> R.string.key_review_earlier_contact_message
}

@Composable
fun key_review_text(
    contact: String,
    fingerprint: String,
    kind: org.astermail.android.mail.ratchet.AccountKeyReviewKind =
        org.astermail.android.mail.ratchet.AccountKeyReviewKind.UNCONFIRMED,
): String =
    stringResource(
        key_review_message(kind),
        contact,
    ) + "\n\n" +
        stringResource(R.string.key_review_detail, contact) + "\n" +
        "\u2066" + fingerprint.uppercase(java.util.Locale.ROOT).chunked(4).joinToString(" ") + "\u2069"
