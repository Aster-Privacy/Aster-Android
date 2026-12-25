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

package org.astermail.android.mail

import org.astermail.android.api.CLIENT_LEVEL
import org.astermail.android.api.CLIENT_LEVEL_HEADER
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.astermail.android.api.ACCOUNT_SUSPENDED_CODE
import org.astermail.android.api.AuthEventBus
import org.astermail.android.api.BuildConfig
import org.astermail.android.api.auth.RefreshOutcome
import org.astermail.android.api.auth.SessionRefresher
import org.astermail.android.contacts.sync.ContactSyncAccounts
import org.astermail.android.contacts.sync.contact_sync_entry_point
import org.astermail.android.notifications.websocket_url_for
import org.astermail.android.security.LockdownStore
import org.astermail.android.storage.TokenStore
import org.json.JSONObject
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

internal fun live_socket_allowed(lockdown: Boolean): Boolean = !lockdown

enum class LiveSyncEvent { connected, mail_changed, new_mail, folders_changed, tags_changed, family_changed }

enum class LiveSyncFrame {
    auth_success,
    auth_error,
    account_suspended,
    session_revoked,
    ping,
    mail_mutation,
    new_mail,
    contacts_changed,
    folders_changed,
    tags_changed,
    family_changed,
}

fun parse_live_sync_frame(text: String): LiveSyncFrame? {
    if (text.length > LIVE_SYNC_MAX_FRAME_CHARS) return null
    val type = runCatching { JSONObject(text).optString("type") }.getOrNull() ?: return null
    return when (type) {
        "auth_success" -> LiveSyncFrame.auth_success
        "auth_error" -> if (is_suspended_refusal(text)) LiveSyncFrame.account_suspended else LiveSyncFrame.auth_error
        "session_revoked" -> LiveSyncFrame.session_revoked
        "ping" -> LiveSyncFrame.ping
        "mail_mutation" -> LiveSyncFrame.mail_mutation
        "new_mail", "new_reaction" -> LiveSyncFrame.new_mail
        "contacts_changed" -> LiveSyncFrame.contacts_changed
        "folders_changed" -> LiveSyncFrame.folders_changed
        "tags_changed" -> LiveSyncFrame.tags_changed
        "family_changed" -> LiveSyncFrame.family_changed
        else -> null
    }
}

fun is_suspended_refusal(body: String?): Boolean {
    if (body.isNullOrBlank() || body.length > LIVE_SYNC_MAX_FRAME_CHARS) return false
    return runCatching { JSONObject(body).optString("code") }.getOrNull() == ACCOUNT_SUSPENDED_CODE
}

fun is_suspended_upgrade_refusal(status: Int?, body: String?): Boolean =
    status == HTTP_FORBIDDEN && is_suspended_refusal(body)

fun upgrade_refusal_body(response: Response?): String? =
    response?.let { runCatching { it.peekBody(UPGRADE_BODY_PEEK_BYTES).string() }.getOrNull() }

private const val HTTP_FORBIDDEN = 403
private const val UPGRADE_BODY_PEEK_BYTES = 4_096L

data class ReactionFrame(
    val mail_item_id: String?,
    val target_mail_item_id: String?,
    val thread_token: String?,
    val event: String?,
) {
    val is_added: Boolean get() = event == "added"
    val clears_unseen: Boolean get() = event == "seen" || event == "hidden"
}

private fun optional_frame_field(frame: JSONObject, name: String): String? =
    if (frame.isNull(name)) null else frame.optString(name).takeIf { it.isNotBlank() }

fun parse_reaction_frame(text: String): ReactionFrame? {
    if (text.length > LIVE_SYNC_MAX_FRAME_CHARS) return null
    val frame = runCatching { JSONObject(text) }.getOrNull() ?: return null
    if (frame.optString("type") != "new_reaction") return null
    return ReactionFrame(
        mail_item_id = optional_frame_field(frame, "mail_item_id"),
        target_mail_item_id = optional_frame_field(frame, "target_mail_item_id"),
        thread_token = optional_frame_field(frame, "thread_token"),
        event = optional_frame_field(frame, "event"),
    )
}

data class MailMutationFrame(val action: String, val item_ids: List<String>)

fun parse_mail_mutation_frame(text: String): MailMutationFrame? {
    if (text.length > LIVE_SYNC_MAX_FRAME_CHARS) return null
    val frame = runCatching { JSONObject(text) }.getOrNull() ?: return null
    if (frame.optString("type") != "mail_mutation") return null
    val action = optional_frame_field(frame, "action") ?: return null
    val ids = frame.optJSONArray("item_ids")
    val item_ids = buildList {
        if (ids != null) {
            for (index in 0 until ids.length()) {
                val id = ids.optString(index)
                if (id.isNotBlank()) add(id)
            }
        }
    }.distinct()
    return MailMutationFrame(action, item_ids)
}

private const val LIVE_SYNC_MAX_FRAME_CHARS = 65_536

