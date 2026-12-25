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

import android.content.Context
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialProviderConfigurationException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.domerrors.NotAllowedError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import org.astermail.android.api.auth.WebAuthnAssertionData
import org.astermail.android.api.auth.WebAuthnAssertionOptions
import org.astermail.android.api.auth.WebAuthnAssertionVerifyRequest
import org.astermail.android.api.security.PasskeyAttestationData
import org.astermail.android.api.security.PasskeyRegistrationCompleteRequest
import org.astermail.android.api.security.PasskeyRegistrationOptions
import org.astermail.android.api.security.PasskeyRegistrationParam
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.hkdf_sha256
import org.json.JSONArray
import org.json.JSONObject

class PasskeyCancelledException(val interrupted: Boolean = false) : Exception()

class PasskeyUnavailableException(cause: Throwable? = null, val no_provider: Boolean = false) : Exception(cause)

class PasskeyFailedException(cause: Throwable? = null) : Exception(cause)

class PasskeyAlreadyRegisteredException(cause: Throwable? = null) : Exception(cause)

private const val prf_eval_label = "aster-vault-prf-eval-v1"
private const val prf_key_salt = "aster-vault-passphrase-key-v1"
private const val prf_bound_key_salt = "aster-vault-passphrase-key-v2"
private const val prf_bound_wrap_label = "aster-vault-prf-wrap-v2|"
private const val prf_nonce_length = 12

private val b64url_encoder = Base64.getUrlEncoder().withoutPadding()
private val b64url_decoder = Base64.getUrlDecoder()
private val b64_encoder = Base64.getEncoder()
private val b64_decoder = Base64.getDecoder()

internal fun b64url_to_bytes(value: String): ByteArray =
    b64url_decoder.decode(value.trim().trimEnd('=').replace('+', '-').replace('/', '_'))

private fun b64url_to_standard(value: String): String = b64_encoder.encodeToString(b64url_to_bytes(value))

private fun normalize_b64url(value: String): String =
    if (value.isBlank()) value else b64url_encoder.encodeToString(b64url_to_bytes(value))

fun passkey_error_code(failure: Throwable?): String? {
    val source = when (failure) {
        is PasskeyUnavailableException, is PasskeyFailedException, is PasskeyAlreadyRegisteredException -> failure.cause
        else -> failure
    } ?: return null
    val type = when (source) {
        is GetCredentialException -> source.type
        is CreateCredentialException -> source.type
        else -> source.javaClass.simpleName
    }
    return type.substringAfterLast('/').substringAfterLast('.').removePrefix("TYPE_").ifBlank { null }
}

fun prf_eval_input(): String =
    b64url_encoder.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(prf_eval_label.toByteArray(Charsets.UTF_8)),
    )

private fun prf_extension(): JSONObject =
    JSONObject().put(
        "prf",
        JSONObject().put("eval", JSONObject().put("first", prf_eval_input())),
    )

fun prf_output_from(response_json: String): ByteArray? {
    val first = runCatching {
        JSONObject(response_json)
            .optJSONObject("clientExtensionResults")
            ?.optJSONObject("prf")
            ?.optJSONObject("results")
            ?.optString("first")
    }.getOrNull()
    if (first.isNullOrBlank()) return null
    return runCatching { b64url_to_bytes(first) }.getOrNull()?.takeIf { it.isNotEmpty() }
}

fun prf_enabled_from(response_json: String): Boolean =
    runCatching {
        JSONObject(response_json)
            .optJSONObject("clientExtensionResults")
            ?.optJSONObject("prf")
            ?.optBoolean("enabled", false) == true
    }.getOrDefault(false)

private fun prf_key(prf_output: ByteArray, salt: String): ByteArray =
    hkdf_sha256(prf_output, salt.toByteArray(Charsets.UTF_8), ByteArray(0), 32)

private fun prf_bound_wrap_aad(credential_id: String): ByteArray {
    val id = b64url_to_bytes(credential_id)
    require(id.isNotEmpty())
    return prf_bound_wrap_label.toByteArray(Charsets.UTF_8) + id
}

