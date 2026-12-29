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

package org.astermail.android.api.ratchet

import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import org.astermail.android.api.ApiClient

class PrekeyBundleFetchException(val status: Int) :
    java.io.IOException("prekey bundle request failed with status $status")

class RatchetStateFetchException(val status: Int) :
    java.io.IOException("ratchet state request failed with status $status")

fun is_retryable_prekey_bundle_status(status: Int): Boolean =
    status >= 500 || status == 401 || status == 408 || status == 429

const val CRYPTO_VERSION = 1

fun prekey_bundle_url(base_url: String, username_enc: String, email_enc: String, address_scoped: Boolean): String {
    val scope = if (address_scoped) "&scope=address" else ""
    return "$base_url/api/crypto/v1/ratchet/prekey-bundle/$username_enc?email=$email_enc$scope&crypto_version=$CRYPTO_VERSION"
}

@Serializable
data class RatchetStateResponse(
    val id: String,
    val conversation_id: String,
    val encrypted_state: String,
    val state_nonce: String,
    val state_version: Int,
    val updated_at: String? = null,
)

@Serializable
data class PostRatchetStateRequest(
    val conversation_id: String,
    val encrypted_state: String,
    val state_nonce: String,
)

@Serializable
data class PutRatchetStateRequest(
    val conversation_id: String,
    val encrypted_state: String,
    val state_nonce: String,
    val expected_version: Int,
)

@Serializable
data class PqSecretResponse(
    val key_id: Int,
    val encrypted_secret: String,
    val secret_nonce: String,
)

@Serializable
data class PrekeyBundleResponse(
    val user_id: String,
    val kem_identity_key: String,
    val signed_prekey: String,
    val signed_prekey_signature: String,
    val one_time_prekey: String? = null,
    val pq_prekey: PqPrekeyInfo? = null,
    val pq_kem_public_key: String? = null,
    val x3dh_max_version: Int? = null,
    val pq_capable: Boolean? = null,
    val address_scoped: Boolean? = null,
    val ec_one_time_prekey: EcOneTimePrekeyInfo? = null,
    val owner_signature: String? = null,
    val signing_public_key: String? = null,
    val account_signature: String? = null,
)

@Serializable
data class EcOneTimePrekeyInfo(
    val key_id: Int,
    val public_key: String,
    val signature: String? = null,
)

@Serializable
data class StoredKeyReadinessResponse(
    val stored_keys_ready: Boolean = false,
)

@Serializable
data class EcPrekeyStatusResponse(
    val accepted: Boolean? = null,
    val available: Int? = null,
    val target: Int? = null,
    val max_upload: Int? = null,
    val identity_must_rotate: Boolean? = null,
)

@Serializable
data class EcPrekeyUpload(
    val key_id: Int,
    val public_key: String,
    val encrypted_secret: String,
    val secret_nonce: String,
    val signature: String? = null,
)

@Serializable
data class StorePqSecretRequest(
    val key_id: Int,
    val encrypted_secret: String,
    val secret_nonce: String,
)

@Serializable
data class ResealEcPrekeySecretRequest(
    val encrypted_secret: String,
    val secret_nonce: String,
    val password_hash: String? = null,
    val totp_code: String? = null,
    val hardware_key_assertion: org.astermail.android.api.security.StepUpKeyAssertion? = null,
)

@Serializable
data class DeleteEcPrekeyRequest(
    val password_hash: String,
    val totp_code: String? = null,
    val hardware_key_assertion: org.astermail.android.api.security.StepUpKeyAssertion? = null,
)

@Serializable
data class UploadEcPrekeysRequest(
    val prekeys: List<EcPrekeyUpload>,
)

@Serializable
data class RatchetIdentityResponse(
    val user_id: String? = null,
    val kem_identity_key: String,
    val signed_prekey: String,
    val signed_prekey_signature: String? = null,
    val pq_kem_public_key: String? = null,
    val address_scoped: Boolean? = null,
)

@Serializable
data class RatchetIdentityHistoryEntry(
    val kem_identity_key: String? = null,
    val first_published_at: String? = null,
    val last_published_at: String? = null,
)

@Serializable
data class RatchetIdentityHistoryResponse(
    val entries: List<RatchetIdentityHistoryEntry> = emptyList(),
)

class RatchetLookupThrottledException(val retry_after_ms: Long?) : java.io.IOException("ratchet lookup throttled")

const val MAX_RETRY_AFTER_MS: Long = 60L * 60L * 1000L