@Singleton
class LiveSyncSocket @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session_refresher: SessionRefresher,
) {

    private enum class SessionEnd { closed, auth_failed, revoked, suspended }

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val client: OkHttpClient by lazy {
        val specs = if (BuildConfig.API_BASE_URL.startsWith("http://")) {
            listOf(ConnectionSpec.CLEARTEXT, ConnectionSpec.MODERN_TLS)
        } else {
            listOf(ConnectionSpec.MODERN_TLS)
        }
        OkHttpClient.Builder()
            .connectionSpecs(specs)
            .followRedirects(false)
            .retryOnConnectionFailure(true)
            .connectTimeout(Duration.ofSeconds(15))
            .readTimeout(Duration.ZERO)
            .writeTimeout(Duration.ofSeconds(15))
            .pingInterval(Duration.ofSeconds(PING_SECONDS))
            .build()
    }

    private fun request_contact_sync() {
        ContactSyncAccounts.notify_remote_updated()
        runCatching {
            val account_id = contact_sync_entry_point(context).account_store().get_current_id() ?: return
            ContactSyncAccounts.request_sync_for(context, account_id)
        }
    }

    suspend fun run(
        on_mutation: (MailMutationFrame) -> Unit = {},
        on_event: (LiveSyncEvent) -> Unit,
    ) {
        var attempt = 0
        var last_refresh_ms = 0L
        while (currentCoroutineContext().isActive) {
            if (!live_socket_allowed(LockdownStore.is_enabled(context))) return
            val token = runCatching { TokenStore(context).access_token }.getOrNull()
            if (token.isNullOrBlank()) return
            var authenticated = false
            val end = session(token, on_mutation) { event ->
                if (event == LiveSyncEvent.connected) authenticated = true
                on_event(event)
            }
            when (end) {
                SessionEnd.revoked -> return
                SessionEnd.suspended -> {
                    AuthEventBus.emit_suspended()
                    return
                }
                SessionEnd.auth_failed -> {
                    val now = System.currentTimeMillis()
                    if (now - last_refresh_ms >= REFRESH_COOLDOWN_MS) {
                        last_refresh_ms = now
                        val outcome = runCatching { session_refresher.refresh() }
                            .getOrDefault(RefreshOutcome.Transient)
                        if (outcome == RefreshOutcome.AuthFailed) return
                        if (outcome == RefreshOutcome.Success) continue
                    }
                }
                SessionEnd.closed -> Unit
            }
            if (authenticated) attempt = 0
            val ceiling = (MIN_RECONNECT_MS shl attempt.coerceAtMost(MAX_BACKOFF_STEPS))
                .coerceAtMost(MAX_RECONNECT_MS)
            attempt += 1
            val epoch = live_sync_hub.network_epoch.value
            val regained = withTimeoutOrNull(Random.nextLong(MIN_RECONNECT_MS, ceiling + 1L)) {
                live_sync_hub.network_epoch.first { it != epoch }
            }
            if (regained != null) attempt = 0
        }
    }

    private suspend fun session(
        token: String,
        on_mutation: (MailMutationFrame) -> Unit,
        on_event: (LiveSyncEvent) -> Unit,
    ): SessionEnd {
        val frames = Channel<String>(Channel.BUFFERED)
        var refused_as_suspended = false
        val request = Request.Builder()
            .header(CLIENT_LEVEL_HEADER, CLIENT_LEVEL)
            .url(websocket_url_for(BuildConfig.API_BASE_URL)).build()
        val socket = runCatching {
            client.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val auth = JSONObject().put("type", "auth").put("token", token).toString()
                        runCatching { webSocket.send(auth) }
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        frames.trySend(text)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        frames.close()
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        frames.close()
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (is_suspended_upgrade_refusal(response?.code, upgrade_refusal_body(response))) {
                            refused_as_suspended = true
                        }
                        frames.close()
                    }
                },
            ).also { org.astermail.android.api.network.idle_connections.track_socket(it) }
        }.getOrNull() ?: return SessionEnd.closed
        try {
            for (text in frames) {
                when (parse_live_sync_frame(text)) {
                    LiveSyncFrame.auth_success -> {
                        _connected.value = true
                        on_event(LiveSyncEvent.connected)
                    }
                    LiveSyncFrame.auth_error -> return SessionEnd.auth_failed
                    LiveSyncFrame.account_suspended -> return SessionEnd.suspended
                    LiveSyncFrame.session_revoked -> return SessionEnd.revoked
                    LiveSyncFrame.ping -> runCatching { socket.send(PONG_FRAME) }
                    LiveSyncFrame.mail_mutation -> {
                        parse_mail_mutation_frame(text)?.takeIf { it.item_ids.isNotEmpty() }?.let(on_mutation)
                        on_event(LiveSyncEvent.mail_changed)
                    }
                    LiveSyncFrame.new_mail -> on_event(LiveSyncEvent.new_mail)
                    LiveSyncFrame.contacts_changed -> request_contact_sync()
                    LiveSyncFrame.folders_changed -> on_event(LiveSyncEvent.folders_changed)
                    LiveSyncFrame.tags_changed -> on_event(LiveSyncEvent.tags_changed)
                    LiveSyncFrame.family_changed -> on_event(LiveSyncEvent.family_changed)
                    null -> Unit
                }
            }
            return if (refused_as_suspended) SessionEnd.suspended else SessionEnd.closed
        } finally {
            _connected.value = false
            org.astermail.android.api.network.idle_connections.release_socket(socket)
            runCatching { socket.close(NORMAL_CLOSURE, null) }
            runCatching { socket.cancel() }
        }
    }

    private companion object {
        const val NORMAL_CLOSURE = 1000
        const val PING_SECONDS = 30L
        const val MIN_RECONNECT_MS = 2_000L
        const val MAX_RECONNECT_MS = 60_000L
        const val MAX_BACKOFF_STEPS = 5
        const val REFRESH_COOLDOWN_MS = 60_000L
        const val PONG_FRAME = "{\"type\":\"pong\"}"
    }
}
