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

package org.astermail.android.api.keys

import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.api.ApiClient

@Serializable
data class PublicKeyResponse(
    val username: String,
    val public_key: String,
    val internal: Boolean = false,
)

@Serializable
data class UpdateVaultResponse(
    val success: Boolean,
)

@Serializable
data class CurrentVaultResponse(
    val encrypted_vault: String,
    val vault_nonce: String,
    val vault_format: Int = 1,
    val updated_at: String? = null,
    val vault_kdf_iterations: Int? = null,
    val vault_sha256: String? = null,
    val vault_recovered_write_count: Long? = null,
)

@Serializable
data class AccountKeyTokenResponse(
    val token: String,
    val key_fingerprint: String,
    val version: Long,
    val updated_at: String? = null,
)

@Serializable
data class AccountKeyTokenHistoryEntry(
    val token: String,
    val key_fingerprint: String,
    val version: Long,
    val archived_at: String? = null,
)

@Serializable
data class PutAccountKeyTokenRequest(
    val token: String,
    val key_fingerprint: String,
)

@Serializable
data class AccountKeyTokenHistoryResponse(
    val entries: List<AccountKeyTokenHistoryEntry> = emptyList(),
)

sealed class CurrentVaultResult {
    data class Available(
        val encrypted_vault: String,
        val vault_nonce: String,
        val vault_kdf_iterations: Int? = null,
        val vault_sha256: String? = null,
        val vault_recovered_write_count: Long? = null,
    ) : CurrentVaultResult()
    object Missing : CurrentVaultResult()
    object Unavailable : CurrentVaultResult()
}

data class AccountKeyCapabilityFlags(
    val format_writes: Boolean,
    val data_conversion: Boolean,
    val device_recovery: Boolean = false,
    val sealed_passkey_names: Boolean = false,
)

data class AccountDataConversionStatus(
    val sent_mail_done_at: String?,
    val preferences_done_at: String?,
    val remaining_sent: Long,
    val remaining_attachments: Long,
)

enum class ConversionWriteResult { CONVERTED, ALREADY_CONVERTED, SOURCE_CHANGED, FAILED }

@Serializable
data class ConvertSentEnvelopeRequest(
    val encrypted_envelope: String,
    val expected_envelope_sha256: String,
)

@Serializable
data class ConvertAttachmentMetaRequest(
    val encrypted_meta: String,
    val expected_meta_sha256: String,
)

@Serializable
data class ConversionProgressRequest(
    val sent_mail_done: Boolean? = null,
    val preferences_done: Boolean? = null,
    val converted: Long? = null,
    val skipped: Long? = null,
)

@Serializable
data class ExternalKeyFingerprintChange(
    val prior_fingerprint: String,
    val new_fingerprint: String,
    val source: String = "",
    val observed_at: String = "",
)

@Serializable
data class ExternalKeyInfo(
    val email: String,
    val found: Boolean,
    val public_key: String? = null,
    val fingerprint: String? = null,
    val source: String? = null,
    val expires_at: String? = null,
    val will_encrypt: Boolean = false,
    val fingerprint_change: ExternalKeyFingerprintChange? = null,
)

@Serializable
data class DiscoverKeyRequest(val email: String)

@Serializable
data class DiscoverKeysRequest(val emails: List<String>)

@Serializable
data class DiscoverKeysResponse(val keys: List<ExternalKeyInfo> = emptyList())

@Serializable
data class AcknowledgeFingerprintChangeRequest(
    val email: String,
    val prior_fingerprint: String,
    val new_fingerprint: String,
)

@Serializable
data class AcknowledgeFingerprintChangeResponse(val acknowledged: Boolean = false)

@Serializable
data class VaultHistoryEntry(
    val encrypted_vault: String,
    val vault_nonce: String,
    val archived_at: String? = null,
)

@Serializable
data class VaultHistoryResponse(
    val entries: List<VaultHistoryEntry> = emptyList(),
)

