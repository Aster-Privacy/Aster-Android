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

package org.astermail.android.api.mail_rules

import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError

@Serializable
data class StoredRuleScript(
    val revision: String,
    val encrypted_source: String,
    val source_nonce: String,
    val enabled: Boolean,
    val updated_at: String? = null,
)

@Serializable
data class RuleScriptResponse(val script: StoredRuleScript? = null)

@Serializable
data class SaveRuleScriptRequest(
    val base_revision: String? = null,
    val encrypted_source: String,
    val source_nonce: String,
    val enabled: Boolean,
    val rules: List<CreateRuleRequest>,
)

interface MailRuleScriptApi {
    suspend fun get_script(): StoredRuleScript?
    suspend fun save_script(request: SaveRuleScriptRequest)
    suspend fun delete_script(base_revision: String)
}

class MailRuleScriptApiImpl(private val client: ApiClient) : MailRuleScriptApi {
    private val url get() = "${client.base_url}/api/mail/v1/mail-rules/script"

    override suspend fun get_script(): StoredRuleScript? {
        val response = client.http.get(url)
        require_success(response)
        return try {
            response.body<RuleScriptResponse>().script
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (t: Throwable) {
            throw ApiError.UnknownError(t.message ?: "decode failed")
        }
    }

    override suspend fun save_script(request: SaveRuleScriptRequest) {
        val csrf = client.fetch_csrf_if_needed()
        val response = client.http.put(url) {
            contentType(ContentType.Application.Json)
            csrf?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        require_success(response)
    }

    override suspend fun delete_script(base_revision: String) {
        val csrf = client.fetch_csrf_if_needed()
        val response = client.http.delete(url) {
            parameter("base_revision", base_revision)
            csrf?.let { header("X-CSRF-Token", it) }
        }
        require_success(response)
    }

    private suspend fun require_success(response: HttpResponse) {
        if (response.status.value in 200..299) return
        val body = try { response.body<String>() } catch (_: Throwable) { "" }
        throw client.map_http_status(response.status.value, body)
    }
}
