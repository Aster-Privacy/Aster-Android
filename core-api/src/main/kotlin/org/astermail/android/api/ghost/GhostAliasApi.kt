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

package org.astermail.android.api.ghost

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError

const val GHOST_ALIAS_DOMAIN = "realiased.me"

@Serializable
data class GhostAlias(
    val id: String = "",
    val encrypted_local_part: String = "",
    val local_part_nonce: String = "",
    val alias_address_hash: String = "",
    val routing_address_hash: String = "",
    val domain: String = "",
    val is_enabled: Boolean = true,
    val expires_at: String? = null,
    val grace_expires_at: String? = null,
    val thread_token_hash: String? = null,
    val created_at: String? = null,
    val decrypted_address: String = "",
    val decryption_failed: Boolean = false,
    val removed_for_safety: Boolean = false,
) {
    val can_send: Boolean get() = is_enabled && !removed_for_safety
    val address: String get() = decrypted_address.ifBlank {
        if (domain.isNotBlank()) "ghost@$domain" else id.take(12)
    }
    val enabled: Boolean get() = is_enabled
}

@Serializable
data class GhostAliasListResponse(
    val aliases: List<GhostAlias> = emptyList(),
)

@Serializable
data class CreateGhostAliasRequest(
    val encrypted_local_part: String,
    val local_part_nonce: String,
    val alias_address_hash: String,
    val routing_address_hash: String,
    val domain: String,
    val expires_in_days: Int = 30,
    val thread_token_hash: String? = null,
)

@Serializable
data class CreateGhostAliasResponse(
    val id: String = "",
    val success: Boolean = false,
    val expires_at: String = "",
    val grace_expires_at: String = "",
)

@Serializable
data class ExtendGhostAliasRequest(
    val additional_days: Int = 30,
)

interface GhostAliasApi {
    suspend fun list_ghost_aliases(): GhostAliasListResponse
    suspend fun create_ghost_alias(request: CreateGhostAliasRequest): CreateGhostAliasResponse
    suspend fun expire_ghost_alias(alias_id: String)
    suspend fun extend_ghost_alias(alias_id: String)
}

class GhostAliasApiImpl(private val client: ApiClient) : GhostAliasApi {
    private val base = "/api/addresses/v1/aliases/ghost"

    override suspend fun list_ghost_aliases(): GhostAliasListResponse {
        val response = client.http.get("${client.base_url}$base")
        return decode_or_throw(response)
    }

    override suspend fun create_ghost_alias(request: CreateGhostAliasRequest): CreateGhostAliasResponse {
        val response = client.http.post("${client.base_url}$base") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun expire_ghost_alias(alias_id: String) {
        val response = client.http.post("${client.base_url}$base/$alias_id/expire") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody("{}")
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
    }

    override suspend fun extend_ghost_alias(alias_id: String) {
        val response = client.http.post("${client.base_url}$base/$alias_id/extend") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(ExtendGhostAliasRequest())
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
    }

    private suspend inline fun <reified T> decode_or_throw(response: HttpResponse): T {
        if (response.status.value !in 200..299) {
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
}
