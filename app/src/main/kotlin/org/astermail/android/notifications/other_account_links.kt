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


package org.astermail.android.notifications

import android.content.Context
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.astermail.android.contacts.sync.contact_sync_entry_point
import org.astermail.android.contacts.sync.open_contact_sync_session
import org.json.JSONObject

internal interface other_account_tokens {
    fun access_token(account_id: String): String?
    suspend fun refresh(account_id: String): Boolean
}

internal fun other_account_session(context: Context): other_account_tokens = object : other_account_tokens {
    override fun access_token(account_id: String): String? {
        val saved = contact_sync_entry_point(context).session_snapshot_store().load(account_id) ?: return null
        saved.session_key?.fill(0)
        saved.passphrase?.fill(0)
        saved.password_salt?.fill(0)
        return saved.token_access.takeIf { it.isNotBlank() }
    }

    override suspend fun refresh(account_id: String): Boolean {
        val session = open_contact_sync_session(context, account_id) ?: return false
        return session.use {
            org.astermail.android.api.mail.MailApiImpl(it.client).get_stats()
            true
        }
    }
}

internal enum class link_end { refused, dropped, ended }

internal class other_account_links(
    private val scope: CoroutineScope,
    private val client: OkHttpClient,
    private val url: String,
    private val session: other_account_tokens,
    private val on_change: (account_id: String) -> Unit,
    private val min_wait_ms: Long = 5_000L,
    private val max_wait_ms: Long = 300_000L,
) {
    private class link(val job: Job, val wake: Channel<Unit>)

    private val links = HashMap<String, link>()

    @Synchronized
    fun sync(account_ids: List<String>) {
        val wanted = account_ids.toSet()
        links.keys.filter { it !in wanted }.forEach { links.remove(it)?.job?.cancel() }
        wanted.filter { links[it]?.job?.isActive != true }.forEach { account_id ->
            val wake = Channel<Unit>(Channel.CONFLATED)
            links[account_id] = link(scope.launch { keep_open(account_id, wake) }, wake)
        }
    }

    @Synchronized
    fun reopen() {
        links.values.forEach { it.wake.trySend(Unit) }
    }

    private suspend fun keep_open(account_id: String, wake: Channel<Unit>) {
        var attempt = 0
        while (scope.isActive) {
            val token = runCatching { session.access_token(account_id) }.getOrNull()
            val opened = CompletableDeferred<Unit>()
            val end = if (token == null) link_end.dropped else open_once(account_id, token, opened, wake)
            if (end == link_end.ended) return
            if (opened.isCompleted) attempt = 0
            if (end == link_end.refused && renew(account_id) && attempt == 0) {
                attempt = 1
                continue
            }
            val ceiling = (min_wait_ms shl attempt.coerceAtMost(MAX_STEPS)).coerceAtMost(max_wait_ms)
            attempt = (attempt + 1).coerceAtMost(MAX_STEPS)
            withTimeoutOrNull(Random.nextLong(min_wait_ms, ceiling + 1L)) { wake.receive() }
        }
    }

    private suspend fun renew(account_id: String): Boolean = try {
        session.refresh(account_id)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        false
    }

    private suspend fun open_once(
        account_id: String,
        token: String,
        opened: CompletableDeferred<Unit>,
        wake: Channel<Unit>,
    ): link_end {
        while (wake.tryReceive().isSuccess) Unit
        val ended = CompletableDeferred<link_end>()
        val request = Request.Builder()
            .header(org.astermail.android.api.CLIENT_LEVEL_HEADER, org.astermail.android.api.CLIENT_LEVEL)
            .url(url).build()
        val socket = client.newWebSocket(request, listener(account_id, token, opened, ended))
        val watcher = scope.launch {
            wake.receive()
            ended.complete(link_end.dropped)
        }
        return try {
            ended.await()
        } finally {
            watcher.cancel()
            runCatching { socket.close(NORMAL_CLOSURE, null) }
            runCatching { socket.cancel() }
        }
    }

    private fun listener(
        account_id: String,
        token: String,
        opened: CompletableDeferred<Unit>,
        ended: CompletableDeferred<link_end>,
    ) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(JSONObject().put("type", "auth").put("token", token).toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (ended.isCompleted || text.length > MAX_FRAME_CHARS) return
            val frame = runCatching { JSONObject(text) }.getOrNull() ?: return
            when (frame.optString("type")) {
                "auth_success" -> if (opened.complete(Unit)) on_change(account_id)
                "auth_error" -> ended.complete(
                    if (org.astermail.android.mail.is_suspended_refusal(text)) link_end.ended else link_end.refused,
                )
                "session_revoked" -> ended.complete(link_end.ended)
                "ping" -> webSocket.send(PONG_FRAME)
                "new_mail", "mail_mutation" -> if (opened.isCompleted) on_change(account_id)
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            ended.complete(link_end.dropped)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            ended.complete(link_end.dropped)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            ended.complete(link_end.dropped)
        }
    }

    companion object {
        private const val NORMAL_CLOSURE = 1000
        private const val MAX_STEPS = 6
        private const val MAX_FRAME_CHARS = 65_536
        private const val PONG_FRAME = "{\"type\":\"pong\"}"
    }
}

internal class account_wakes(
    private val settle_ms: Long = 3_000L,
    private val gap_ms: Long = 12_000L,
    private val check: suspend (Set<String>) -> Unit,
) {
    private val waiting = LinkedHashSet<String>()
    private val signal = Channel<Unit>(Channel.CONFLATED)

    fun add(account_id: String) {
        synchronized(waiting) { waiting.add(account_id) }
        signal.trySend(Unit)
    }

    suspend fun run() {
        for (wake in signal) {
            delay(settle_ms)
            val accounts = synchronized(waiting) { waiting.toSet().also { waiting.clear() } }
            if (accounts.isNotEmpty()) check(accounts)
            delay(gap_ms)
        }
    }
}