fun encrypt_passphrase_with_prf(
    prf_output: ByteArray,
    passphrase: ByteArray,
    credential_id: String,
): Pair<String, String> {
    val aad = prf_bound_wrap_aad(credential_id)
    val key = prf_key(prf_output, prf_bound_key_salt)
    val nonce = ByteArray(prf_nonce_length).also { SecureRandom().nextBytes(it) }
    try {
        val encrypted = AesGcm.encrypt(key, nonce, passphrase, aad)
        return b64_encoder.encodeToString(encrypted) to b64_encoder.encodeToString(nonce)
    } finally {
        key.fill(0)
    }
}

private fun decrypt_bound_passphrase_with_prf(
    prf_output: ByteArray,
    encrypted_b64: String,
    nonce_b64: String,
    credential_id: String,
): ByteArray? {
    val key = prf_key(prf_output, prf_bound_key_salt)
    return try {
        AesGcm.decrypt(
            key,
            b64_decoder.decode(nonce_b64),
            b64_decoder.decode(encrypted_b64),
            prf_bound_wrap_aad(credential_id),
        )
    } catch (_: Exception) {
        null
    } finally {
        key.fill(0)
    }
}

class PrfWrapOpen(val passphrase: ByteArray, val bound: Boolean)

fun open_prf_wrap(
    prf_output: ByteArray,
    encrypted_b64: String,
    nonce_b64: String,
    credential_id: String?,
    markers: PrfBoundMarkers,
): PrfWrapOpen? {
    if (!credential_id.isNullOrBlank()) {
        decrypt_bound_passphrase_with_prf(prf_output, encrypted_b64, nonce_b64, credential_id)?.let {
            markers.remember(credential_id)
            return PrfWrapOpen(it, bound = true)
        }
        if (markers.is_bound(credential_id)) return null
    }
    return decrypt_unbound_passphrase_with_prf(prf_output, encrypted_b64, nonce_b64)
        ?.let { PrfWrapOpen(it, bound = false) }
}

fun decrypt_passphrase_with_prf(
    prf_output: ByteArray,
    encrypted_b64: String,
    nonce_b64: String,
    credential_id: String? = null,
    bound_seen: Boolean = false,
): ByteArray? {
    if (!credential_id.isNullOrBlank()) {
        decrypt_bound_passphrase_with_prf(prf_output, encrypted_b64, nonce_b64, credential_id)
            ?.let { return it }
        if (bound_seen) return null
    }
    return decrypt_unbound_passphrase_with_prf(prf_output, encrypted_b64, nonce_b64)
}

private fun decrypt_unbound_passphrase_with_prf(
    prf_output: ByteArray,
    encrypted_b64: String,
    nonce_b64: String,
): ByteArray? {
    val key = prf_key(prf_output, prf_key_salt)
    return try {
        AesGcm.decrypt(key, b64_decoder.decode(nonce_b64), b64_decoder.decode(encrypted_b64))
    } catch (_: Exception) {
        null
    } finally {
        key.fill(0)
    }
}

fun assertion_request_json(options: WebAuthnAssertionOptions): String {
    val allow = JSONArray()
    options.allowCredentials.forEach { credential ->
        allow.put(
            JSONObject()
                .put("type", credential.type)
                .put("id", credential.id),
        )
    }
    return JSONObject()
        .put("challenge", options.challenge)
        .put("timeout", options.timeout)
        .put("rpId", options.rpId)
        .put("allowCredentials", allow)
        .put("userVerification", options.userVerification)
        .toString()
}

class ParsedAssertion(
    val raw_id: String,
    val credential_id: String,
    val response: WebAuthnAssertionData,
)

fun parse_assertion_response(response_json: String): ParsedAssertion {
    val parsed = JSONObject(response_json)
    val inner = parsed.optJSONObject("response")
        ?: throw PasskeyFailedException()
    val raw_id: String
    val credential_id: String
    val authenticator_data: String
    val client_data_json: String
    val signature: String
    try {
        raw_id = normalize_b64url(parsed.optString("rawId").ifBlank { parsed.optString("id") })
        credential_id = normalize_b64url(parsed.optString("id").ifBlank { raw_id })
        authenticator_data = normalize_b64url(inner.optString("authenticatorData"))
        client_data_json = normalize_b64url(inner.optString("clientDataJSON"))
        signature = normalize_b64url(inner.optString("signature"))
    } catch (failure: IllegalArgumentException) {
        throw PasskeyFailedException(failure)
    }
    if (raw_id.isBlank() || authenticator_data.isBlank() || client_data_json.isBlank() || signature.isBlank()) {
        throw PasskeyFailedException()
    }
    return ParsedAssertion(
        raw_id = raw_id,
        credential_id = credential_id,
        response = WebAuthnAssertionData(
            authenticator_data = authenticator_data,
            client_data_json = client_data_json,
            signature = signature,
        ),
    )
}

