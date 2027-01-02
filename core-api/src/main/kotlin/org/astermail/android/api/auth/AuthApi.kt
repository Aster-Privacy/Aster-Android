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

package org.astermail.android.api.auth

import io.ktor.client.call.body
import io.ktor.client.plugins.auth.AuthCircuitBreaker
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.ContentType
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LoginRequest(
    val user_hash: String,
    val password_hash: String,
    val remember_me: Boolean? = null,
    val captcha_token: String? = null,
    @EncodeDefault val client_platform: String = "android",
    val integrity_token: String? = null,
    val integrity_nonce: String? = null,
    val device_label: String? = null,
    val sign_in_group: String? = null,
)

@Serializable
data class LoginResponse(
    val user_id: String,
    val username: String,
    val email: String,
    val csrf_token: String,
    val encrypted_vault: String,
    val vault_nonce: String,
    val access_token: String? = null,
    val refresh_token: String? = null,
    val needs_prekey_replenishment: Boolean = false,
    val switch_token: String? = null,
    val switch_token_expires_at: String? = null,
    val is_suspended: Boolean? = null,
    val vault_kdf_iterations: Int? = null,
    val vault_recovered_write_count: Long? = null,
)

@Serializable
data class TotpChallengeResponse(
    val totp_required: Boolean = false,
    val pending_login_token: String,
    val available_methods: List<String> = emptyList(),
    val backup_code_available: Boolean = false,
)

@Serializable
data class TotpLoginVerifyRequest(
    val code: String,
    val pending_login_token: String,
    val trust_device: Boolean = false,
    val remember_me: Boolean = false,
    val device_label: String? = null,
)

@Serializable
data class WebAuthnAssertionInitiateRequest(
    val pending_login_token: String,
)

@Serializable
data class WebAuthnAllowedCredential(
    val type: String = "public-key",
    val id: String,
)

@Serializable
data class WebAuthnAssertionOptions(
    val challenge: String,
    val challenge_token: String,
    val rpId: String,
    val allowCredentials: List<WebAuthnAllowedCredential> = emptyList(),
    val timeout: Long = 60000,
    val userVerification: String = "required",
)

@Serializable
data class WebAuthnAssertionData(
    val authenticator_data: String,
    val client_data_json: String,
    val signature: String,
)

@Serializable
data class WebAuthnAssertionVerifyRequest(
    val id: String,
    val raw_id: String,
    val response: WebAuthnAssertionData,
    val type: String = "public-key",
    val challenge_token: String,
    val pending_login_token: String,
    val trust_device: Boolean = false,
    val device_label: String? = null,
    val remember_me: Boolean = false,
)

data class TotpVerifyOutcome(
    val response: LoginResponse,
    val trusted_device_token: String?,
)

sealed interface LoginResult {
    data class Success(
        val response: LoginResponse,
        val trusted_device_token: String? = null,
    ) : LoginResult
    data class TotpRequired(val challenge: TotpChallengeResponse) : LoginResult
}

@Serializable
data class GetSaltRequest(
    val user_hash: String,
)

