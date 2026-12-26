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

package org.astermail.android.settings

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.auth.WebAuthnAssertionOptions
import org.astermail.android.api.security.ReauthProofRequest
import org.astermail.android.api.security.StepUpKeyAssertion
import org.astermail.android.auth.assertion_request_json
import org.astermail.android.auth.PasskeyCancelledException
import org.astermail.android.auth.PasskeyFailedException
import org.astermail.android.auth.PasskeyUnavailableException
import org.astermail.android.auth.SecurityKeyAssertion
import org.astermail.android.auth.SecurityKeyException
import org.astermail.android.auth.parse_assertion_response
import org.astermail.android.auth.security_key_origin
import org.astermail.android.guard.guard_error_message
import org.astermail.android.guard.guard_step_up_field
import org.astermail.android.guard.guard_step_up_rejection
import org.astermail.android.guard.text

enum class ReauthDemand {
    password,
    totp_code,
    security_key,
}

data class ReauthPrompt(
    val needs_code: Boolean = false,
    val key_available: Boolean = false,
    val keys_load_failed: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
)

typealias KeySessionRunner = suspend (
    prepare: suspend () -> WebAuthnAssertionOptions,
    origin: String,
) -> SecurityKeyAssertion

typealias StepUpKeyFallback = suspend (prepare: suspend () -> WebAuthnAssertionOptions) -> SecurityKeyAssertion

fun step_up_key_fallback(
    context: Context,
    run: KeySessionRunner?,
    webauthn_origin: () -> String,
): StepUpKeyFallback? = run?.let { runner ->
    { prepare -> runner(prepare, security_key_origin(context, webauthn_origin())) }
}

fun reauth_demand_of(t: Throwable): ReauthDemand? {
    val code = when (t) {
        is ApiError.StepUpRequired -> return ReauthDemand.password
        is ApiError.ForbiddenError -> t.code
        is ApiError.ValidationError -> t.code
        is ApiError.Conflict -> t.code
        else -> null
    }
    return when (code) {
        "STEP_UP_REQUIRED" -> ReauthDemand.password
        "TOTP_REQUIRED" -> ReauthDemand.totp_code
        "SECURITY_KEY_REQUIRED" -> ReauthDemand.security_key
        else -> null
    }
}

fun step_up_assertion_from(response_json: String, options: WebAuthnAssertionOptions): StepUpKeyAssertion {
    val parsed = parse_assertion_response(response_json)
    return StepUpKeyAssertion(
        raw_id = parsed.raw_id,
        response = parsed.response,
        challenge_token = options.challenge_token,
    )
}

suspend fun collect_step_up_assertion(
    load_options: suspend () -> WebAuthnAssertionOptions,
    get_credential: suspend (String) -> String,
    key_fallback: StepUpKeyFallback? = null,
): StepUpKeyAssertion {
    val options = load_options()
    val response_json = try {
        get_credential(assertion_request_json(options))
    } catch (unavailable: PasskeyUnavailableException) {
        if (key_fallback == null) throw unavailable
        val read = key_fallback(load_options)
        return step_up_assertion_from(read.response_json, read.options)
    }
    return step_up_assertion_from(response_json, options)
}

suspend fun <T> run_with_reauth(
    password_hash: String,
    totp_code: String?,
    key_assertion: suspend () -> StepUpKeyAssertion,
    use_key: Boolean = false,
    call: suspend (ReauthProofRequest) -> T,
): T {
    if (use_key) {
        return call(ReauthProofRequest(password_hash = password_hash, hardware_key_assertion = key_assertion()))
    }
    val proof = ReauthProofRequest(
        password_hash = password_hash,
        totp_code = totp_code?.trim()?.takeIf { it.isNotEmpty() },
    )
    return try {
        call(proof)
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        if (proof.totp_code != null || reauth_demand_of(t) != ReauthDemand.security_key) throw t
        call(proof.copy(hardware_key_assertion = key_assertion()))
    }
}

sealed interface Reauthorized<out T> {
    data class Done<T>(val value: T) : Reauthorized<T>
    data class Retry(val prompt: ReauthPrompt) : Reauthorized<Nothing>
}

fun reauth_retry_prompt(context: Context, prompt: ReauthPrompt, t: Throwable): ReauthPrompt {
    val rejection = guard_step_up_rejection(t)
    return reauth_retry_prompt(context, prompt, t, rejection)
}

private fun reauth_retry_prompt(
    context: Context,
    prompt: ReauthPrompt,
    t: Throwable,
    rejection: guard_error_message?,
): ReauthPrompt = when {
    reauth_demand_of(t) == ReauthDemand.totp_code -> prompt.copy(
        busy = false,
        needs_code = true,
        error = context.getString(R.string.error_2fa_code_required),
    )
    t is PasskeyCancelledException || t is PasskeyUnavailableException ||
        t is PasskeyFailedException || t is SecurityKeyException ->
        prompt.copy(busy = false, error = key_check_error_text(context, t))
    rejection != null -> prompt.copy(
        busy = false,
        needs_code = prompt.needs_code || rejection.step_up_field == guard_step_up_field.code,
        error = rejection.text(context),
    )
    else -> prompt.copy(
        busy = false,
        error = org.astermail.android.localized_api_error(
            context,
            t,
            context.getString(R.string.something_went_wrong),
        ),
    )
}

suspend fun <T> reauthorize(
    context: Context,
    prompt: ReauthPrompt,
    password: String,
    totp_code: String?,
    derive_password_hash: suspend (String) -> String?,
    load_key_options: suspend () -> WebAuthnAssertionOptions,
    get_credential: suspend (String) -> String,
    use_key: Boolean = false,
    key_fallback: StepUpKeyFallback? = null,
    has_keys: (suspend () -> Boolean)? = null,
    call: suspend (ReauthProofRequest) -> T,
): Reauthorized<T> {
    if (password.isBlank()) {
        return Reauthorized.Retry(
            prompt.copy(busy = false, error = context.getString(R.string.enter_account_password)),
        )
    }
    return try {
        val password_hash = withContext(Dispatchers.Default) { derive_password_hash(password) }
            ?: return Reauthorized.Retry(
                prompt.copy(
                    busy = false,
                    error = context.getString(R.string.session_unavailable_sign_in_again),
                ),
            )
        Reauthorized.Done(
            run_with_reauth(
                password_hash = password_hash,
                totp_code = totp_code,
                key_assertion = { collect_step_up_assertion(load_key_options, get_credential, key_fallback) },
                use_key = use_key,
                call = call,
            ),
        )
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        Reauthorized.Retry(with_key_choice(reauth_retry_prompt(context, prompt, t), has_keys))
    }
}

private suspend fun with_key_choice(prompt: ReauthPrompt, has_keys: (suspend () -> Boolean)?): ReauthPrompt {
    if (!prompt.needs_code || prompt.key_available || has_keys == null) return prompt
    return prompt.with_loaded_keys(load_key_choice(has_keys))
}

suspend fun load_key_choice(has_keys: suspend () -> Boolean): Boolean? = try {
    has_keys()
} catch (t: Throwable) {
    if (t is kotlinx.coroutines.CancellationException) throw t
    null
}

fun ReauthPrompt.with_loaded_keys(available: Boolean?): ReauthPrompt =
    copy(key_available = available == true, keys_load_failed = available == null)
