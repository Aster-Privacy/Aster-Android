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

package org.astermail.android.api.encryption

import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError

@Serializable
data class PgpKeyInfo(
    val fingerprint: String = "",
    val key_id: String = "",
    val algorithm: String = "",
    val key_size: Int = 0,
    val created_at: String = "",
    val expires_at: String? = null,
    val public_key_armored: String = "",
    val decrypt_count: Int = 0,
    val last_used_decrypt_at: String? = null,
    val role: String? = null,
    val sealable_at_rest: Boolean? = null,
)

@Serializable
data class IdentityKeyStatus(
    val key_fingerprint: String? = null,
    val current_public_key: String? = null,
)

@Serializable
data class ExternalPgpKeyInfo(
    val fingerprint: String = "",
    val key_id: String = "",
    val algorithm: String = "",
    val key_size: Int = 0,
    val public_key_armored: String = "",
    val wrapped_private_key: String = "",
    val created_at: String = "",
    val expires_at: String? = null,
    val published: Boolean = false,
    val uid_mismatch: Boolean = false,
)

@Serializable
data class ExternalPgpKeyResponse(
    val key: ExternalPgpKeyInfo? = null,
)

@Serializable
data class PublishExternalPgpKeyRequest(
    val publish: Boolean,
    val password_hash: String? = null,
    val totp_code: String? = null,
    val hardware_key_assertion: org.astermail.android.api.security.StepUpKeyAssertion? = null,
)

@Serializable
data class RecoveryCodesStatus(
    val total_codes: Int = 0,
    val available_codes: Int = 0,
    val created_at: String? = null,
)

@Serializable
data class EncryptionSettings(
    val auto_discover_keys: Boolean = false,
    val encrypt_by_default: Boolean = false,
    val require_encryption: Boolean = false,
    val ipfs_storage_enabled: Boolean = false,
    val alias_pgp_enabled: Boolean = true,
)

@Serializable
data class UpdateEncryptionSettingsRequest(
    val auto_discover_keys: Boolean? = null,
    val encrypt_by_default: Boolean? = null,
    val require_encryption: Boolean? = null,
    val ipfs_storage_enabled: Boolean? = null,
    val alias_pgp_enabled: Boolean? = null,
    val publish_keys_to_keyserver: Boolean? = null,
    val password_hash: String? = null,
    val totp_code: String? = null,
    val hardware_key_assertion: org.astermail.android.api.security.StepUpKeyAssertion? = null,
)

@Serializable
data class WkdStatusResponse(
    val published: Boolean = false,
    val url: String? = null,
)

@Serializable
data class KeyserverStatusResponse(
    val published: Boolean = false,
    val fingerprint: String? = null,
)

@Serializable
data class PublishKeyserverRequest(
    val addresses: List<String>,
)

@Serializable
data class PublishKeyResponse(
    val success: Boolean = false,
    val url: String? = null,
)

@Serializable
data class ExportKeyRequest(
    val include_private: Boolean = false,
    val password_hash: String = "",
    val format: String = "armored",
    val totp_code: String? = null,
)

@Serializable
data class ExportKeyResponse(
    val public_key_armored: String = "",
    val public_key: String = "",
    val fingerprint: String = "",
    val private_key_encrypted: String? = null,
    val encrypted_private_key_blob: String? = null,
    val private_key_nonce: String? = null,
    val client_side_decryption: Boolean = false,
)

@Serializable
data class EncryptionSaltResponse(
    val salt: String = "",
    val totp_required: Boolean = false,
    val kdf_version: JsonElement? = null,
)

@Serializable
data class RepublishPgpKeyRequest(
    val fingerprint: String,
    val key_id: String,
    val public_key_armored: String,
    val encrypted_private_key: String,
    val private_key_nonce: String,
    val algorithm: String = "ecc_curve25519",
    val key_size: Int = 256,
    val password_hash: String? = null,
    val totp_code: String? = null,
    val hardware_key_assertion: org.astermail.android.api.security.StepUpKeyAssertion? = null,
)

@Serializable
data class RepublishPgpKeyResponse(
    val fingerprint: String = "",
    val success: Boolean = false,
)

@Serializable
data class CompactPgpKeyEntry(
    val fingerprint: String,
    val public_key: String,
    val has_copy: Boolean = false,
)

@Serializable
data class CompactPgpKeyList(
    val keys: List<CompactPgpKeyEntry> = emptyList(),
)

@Serializable
data class PutCompactPgpKeyRequest(
    val fingerprint: String,
    val public_key: String,
)

@Serializable
data class PutCompactPgpKeyResponse(
    val stored: Boolean = false,
)

interface EncryptionApi {
    suspend fun get_pgp_key_info(): PgpKeyInfo
    suspend fun get_recovery_codes_status(): RecoveryCodesStatus
    suspend fun get_encryption_settings(): EncryptionSettings
    suspend fun update_encryption_settings(request: UpdateEncryptionSettingsRequest): Boolean
    suspend fun get_encryption_salt(): EncryptionSaltResponse
    suspend fun export_public_key(): ExportKeyResponse
    suspend fun export_private_key(request: ExportKeyRequest): ExportKeyResponse
    suspend fun get_wkd_status(): WkdStatusResponse
    suspend fun get_keyserver_status(): KeyserverStatusResponse
    suspend fun publish_to_wkd(): PublishKeyResponse
    suspend fun unpublish_from_wkd(
        proof: org.astermail.android.api.security.ReauthProofRequest? = null,
    ): PublishKeyResponse
    suspend fun publish_to_keyserver(addresses: List<String>): PublishKeyResponse
    suspend fun republish_pgp_key(request: RepublishPgpKeyRequest): RepublishPgpKeyResponse
    suspend fun get_external_pgp_key(): ExternalPgpKeyInfo? = null
    suspend fun get_identity_key_status(): IdentityKeyStatus? = null
    suspend fun set_external_pgp_key_published(
        publish: Boolean,
        proof: org.astermail.android.api.security.ReauthProofRequest? = null,
    ): ExternalPgpKeyInfo =
        throw ApiError.UnknownError("unsupported")
    suspend fun delete_external_pgp_key(purge: Boolean): Boolean = false
    suspend fun list_compact_public_keys(): CompactPgpKeyList = CompactPgpKeyList()
    suspend fun put_compact_public_key(request: PutCompactPgpKeyRequest): PutCompactPgpKeyResponse =
        PutCompactPgpKeyResponse()
}