fun assertion_verify_request(
    response_json: String,
    options: WebAuthnAssertionOptions,
    challenge: TotpChallenge,
    trust_device: Boolean,
    device_label: String?,
): WebAuthnAssertionVerifyRequest {
    val parsed = parse_assertion_response(response_json)
    return WebAuthnAssertionVerifyRequest(
        id = parsed.credential_id,
        raw_id = parsed.raw_id,
        response = parsed.response,
        challenge_token = options.challenge_token,
        pending_login_token = challenge.pending_login_token,
        trust_device = trust_device,
        device_label = device_label,
        remember_me = challenge.remember_me,
    )
}

fun prf_assertion_request_json(rp_id: String, credential_id: String): String =
    JSONObject()
        .put("challenge", b64url_encoder.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) }))
        .put("timeout", 60000)
        .put("rpId", rp_id)
        .put(
            "allowCredentials",
            JSONArray().put(JSONObject().put("type", "public-key").put("id", credential_id)),
        )
        .put("userVerification", "required")
        .put("extensions", prf_extension())
        .toString()

fun registration_request_json(options: PasskeyRegistrationOptions, compat: Boolean = false): String {
    val params = JSONArray()
    options.pubKeyCredParams
        .ifEmpty { listOf(PasskeyRegistrationParam(alg = -7), PasskeyRegistrationParam(alg = -257)) }
        .forEach { param -> params.put(JSONObject().put("type", param.type).put("alg", param.alg)) }
    val user_handle = b64url_encoder.encodeToString(options.user.id.toByteArray(Charsets.US_ASCII))
    val selection = JSONObject()
        .put("residentKey", "required")
        .put("requireResidentKey", true)
        .put("userVerification", "required")
    val request = JSONObject()
        .put("challenge", options.challenge)
        .put("rp", JSONObject().put("name", options.rp.name.ifBlank { "Aster" }).put("id", options.rp.id))
        .put(
            "user",
            JSONObject()
                .put("id", user_handle)
                .put("name", options.user.name)
                .put("displayName", options.user.displayName.ifBlank { options.user.name }),
        )
        .put("pubKeyCredParams", params)
        .put("timeout", options.timeout)
        .put("attestation", "none")
        .put("excludeCredentials", exclude_credentials_json(options))
        .put("authenticatorSelection", selection)
    if (!compat) request.put("extensions", prf_extension())
    return request.toString()
}

fun exclude_credentials_json(options: PasskeyRegistrationOptions): JSONArray {
    val out = JSONArray()
    options.excludeCredentials
        .filter { it.id.isNotBlank() }
        .forEach { out.put(JSONObject().put("type", it.type).put("id", it.id)) }
    return out
}

class PasskeyRegistration(
    val request: PasskeyRegistrationCompleteRequest,
    val credential_id: String,
    val prf_output: ByteArray?,
    val prf_enabled: Boolean,
)

fun registration_complete_request(
    response_json: String,
    options: PasskeyRegistrationOptions,
    sealed_name: String?,
): PasskeyRegistration {
    val parsed = JSONObject(response_json)
    val inner = parsed.optJSONObject("response")
        ?: throw PasskeyFailedException()
    val raw_id = try {
        normalize_b64url(parsed.optString("rawId").ifBlank { parsed.optString("id") })
    } catch (failure: IllegalArgumentException) {
        throw PasskeyFailedException(failure)
    }
    val attestation_object = inner.optString("attestationObject")
    val client_data_json = inner.optString("clientDataJSON")
    if (raw_id.isBlank() || attestation_object.isBlank() || client_data_json.isBlank()) {
        throw PasskeyFailedException()
    }
    val request = try {
        PasskeyRegistrationCompleteRequest(
            id = raw_id,
            raw_id = raw_id,
            response = PasskeyAttestationData(
                attestation_object = b64url_to_standard(attestation_object),
                client_data_json = b64url_to_standard(client_data_json),
            ),
            name_encrypted = sealed_name?.takeIf { is_sealed_passkey_name(it) },
            challenge_token = options.challenge_token,
            is_passkey = true,
        )
    } catch (failure: IllegalArgumentException) {
        throw PasskeyFailedException(failure)
    }
    return PasskeyRegistration(
        request = request,
        credential_id = raw_id,
        prf_output = prf_output_from(response_json),
        prf_enabled = prf_enabled_from(response_json),
    )
}