interface KeysApi {
    suspend fun get_recipient_public_key(username: String, email: String? = null): PublicKeyResponse
    suspend fun discover_external_key(email: String): ExternalKeyInfo
    suspend fun discover_external_keys_batch(emails: List<String>): List<ExternalKeyInfo>
    suspend fun acknowledge_external_key_fingerprint_change(
        email: String,
        prior_fingerprint: String,
        new_fingerprint: String,
    ): Boolean
    suspend fun fetch_current_vault(): CurrentVaultResult
    suspend fun get_vault_history(): List<VaultHistoryEntry>? = null
    suspend fun get_account_key_token(): AccountKeyTokenResponse? = null
    suspend fun get_account_key_token_history(): List<AccountKeyTokenHistoryEntry> = emptyList()
    suspend fun get_account_key_token_history_or_null(): List<AccountKeyTokenHistoryEntry>? = null
    suspend fun put_account_key_token_if_absent(
        token: String,
        key_fingerprint: String,
    ): AccountKeyTokenResponse? = null
    suspend fun get_account_key_format_writes(): Boolean = false
    suspend fun get_account_key_capabilities(): AccountKeyCapabilityFlags =
        AccountKeyCapabilityFlags(
            format_writes = get_account_key_format_writes(),
            data_conversion = false,
            device_recovery = false,
        )
    suspend fun get_account_data_conversion(): AccountDataConversionStatus? = null
    suspend fun convert_sent_envelope(
        item_id: String,
        request: ConvertSentEnvelopeRequest,
    ): ConversionWriteResult = ConversionWriteResult.FAILED
    suspend fun convert_attachment_meta(
        attachment_id: String,
        request: ConvertAttachmentMetaRequest,
    ): ConversionWriteResult = ConversionWriteResult.FAILED
    suspend fun report_account_data_conversion(request: ConversionProgressRequest): Boolean = false
}

const val external_key_discovery_timeout_millis = 45_000L

class KeysApiImpl(private val client: ApiClient) : KeysApi {
    private val base = "/api/crypto/v1/keys"

    override suspend fun get_recipient_public_key(username: String, email: String?): PublicKeyResponse {
        val response = client.http.get("${client.base_url}$base/public/${username.encodeURLPathPart()}") {
            if (email != null) parameter("email", email)
        }
        if (response.status.value !in 200..299) {
            throw client.map_http_status(response.status.value, "")
        }
        return response.body()
    }

