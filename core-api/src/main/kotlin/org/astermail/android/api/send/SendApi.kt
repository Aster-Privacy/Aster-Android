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

package org.astermail.android.api.send

import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError

@Serializable
data class SimpleSendRequest(
    val client_send_id: String? = null,
    val to: List<String>,
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val subject: String,
    val body: String,
    val is_e2e_encrypted: Boolean = false,
    val encrypted_envelope: String,
    val envelope_nonce: String,
    val folder_token: String? = null,
    val thread_token: String? = null,
    val encrypted_metadata: String? = null,
    val metadata_nonce: String? = null,
    val sender_email: String? = null,
    val sender_alias_hash: String? = null,
    val sender_display_name: String? = null,
    val expires_at: String? = null,
    val attachments: List<SendAttachmentPayload> = emptyList(),
    val forward_original_mail_id: String? = null,
    val suppress_branding: Boolean? = null,
    val recipient_bodies: Map<String, String>? = null,
    val hosted_recipients: List<String>? = null,
    val priority: String? = null,
)

@Serializable
data class SendAttachmentPayload(
    val encrypted_data: String,
    val data_nonce: String,
    val sender_encrypted_meta: String,
    val sender_meta_nonce: String,
    val recipient_encrypted_meta: String? = null,
    val recipient_metas: Map<String, String>? = null,
    val size_bytes: Long,
)

@Serializable
data class SimpleSendResponse(
    val success: Boolean = false,
    val message: String = "",
    val mail_item_id: String? = null,
)

@Serializable
data class ExternalSendRequest(
    val client_send_id: String? = null,
    val encrypted_recipients: String,
    val encrypted_subject: String,
    val encrypted_body: String,
    val ephemeral_key: String,
    val nonce: String,
    val encrypted_envelope: String? = null,
    val envelope_nonce: String? = null,
    val folder_token: String? = null,
    val thread_token: String? = null,
    val encrypted_metadata: String? = null,
    val metadata_nonce: String? = null,
    val sender_email: String? = null,
    val sender_alias_hash: String? = null,
    val sender_display_name: String? = null,
    val expires_at: String? = null,
    val expiry_password: String? = null,
    val acknowledge_server_readable: Boolean = true,
    val attachments: List<ExternalAttachmentPayload> = emptyList(),
    val suppress_branding: Boolean? = null,
    val signed_mime: String? = null,
    val signed_mime_signature: String? = null,
    val signed_mime_micalg: String? = null,
    val external_pgp_bodies: Map<String, String>? = null,
    val primary_only_signing: Boolean? = null,
    val force_pgp: Boolean? = null,
    val pgp_recipients: List<String>? = null,
    val secure_message: SecureMessagePayload? = null,
    val priority: String? = null,
)

@Serializable
data class SecureMessageFieldPayload(
    val ciphertext: String,
    val nonce: String,
)

@Serializable
data class SecureMessagePayload(
    val kdf_salt: String,
    val auth_proof: String,
    val kem_ciphertext: String,
    val encrypted_kem_seed: String,
    val kem_seed_nonce: String,
    val encrypted_subject: SecureMessageFieldPayload,
    val encrypted_body: SecureMessageFieldPayload,
    val attachments_bundle: String? = null,
    val kdf_version: Int = 1,
)

@Serializable
data class ExternalAttachmentPayload(
    val data: String,
    val filename: String,
    val content_type: String,
    val size_bytes: Long,
    val content_id: String? = null,
)

@Serializable
data class ExternalSendResponse(
    val success: Boolean = false,
    val message: String = "",
    val mail_item_id: String? = null,
)

@Serializable
data class QueueEmailRequest(
    val to: List<String>,
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val subject: String,
    val body: String,
    val delay_seconds: Int,
    val is_e2e_encrypted: Boolean = false,
    val internal_encrypted_body: String? = null,
    val recipient_bodies: Map<String, String>? = null,
    val encrypted_envelope: String,
    val envelope_nonce: String,
    val folder_token: String? = null,
    val thread_token: String? = null,
    val sender_email: String? = null,
    val sender_alias_hash: String? = null,
    val sender_display_name: String? = null,
    val expires_at: String? = null,
    val attachments: List<SendAttachmentPayload> = emptyList(),
    val forward_original_mail_id: String? = null,
    val signed_mime: String? = null,
    val signed_mime_signature: String? = null,
    val signed_mime_micalg: String? = null,
    val client_send_id: String? = null,
    val external_pgp_bodies: Map<String, String>? = null,
    val primary_only_signing: Boolean? = null,
    val force_pgp: Boolean? = null,
    val pgp_recipients: List<String>? = null,
    val hosted_recipients: List<String>? = null,
    val priority: String? = null,
)

@Serializable
data class QueueEmailResponse(
    val queue_id: String,
    val scheduled_send_time: String? = null,
    val can_cancel_until: String? = null,
    val delay_seconds: Int = 0,
)

@Serializable
data class QueueStatusResponse(
    val queue_id: String = "",
    val status: String = "",
    val mail_item_id: String? = null,
)