fun parse_retry_after_ms(value: String?, now_ms: Long = System.currentTimeMillis()): Long? {
    val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    text.toLongOrNull()?.let { seconds ->
        if (seconds < 0) return null
        return if (seconds >= MAX_RETRY_AFTER_MS / 1000L) MAX_RETRY_AFTER_MS else seconds * 1000L
    }
    val at = runCatching {
        java.time.ZonedDateTime.parse(text, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrNull() ?: return null
    return (at - now_ms).coerceIn(0L, MAX_RETRY_AFTER_MS)
}

sealed class OwnRatchetIdentityLookup {
    data class Found(val identity: RatchetIdentityResponse) : OwnRatchetIdentityLookup()
    object NotFound : OwnRatchetIdentityLookup()
    object Unavailable : OwnRatchetIdentityLookup()
}

@Serializable
data class PqPrekeyInfo(
    val key_id: Int,
    val public_key: String,
    val signature: String? = null,
)

@Serializable
data class UploadPrekeyBundleRequest(
    val kem_identity_key: String,
    val signed_prekey: String,
    val signed_prekey_signature: String,
    val one_time_prekeys: List<String> = emptyList(),
    val expected_version: Int? = null,
    val pq_kem_public_key: String? = null,
    val signing_public_key: String? = null,
    val account_signature: String? = null,
    val x3dh_max_version: Int? = null,
    val password_hash: String? = null,
    val totp_code: String? = null,
    val hardware_key_assertion: org.astermail.android.api.security.StepUpKeyAssertion? = null,
)

@Serializable
data class ReportEnvelopeCapabilityRequest(
    val client_id: String,
    val max_envelope_marker: Int,
    val platform: String? = null,
    val identity_fingerprint: String? = null,
    val pq_identity_fingerprint: String? = null,
    val x3dh_max_version: Int = 1,
    val pgp_external_version: Int? = null,
    val bound_envelope_version: Int? = null,
    val address_identity_version: Int? = null,
    val ratchet_sync_version: Int? = null,
    val recovery_backup_version: Int? = null,
    val recovery_lane_version: Int? = null,
    val stored_field_version: Int? = null,
)

@Serializable
data class SyncFormatReadinessResponse(
    val ratchet_sync_v3_ready: Boolean = false,
    val recovery_backup_v2_ready: Boolean = false,
)

@Serializable
data class UploadAddressBundleRequest(
    val address: String,
    val kem_identity_key: String,
    val signed_prekey: String,
    val signed_prekey_signature: String,
    val pq_kem_public_key: String? = null,
    val owner_signature: String? = null,
)

@Serializable
data class UploadAddressBundleResponse(
    val success: Boolean = false,
    val active: Boolean = false,
)

sealed class AddressBundleUpload {
    data class Accepted(val active: Boolean) : AddressBundleUpload()
    object Unsupported : AddressBundleUpload()
    object Rejected : AddressBundleUpload()
    object Failed : AddressBundleUpload()
}

@Serializable
data class EnvelopeCapabilityResponse(
    val success: Boolean,
    val min_supported_marker: Int? = null,
    val pq_hybrid_enabled: Boolean = false,
    val identity_verified: Boolean = false,
    val pq_identity_attested: Boolean = false,
)

@Serializable
data class PlaintextEscrowEntry(
    val message_id: String = "",
    val encrypted_plaintext: String,
    val plaintext_nonce: String,
    val durable: Boolean? = null,
)

@Serializable
data class PlaintextEscrowPage(
    val entries: List<PlaintextEscrowEntry> = emptyList(),
    val next_cursor: String? = null,
)

@Serializable
data class DeletePlaintextEscrowsRequest(
    val message_ids: List<String>,
)

@Serializable
data class StoredPlaintextEscrowResponse(
    val durable: Boolean = false,
)

sealed class EscrowUpload {
    data class Stored(val durable: Boolean) : EscrowUpload()
    object Failed : EscrowUpload()
}

@Serializable
data class LaneKeyRecordResponse(
    val record: String,
)

@Serializable
data class OwnLaneKeyRow(
    val record: String,
    val sealed_private: String,
)

@Serializable
data class OwnLaneKeysResponse(
    val keys: List<OwnLaneKeyRow>,
)

@Serializable
data class UploadLaneKeyRequest(
    val record: String,
    val sealed_private: String,
)

sealed class PutStateOutcome {
    data class Success(val response: RatchetStateResponse) : PutStateOutcome()
    object VersionConflict : PutStateOutcome()
    object NotFound : PutStateOutcome()
    data class Failure(val status: Int) : PutStateOutcome()
}

sealed class PostStateOutcome {
    data class Success(val response: RatchetStateResponse) : PostStateOutcome()
    object AlreadyExists : PostStateOutcome()
    data class Failure(val status: Int) : PostStateOutcome()
}

interface RatchetApi {
    suspend fun fetch_state(conversation_id_b64: String): RatchetStateResponse?
    suspend fun post_state(conversation_id_b64: String, encrypted_state: String, state_nonce: String): PostStateOutcome
    suspend fun put_state(conversation_id_b64: String, encrypted_state: String, state_nonce: String, expected_version: Int): PutStateOutcome
    suspend fun fetch_pq_secret(key_id: Int): PqSecretResponse?
    suspend fun delete_pq_secret(key_id: Int): Boolean = false
    suspend fun fetch_prekey_bundle(username: String, email: String): PrekeyBundleResponse?
    suspend fun fetch_address_prekey_bundle(username: String, email: String): PrekeyBundleResponse? =
        fetch_prekey_bundle(username, email)
    suspend fun upload_address_bundle(request: UploadAddressBundleRequest): AddressBundleUpload =
        AddressBundleUpload.Unsupported
    suspend fun delete_state(conversation_id_b64: String): Boolean
    suspend fun upload_prekey_bundle(request: UploadPrekeyBundleRequest): Boolean
    suspend fun fetch_own_ratchet_identity(username: String, email: String): OwnRatchetIdentityLookup =
        OwnRatchetIdentityLookup.Unavailable
    suspend fun fetch_identity_history(username: String, email: String): List<RatchetIdentityHistoryEntry>? = null
    suspend fun report_envelope_capability(request: ReportEnvelopeCapabilityRequest): EnvelopeCapabilityResponse?
    suspend fun upload_plaintext_escrow(entry: PlaintextEscrowEntry): Boolean = false
    suspend fun upload_plaintext_escrow_durable(entry: PlaintextEscrowEntry): EscrowUpload =
        if (upload_plaintext_escrow(entry)) EscrowUpload.Stored(false) else EscrowUpload.Failed
    suspend fun fetch_lane_key(identity_public: String, email: String): String? = null
    suspend fun fetch_own_lane_keys(identity_public: String): List<OwnLaneKeyRow>? = null
    suspend fun put_lane_key(request: UploadLaneKeyRequest): Boolean = false
    suspend fun fetch_plaintext_escrow(message_id: String): PlaintextEscrowEntry? = null
    suspend fun list_plaintext_escrows(cursor: String?): PlaintextEscrowPage? = null
    suspend fun delete_plaintext_escrows(message_ids: List<String>): Boolean = false
    suspend fun fetch_ec_prekey_status(): EcPrekeyStatusResponse? = null
    suspend fun fetch_stored_key_readiness(): Boolean = false
    suspend fun upload_ec_prekeys(request: UploadEcPrekeysRequest): Boolean = false
    suspend fun fetch_ec_prekey_secret(key_id: Int): PqSecretResponse? = null
    suspend fun delete_ec_prekey(key_id: Int): Boolean = false
    suspend fun delete_ec_prekey_with_proof(key_id: Int, request: DeleteEcPrekeyRequest): Boolean = false
    suspend fun fetch_sync_format_readiness(): SyncFormatReadinessResponse? = null
    suspend fun put_ec_prekey_secret(key_id: Int, request: ResealEcPrekeySecretRequest): Boolean = false
    suspend fun store_pq_secret(request: StorePqSecretRequest): Boolean = false
}

class RatchetApiImpl(private val client: ApiClient) : RatchetApi {
    private val base = "/api/crypto/v1/ratchet/state"
    private val ec_prekeys = "/api/crypto/v1/keys/ec-prekeys"
    private val lane_keys = "/api/crypto/v1/ratchet/lane-key"

    override suspend fun fetch_state(conversation_id_b64: String): RatchetStateResponse? {
        val encoded = java.net.URLEncoder.encode(conversation_id_b64, "UTF-8").replace("+", "%20")
        val response = client.http.get("${client.base_url}$base/$encoded")
        if (response.status.value == 404) return null
        if (response.status.value !in 200..299) throw RatchetStateFetchException(response.status.value)
        return try {
            response.body<RatchetStateResponse>()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            throw RatchetStateFetchException(response.status.value)
        }
    }

    override suspend fun post_state(
        conversation_id_b64: String,
        encrypted_state: String,
        state_nonce: String,
    ): PostStateOutcome {
        val response = client.http.post("${client.base_url}$base") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(PostRatchetStateRequest(conversation_id_b64, encrypted_state, state_nonce))
        }
        return when (response.status.value) {
            in 200..299 -> try { PostStateOutcome.Success(response.body()) } catch (_: Throwable) { PostStateOutcome.Failure(response.status.value) }
            409 -> PostStateOutcome.AlreadyExists
            else -> PostStateOutcome.Failure(response.status.value)
        }
    }

    override suspend fun fetch_pq_secret(key_id: Int): PqSecretResponse? {
        val response = client.http.get("${client.base_url}/api/crypto/v1/ratchet/pq-secret/$key_id")
        if (response.status.value == 404) return null
        if (response.status.value !in 200..299) return null
        return try { response.body() } catch (_: Throwable) { null }
    }

    override suspend fun delete_pq_secret(key_id: Int): Boolean {
        val response = client.http.delete("${client.base_url}/api/crypto/v1/ratchet/pq-secret/$key_id") {
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
        }
        return response.status.value in 200..299 || response.status.value == 404
    }

    override suspend fun store_pq_secret(request: StorePqSecretRequest): Boolean {
        val response = client.http.post("${client.base_url}/api/crypto/v1/ratchet/pq-secret") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return response.status.value in 200..299
    }

    override suspend fun put_state(
        conversation_id_b64: String,
        encrypted_state: String,
        state_nonce: String,
        expected_version: Int,
    ): PutStateOutcome {
        val response = client.http.put("${client.base_url}$base") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(PutRatchetStateRequest(conversation_id_b64, encrypted_state, state_nonce, expected_version))
        }
        return when (response.status.value) {
            in 200..299 -> try { PutStateOutcome.Success(response.body()) } catch (_: Throwable) { PutStateOutcome.Failure(response.status.value) }
            404 -> PutStateOutcome.NotFound
            409 -> PutStateOutcome.VersionConflict
            else -> PutStateOutcome.Failure(response.status.value)
        }
    }

    override suspend fun delete_state(conversation_id_b64: String): Boolean {
        val encoded = java.net.URLEncoder.encode(conversation_id_b64, "UTF-8").replace("+", "%20")
        val response = client.http.delete("${client.base_url}$base/$encoded") {
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
        }
        return response.status.value in 200..299 || response.status.value == 404
    }

    override suspend fun fetch_prekey_bundle(username: String, email: String): PrekeyBundleResponse? {
        val username_enc = java.net.URLEncoder.encode(username, "UTF-8").replace("+", "%20")
        val email_enc = java.net.URLEncoder.encode(email, "UTF-8").replace("+", "%20")
        val response = client.http.get(prekey_bundle_url(client.base_url, username_enc, email_enc, address_scoped = false))
        if (response.status.value == 404) return null
        if (is_retryable_prekey_bundle_status(response.status.value)) {
            throw PrekeyBundleFetchException(response.status.value)
        }
        if (response.status.value !in 200..299) return null
        return try { response.body() } catch (_: Throwable) { null }
    }

    override suspend fun fetch_address_prekey_bundle(username: String, email: String): PrekeyBundleResponse? {
        val username_enc = java.net.URLEncoder.encode(username, "UTF-8").replace("+", "%20")
        val email_enc = java.net.URLEncoder.encode(email, "UTF-8").replace("+", "%20")
        val response = client.http.get(prekey_bundle_url(client.base_url, username_enc, email_enc, address_scoped = true))
        if (response.status.value == 404) return null
        if (is_retryable_prekey_bundle_status(response.status.value)) {
            throw PrekeyBundleFetchException(response.status.value)
        }
        if (response.status.value !in 200..299) return null
        return try { response.body() } catch (_: Throwable) { null }
    }

    override suspend fun upload_address_bundle(request: UploadAddressBundleRequest): AddressBundleUpload {
        val response = try {
            client.http.put("${client.base_url}/api/crypto/v1/ratchet/address-bundle") {
                contentType(ContentType.Application.Json)
                client.get_csrf()?.let { header("X-CSRF-Token", it) }
                setBody(request)
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            return AddressBundleUpload.Failed
        }
        val status = response.status.value
        if (status == 404 || status == 405) return AddressBundleUpload.Unsupported
        if (status in 400..499) return AddressBundleUpload.Rejected
        if (status !in 200..299) return AddressBundleUpload.Failed
        val body = try {
            response.body<UploadAddressBundleResponse>()
        } catch (_: Throwable) {
            return AddressBundleUpload.Failed
        }
        return AddressBundleUpload.Accepted(body.active)
    }

    override suspend fun fetch_own_ratchet_identity(username: String, email: String): OwnRatchetIdentityLookup {
        val username_enc = java.net.URLEncoder.encode(username, "UTF-8").replace("+", "%20")
        val email_enc = java.net.URLEncoder.encode(email, "UTF-8").replace("+", "%20")
        val response = client.http.get("${client.base_url}/api/crypto/v1/ratchet/identity/$username_enc?email=$email_enc")
        if (response.status.value == 429) throw RatchetLookupThrottledException(parse_retry_after_ms(response.headers["Retry-After"]))
        if (response.status.value == 404) return OwnRatchetIdentityLookup.NotFound
        if (response.status.value !in 200..299) return OwnRatchetIdentityLookup.Unavailable
        return try {
            OwnRatchetIdentityLookup.Found(response.body())
        } catch (_: Throwable) {
            OwnRatchetIdentityLookup.Unavailable
        }
    }

    override suspend fun fetch_identity_history(username: String, email: String): List<RatchetIdentityHistoryEntry>? {
        val username_enc = java.net.URLEncoder.encode(username, "UTF-8").replace("+", "%20")
        val email_enc = java.net.URLEncoder.encode(email, "UTF-8").replace("+", "%20")
        val response = client.http.get("${client.base_url}/api/crypto/v1/ratchet/prekey-bundle/$username_enc/history?email=$email_enc")
        if (response.status.value == 429) throw RatchetLookupThrottledException(parse_retry_after_ms(response.headers["Retry-After"]))
        if (response.status.value !in 200..299) return null
        return try {
            response.body<RatchetIdentityHistoryResponse>().entries
                .filter { entry -> !entry.kem_identity_key.isNullOrBlank() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    override suspend fun upload_prekey_bundle(request: UploadPrekeyBundleRequest): Boolean {
        val response = client.http.put("${client.base_url}/api/crypto/v1/ratchet/prekey-bundle") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        throw_if_forbidden(response)
        return response.status.value in 200..299
    }

    override suspend fun report_envelope_capability(
        request: ReportEnvelopeCapabilityRequest,
    ): EnvelopeCapabilityResponse? {
        val response = client.http.post("${client.base_url}/api/crypto/v1/ratchet/envelope-capability") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        if (response.status.value !in 200..299) return null
        return try { response.body() } catch (_: Throwable) { null }
    }

    override suspend fun upload_plaintext_escrow(entry: PlaintextEscrowEntry): Boolean {
        val response = client.http.post("${client.base_url}/api/crypto/v1/ratchet/plaintext") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(entry)
        }
        return response.status.value in 200..299
    }

    override suspend fun upload_plaintext_escrow_durable(entry: PlaintextEscrowEntry): EscrowUpload {
        val response = client.http.post("${client.base_url}/api/crypto/v1/ratchet/plaintext") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(entry)
        }
        if (response.status.value !in 200..299) return EscrowUpload.Failed
        val durable = try {
            response.body<StoredPlaintextEscrowResponse>().durable
        } catch (_: Throwable) {
            false
        }
        return EscrowUpload.Stored(durable)
    }

    override suspend fun fetch_lane_key(identity_public: String, email: String): String? {
        val encoded = java.net.URLEncoder.encode(identity_public, "UTF-8").replace("+", "%20")
        val email_enc = java.net.URLEncoder.encode(email.trim().lowercase(), "UTF-8").replace("+", "%20")
        val response = client.http.get("${client.base_url}$lane_keys?identity=$encoded&email=$email_enc")
        if (response.status.value == 404) return null
        if (response.status.value !in 200..299) throw java.io.IOException("lane key lookup failed")
        val body = response.body<kotlinx.serialization.json.JsonObject>()
        val field = body["record"] ?: throw java.io.IOException("lane key lookup failed")
        if (field is kotlinx.serialization.json.JsonNull) return null
        val record = (field as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw java.io.IOException("lane key lookup failed")
        return record.takeIf { it.isNotBlank() }
    }

    override suspend fun fetch_own_lane_keys(identity_public: String): List<OwnLaneKeyRow>? {
        val encoded = java.net.URLEncoder.encode(identity_public, "UTF-8").replace("+", "%20")
        val response = client.http.get("${client.base_url}$lane_keys/own?identity=$encoded")
        if (response.status.value !in 200..299) return null
        return try { response.body<OwnLaneKeysResponse>().keys } catch (_: Throwable) { null }
    }

    override suspend fun put_lane_key(request: UploadLaneKeyRequest): Boolean {
        val response = client.http.put("${client.base_url}$lane_keys") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return response.status.value in 200..299
    }

    override suspend fun list_plaintext_escrows(cursor: String?): PlaintextEscrowPage? {
        val next = cursor?.let { "&cursor=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
        val response = client.http.get("${client.base_url}/api/crypto/v1/ratchet/plaintexts?paged=true&limit=500$next")
        if (response.status.value !in 200..299) return null
        return try { response.body<PlaintextEscrowPage>() } catch (_: Throwable) { null }
    }

    override suspend fun delete_plaintext_escrows(message_ids: List<String>): Boolean {
        val response = client.http.post("${client.base_url}/api/crypto/v1/ratchet/plaintexts/delete") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(DeletePlaintextEscrowsRequest(message_ids))
        }
        return response.status.value in 200..299
    }

    override suspend fun fetch_plaintext_escrow(message_id: String): PlaintextEscrowEntry? {
        val encoded = java.net.URLEncoder.encode(message_id, "UTF-8").replace("+", "%20")
        val response = client.http.get("${client.base_url}/api/crypto/v1/ratchet/plaintext/$encoded")
        if (response.status.value == 404) return null
        if (response.status.value !in 200..299) return null
        return try { response.body() } catch (_: Throwable) { null }
    }

    override suspend fun fetch_stored_key_readiness(): Boolean {
        val response = client.http.get("${client.base_url}/api/crypto/v1/ratchet/stored-key-readiness")
        if (response.status.value !in 200..299) return false
        return try { response.body<StoredKeyReadinessResponse>().stored_keys_ready } catch (_: Throwable) { false }
    }

    override suspend fun fetch_ec_prekey_status(): EcPrekeyStatusResponse? {
        val response = client.http.get("${client.base_url}$ec_prekeys/status")
        if (response.status.value !in 200..299) return null
        return try { response.body() } catch (_: Throwable) { null }
    }

    override suspend fun upload_ec_prekeys(request: UploadEcPrekeysRequest): Boolean {
        val response = client.http.post("${client.base_url}$ec_prekeys") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return response.status.value in 200..299
    }

    override suspend fun fetch_ec_prekey_secret(key_id: Int): PqSecretResponse? {
        val response = client.http.get("${client.base_url}$ec_prekeys/secret/$key_id")
        if (response.status.value !in 200..299) return null
        return try { response.body() } catch (_: Throwable) { null }
    }

    override suspend fun put_ec_prekey_secret(key_id: Int, request: ResealEcPrekeySecretRequest): Boolean {
        val response = client.http.put("${client.base_url}$ec_prekeys/secret/$key_id") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        throw_if_forbidden(response)
        return response.status.value in 200..299 || response.status.value == 404
    }

    override suspend fun delete_ec_prekey(key_id: Int): Boolean {
        val response = client.http.delete("${client.base_url}$ec_prekeys/$key_id") {
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
        }
        throw_if_forbidden(response)
        return response.status.value in 200..299 || response.status.value == 404
    }

    override suspend fun delete_ec_prekey_with_proof(key_id: Int, request: DeleteEcPrekeyRequest): Boolean {
        val response = client.http.delete("${client.base_url}$ec_prekeys/$key_id") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        throw_if_forbidden(response)
        return response.status.value in 200..299 || response.status.value == 404
    }

    private suspend fun throw_if_forbidden(response: io.ktor.client.statement.HttpResponse) {
        if (response.status.value != 403 && response.status.value != 400) return
        val body = try { response.body<String>() } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (_: Throwable) { "" }
        throw client.map_http_status(response.status.value, body)
    }

    override suspend fun fetch_sync_format_readiness(): SyncFormatReadinessResponse? {
        val response = client.http.get("${client.base_url}/api/crypto/v1/ratchet/sync-format-readiness")
        if (response.status.value == 404) return SyncFormatReadinessResponse()
        if (response.status.value !in 200..299) return null
        return try { response.body<SyncFormatReadinessResponse>() } catch (_: Throwable) { null }
    }
}