    override suspend fun discover_external_key(email: String): ExternalKeyInfo {
        val response = client.http.post("${client.base_url}$base/external/discover") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(DiscoverKeyRequest(email))
        }
        if (response.status.value !in 200..299) {
            throw client.map_http_status(response.status.value, "")
        }
        return response.body()
    }

    override suspend fun discover_external_keys_batch(emails: List<String>): List<ExternalKeyInfo> {
        if (emails.isEmpty()) return emptyList()
        val response = client.http.post("${client.base_url}$base/external/discover/batch") {
            timeout {
                requestTimeoutMillis = external_key_discovery_timeout_millis
                socketTimeoutMillis = external_key_discovery_timeout_millis
            }
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(DiscoverKeysRequest(emails))
        }
        if (response.status.value !in 200..299) {
            throw client.map_http_status(response.status.value, "")
        }
        return response.body<DiscoverKeysResponse>().keys
    }

    override suspend fun acknowledge_external_key_fingerprint_change(
        email: String,
        prior_fingerprint: String,
        new_fingerprint: String,
    ): Boolean {
        val response = client.http.post(
            "${client.base_url}$base/external/fingerprint-change/acknowledge",
        ) {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(
                AcknowledgeFingerprintChangeRequest(
                    email,
                    prior_fingerprint,
                    new_fingerprint,
                ),
            )
        }
        if (response.status.value !in 200..299) return false
        return response.body<AcknowledgeFingerprintChangeResponse>().acknowledged
    }

    override suspend fun fetch_current_vault(): CurrentVaultResult {
        val response = runCatching { client.http.get("${client.base_url}$base/vault") }
            .getOrNull() ?: return CurrentVaultResult.Unavailable
        return when (response.status.value) {
            in 200..299 -> runCatching<CurrentVaultResult> {
                val body: CurrentVaultResponse = response.body()
                CurrentVaultResult.Available(
                    body.encrypted_vault,
                    body.vault_nonce,
                    body.vault_kdf_iterations,
                    body.vault_sha256,
                    body.vault_recovered_write_count,
                )
            }.getOrDefault(CurrentVaultResult.Unavailable)
            404, 405 -> CurrentVaultResult.Missing
            else -> CurrentVaultResult.Unavailable
        }
    }

    override suspend fun get_vault_history(): List<VaultHistoryEntry>? {
        val response = runCatching { client.http.get("${client.base_url}$base/vault/history") }
            .getOrNull() ?: return null
        if (response.status.value !in 200..299) return null
        return runCatching { response.body<VaultHistoryResponse>().entries }.getOrNull()
    }

    override suspend fun get_account_key_token(): AccountKeyTokenResponse? {
        val response = runCatching { client.http.get("${client.base_url}$base/account-key") }
            .getOrNull() ?: return null
        if (response.status.value !in 200..299) return null
        return runCatching { response.body<AccountKeyTokenResponse>() }.getOrNull()
    }

    override suspend fun get_account_key_token_history(): List<AccountKeyTokenHistoryEntry> {
        val response = runCatching { client.http.get("${client.base_url}$base/account-key/history") }
            .getOrNull() ?: return emptyList()
        if (response.status.value !in 200..299) return emptyList()
        return runCatching { response.body<AccountKeyTokenHistoryResponse>().entries }
            .getOrDefault(emptyList())
    }

    override suspend fun get_account_key_token_history_or_null(): List<AccountKeyTokenHistoryEntry>? {
        val response = runCatching { client.http.get("${client.base_url}$base/account-key/history") }
            .getOrNull() ?: return null
        if (response.status.value !in 200..299) return null
        return runCatching { response.body<AccountKeyTokenHistoryResponse>().entries }.getOrNull()
    }

    override suspend fun put_account_key_token_if_absent(
        token: String,
        key_fingerprint: String,
    ): AccountKeyTokenResponse? {
        val response = runCatching {
            client.http.put("${client.base_url}$base/account-key") {
                contentType(ContentType.Application.Json)
                client.get_csrf()?.let { header("X-CSRF-Token", it) }
                setBody(PutAccountKeyTokenRequest(token, key_fingerprint))
            }
        }.getOrNull() ?: return null
        if (response.status.value !in 200..299) return null
        return runCatching { response.body<AccountKeyTokenResponse>() }.getOrNull()
    }

    override suspend fun get_account_key_format_writes(): Boolean {
        val response = runCatching { client.http.get("${client.base_url}$base/account-key/capabilities") }
            .getOrNull() ?: return false
        if (response.status.value !in 200..299) return false
        val body = runCatching { response.body<String>() }.getOrNull() ?: return false
        BoundWriteSwitches.record(body)
        return parse_format_writes(body)
    }

    override suspend fun get_account_key_capabilities(): AccountKeyCapabilityFlags {
        val none = AccountKeyCapabilityFlags(
            format_writes = false,
            data_conversion = false,
            device_recovery = false,
        )
        val response = runCatching { client.http.get("${client.base_url}$base/account-key/capabilities") }
            .getOrNull() ?: return none
        if (response.status.value !in 200..299) return none
        val body = runCatching { response.body<String>() }.getOrNull() ?: return none
        BoundWriteSwitches.record(body)
        return parse_account_key_capabilities(body)
    }

    override suspend fun get_account_data_conversion(): AccountDataConversionStatus? {
        val response = runCatching { client.http.get("${client.base_url}$base/account-key/conversion") }
            .getOrNull() ?: return null
        if (response.status.value !in 200..299) return null
        val body = runCatching { response.body<String>() }.getOrNull() ?: return null
        return parse_account_data_conversion(body)
    }

    override suspend fun convert_sent_envelope(
        item_id: String,
        request: ConvertSentEnvelopeRequest,
    ): ConversionWriteResult {
        val response = runCatching {
            client.http.put(
                "${client.base_url}$base/account-key/conversion/sent/${item_id.encodeURLPathPart()}",
            ) {
                contentType(ContentType.Application.Json)
                client.get_csrf()?.let { header("X-CSRF-Token", it) }
                setBody(request)
            }
        }.getOrNull() ?: return ConversionWriteResult.FAILED
        val body = runCatching { response.body<String>() }.getOrDefault("")
        return parse_conversion_write_result(response.status.value, body)
    }

    override suspend fun convert_attachment_meta(
        attachment_id: String,
        request: ConvertAttachmentMetaRequest,
    ): ConversionWriteResult {
        val response = runCatching {
            client.http.put(
                "${client.base_url}$base/account-key/conversion/attachment/${attachment_id.encodeURLPathPart()}",
            ) {
                contentType(ContentType.Application.Json)
                client.get_csrf()?.let { header("X-CSRF-Token", it) }
                setBody(request)
            }
        }.getOrNull() ?: return ConversionWriteResult.FAILED
        val body = runCatching { response.body<String>() }.getOrDefault("")
        return parse_conversion_write_result(response.status.value, body)
    }

    override suspend fun report_account_data_conversion(request: ConversionProgressRequest): Boolean {
        val response = runCatching {
            client.http.post("${client.base_url}$base/account-key/conversion/progress") {
                contentType(ContentType.Application.Json)
                client.get_csrf()?.let { header("X-CSRF-Token", it) }
                setBody(request)
            }
        }.getOrNull() ?: return false
        return response.status.value in 200..299
    }
}