@Serializable
data class ReactRequest(
    val target_message_id: String,
    val message_group_id: String? = null,
    val thread_token: String? = null,
    val to: List<String>,
    val body: String,
    val subject: String = "",
    val is_e2e_encrypted: Boolean = false,
    val encrypted_envelope: String? = null,
    val envelope_nonce: String? = null,
    val folder_token: String? = null,
    val sender_email: String? = null,
    val sender_alias_hash: String? = null,
    val sender_display_name: String? = null,
    val reply_subject: String? = null,
    val in_reply_to: String? = null,
    val hosted_recipients: List<String>? = null,
)

@Serializable
data class ReactResponse(
    val success: Boolean = false,
    val message: String = "",
    val mail_item_ids: List<String> = emptyList(),
    val own_reaction_mail_item_id: String? = null,
)

@Serializable
data class UnreactRequest(
    val reaction_mail_item_id: String,
)

@Serializable
data class UnreactResponse(
    val success: Boolean = false,
    val message: String = "",
)

@Serializable
data class ReactionsSeenRequest(
    val thread_token: String? = null,
    val target_message_ids: List<String> = emptyList(),
)

@Serializable
data class ReactionsSeenResponse(
    val success: Boolean = false,
    val updated: Int = 0,
)

interface SendApi {
    suspend fun send_simple(request: SimpleSendRequest): SimpleSendResponse
    suspend fun send_external(request: ExternalSendRequest): ExternalSendResponse
    suspend fun queue_email(request: QueueEmailRequest): QueueEmailResponse
    suspend fun queue_status(queue_id: String): QueueStatusResponse
    suspend fun react(request: ReactRequest): ReactResponse
    suspend fun unreact(request: UnreactRequest): UnreactResponse
    suspend fun mark_reactions_seen(request: ReactionsSeenRequest): ReactionsSeenResponse
}

private class StreamedJsonContent(private val file: java.io.File) : OutgoingContent.WriteChannelContent() {
    override val contentType: ContentType = ContentType.Application.Json
    override val contentLength: Long = file.length()

    override suspend fun writeTo(channel: ByteWriteChannel) {
        val buffer = ByteArray(64 * 1024)
        java.io.FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                channel.writeFully(buffer, 0, read)
            }
        }
        channel.flush()
    }
}

const val SEND_BODY_FILE_PREFIX = "aster_send_"

const val SEND_BODY_FILE_SUFFIX = ".json"

class SendApiImpl(private val client: ApiClient) : SendApi {
    private val base = "/api/mail/v1/send"
    private val send_socket_timeout_ms = 120_000L
    private val send_request_timeout_ms = 30 * 60_000L

    @OptIn(ExperimentalSerializationApi::class)
    private inline fun <reified T> encode_to_temp_file(json: Json, value: T): java.io.File {
        val file = java.io.File.createTempFile(SEND_BODY_FILE_PREFIX, SEND_BODY_FILE_SUFFIX)
        try {
            java.io.BufferedOutputStream(java.io.FileOutputStream(file), 64 * 1024).use { out ->
                json.encodeToStream(value, out)
            }
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
        return file
    }

    private suspend inline fun <reified Req, reified Res> post_streamed(url: String, request: Req): Res {
        val file = encode_to_temp_file(client.json, request)
        try {
            val response = client.http.post(url) {
                timeout {
                    requestTimeoutMillis = send_request_timeout_ms
                    socketTimeoutMillis = send_socket_timeout_ms
                }
                contentType(ContentType.Application.Json)
                client.get_csrf()?.let { header("X-CSRF-Token", it) }
                setBody(StreamedJsonContent(file))
            }
            return decode_or_throw(response)
        } finally {
            file.delete()
        }
    }

    override suspend fun send_simple(request: SimpleSendRequest): SimpleSendResponse {
        return post_streamed("${client.base_url}$base", request)
    }

    override suspend fun send_external(request: ExternalSendRequest): ExternalSendResponse {
        return post_streamed("${client.base_url}$base/external", request)
    }

    override suspend fun queue_email(request: QueueEmailRequest): QueueEmailResponse {
        return post_streamed("${client.base_url}/api/mail/v1/undo_send/queue", request)
    }

    override suspend fun queue_status(queue_id: String): QueueStatusResponse {
        val encoded = java.net.URLEncoder.encode(queue_id, "UTF-8")
        val response = client.http.get("${client.base_url}/api/mail/v1/undo_send/$encoded/status")
        return decode_or_throw(response)
    }

    override suspend fun react(request: ReactRequest): ReactResponse {
        val response = client.http.post("${client.base_url}/api/mail/v1/react") {
            timeout {
                requestTimeoutMillis = send_socket_timeout_ms
                socketTimeoutMillis = send_socket_timeout_ms
            }
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun unreact(request: UnreactRequest): UnreactResponse {
        val response = client.http.post("${client.base_url}/api/mail/v1/react/remove") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun mark_reactions_seen(request: ReactionsSeenRequest): ReactionsSeenResponse {
        val response = client.http.post("${client.base_url}/api/mail/v1/react/seen") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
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