@Serializable
data class SaltResponse(
    val salt: String,
    val kdf_version: JsonElement? = null,
    val login_v3: Boolean = false,
    val login_v3_enroll: Boolean = false,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LoginV3StartRequest(
    val user_hash: String,
    val credential_request: String = "",
    val remember_me: Boolean? = null,
    val captcha_token: String? = null,
    @EncodeDefault val client_platform: String = "android",
    val integrity_token: String? = null,
    val integrity_nonce: String? = null,
    val device_label: String? = null,
    val sign_in_group: String? = null,
)

@Serializable
data class LoginV3StartResponse(
    val state_id: String,
    val credential_response: String,
)

@Serializable
data class LoginV3FinishRequest(
    val state_id: String,
    val credential_finalization: String,
    val sign_in_group: String? = null,
)

@Serializable
data class EnrollPasswordV3StartRequest(
    val registration_request: String,
)

@Serializable
data class EnrollPasswordV3StartResponse(
    val registration_response: String,
)

@Serializable
data class EnrollPasswordV3FinishRequest(
    val password_hash: String,
    val registration_upload: String,
)

@Serializable
data class EnrollPasswordV3FinishResponse(
    val login_version: Int? = null,
)

@Serializable
data class EnrollPasswordV2Request(
    val password_hash: String,
    val password_hash_v2: String,
)

@Serializable
data class EnrollPasswordV2Response(
    val kdf_version: JsonElement? = null,
)

@Serializable
data class RotateLoginSaltRequest(
    val password_hash: String,
    val new_password_salt: String,
    val new_password_hash: String,
    val new_password_hash_v2: String,
)

@Serializable
data class RotateLoginSaltResponse(
    val kdf_version: JsonElement? = null,
)

@Serializable
data class RetiredLoginSaltsResponse(
    val retired_salts: List<String> = emptyList(),
)

@Serializable
data class Argon2Params(
    val memory: Int = 65536,
    val iterations: Int = 3,
    val parallelism: Int = 4,
)

@Serializable
data class ClientPgpKeyData(
    val fingerprint: String,
    val key_id: String,
    val public_key_armored: String,
    val encrypted_private_key: String,
    val private_key_nonce: String,
    val algorithm: String = "ecc_curve25519",
    val key_size: Int = 256,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class UsernameAvailabilityRequest(
    val username: String,
    val domain: String,
)

@Serializable
data class UsernameAvailabilityResponse(
    val available: Boolean,
)

@Serializable
data class RegisterRequest(
    val username: String,
    val user_hash: String,
    val password_hash: String,
    val password_hash_v2: String? = null,
    val password_salt: String,
    val argon2_params: Argon2Params,
    val identity_key: String,
    val signed_prekey: String,
    val signed_prekey_signature: String,
    val encrypted_vault: String,
    val vault_nonce: String,
    val display_name: String? = null,
    val profile_color: String? = null,
    val email_domain: String? = null,
    val remember_me: Boolean? = null,
    val captcha_token: String? = null,
    val referral_code: String? = null,
    val pgp_key: ClientPgpKeyData? = null,
    val encrypted_vault_backup: String? = null,
    val vault_backup_nonce: String? = null,
    val recovery_key_salt: String? = null,
    val recovery_shares: List<org.astermail.android.api.recovery.RecoveryShareData>? = null,
    @EncodeDefault val client_platform: String = "android",
    val vault_format: Int? = null,
)

@Serializable
data class RegisterResponse(
    val user_id: String,
    val username: String,
    val email: String,
    val csrf_token: String,
    val access_token: String? = null,
    val refresh_token: String? = null,
    val recovery_email_required: Boolean = false,
)

@Serializable
data class RefreshResponse(
    val csrf_token: String,
    val access_token: String,
    val refresh_token: String? = null,
)

@Serializable
data class NativeRefreshRequest(
    val refresh_token: String? = null,
)

@Serializable
data class BatchProfilesRequest(
    val emails: List<String>,
)

@Serializable
data class PublicProfile(
    val display_name: String? = null,
    val profile_picture: String? = null,
    val profile_color: String? = null,
)

@Serializable
data class BatchProfilesResponse(
    val profiles: Map<String, PublicProfile> = emptyMap(),
)

@Serializable
data class UserInfo(
    val user_id: String,
    val username: String? = null,
    val email: String? = null,
    val display_name: String? = null,
    val profile_color: String? = null,
    val profile_picture: String? = null,
    val created_at: String? = null,
    val identity_key: String? = null,
    val lockdown_mode_enabled: Boolean = false,
    val pgp_rekey_required: Boolean = false,
    val pgp_uid_update_required: Boolean = false,
)

@Serializable
data class DeleteAccountRequest(
    val password_hash: String,
    val totp_code: String? = null,
    val hardware_key_assertion: org.astermail.android.api.security.StepUpKeyAssertion? = null,
)

@Serializable
data class VaultResponse(
    val encrypted_vault: String,
    val vault_nonce: String,
    val vault_kdf_iterations: Int? = null,
    val vault_recovered_write_count: Long? = null,
)

interface AuthApi {
    suspend fun get_user_salt(user_hash: String): SaltResponse
    suspend fun login(request: LoginRequest, trusted_device_token: String? = null): LoginResult
    suspend fun verify_totp_login(request: TotpLoginVerifyRequest): TotpVerifyOutcome
    suspend fun verify_backup_code_login(request: TotpLoginVerifyRequest): TotpVerifyOutcome
    suspend fun initiate_webauthn_assertion(request: WebAuthnAssertionInitiateRequest): WebAuthnAssertionOptions
    suspend fun verify_webauthn_assertion(request: WebAuthnAssertionVerifyRequest): TotpVerifyOutcome
    suspend fun register(request: RegisterRequest): RegisterResponse
    suspend fun register(request: RegisterRequest, extras: RegistrationExtras): RegisterResponse =
        register(request)
    suspend fun check_username_availability(username: String, domain: String): Boolean
    suspend fun refresh(refresh_token: String?): RefreshResponse
    suspend fun logout()
    suspend fun me(): UserInfo
    suspend fun get_vault(): VaultResponse
    suspend fun batch_profiles(emails: List<String>): BatchProfilesResponse
    suspend fun delete_account(request: DeleteAccountRequest)
    suspend fun enroll_password_v2(request: EnrollPasswordV2Request): EnrollPasswordV2Response
    suspend fun rotate_login_salt(request: RotateLoginSaltRequest): RotateLoginSaltResponse
    suspend fun get_retired_login_salts(): RetiredLoginSaltsResponse = RetiredLoginSaltsResponse()
    suspend fun login_v3_start(
        request: LoginV3StartRequest,
        trusted_device_token: String? = null,
    ): LoginV3StartResponse? = null
    suspend fun login_v3_finish(
        request: LoginV3FinishRequest,
        trusted_device_token: String? = null,
    ): LoginResult = throw ApiError.NotFoundError
    suspend fun enroll_password_v3_start(
        request: EnrollPasswordV3StartRequest,
    ): EnrollPasswordV3StartResponse = throw ApiError.NotFoundError
    suspend fun enroll_password_v3_finish(
        request: EnrollPasswordV3FinishRequest,
    ): EnrollPasswordV3FinishResponse = throw ApiError.NotFoundError
}

class AuthApiImpl(private val client: ApiClient) : AuthApi {
    private val base = "/api/core/v1/auth"

    override suspend fun get_user_salt(user_hash: String): SaltResponse {
        val response = client.http.post("${client.base_url}$base/salt") {
            contentType(ContentType.Application.Json)
            setBody(GetSaltRequest(user_hash))
        }
        return decode_or_throw(response)
    }

    override suspend fun login(request: LoginRequest, trusted_device_token: String?): LoginResult {
        val response = client.http.post("${client.base_url}$base/login") {
            contentType(ContentType.Application.Json)
            trusted_device_cookie(trusted_device_token)?.let { header(HttpHeaders.Cookie, it) }
            setBody(request)
        }
        return read_login_result(response)
    }

    override suspend fun login_v3_start(
        request: LoginV3StartRequest,
        trusted_device_token: String?,
    ): LoginV3StartResponse? {
        val response = client.http.post("${client.base_url}$base/login/v3/start") {
            contentType(ContentType.Application.Json)
            trusted_device_cookie(trusted_device_token)?.let { header(HttpHeaders.Cookie, it) }
            setBody(request)
        }
        if (response.status.value in login_v3_unavailable_statuses) return null
        return decode_or_throw(response)
    }

    override suspend fun login_v3_finish(
        request: LoginV3FinishRequest,
        trusted_device_token: String?,
    ): LoginResult {
        val response = client.http.post("${client.base_url}$base/login/v3/finish") {
            contentType(ContentType.Application.Json)
            trusted_device_cookie(trusted_device_token)?.let { header(HttpHeaders.Cookie, it) }
            setBody(request)
        }
        return read_login_result(response)
    }

    override suspend fun enroll_password_v3_start(
        request: EnrollPasswordV3StartRequest,
    ): EnrollPasswordV3StartResponse {
        val response = client.http.post("${client.base_url}$base/me/password-v3/start") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun enroll_password_v3_finish(
        request: EnrollPasswordV3FinishRequest,
    ): EnrollPasswordV3FinishResponse {
        val response = client.http.post("${client.base_url}$base/me/password-v3/finish") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    private fun trusted_device_cookie(token: String?): String? =
        token?.takeIf { it.isNotBlank() && is_safe_cookie_value(it) }?.let { "aster_td=$it" }

    private suspend fun read_login_result(response: HttpResponse): LoginResult {
        if (!response_is_success(response.status.value)) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
        val body_str: String = response.body()
        val json_element = client.json.parseToJsonElement(body_str)
        val json_obj = json_element as? JsonObject
        if (json_obj != null && json_obj.containsKey("totp_required")) {
            val challenge = client.json.decodeFromString<TotpChallengeResponse>(body_str)
            return LoginResult.TotpRequired(challenge)
        }
        return read_login_response(client, response, body_str)
    }

    override suspend fun verify_totp_login(request: TotpLoginVerifyRequest): TotpVerifyOutcome =
        post_second_factor("$base/totp/verify", request)

    override suspend fun verify_backup_code_login(request: TotpLoginVerifyRequest): TotpVerifyOutcome =
        post_second_factor("$base/totp/backup-code", request)

    override suspend fun initiate_webauthn_assertion(
        request: WebAuthnAssertionInitiateRequest,
    ): WebAuthnAssertionOptions {
        val response = client.http.post("${client.base_url}$base/hardware-keys/assert/initiate") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Origin, webauthn_origin())
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun verify_webauthn_assertion(
        request: WebAuthnAssertionVerifyRequest,
    ): TotpVerifyOutcome {
        val response = client.http.post("${client.base_url}$base/hardware-keys/assert/verify") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Origin, webauthn_origin())
            setBody(request)
        }
        return second_factor_outcome(response)
    }

    private fun webauthn_origin(): String = client.webauthn_origin.trimEnd('/')

    private suspend fun post_second_factor(path: String, request: TotpLoginVerifyRequest): TotpVerifyOutcome {
        val response = client.http.post("${client.base_url}$path") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        return second_factor_outcome(response)
    }

    private suspend fun second_factor_outcome(response: HttpResponse): TotpVerifyOutcome {
        val body: LoginResponse = decode_or_throw(response)
        client.set_csrf(body.csrf_token)
        val set_cookies = response.headers.getAll(HttpHeaders.SetCookie)
        val td_token = parse_trusted_device_cookie(set_cookies)
        val refresh = body.refresh_token ?: parse_refresh_cookie(set_cookies)
        return TotpVerifyOutcome(
            response = body.copy(refresh_token = refresh),
            trusted_device_token = td_token,
        )
    }

    override suspend fun register(request: RegisterRequest): RegisterResponse =
        register(request, RegistrationExtras.none)

    override suspend fun register(request: RegisterRequest, extras: RegistrationExtras): RegisterResponse {
        val response = client.http.post("${client.base_url}$base/register") {
            contentType(ContentType.Application.Json)
            extras.headers.forEach { (name, value) -> header(name, value) }
            if (extras.fields.isEmpty()) {
                setBody(request)
            } else {
                setBody(registration_body(client.json, request, extras))
            }
        }
        val body: RegisterResponse = decode_or_throw(response)
        client.set_csrf(body.csrf_token)
        val refresh = body.refresh_token
            ?: parse_refresh_cookie(response.headers.getAll(HttpHeaders.SetCookie))
        return body.copy(refresh_token = refresh)
    }

    override suspend fun check_username_availability(username: String, domain: String): Boolean {
        val response = client.http.post("${client.base_url}$base/register/availability") {
            contentType(ContentType.Application.Json)
            setBody(UsernameAvailabilityRequest(username, domain))
        }
        val body: UsernameAvailabilityResponse = decode_or_throw(response)
        return body.available
    }

    override suspend fun refresh(refresh_token: String?): RefreshResponse {
        val response = client.http.post("${client.base_url}$base/refresh") {
            contentType(ContentType.Application.Json)
            attributes.put(AuthCircuitBreaker, Unit)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(NativeRefreshRequest(refresh_token))
        }
        val body: RefreshResponse = decode_or_throw(response)
        client.set_csrf(body.csrf_token)
        val rotated = body.refresh_token
            ?: parse_refresh_cookie(response.headers.getAll(HttpHeaders.SetCookie))
        return body.copy(refresh_token = rotated)
    }

    override suspend fun logout() {
        val access_token = client.session_access_token()?.takeIf { it.isNotEmpty() }
        val response = client.http.post("${client.base_url}$base/logout") {
            contentType(ContentType.Application.Json)
            attributes.put(AuthCircuitBreaker, Unit)
            access_token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody("{}")
        }
        if (!response_is_success(response.status.value)) {
            throw client.map_http_status(response.status.value, "")
        }
    }

    override suspend fun me(): UserInfo {
        val response = client.http.get("${client.base_url}$base/me")
        return decode_or_throw(response)
    }

    override suspend fun get_vault(): VaultResponse {
        val response = client.http.get("${client.base_url}$base/vault")
        return decode_or_throw(response)
    }

    override suspend fun delete_account(request: DeleteAccountRequest) {
        val response = client.http.delete("${client.base_url}$base/me") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        if (!response_is_success(response.status.value)) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
    }

    override suspend fun enroll_password_v2(request: EnrollPasswordV2Request): EnrollPasswordV2Response {
        val response = client.http.post("${client.base_url}$base/me/password-v2") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun rotate_login_salt(request: RotateLoginSaltRequest): RotateLoginSaltResponse {
        val response = client.http.post("${client.base_url}$base/me/login-salt") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun get_retired_login_salts(): RetiredLoginSaltsResponse {
        val response = client.http.get("${client.base_url}$base/me/login-salt")
        return decode_or_throw(response)
    }

    override suspend fun batch_profiles(emails: List<String>): BatchProfilesResponse {
        val response = client.http.post("${client.base_url}$base/profiles") {
            contentType(ContentType.Application.Json)
            setBody(BatchProfilesRequest(emails))
        }
        return decode_or_throw(response)
    }

    private suspend inline fun <reified T> decode_or_throw(response: HttpResponse): T {
        if (!response_is_success(response.status.value)) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
        return try {
            response.body()
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (t: Throwable) {
            throw ApiError.UnknownError(t.message ?: "decode failed")
        }
    }

    private fun response_is_success(code: Int) = code in 200..299

    private val login_v3_unavailable_statuses = setOf(404, 503)

    private fun is_safe_cookie_value(value: String): Boolean =
        value.all { it.code in 0x21..0x7e && it != ';' && it != ',' }
}

internal fun read_login_response(client: ApiClient, response: HttpResponse, body_str: String): LoginResult.Success {
    val login_resp = client.json.decodeFromString<LoginResponse>(body_str)
    client.set_csrf(login_resp.csrf_token)
    val set_cookies = response.headers.getAll(HttpHeaders.SetCookie)
    val refresh = login_resp.refresh_token ?: parse_refresh_cookie(set_cookies)
    return LoginResult.Success(
        response = login_resp.copy(refresh_token = refresh),
        trusted_device_token = parse_trusted_device_cookie(set_cookies),
    )
}

private fun parse_trusted_device_cookie(set_cookies: List<String>?): String? {
    if (set_cookies.isNullOrEmpty()) return null
    val needle = "aster_td="
    for (raw in set_cookies) {
        var idx = raw.indexOf(needle)
        while (idx >= 0) {
            val before = if (idx == 0) ' ' else raw[idx - 1]
            if (before == ' ' || before == ',' || before == ';') {
                val start = idx + needle.length
                var end = start
                while (end < raw.length && raw[end] != ';' && raw[end] != ',' && !raw[end].isWhitespace()) {
                    end++
                }
                val value = raw.substring(start, end).trim()
                if (value.isNotEmpty()) {
                    return value
                }
            }
            idx = raw.indexOf(needle, idx + 1)
        }
    }
    return null
}

private fun parse_refresh_cookie(set_cookies: List<String>?): String? =
    parse_cookie_value(set_cookies, "aster_refresh=")

private fun parse_cookie_value(set_cookies: List<String>?, needle: String): String? {
    if (set_cookies.isNullOrEmpty()) return null
    for (raw in set_cookies) {
        var idx = raw.indexOf(needle)
        while (idx >= 0) {
            val before = if (idx == 0) ' ' else raw[idx - 1]
            if (before == ' ' || before == ',' || before == ';') {
                val start = idx + needle.length
                var end = start
                while (end < raw.length && raw[end] != ';' && raw[end] != ',' && !raw[end].isWhitespace()) {
                    end++
                }
                val value = raw.substring(start, end).trim()
                if (value.isNotEmpty()) {
                    return value
                }
            }
            idx = raw.indexOf(needle, idx + 1)
        }
    }
    return null
}