class EncryptionApiImpl(private val client: ApiClient) : EncryptionApi {
    private val crypto_base = "/api/crypto/v1"
    private val settings_base = "/api/settings/v1"

    override suspend fun get_pgp_key_info(): PgpKeyInfo =
        decode_or_throw(client.http.get("${client.base_url}$crypto_base/encryption/pgp-key"))

    override suspend fun get_recovery_codes_status(): RecoveryCodesStatus =
        decode_or_throw(client.http.get("${client.base_url}$crypto_base/encryption/recovery-status"))

    override suspend fun get_encryption_settings(): EncryptionSettings =
        decode_or_throw(client.http.get("${client.base_url}$settings_base/encryption"))

    override suspend fun update_encryption_settings(request: UpdateEncryptionSettingsRequest): Boolean {
        val response = client.http.put("${client.base_url}$settings_base/encryption") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) { throw cancelled } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
        return true
    }

    override suspend fun get_encryption_salt(): EncryptionSaltResponse =
        decode_or_throw(client.http.get("${client.base_url}$crypto_base/encryption/salt") {
            parameter("skip_cache", "true")
        })

    override suspend fun export_public_key(): ExportKeyResponse {
        val response = client.http.post("${client.base_url}$crypto_base/keys/pgp/export") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(ExportKeyRequest(include_private = false))
        }
        return decode_or_throw(response)
    }

    override suspend fun export_private_key(request: ExportKeyRequest): ExportKeyResponse {
        val response = client.http.post("${client.base_url}$crypto_base/keys/pgp/export") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun get_wkd_status(): WkdStatusResponse =
        decode_or_throw(client.http.get("${client.base_url}$crypto_base/keys/publish/wkd/status"))

    override suspend fun get_keyserver_status(): KeyserverStatusResponse =
        decode_or_throw(client.http.get("${client.base_url}$crypto_base/keys/publish/keyserver/status"))

    override suspend fun publish_to_wkd(): PublishKeyResponse {
        val response = client.http.post("${client.base_url}$crypto_base/keys/publish/wkd") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(emptyMap<String, String>())
        }
        return decode_or_throw(response)
    }

    override suspend fun unpublish_from_wkd(
        proof: org.astermail.android.api.security.ReauthProofRequest?,
    ): PublishKeyResponse {
        val response = client.http.delete("${client.base_url}$crypto_base/keys/publish/wkd") {
            if (proof != null) {
                contentType(ContentType.Application.Json)
                setBody(proof)
            }
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
        }
        return decode_or_throw(response)
    }

    override suspend fun publish_to_keyserver(addresses: List<String>): PublishKeyResponse {
        val response = client.http.post("${client.base_url}$crypto_base/keys/publish/keyserver") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(PublishKeyserverRequest(addresses))
        }
        return decode_or_throw(response)
    }

    override suspend fun republish_pgp_key(request: RepublishPgpKeyRequest): RepublishPgpKeyResponse {
        val response = client.http.post("${client.base_url}$crypto_base/keys/pgp/republish") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun list_compact_public_keys(): CompactPgpKeyList =
        decode_or_throw(client.http.get("${client.base_url}$crypto_base/keys/pgp/compact-copies"))

    override suspend fun put_compact_public_key(request: PutCompactPgpKeyRequest): PutCompactPgpKeyResponse {
        val response = client.http.put("${client.base_url}$crypto_base/keys/pgp/compact-copies") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun get_identity_key_status(): IdentityKeyStatus =
        decode_or_throw(client.http.get("${client.base_url}$crypto_base/keys/identity/status"))

    override suspend fun get_external_pgp_key(): ExternalPgpKeyInfo? =
        decode_or_throw<ExternalPgpKeyResponse>(
            client.http.get("${client.base_url}$crypto_base/keys/pgp/external"),
        ).key

    override suspend fun set_external_pgp_key_published(
        publish: Boolean,
        proof: org.astermail.android.api.security.ReauthProofRequest?,
    ): ExternalPgpKeyInfo {
        val response = client.http.post("${client.base_url}$crypto_base/keys/pgp/external/publish") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(
                PublishExternalPgpKeyRequest(
                    publish = publish,
                    password_hash = proof?.password_hash,
                    totp_code = proof?.totp_code,
                    hardware_key_assertion = proof?.hardware_key_assertion,
                ),
            )
        }
        return decode_or_throw(response)
    }

    override suspend fun delete_external_pgp_key(purge: Boolean): Boolean {
        val response = client.http.delete("${client.base_url}$crypto_base/keys/pgp/external") {
            parameter("purge", purge.toString())
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
        return true
    }

    private suspend inline fun <reified T> decode_or_throw(response: HttpResponse): T {
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
        return try { response.body() } catch (t: kotlin.coroutines.cancellation.CancellationException) { throw t } catch (t: Throwable) { throw ApiError.UnknownError(t.message ?: "decode failed") }
    }
}
