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

package org.astermail.android

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.astermail.android.api.ApiError
import org.astermail.android.api.SENDING_LIMITED_CODE
import org.astermail.android.api.server_supplied_detail
import org.astermail.android.auth.LegacyLoginSaltException
import org.astermail.android.auth.LoginSaltCheck
import org.astermail.android.guard.guard_specific_error_text
import org.astermail.android.mail.ratchet.RecipientKeyMissingException
import org.astermail.android.mail.ratchet.RecipientLookupUnavailableException
import org.astermail.android.mail.ratchet.RecipientRouteUnconfirmedException

const val FAMILY_2FA_REQUIRED_CODE = "FAMILY_2FA_REQUIRED"
const val PENDING_LOGIN_EXPIRED_CODE = "PENDING_LOGIN_EXPIRED"
const val USERNAME_IN_USE_CODE = "USERNAME_IN_USE"

fun legacy_login_salt_text(context: Context, t: Throwable): String? {
    val refused = t as? LegacyLoginSaltException ?: return null
    return when (refused.check) {
        LoginSaltCheck.sign_in -> context.getString(R.string.error_legacy_login_salt_new_device)
        LoginSaltCheck.step_up -> context.getString(R.string.error_legacy_login_salt_sign_in_again)
    }
}

fun localized_server_code(context: Context, t: Throwable): String? {
    legacy_login_salt_text(context, t)?.let { return it }
    if (t is org.astermail.android.crypto.AuthSaltCollisionException) {
        return context.getString(R.string.error_auth_salt_collision)
    }
    val forbidden = t as? ApiError.ForbiddenError ?: return null
    return when (forbidden.code) {
        FAMILY_2FA_REQUIRED_CODE -> context.getString(R.string.error_family_2fa_required)
        else -> null
    }
}

private val validation_code_strings = mapOf(
    "INVALID_TWO_FACTOR_CODE" to R.string.error_invalid_2fa_code,
    "TOTP_CODE_REPLAYED" to R.string.error_totp_code_replayed,
    "TWO_FACTOR_CODE_REQUIRED" to R.string.error_2fa_code_required,
    "ACCOUNT_PASSWORD_REQUIRED" to R.string.error_account_password_required,
    "INVALID_BACKUP_CODE" to R.string.error_invalid_backup_code,
    PENDING_LOGIN_EXPIRED_CODE to R.string.session_expired_sign_in,
    "TOTP_REQUIRED" to R.string.error_2fa_code_required,
    "INVALID_RECOVERY_CODE" to R.string.error_invalid_code,
    "RECOVERY_CODE_USED" to R.string.error_recovery_code_used,
    "RECOVERY_CODE_REPLACED" to R.string.error_recovery_code_replaced,
    "INVALID_RECOVERY_PHRASE" to R.string.error_invalid_recovery_phrase,
    "INVALID_OR_EXPIRED_CODE" to R.string.error_sign_in_code_invalid,
    "FOLDER_PASSWORD_ALREADY_SET" to R.string.error_folder_password_already_set,
    "FOLDER_PASSWORD_NOT_SET" to R.string.error_folder_password_not_set,
    "IMAGE_TOO_LARGE" to R.string.error_image_too_large,
    "PAYLOAD_TOO_LARGE" to R.string.error_upload_too_large,
    "TAG_PARENT_NOT_FOUND" to R.string.error_tag_parent_not_found,
    "TAG_PARENT_SELF" to R.string.error_tag_parent_self,
    "TAG_PARENT_CYCLE" to R.string.error_tag_parent_cycle,
    "TAG_PARENT_TOO_DEEP" to R.string.error_tag_parent_too_deep,
    "EXTERNAL_ACCOUNT_SEND_RECONNECT_REQUIRED" to R.string.external_send_reconnect_required,
)

fun validation_code_string_res(code: String?): Int? = code?.let { validation_code_strings[it] }

fun is_rejected_second_factor_code(t: Throwable): Boolean =
    t is ApiError.ValidationError && t.code in rejected_second_factor_codes

private val rejected_second_factor_codes = setOf("INVALID_TWO_FACTOR_CODE", "TOTP_CODE_REPLAYED")

private fun send_refusal_message(
    context: Context,
    code: String?,
    details: Map<String, String>,
): String? {
    return when (code) {
        "TOO_MANY_RECIPIENTS" -> details["max_allowed"]?.toIntOrNull()?.let {
            context.getString(R.string.send_refusal_too_many_recipients, it)
        }
        "TOO_MANY_ATTACHMENTS" -> details["max_allowed"]?.toIntOrNull()?.let {
            context.getString(R.string.send_refusal_too_many_attachments, it)
        }
        "ATTACHMENTS_TOO_LARGE" -> details["max_bytes"]?.toLongOrNull()?.let {
            context.getString(
                R.string.send_refusal_attachments_too_large,
                android.text.format.Formatter.formatShortFileSize(context, it),
            )
        }
        "RECIPIENT_CONCENTRATION" -> context.getString(
            R.string.send_refusal_recipient_concentration,
            details["domain"]?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.send_refusal_that_provider),
        )
        "FORWARDING_ENCRYPTION_KEY_MISSING" -> context.getString(
            R.string.forwarding_failed_encryption,
            details["address"].orEmpty(),
        )
        else -> null
    }
}

private fun server_code_of(t: Throwable): String? = when (t) {
    is ApiError.ForbiddenError -> t.code
    is ApiError.Conflict -> t.code.takeUnless { it == VAULT_CHANGED_CODE }
    is ApiError.UpgradeRequired -> CLIENT_UPGRADE_REQUIRED_CODE
    else -> null
}

