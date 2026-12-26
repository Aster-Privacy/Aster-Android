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
package org.astermail.android.accountlink

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.ktor.client.plugins.auth.providers.BearerTokens
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError
import org.astermail.android.api.BuildConfig as ApiBuildConfig
import org.astermail.android.api.DeviceIdStore
import org.astermail.android.api.TokenProvider
import org.astermail.android.api.auth.AuthApiImpl
import org.astermail.android.api.devices.DeviceCodeApi
import org.astermail.android.api.devices.DeviceCodeApiImpl
import org.astermail.android.api.devices.DeviceLinkError
import org.astermail.android.api.devices.PendingDevice
import org.astermail.android.api.security.ReauthProofRequest
import org.astermail.android.auth.SessionRefreshGate
import org.astermail.android.auth.same_account
import org.astermail.android.crypto.DeviceEnvelope
import org.astermail.android.crypto.DeviceLinkBinding
import org.astermail.android.crypto.zeroize
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshot
import org.astermail.android.storage.SessionSnapshotStore

class AccountLinkFailure(val code: String) : Exception(code)

fun account_link_error_of(t: Throwable): String = when (t) {
    is AccountLinkFailure -> t.code
    is DeviceLinkBinding.BindingMismatchException -> AccountLinkProvider.ERROR_BINDING
    is DeviceEnvelope.InvalidDeviceKeyException -> AccountLinkProvider.ERROR_BINDING
    is DeviceLinkError.CodeNotFound -> AccountLinkProvider.ERROR_CODE_NOT_FOUND
    is DeviceLinkError.PlanUpgradeRequired -> AccountLinkProvider.ERROR_PLAN
    is ApiError.UnauthorizedError, is ApiError.RefreshTokenRevoked, is ApiError.ForbiddenError ->
        AccountLinkProvider.ERROR_SESSION
    is ApiError.NetworkError, is java.io.IOException -> AccountLinkProvider.ERROR_OFFLINE
    is ApiError.RateLimited -> AccountLinkProvider.ERROR_RATE_LIMITED
    else -> AccountLinkProvider.ERROR_UNAVAILABLE
}