fun map_get_credential_failure(failure: Throwable): Exception = when (failure) {
    is GetCredentialCancellationException -> PasskeyCancelledException()
    is NoCredentialException -> PasskeyUnavailableException(failure)
    is GetCredentialProviderConfigurationException -> PasskeyUnavailableException(failure, no_provider = true)
    is GetCredentialUnsupportedException -> PasskeyUnavailableException(failure, no_provider = true)
    is GetPublicKeyCredentialDomException -> when (failure.domError) {
        is NotAllowedError -> PasskeyCancelledException(interrupted = true)
        else -> PasskeyFailedException(failure)
    }
    is NoClassDefFoundError -> PasskeyUnavailableException(failure, no_provider = true)
    else -> PasskeyFailedException(failure)
}

suspend fun request_passkey_json(context: Context, request_json: String): String {
    val request = GetCredentialRequest(
        listOf(GetPublicKeyCredentialOption(request_json)),
    )
    val credential = try {
        CredentialManager.create(context).getCredential(context, request).credential
    } catch (failure: GetCredentialException) {
        throw map_get_credential_failure(failure)
    } catch (failure: NoClassDefFoundError) {
        throw map_get_credential_failure(failure)
    }
    val public_key = credential as? PublicKeyCredential
        ?: throw PasskeyFailedException()
    return public_key.authenticationResponseJson
}

fun map_create_credential_failure(failure: Throwable): Exception = when (failure) {
    is CreateCredentialCancellationException -> PasskeyCancelledException()
    is CreateCredentialNoCreateOptionException -> PasskeyUnavailableException(failure, no_provider = true)
    is CreateCredentialProviderConfigurationException -> PasskeyUnavailableException(failure, no_provider = true)
    is CreateCredentialUnsupportedException -> PasskeyUnavailableException(failure, no_provider = true)
    is CreatePublicKeyCredentialDomException -> when (failure.domError) {
        is InvalidStateError -> PasskeyAlreadyRegisteredException(failure)
        is NotAllowedError -> PasskeyCancelledException()
        else -> PasskeyFailedException(failure)
    }
    is NoClassDefFoundError -> PasskeyUnavailableException(failure, no_provider = true)
    else -> PasskeyFailedException(failure)
}

fun passkey_settings_supported(): Boolean =
    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE

fun open_passkey_settings(context: Context): Boolean {
    if (!passkey_settings_supported()) return false
    return try {
        CredentialManager.create(context).createSettingsPendingIntent().send()
        true
    } catch (_: Exception) {
        false
    }
}

suspend fun create_passkey_json(context: Context, request_json: String): String {
    val response = try {
        CredentialManager.create(context).createCredential(
            context,
            CreatePublicKeyCredentialRequest(request_json),
        )
    } catch (failure: CreateCredentialException) {
        throw map_create_credential_failure(failure)
    } catch (failure: NoClassDefFoundError) {
        throw map_create_credential_failure(failure)
    }
    val public_key = response as? CreatePublicKeyCredentialResponse
        ?: throw PasskeyFailedException()
    return public_key.registrationResponseJson
}

suspend fun request_passkey_assertion(
    context: Context,
    options: WebAuthnAssertionOptions,
): String = request_passkey_json(context, assertion_request_json(options))

const val PASSKEY_CHALLENGE_EXPIRED_MESSAGE = "Challenge expired"

fun is_passkey_challenge_expired(cause: Throwable): Boolean =
    cause is org.astermail.android.api.ApiError.ValidationError &&
        cause.messages.any { it.equals(PASSKEY_CHALLENGE_EXPIRED_MESSAGE, ignoreCase = true) }
