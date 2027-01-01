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

package org.astermail.android.devices

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.api.ApiError
import org.astermail.android.api.devices.DEVICE_CODE_LENGTH
import org.astermail.android.api.devices.DeviceCodeApi
import org.astermail.android.api.devices.DeviceCodeConfirmResponse
import org.astermail.android.api.devices.DeviceLinkError
import org.astermail.android.api.devices.PendingDevice
import org.astermail.android.api.devices.format_device_code
import org.astermail.android.api.devices.normalize_device_code
import org.astermail.android.api.security.ReauthProofRequest
import org.astermail.android.api.security.SecurityApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.DeviceEnvelope
import org.astermail.android.crypto.DeviceKeyFingerprint
import org.astermail.android.crypto.DeviceLinkProof
import org.astermail.android.crypto.zeroize
import org.astermail.android.guard.GuardLinkApprover
import org.astermail.android.guard.GuardNoDeviceException
import org.astermail.android.guard.guard_link_outcome
import org.astermail.android.guard.guard_signer
import org.astermail.android.guard.is_guard_device_required
import org.astermail.android.settings.ReauthDemand
import org.astermail.android.settings.ReauthPrompt
import org.astermail.android.settings.Reauthorized
import org.astermail.android.settings.outcome_unless_reauth
import org.astermail.android.settings.reauth_demand_of
import org.astermail.android.settings.reauthorize
import org.astermail.android.storage.SessionKeyStore

private const val EXTENSION_DEVICE_TYPE = "extension"

enum class LinkDeviceStep { INPUT, CONFIRM, SUCCESS }

enum class LinkDeviceError {
    INVALID_CODE,
    INVALID_DEVICE_KEYS,
    FINGERPRINT_MISMATCH,
    EXPIRED_CODE,
    ALREADY_LINKED,
    UPGRADE_REQUIRED,
    RATE_LIMITED,
    SESSION_EXPIRED,
    UNAVAILABLE,
    KEYS_MISMATCH,
    GUARD_DEVICE_REQUIRED,
    FAILED,
}

data class LinkDeviceUiState(
    val step: LinkDeviceStep = LinkDeviceStep.INPUT,
    val code_input: String = "",
    val pending_device: PendingDevice? = null,
    val fingerprint: String = "",
    val fingerprint_input: String = "",
    val linked_device_name: String = "",
    val proof_code: String? = null,
    val is_verifying: Boolean = false,
    val is_confirming: Boolean = false,
    val error: LinkDeviceError? = null,
    val pending_activates_at: String? = null,
    val reauth: ReauthPrompt? = null,
) {
    val is_code_complete: Boolean
        get() = normalize_device_code(code_input).length == DEVICE_CODE_LENGTH

    val typed_fingerprint: String?
        get() = DeviceKeyFingerprint.normalize(fingerprint_input)

    val fingerprint_matches: Boolean
        get() = fingerprint.isNotBlank() && typed_fingerprint == fingerprint

    val fingerprint_rejected: Boolean
        get() = typed_fingerprint != null && !fingerprint_matches
}

