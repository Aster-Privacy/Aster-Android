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

package org.astermail.android.auth

import io.ktor.client.plugins.auth.providers.BearerTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError
import org.astermail.android.api.AuthEventBus
import org.astermail.android.api.TokenProvider
import org.astermail.android.api.auth.AuthApiImpl
import org.astermail.android.api.billing.BillingApiImpl

internal enum class SignOutOutcome { Ended, TryAgain }

internal class SignOutPlan(
    val release_slot: Boolean,
    val release_timeout_ms: Long,
    val end_timeout_ms: Long,
    val may_release: () -> Boolean = { true },
)

private enum class ReleaseOutcome { Settled, Refused, Failed }

private enum class RenewalOutcome { Renewed, SessionOver, Undecided }

private val renewal_scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal fun is_access_refused(failure: Throwable): Boolean =
    failure is ApiError.UnauthorizedError ||
        failure is ApiError.RefreshTokenRevoked ||
        failure is ApiError.InvalidCredentials ||
        failure is ApiError.ForbiddenError

private fun is_session_expired(failure: Throwable): Boolean =
    (failure as? ApiError.ServerError)?.code == 401 ||
        (is_access_refused(failure) && failure !is ApiError.ForbiddenError)

internal class SignOutRequest(
    private val tokens: SignOutTokens,
    private val base_url: String,
    device_id: String?,
    private val save_tokens: (SignOutTokens) -> Unit,
) {
    @Volatile
    private var current = BearerTokens(tokens.access, tokens.refresh)
    private var renewal: Deferred<RenewalOutcome>? = null

    private val provider = object : TokenProvider {
        override suspend fun load(): BearerTokens = current
        override suspend fun refresh(): BearerTokens? = null
        override suspend fun clear() {}
    }

    private val client: ApiClient = ApiClient(
        base_url = base_url,
        token_provider = provider,
        initial_csrf = tokens.csrf,
        allow_cleartext_for_test = base_url.startsWith("http://"),
        device_id = device_id,
    )

    suspend fun send(plan: SignOutPlan): SignOutOutcome = AuthEventBus.without_signals { send_now(plan) }

    private suspend fun send_now(plan: SignOutPlan): SignOutOutcome = try {
        val release = release_slot(plan, plan.release_timeout_ms)
        withTimeoutOrNull(plan.end_timeout_ms) { end_session(plan, release) } ?: SignOutOutcome.TryAgain
    } finally {
        renewal?.invokeOnCompletion { close_client() } ?: close_client()
    }

    private fun close_client() {
        runCatching { client.close() }
    }

    private suspend fun release_slot(plan: SignOutPlan, timeout_ms: Long): ReleaseOutcome {
        if (!plan.release_slot || !plan.may_release()) return ReleaseOutcome.Settled
        return try {
            withTimeoutOrNull(timeout_ms) {
                BillingApiImpl(client).unlink_account_device()
                ReleaseOutcome.Settled
            } ?: ReleaseOutcome.Failed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            if (is_session_expired(failure)) ReleaseOutcome.Refused else ReleaseOutcome.Failed
        }
    }

    private suspend fun end_session(plan: SignOutPlan, release: ReleaseOutcome): SignOutOutcome {
        client.invalidate_bearer_cache()
        val renewal_tried = release == ReleaseOutcome.Refused
        if (renewal_tried) {
            when (renew()) {
                RenewalOutcome.SessionOver -> return SignOutOutcome.Ended
                RenewalOutcome.Renewed -> return end_renewed_session(plan, release)
                RenewalOutcome.Undecided -> Unit
            }
        }
        val failure = log_out() ?: return SignOutOutcome.Ended
        if (renewal_tried || !is_access_refused(failure)) return SignOutOutcome.TryAgain
        return when (renew()) {
            RenewalOutcome.SessionOver -> SignOutOutcome.Ended
            RenewalOutcome.Undecided -> SignOutOutcome.TryAgain
            RenewalOutcome.Renewed -> end_renewed_session(plan, release)
        }
    }

    private suspend fun end_renewed_session(plan: SignOutPlan, release: ReleaseOutcome): SignOutOutcome {
        client.invalidate_bearer_cache()
        if (release != ReleaseOutcome.Settled) {
            release_slot(plan, minOf(plan.release_timeout_ms, plan.end_timeout_ms / 3))
        }
        return if (log_out() == null) SignOutOutcome.Ended else SignOutOutcome.TryAgain
    }

    private suspend fun log_out(): Throwable? = try {
        AuthApiImpl(client).logout()
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        failure
    }

    private suspend fun renew(): RenewalOutcome {
        val presented = current.refreshToken?.takeIf { it.isNotEmpty() } ?: return RenewalOutcome.Undecided
        val context = currentCoroutineContext().minusKey(Job) + Dispatchers.IO
        return renewal_scope.async(context) { renew_and_save(presented) }.also { renewal = it }.await()
    }

    private suspend fun renew_and_save(presented: String): RenewalOutcome = try {
        val response = AuthApiImpl(client).refresh(presented)
        val renewed = BearerTokens(response.access_token, response.refresh_token ?: presented)
        save_tokens(SignOutTokens(renewed.accessToken, renewed.refreshToken, client.get_csrf(), tokens.id))
        current = renewed
        RenewalOutcome.Renewed
    } catch (_: ApiError.RefreshTokenRevoked) {
        RenewalOutcome.SessionOver
    } catch (_: Throwable) {
        RenewalOutcome.Undecided
    }
}