class AccountLinker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accounts: AccountStore,
    private val keys: SessionKeyStore,
    private val snapshots: SessionSnapshotStore,
    private val device_code_api: DeviceCodeApi,
) {
    suspend fun link(request: AccountLinkRequest, proof: ReauthProofRequest? = null) {
        val account_id = request.account_id
        if (!accounts.account_exists(account_id)) throw AccountLinkFailure(AccountLinkProvider.ERROR_NO_ACCOUNT)
        if (!is_current(account_id)) {
            with_account_client(account_id) { snapshot, client ->
                val passphrase = snapshot.passphrase ?: throw AccountLinkFailure(AccountLinkProvider.ERROR_LOCKED)
                confirm(DeviceCodeApiImpl(client), request, passphrase, proof)
            }
            return
        }
        val keys_match = keys.get_user_id()?.let { same_account(it, account_id) } ?: true
        if (!keys_match) throw AccountLinkFailure(AccountLinkProvider.ERROR_SESSION)
        val passphrase = keys.get_passphrase() ?: throw AccountLinkFailure(AccountLinkProvider.ERROR_LOCKED)
        confirm(device_code_api, request, passphrase, proof)
    }

    fun is_current(account_id: String): Boolean = accounts.get_current_id() == account_id

    fun email_of(account_id: String): String? = accounts.get_all().firstOrNull { it.id == account_id }?.email

    private suspend fun confirm(
        api: DeviceCodeApi,
        request: AccountLinkRequest,
        passphrase: ByteArray,
        proof: ReauthProofRequest?,
    ) {
        try {
            val pending = api.verify_code(request.code)
            verify_binding(pending, request.code, request.binding_tag)
            val envelope = seal_for(pending, passphrase, request.peer_envelope_versions)
            api.confirm_code(request.code, envelope, null, proof)
        } finally {
            zeroize(passphrase)
        }
    }

    private fun verify_binding(pending: PendingDevice, code: String, binding_tag: String) {
        if (binding_tag.isBlank()) {
            throw DeviceLinkBinding.BindingMismatchException("device bundle carries no binding tag")
        }
        DeviceLinkBinding.require_match(
            code = code,
            ed25519_pk = pending.ed25519_pk,
            mlkem_pk = pending.mlkem_pk,
            x25519_pk = pending.x25519_pk,
            offered_tag = binding_tag,
        )
    }

    private fun seal_for(
        pending: PendingDevice,
        passphrase: ByteArray,
        peer_envelope_versions: List<Int>?,
    ): String {
        val ed25519_pk = DeviceEnvelope.base64url_decode(pending.ed25519_pk)
        val mlkem_pk = DeviceEnvelope.base64url_decode(pending.mlkem_pk)
        val x25519_pk = DeviceEnvelope.base64url_decode(pending.x25519_pk)
        require(ed25519_pk.size == DeviceEnvelope.ED25519_PK_BYTES) { "bad ed25519 key" }
        require(mlkem_pk.size == DeviceEnvelope.MLKEM_768_PK_BYTES) { "bad mlkem key" }
        require(x25519_pk.size == DeviceEnvelope.X25519_PK_BYTES) { "bad x25519 key" }
        val sealed = DeviceEnvelope.seal_secret_for_device(
            secret = passphrase,
            recipient = DeviceEnvelope.DeviceRecipient(ed25519_pk, mlkem_pk, x25519_pk),
            version = DeviceEnvelope.choose_link_envelope_version(
                server_offered = pending.envelope_versions,
                peer_offered = peer_envelope_versions,
            ),
        )
        return DeviceEnvelope.base64url_encode(sealed)
    }

    suspend fun <T> with_account_client(
        account_id: String,
        block: suspend (SessionSnapshot, ApiClient) -> T,
    ): T {
        val snapshot = snapshots.load(account_id) ?: throw AccountLinkFailure(AccountLinkProvider.ERROR_NO_ACCOUNT)
        if (!same_account(snapshot.user_id ?: account_id, account_id)) {
            snapshot.clear_secrets()
            throw AccountLinkFailure(AccountLinkProvider.ERROR_SESSION)
        }
        var tokens = BearerTokens(snapshot.token_access, snapshot.token_refresh)
        lateinit var client: ApiClient
        suspend fun refresh_tokens(): BearerTokens? = SessionRefreshGate.mutex.withLock {
            if (accounts.get_current_id() == account_id || !accounts.account_exists(account_id)) {
                return@withLock null
            }
            val stored = snapshots.load(account_id) ?: return@withLock null
            stored.clear_secrets()
            if (stored.token_refresh != tokens.refreshToken) {
                tokens = BearerTokens(stored.token_access, stored.token_refresh)
                client.set_csrf(stored.csrf_token)
                return@withLock tokens
            }
            val presented = tokens.refreshToken
            val response = try {
                AuthApiImpl(client).refresh(presented)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                if (t is ApiError.UnauthorizedError || t is ApiError.RefreshTokenRevoked || t is ApiError.ForbiddenError) {
                    return@withLock null
                }
                throw t
            }
            val rotated = response.refresh_token ?: presented ?: response.access_token
            tokens = BearerTokens(response.access_token, rotated)
            response.csrf_token?.let { client.set_csrf(it) }
            snapshots.update_tokens(account_id, presented, response.access_token, rotated, client.get_csrf())
            tokens
        }
        val provider = object : TokenProvider {
            override suspend fun load(): BearerTokens = tokens
            override suspend fun refresh(): BearerTokens? = refresh_tokens()
            override suspend fun clear() {}
        }
        client = ApiClient(
            base_url = ApiBuildConfig.API_BASE_URL,
            allow_cleartext_for_test = ApiBuildConfig.API_BASE_URL.startsWith("http://"),
            token_provider = provider,
            initial_csrf = snapshot.csrf_token,
            device_id = DeviceIdStore.get(context),
            csrf_refresher = { refresh_tokens()?.let { client.get_csrf() } },
        )
        return try {
            block(snapshot, client)
        } finally {
            client.close()
            snapshot.clear_secrets()
        }
    }

    private fun SessionSnapshot.clear_secrets() {
        passphrase?.fill(0)
        session_key?.fill(0)
        password_salt?.fill(0)
    }
}