object BoundWriteSwitches {
    const val FRESH_MS = 5 * 60 * 1000L

    private class Snapshot(
        val vault: Boolean,
        val field: Boolean,
        val prekey: Boolean,
        val escrow: Boolean,
        val at_ms: Long,
    )

    @Volatile
    private var snapshot: Snapshot? = null

    @Volatile
    private var refresher: (suspend () -> Unit)? = null

    const val REFRESH_TIMEOUT_MS = 5_000L

    fun bind_refresher(fetch: (suspend () -> Unit)?) {
        refresher = fetch
    }

    suspend fun refresh_for_vault_write(
        now: () -> Long = { System.currentTimeMillis() },
        timeout_ms: Long = REFRESH_TIMEOUT_MS,
    ): Boolean {
        val fetch = refresher
        if (fetch != null) {
            try {
                kotlinx.coroutines.withTimeoutOrNull(timeout_ms) { fetch() }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }
        return vault(now())
    }

    fun record(body: String, now_ms: Long = System.currentTimeMillis()) {
        val element = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
        snapshot = Snapshot(
            vault = json_boolean_true(element?.get("bound_vault_writes")),
            field = json_boolean_true(element?.get("bound_field_writes")),
            prekey = json_boolean_true(element?.get("bound_prekey_writes")),
            escrow = json_boolean_true(element?.get("bound_escrow_writes")),
            at_ms = now_ms,
        )
    }

    fun vault(now_ms: Long = System.currentTimeMillis()): Boolean = fresh(now_ms)?.vault == true

    fun field(now_ms: Long = System.currentTimeMillis()): Boolean = fresh(now_ms)?.field == true

    fun prekey(now_ms: Long = System.currentTimeMillis()): Boolean = fresh(now_ms)?.prekey == true

    fun escrow(now_ms: Long = System.currentTimeMillis()): Boolean = fresh(now_ms)?.escrow == true

    fun clear() {
        snapshot = null
    }

    private fun fresh(now_ms: Long): Snapshot? =
        snapshot?.takeIf { now_ms >= it.at_ms && now_ms - it.at_ms < FRESH_MS }
}

fun parse_format_writes(body: String): Boolean {
    val element = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return false
    val value = element["format_writes"] as? JsonPrimitive ?: return false
    return !value.isString && value.content == "true"
}

private fun json_boolean_true(value: JsonElement?): Boolean {
    val primitive = value as? JsonPrimitive ?: return false
    return !primitive.isString && primitive.content == "true"
}

private fun json_non_negative_long(value: JsonElement?): Long? {
    val primitive = value as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return primitive.content.toLongOrNull()?.takeIf { it >= 0 }
}

private fun json_string(value: JsonElement?): String? {
    val primitive = value as? JsonPrimitive ?: return null
    return if (primitive.isString) primitive.content else null
}

fun parse_account_key_capabilities(body: String): AccountKeyCapabilityFlags {
    val element = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
        ?: return AccountKeyCapabilityFlags(
            format_writes = false,
            data_conversion = false,
            device_recovery = false,
        )
    return AccountKeyCapabilityFlags(
        format_writes = json_boolean_true(element["format_writes"]),
        data_conversion = json_boolean_true(element["data_conversion"]),
        device_recovery = json_boolean_true(element["device_recovery"]),
        sealed_passkey_names = json_boolean_true(element["sealed_passkey_names"]),
    )
}

fun parse_account_data_conversion(body: String): AccountDataConversionStatus? {
    val element = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
    if (!json_boolean_true(element["enabled"])) return null
    val remaining_sent = json_non_negative_long(element["remaining_sent"]) ?: return null
    val remaining_attachments = json_non_negative_long(element["remaining_attachments"]) ?: return null
    return AccountDataConversionStatus(
        sent_mail_done_at = json_string(element["sent_mail_done_at"]),
        preferences_done_at = json_string(element["preferences_done_at"]),
        remaining_sent = remaining_sent,
        remaining_attachments = remaining_attachments,
    )
}

fun parse_conversion_write_result(status: Int, body: String): ConversionWriteResult {
    val element = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
    if (status in 200..299) {
        return if (json_string(element?.get("status")) == "converted") {
            ConversionWriteResult.CONVERTED
        } else {
            ConversionWriteResult.FAILED
        }
    }
    return when (json_string(element?.get("code"))) {
        "ALREADY_CONVERTED" -> ConversionWriteResult.ALREADY_CONVERTED
        "CONVERSION_SOURCE_CHANGED" -> ConversionWriteResult.SOURCE_CHANGED
        else -> ConversionWriteResult.FAILED
    }
}