@HiltViewModel
class LinkDeviceViewModel @Inject constructor(
    private val device_code_api: DeviceCodeApi,
    private val session_key_store: SessionKeyStore,
    private val guard_link: GuardLinkApprover,
    @ApplicationContext private val context: Context,
    private val auth_repository: AuthRepository,
    private val security_api: SecurityApi,
) : ViewModel() {

    private val _state = MutableStateFlow(LinkDeviceUiState())
    val state: StateFlow<LinkDeviceUiState> = _state.asStateFlow()

    private var reauth_signer: guard_signer? = null
    private var sent_proof_code: String? = null

    fun on_code_change(raw: String) {
        _state.value = _state.value.copy(
            code_input = format_device_code(raw),
            error = null,
        )
    }

    fun verify_code() {
        val current = _state.value
        if (current.is_verifying || current.is_confirming) return
        if (!current.is_code_complete) {
            _state.value = current.copy(error = LinkDeviceError.INVALID_CODE)
            return
        }

        _state.value = current.copy(is_verifying = true, error = null)
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { device_code_api.verify_code(current.code_input) }
            }.onSuccess { device ->
                val fingerprint = DeviceKeyFingerprint.of_encoded(
                    device.ed25519_pk,
                    device.mlkem_pk,
                    device.x25519_pk,
                    device.action_pk,
                )
                _state.value = if (fingerprint == null) {
                    _state.value.copy(
                        is_verifying = false,
                        error = LinkDeviceError.INVALID_DEVICE_KEYS,
                    )
                } else {
                    _state.value.copy(
                        step = LinkDeviceStep.CONFIRM,
                        pending_device = device,
                        fingerprint = fingerprint,
                        fingerprint_input = "",
                        is_verifying = false,
                        error = null,
                    )
                }
            }.onFailure { throwable ->
                if (throwable is kotlinx.coroutines.CancellationException) throw throwable
                _state.value = _state.value.copy(
                    is_verifying = false,
                    error = classify(throwable),
                )
            }
        }
    }

    fun confirm_link(signer: guard_signer? = null) {
        val current = _state.value
        val device = current.pending_device ?: return
        if (current.is_confirming) return
        val typed = current.typed_fingerprint
        if (typed == null || !current.fingerprint_matches) {
            _state.value = current.copy(error = LinkDeviceError.FINGERPRINT_MISMATCH)
            return
        }

        _state.value = current.copy(is_confirming = true, error = null, reauth = null)
        viewModelScope.launch {
            runCatching {
                send_link(device, current.code_input, typed, signer, proof = null)
            }.onSuccess { response ->
                linked(device, response.machine_name, response.activates_at)
            }.onFailure { throwable ->
                if (throwable is kotlinx.coroutines.CancellationException) throw throwable
                val demand = reauth_demand_of(throwable)
                if (demand == null) {
                    link_failed(device, throwable)
                    return@onFailure
                }
                reauth_signer = signer
                _state.value = _state.value.copy(
                    is_confirming = false,
                    reauth = ReauthPrompt(needs_code = demand == ReauthDemand.totp_code),
                )
            }
        }
    }

    fun confirm_reauth(password: String, totp_code: String?, get_credential: suspend (String) -> String) {
        val current = _state.value
        val prompt = current.reauth?.takeIf { !it.busy } ?: return
        val device = current.pending_device ?: return
        val typed = current.typed_fingerprint ?: return
        if (current.is_confirming) return
        val signer = reauth_signer
        val busy = prompt.copy(busy = true, error = null)

        _state.value = current.copy(is_confirming = true, error = null, reauth = busy)
        viewModelScope.launch {
            val outcome = reauthorize(
                context = context,
                prompt = busy,
                password = password,
                totp_code = totp_code,
                derive_password_hash = auth_repository::derive_password_hash_b64,
                load_key_options = { security_api.step_up_assertion_options() },
                get_credential = get_credential,
                call = { proof ->
                    outcome_unless_reauth { send_link(device, current.code_input, typed, signer, proof) }
                },
            )
            when (outcome) {
                is Reauthorized.Retry -> _state.value = _state.value.copy(
                    is_confirming = false,
                    reauth = outcome.prompt,
                )
                is Reauthorized.Done -> outcome.value
                    .onSuccess { response -> linked(device, response.machine_name, response.activates_at) }
                    .onFailure { throwable -> link_failed(device, throwable) }
            }
        }
    }

    fun dismiss_reauth() {
        val current = _state.value
        if (current.reauth?.busy == true) return
        reauth_signer = null
        _state.value = current.copy(reauth = null)
    }

    private suspend fun send_link(
        device: PendingDevice,
        code: String,
        typed_fingerprint: String,
        signer: guard_signer?,
        proof: ReauthProofRequest?,
    ): DeviceCodeConfirmResponse {
        val action = when (val outcome = guard_link.approve(device, signer)) {
            guard_link_outcome.off -> null
            guard_link_outcome.canceled -> throw LinkCanceledException()
            guard_link_outcome.keys_mismatch -> throw KeysMismatchException()
            guard_link_outcome.needs_device -> throw GuardNoDeviceException()
            is guard_link_outcome.signed -> outcome.action
        }
        val proof_code = if (shows_proof_code(device)) DeviceLinkProof.generate_code() else null
        val envelope = withContext(Dispatchers.Default) {
            seal_for(device, typed_fingerprint, code, proof_code)
        }
        sent_proof_code = proof_code
        return withContext(Dispatchers.IO) {
            device_code_api.confirm_code(code, envelope, action, proof)
        }
    }

    private fun link_failed(device: PendingDevice, throwable: Throwable) {
        reauth_signer = null
        if (throwable is LinkCanceledException) {
            _state.value = _state.value.copy(is_confirming = false, reauth = null)
            return
        }
        if (throwable is ApiError.GuardDevicePending) {
            linked(device, "", throwable.activates_at)
            return
        }
        val error = classify(throwable)
        val restart = error == LinkDeviceError.EXPIRED_CODE ||
            error == LinkDeviceError.INVALID_CODE
        _state.value = _state.value.copy(
            step = if (restart) LinkDeviceStep.INPUT else LinkDeviceStep.CONFIRM,
            pending_device = if (restart) null else _state.value.pending_device,
            fingerprint = if (restart) "" else _state.value.fingerprint,
            fingerprint_input = if (restart) "" else _state.value.fingerprint_input,
            code_input = if (restart) "" else _state.value.code_input,
            is_confirming = false,
            error = error,
            reauth = null,
        )
    }

    private fun shows_proof_code(device: PendingDevice): Boolean =
        device.device_type != EXTENSION_DEVICE_TYPE &&
            DeviceEnvelope.choose_link_envelope_version(
                server_offered = device.envelope_versions,
                peer_offered = null,
            ) == DeviceEnvelope.ENVELOPE_V2

    private fun linked(device: PendingDevice, machine_name: String, activates_at: String?) {
        reauth_signer = null
        _state.value = _state.value.copy(
            step = LinkDeviceStep.SUCCESS,
            linked_device_name = machine_name.ifBlank { device.machine_name },
            proof_code = sent_proof_code,
            pending_device = null,
            code_input = "",
            is_confirming = false,
            error = null,
            pending_activates_at = activates_at,
            reauth = null,
        )
        sent_proof_code = null
    }

    fun on_fingerprint_change(raw: String) {
        _state.value = _state.value.copy(
            fingerprint_input = DeviceKeyFingerprint.format_input(raw),
            error = null,
        )
    }

    fun cancel_confirm() {
        _state.value = LinkDeviceUiState()
    }

    fun start_over() {
        _state.value = LinkDeviceUiState()
    }

    fun clear_error() {
        _state.value = _state.value.copy(error = null)
    }

    private fun seal_for(
        device: PendingDevice,
        confirmed_fingerprint: String,
        link_code: String,
        proof_code: String?,
    ): String {
        val ed25519_pk = DeviceEnvelope.base64url_decode(device.ed25519_pk)
        val mlkem_pk = DeviceEnvelope.base64url_decode(device.mlkem_pk)
        val x25519_pk = DeviceEnvelope.base64url_decode(device.x25519_pk)

        if (ed25519_pk.size != DeviceEnvelope.ED25519_PK_BYTES ||
            mlkem_pk.size != DeviceEnvelope.MLKEM_768_PK_BYTES ||
            x25519_pk.size != DeviceEnvelope.X25519_PK_BYTES
        ) {
            throw DeviceEnvelope.InvalidDeviceKeyException("bad device key size")
        }
        val action_pk = DeviceKeyFingerprint.decode_action_pk(device.action_pk).getOrThrow()
        val sealed_to = DeviceKeyFingerprint.of(ed25519_pk, mlkem_pk, x25519_pk, action_pk)
        if (!DeviceKeyFingerprint.matches(confirmed_fingerprint, sealed_to)) {
            throw DeviceEnvelope.InvalidDeviceKeyException("device keys do not match the typed fingerprint")
        }

        val passphrase = session_key_store.get_passphrase() ?: throw SessionExpiredException()
        val recipient = DeviceEnvelope.DeviceRecipient(ed25519_pk, mlkem_pk, x25519_pk)
        try {
            val sealed = if (proof_code == null) {
                DeviceEnvelope.seal_secret_for_device(
                    secret = passphrase,
                    recipient = recipient,
                    version = DeviceEnvelope.choose_link_envelope_version(
                        server_offered = device.envelope_versions,
                        peer_offered = null,
                    ),
                )
            } else {
                DeviceEnvelope.seal_secret_for_linked_device(
                    secret = passphrase,
                    recipient = recipient,
                    link_code = link_code,
                    proof_code = proof_code,
                )
            }
            return DeviceEnvelope.base64url_encode(sealed)
        } finally {
            zeroize(passphrase)
        }
    }

    private fun classify(throwable: Throwable): LinkDeviceError = when (throwable) {
        is SessionExpiredException -> LinkDeviceError.SESSION_EXPIRED
        is KeysMismatchException -> LinkDeviceError.KEYS_MISMATCH
        is GuardNoDeviceException -> LinkDeviceError.GUARD_DEVICE_REQUIRED
        is DeviceLinkError.CodeNotFound -> LinkDeviceError.EXPIRED_CODE
        is DeviceLinkError.AlreadyLinked -> LinkDeviceError.ALREADY_LINKED
        is DeviceLinkError.PlanUpgradeRequired -> LinkDeviceError.UPGRADE_REQUIRED
        is DeviceLinkError.ServiceUnavailable -> LinkDeviceError.UNAVAILABLE
        is DeviceEnvelope.InvalidDeviceKeyException -> LinkDeviceError.INVALID_DEVICE_KEYS
        is ApiError.NotFoundError -> LinkDeviceError.EXPIRED_CODE
        is ApiError.Conflict -> LinkDeviceError.ALREADY_LINKED
        is ApiError.RateLimited -> LinkDeviceError.RATE_LIMITED
        is ApiError.InvalidCredentials, is ApiError.UnauthorizedError -> LinkDeviceError.SESSION_EXPIRED
        is ApiError.ValidationError -> LinkDeviceError.INVALID_CODE
        else -> if (is_guard_device_required(throwable)) LinkDeviceError.GUARD_DEVICE_REQUIRED else LinkDeviceError.FAILED
    }

    private class SessionExpiredException : Exception("vault locked")
    private class KeysMismatchException : Exception("device keys do not match")
    private class LinkCanceledException : Exception("link canceled")
}
