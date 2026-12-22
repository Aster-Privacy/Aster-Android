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

package org.astermail.android.api.tags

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
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError

@Serializable
data class TagItem(
    val id: String,
    val tag_token: String,
    val encrypted_name: String,
    val name_nonce: String,
    val encrypted_color: String? = null,
    val color_nonce: String? = null,
    val encrypted_icon: String? = null,
    val icon_nonce: String? = null,
    val sort_order: Int = 0,
    val item_count: Long? = null,
    val created_at: String? = null,
    val updated_at: String? = null,
    val parent_token: String? = null,
    val decryption_failed: Boolean = false,
)

@Serializable
data class TagsListResponse(
    val tags: List<TagItem> = emptyList(),
    val total: Long = 0,
    val has_more: Boolean = false,
)

@Serializable
data class CreateTagRequest(
    val tag_token: String,
    val encrypted_name: String,
    val name_nonce: String,
    val encrypted_color: String? = null,
    val color_nonce: String? = null,
    val encrypted_icon: String? = null,
    val icon_nonce: String? = null,
    val sort_order: Int? = null,
    val parent_token: String? = null,
)

@Serializable
data class CreateTagResponse(
    val id: String? = null,
    val tag_token: String? = null,
    val success: Boolean = false,
)

@Serializable
data class UpdateTagRequest(
    val encrypted_name: String? = null,
    val name_nonce: String? = null,
    val encrypted_color: String? = null,
    val color_nonce: String? = null,
    val encrypted_icon: String? = null,
    val icon_nonce: String? = null,
    val sort_order: Int? = null,
    val parent_token: String? = null,
)

@Serializable
data class ReorderTagEntry(
    val id: String,
    val sort_order: Int,
)

@Serializable
data class BulkReorderTagsRequest(
    val tags: List<ReorderTagEntry>,
)

@Serializable
data class BulkReorderTagsResponse(
    val updated: Long = 0,
)

@Serializable
data class TagCountItem(
    val tag_token: String,
    val count: Long = 0,
    val unread_count: Long? = null,
)

@Serializable
data class TagCountsResponse(
    val counts: List<TagCountItem> = emptyList(),
)

interface TagsApi {
    suspend fun list_tags(include_counts: Boolean = true): TagsListResponse
    suspend fun get_tag_counts(): TagCountsResponse
    suspend fun create_tag(request: CreateTagRequest): CreateTagResponse
    suspend fun update_tag(tag_id: String, request: UpdateTagRequest)
    suspend fun bulk_reorder_tags(request: BulkReorderTagsRequest): BulkReorderTagsResponse
    suspend fun delete_tag(tag_id: String)
}

class TagsApiImpl(private val client: ApiClient) : TagsApi {
    private val tags_base = "/api/mail/v1/tags"
    private val tag_page_size = 500
    private val tag_page_cap = 10

    override suspend fun list_tags(include_counts: Boolean): TagsListResponse {
        val collected = mutableListOf<TagItem>()
        var total = 0L
        var offset = 0
        repeat(tag_page_cap) {
            val response = client.http.get("${client.base_url}$tags_base") {
                parameter("include_counts", include_counts)
                parameter("limit", tag_page_size)
                parameter("offset", offset)
            }
            val page: TagsListResponse = decode_or_throw(response)
            collected += page.tags
            total = page.total
            if (!page.has_more || page.tags.isEmpty()) {
                return TagsListResponse(tags = collected, total = total, has_more = false)
            }
            offset += tag_page_size
        }
        return TagsListResponse(tags = collected, total = total, has_more = true)
    }

    override suspend fun get_tag_counts(): TagCountsResponse =
        decode_or_throw(client.http.get("${client.base_url}$tags_base/counts"))

    override suspend fun create_tag(request: CreateTagRequest): CreateTagResponse {
        val response = client.http.post("${client.base_url}$tags_base") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun update_tag(tag_id: String, request: UpdateTagRequest) {
        val response = client.http.put("${client.base_url}$tags_base/$tag_id") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
    }

    override suspend fun bulk_reorder_tags(request: BulkReorderTagsRequest): BulkReorderTagsResponse {
        val response = client.http.post("${client.base_url}$tags_base/bulk/reorder") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun delete_tag(tag_id: String) {
        val response = client.http.delete("${client.base_url}$tags_base/$tag_id") {
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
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