const val ALIAS_REMOVED_FOR_SAFETY_CODE = "ALIAS_REMOVED_FOR_SAFETY"
private const val VAULT_CHANGED_CODE = "VAULT_CHANGED"
const val STEP_UP_REQUIRED_CODE = "STEP_UP_REQUIRED"
private const val CLIENT_UPGRADE_REQUIRED_CODE = "CLIENT_UPGRADE_REQUIRED"

fun server_code_string_res(code: String): Int? = when (code) {
    "ACCOUNT_SUSPENDED" -> R.string.error_account_suspended
    "ACCOUNT_LOCKED" -> R.string.error_account_locked
    "ACCOUNT_PROBATION" -> R.string.error_account_probation
    "VERIFICATION_REQUIRED" -> R.string.error_verification_required
    "CLIENT_UPGRADE_REQUIRED" -> R.string.error_client_upgrade_required
    "ALIAS_REENCRYPTION_INCOMPLETE" -> R.string.error_alias_reencryption_incomplete
    "IDENTITY_CONTINUITY_REQUIRED" -> R.string.error_key_continuity_required
    "SENDER_NOT_AUTHORIZED" -> R.string.error_sender_address_refused
    "ALIAS_SENDING_DISABLED" -> R.string.error_alias_sending_disabled
    SENDING_LIMITED_CODE -> R.string.sending_limited_title
    ALIAS_REMOVED_FOR_SAFETY_CODE -> R.string.alias_removed_for_safety_description
    STEP_UP_REQUIRED_CODE -> R.string.recovery_step_up_description
    USERNAME_IN_USE_CODE -> R.string.error_username_taken
    else -> null
}

fun scheduled_failure_string_res(reason: String?): Int =
    send_failure_detail_res(reason) ?: R.string.scheduled_send_failed

fun send_failure_detail_res(reason: String?): Int? = when (reason?.trim()) {
    "ALIAS_SENDING_DISABLED" -> R.string.error_alias_sending_disabled
    SENDING_LIMITED_CODE -> R.string.sending_limited_title
    else -> null
}

fun is_sending_limited(t: Throwable?): Boolean =
    generateSequence(t) { it.cause }
        .take(8)
        .any { it is ApiError.ForbiddenError && it.code == SENDING_LIMITED_CODE }

fun sending_limited_error(): ApiError.ForbiddenError =
    ApiError.ForbiddenError(detail = "Sending is limited", code = SENDING_LIMITED_CODE)

fun is_username_taken(t: Throwable): Boolean =
    t is ApiError.Conflict && t.code == USERNAME_IN_USE_CODE

private fun localized_server_code_string(context: Context, code: String): String? =
    server_code_string_res(code)?.let { context.getString(it) }

internal fun is_inline_image_rejection(t: Throwable): Boolean {
    val error = t as? ApiError.ValidationError ?: return false
    return error.messages.any { it.contains("contentid", ignoreCase = true) || it.contains("content-id", ignoreCase = true) }
}

private const val ROUTE_ERROR_CAUSE_DEPTH = 8

internal fun recipient_route_error_text(context: Context, t: Throwable): String? {
    val causes = generateSequence(t) { it.cause }.take(ROUTE_ERROR_CAUSE_DEPTH).toList()
    causes.filterIsInstance<RecipientRouteUnconfirmedException>().firstOrNull()?.let { refusal ->
        return context.getString(R.string.route_change_notice, refusal.recipients.joinToString(", "))
    }
    org.astermail.android.mail.comparison_contact_of(t)?.let { contact ->
        return context.getString(R.string.outbox_failed_reason_compare, contact)
    }
    val lookup = causes.filterIsInstance<RecipientLookupUnavailableException>().firstOrNull()
    val recipient = lookup?.recipient
    if (recipient.isNullOrBlank()) return null
    val message = if (lookup is RecipientKeyMissingException) {
        R.string.recipient_key_unconfirmed
    } else {
        R.string.recipient_lookup_unavailable
    }
    return context.getString(message, recipient)
}

fun localized_api_error(context: Context, t: Throwable, fallback: String): String {
    if (t is CancellationException) throw t
    recipient_route_error_text(context, t)?.let { return it }
    localized_server_code(context, t)?.let { return it }
    guard_specific_error_text(context, t)?.let { return it }
    server_code_of(t)?.let { code ->
        localized_server_code_string(context, code)?.let { return it }
    }
    if (t is ApiError.ValidationError) {
        send_refusal_message(context, t.code, t.details)?.let { return it }
        validation_code_string_res(t.code)?.let { return context.getString(it) }
    }
    if (t is ApiError.RateLimited) {
        send_refusal_message(context, t.code, t.details)?.let { return it }
    }
    if (t is ApiError.PlanLimitExceeded) return context.getString(R.string.error_plan_limit_reached)
    if (t is ApiError.StorageQuotaExceeded) return context.getString(R.string.error_storage_full)
    if (is_inline_image_rejection(t)) return context.getString(R.string.send_error_inline_image_rejected)
    server_supplied_detail(t)?.let { return it }
    return when (t) {
        is ApiError.NetworkError -> context.getString(R.string.error_no_connection)
        is ApiError.UnauthorizedError, is ApiError.RefreshTokenRevoked -> context.getString(R.string.session_expired_sign_in)
        is ApiError.InvalidCredentials -> context.getString(R.string.incorrect_password)
        else -> fallback
    }
}
