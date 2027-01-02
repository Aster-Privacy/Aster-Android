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

package org.astermail.android.notifications

import org.astermail.android.api.CLIENT_LEVEL
import org.astermail.android.api.CLIENT_LEVEL_HEADER
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.astermail.android.MainActivity
import org.astermail.android.R
import org.astermail.android.api.AuthEventBus
import org.astermail.android.api.BuildConfig
import org.astermail.android.api.auth.RefreshOutcome
import org.astermail.android.api.auth.SessionRefresher
import org.astermail.android.security.LockdownStore
import org.astermail.android.storage.TokenStore
import org.json.JSONObject
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

private fun localized(context: Context): Context =
    org.astermail.android.settings.app_language.wrap(context)

fun websocket_url_for(base_url: String): String {
    val base = base_url.trim().trimEnd('/')
    val scheme_swapped = when {
        base.startsWith("https://", ignoreCase = true) -> "wss://" + base.substring(8)
        base.startsWith("http://", ignoreCase = true) -> "ws://" + base.substring(7)
        base.startsWith("wss://", ignoreCase = true) || base.startsWith("ws://", ignoreCase = true) -> base
        else -> "wss://" + base
    }
    return scheme_swapped + "/ws"
}

internal fun persistent_push_allowed(enabled: Boolean, lockdown: Boolean): Boolean = enabled && !lockdown

class PersistentPushService : Service() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface SessionEntryPoint {
        fun session_refresher(): SessionRefresher
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val generation = AtomicLong(0L)

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var authenticated = false
        set(value) {
            field = value
            socket_live = value
        }

    private var connect_job: Job? = null

    private var reconnect_job: Job? = null

    private var heartbeat_job: Job? = null

    @Volatile
    private var reconnect_attempt = 0

    @Volatile
    private var last_refresh_attempt_ms = 0L

    private var network_callback: ConnectivityManager.NetworkCallback? = null

    private val fetch_requests = Channel<Unit>(Channel.CONFLATED)

    private val catch_up_requests = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var opened_on: Long? = null

    @Volatile
    private var last_inbound_ms = 0L

    private val link_check_receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            schedule_link_check()
            check_link()
        }
    }

    private var link_check_registered = false

    private val other_links by lazy {
        other_account_links(
            scope = scope,
            client = ws_client,
            url = websocket_url(),
            session = other_account_session(applicationContext),
            on_change = {
                acquire_wake_lock(OTHER_WAKE_LOCK_MS)
                other_wakes.add(it)
            },
        )
    }

    private val other_wakes = account_wakes { check_other_accounts(it) }

    @Volatile
    private var ended_token: String? = null

    private val ws_client: OkHttpClient by lazy {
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
            .pingInterval(Duration.ofSeconds(SOCKET_PING_SECONDS))
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        create_channel(this)
        runCatching { enter_foreground() }
        register_network_callback()
        register_link_check()
        scope.launch { fetch_requests.consumeEach { fetch_and_notify() } }
        scope.launch { catch_up_requests.consumeEach { catch_up() } }
        scope.launch { other_wakes.run() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val in_foreground = runCatching { enter_foreground() }.isSuccess
        if (consume_start()) {
            stop_cleanly()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            set_enabled(this, false)
            stop_cleanly()
            return START_NOT_STICKY
        }
        if (!is_allowed(this)) {
            stop_cleanly()
            return START_NOT_STICKY
        }
        if (!in_foreground) {
            stop_cleanly()
            return START_NOT_STICKY
        }
        if (intent?.getBooleanExtra("account_changed", false) == true) {
            generation.incrementAndGet()
            ended_token = null
            close_socket()
        }
        if (!authenticated) connect()
        sync_other_links()
        return START_STICKY
    }

    override fun onDestroy() {
        unregister_network_callback()
        unregister_link_check()
        close_socket()
        heartbeat_job?.cancel()
        reconnect_job?.cancel()
        connect_job?.cancel()
        fetch_requests.close()
        catch_up_requests.close()
        scope.cancel()
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stop_cleanly()
    }

    private fun enter_foreground() {
        val notification = build_notification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    private fun build_notification(): android.app.Notification {
        val strings = localized(this)
        val open_intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val open_pending = PendingIntent.getActivity(
            this,
            FOREGROUND_NOTIFICATION_ID,
            open_intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop_pending = PendingIntent.getService(
            this,
            FOREGROUND_NOTIFICATION_ID + 1,
            Intent(this, PersistentPushService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF3B82F6.toInt())
            .setContentTitle(strings.getString(R.string.notif_persistent_push_title))
            .setContentText(strings.getString(R.string.notif_persistent_push_body))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setShowWhen(false)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open_pending)
            .addAction(0, strings.getString(R.string.notif_persistent_push_stop), stop_pending)
            .build()
    }

    private fun register_network_callback() {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!is_allowed(this@PersistentPushService)) return
                reconnect_attempt = 0
                if (!link_usable(authenticated, opened_on, network.networkHandle, silent_for_ms())) {
                    connect()
                    other_links.reopen()
                }
            }

            override fun onLost(network: Network) {
                if (!lost_open_link(opened_on, network.networkHandle)) return
                generation.incrementAndGet()
                close_socket()
            }
        }
        val registered = runCatching { manager.registerDefaultNetworkCallback(callback) }.isSuccess
        if (registered) network_callback = callback
    }

    private fun unregister_network_callback() {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = network_callback ?: return
        runCatching { manager.unregisterNetworkCallback(callback) }
        network_callback = null
    }

    private fun silent_for_ms(): Long = SystemClock.elapsedRealtime() - last_inbound_ms

    private fun default_network(): Long? =
        (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.activeNetwork?.networkHandle

    private fun link_check_intent(): PendingIntent = PendingIntent.getBroadcast(
        this,
        LINK_CHECK_REQUEST_CODE,
        Intent(ACTION_LINK_CHECK).setPackage(packageName),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun register_link_check() {
        link_check_registered = runCatching {
            ContextCompat.registerReceiver(
                this,
                link_check_receiver,
                IntentFilter(ACTION_LINK_CHECK),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.isSuccess
        if (link_check_registered) schedule_link_check()
    }

    private fun unregister_link_check() {
        if (!link_check_registered) return
        link_check_registered = false
        runCatching { unregisterReceiver(link_check_receiver) }
        runCatching { (getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.cancel(link_check_intent()) }
    }

    private fun schedule_link_check() {
        runCatching {
            (getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + LINK_CHECK_INTERVAL_MS,
                link_check_intent(),
            )
        }
    }

    private fun check_link() {
        if (!is_allowed(this)) return
        val lock = acquire_wake_lock(WAKE_LOCK_TIMEOUT_MS)
        scope.launch {
            delay(LINK_CHECK_SETTLE_MS)
            sync_other_links()
            scope.launch { check_other_accounts() }
            if (link_usable(authenticated, opened_on, default_network(), silent_for_ms())) {
                release_wake_lock(lock)
                return@launch
            }
            reconnect_attempt = 0
            connect()
        }
    }

    private fun linked_other_accounts(): List<String> =
        runCatching { UnifiedPushState.unregistered_other_accounts(applicationContext) }.getOrDefault(emptyList())

    private fun sync_other_links() {
        scope.launch { other_links.sync(linked_other_accounts()) }
    }

    private suspend fun check_other_accounts(only: Set<String>? = null) {
        if (!is_allowed(this)) return
        val lock = acquire_wake_lock(FETCH_WAKE_LOCK_TIMEOUT_MS)
        try {
            withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                MailPollingWorker.check_other_accounts(applicationContext, only = only)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        } finally {
            release_wake_lock(lock)
        }
    }

    private fun end_active_link(marker: Long, token: String?) {
        if (generation.get() != marker) return
        val saved = runCatching { TokenStore(applicationContext).access_token }.getOrNull()
        val has_newer_session = has_newer_session(ended = token, saved = saved)
        if (!has_newer_session && linked_other_accounts().isEmpty()) {
            stop_cleanly()
            return
        }
        if (!generation.compareAndSet(marker, marker + 1)) return
        ended_token = token
        reconnect_job?.cancel()
        reconnect_attempt = 0
        close_socket()
        sync_other_links()
        if (has_newer_session) connect()
    }

    private fun has_network(): Boolean {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(active) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun connect() {
        if (!is_allowed(this)) {
            stop_cleanly()
            return
        }
        reconnect_job?.cancel()
        connect_job?.cancel()
        connect_job = scope.launch {
            val token = runCatching { TokenStore(applicationContext).access_token }.getOrNull()
            if (token.isNullOrBlank()) {
                end_active_link(generation.get(), null)
                return@launch
            }
            if (token == ended_token) return@launch
            if (!has_network()) {
                val wait_for_network = org.astermail.android.api.network.should_wait_for_network(
                    has_network = false,
                    network_callback_registered = network_callback != null,
                )
                if (!wait_for_network) schedule_reconnect()
                return@launch
            }
            open_socket(token)
        }
    }

    private fun open_socket(token: String) {
        val marker = generation.incrementAndGet()
        close_socket()
        opened_on = default_network()
        val request = Request.Builder()
            .header(CLIENT_LEVEL_HEADER, CLIENT_LEVEL)
            .url(websocket_url()).build()
        socket = runCatching {
            ws_client.newWebSocket(request, AsterSocketListener(marker, token))
                .also { org.astermail.android.api.network.idle_connections.track_socket(it) }
        }.getOrElse {
            schedule_reconnect()
            null
        }
    }

    private fun close_socket() {
        val current = socket
        socket = null
        authenticated = false
        heartbeat_job?.cancel()
        heartbeat_job = null
        org.astermail.android.api.network.idle_connections.release_socket(current)
        runCatching { current?.close(NORMAL_CLOSURE, null) }
        runCatching { current?.cancel() }
    }

    private fun stop_for_suspension(marker: Long, token: String) {
        reconnect_job?.cancel()
        AuthEventBus.emit_suspended()
        end_active_link(marker, token)
    }

    private fun stop_cleanly() {
        close_socket()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun schedule_reconnect() {
        if (!is_allowed(this)) {
            stop_cleanly()
            return
        }
        reconnect_job?.cancel()
        val attempt = reconnect_attempt.coerceAtMost(MAX_BACKOFF_STEPS)
        reconnect_attempt = (reconnect_attempt + 1).coerceAtMost(MAX_BACKOFF_STEPS)
        val ceiling = (MIN_RECONNECT_DELAY_MS shl attempt).coerceAtMost(MAX_RECONNECT_DELAY_MS)
        val wait = Random.nextLong(MIN_RECONNECT_DELAY_MS, ceiling + 1L)
        reconnect_awake_ms(wait)?.let { acquire_wake_lock(it) }
        reconnect_job = scope.launch {
            delay(wait)
            if (isActive) connect()
        }
    }

    private fun start_heartbeat(marker: Long) {
        heartbeat_job?.cancel()
        heartbeat_job = scope.launch {
            while (isActive && generation.get() == marker) {
                delay(HEARTBEAT_INTERVAL_MS)
                if (generation.get() != marker) return@launch
                val sent = runCatching { socket?.send(PING_FRAME) == true }.getOrDefault(false)
                if (!sent) return@launch
            }
        }
    }

    private fun acquire_wake_lock(timeout_ms: Long): PowerManager.WakeLock? {
        val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
        return runCatching {
            power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
                setReferenceCounted(false)
                acquire(timeout_ms)
            }
        }.getOrNull()
    }

    private fun release_wake_lock(lock: PowerManager.WakeLock?) {
        runCatching { if (lock?.isHeld == true) lock.release() }
    }

    private suspend fun fetch_and_notify() {
        val trigger_ms = System.currentTimeMillis()
        val lock = acquire_wake_lock(FETCH_WAKE_LOCK_TIMEOUT_MS)
        try {
            val completed = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                runCatching { MailPollingWorker.notify_now(applicationContext, trigger_ms = trigger_ms) }.isSuccess
            } == true
            if (!completed) runCatching { MailPollingWorker.enqueue_forced_notify(this, trigger_ms) }
        } finally {
            release_wake_lock(lock)
        }
    }

    private suspend fun catch_up() {
        val lock = acquire_wake_lock(FETCH_WAKE_LOCK_TIMEOUT_MS)
        try {
            val completed = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                runCatching { MailPollingWorker.check_missed(applicationContext) }.getOrDefault(false)
            } == true
            if (!completed) runCatching { MailPollingWorker.enqueue(this) }
        } finally {
            release_wake_lock(lock)
        }
    }

    private fun deliver_new_mail() {
        val lock = acquire_wake_lock(WAKE_LOCK_TIMEOUT_MS)
        try {
            val result = runCatching { handle_push_payload(this, WAKE_PAYLOAD) }
                .getOrDefault(PushResult.NeedsFetch)
            if (result == PushResult.NeedsFetch) fetch_requests.trySend(Unit)
        } finally {
            release_wake_lock(lock)
        }
    }

    private fun deliver_guard(text: String) {
        val lock = acquire_wake_lock(WAKE_LOCK_TIMEOUT_MS)
        try {
            runCatching { handle_push_payload(this, text) }
        } finally {
            release_wake_lock(lock)
        }
    }

    private fun deliver_reaction(text: String) {
        val frame = org.astermail.android.mail.parse_reaction_frame(text)
        if (frame == null || frame.event == null) {
            deliver_new_mail()
            return
        }
        if (!frame.is_added) {
            runCatching { handle_reaction_changed(this, frame) }
            return
        }
        val lock = acquire_wake_lock(WAKE_LOCK_TIMEOUT_MS)
        try {
            val result = runCatching { handle_reaction_added(this, frame) }
                .getOrDefault(PushResult.NeedsFetch)
            if (result == PushResult.NeedsFetch) fetch_requests.trySend(Unit)
        } finally {
            release_wake_lock(lock)
        }
    }

    private inner class AsterSocketListener(
        private val marker: Long,
        private val token: String,
    ) : WebSocketListener() {

        private fun stale(): Boolean = generation.get() != marker

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (stale()) {
                runCatching { webSocket.cancel() }
                return
            }
            val payload = JSONObject()
                .put("type", "auth")
                .put("token", token)
                .toString()
            runCatching { webSocket.send(payload) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (stale()) return
            last_inbound_ms = SystemClock.elapsedRealtime()
            if (text.length > MAX_INBOUND_MESSAGE_CHARS) return
            val type = runCatching { JSONObject(text).optString("type") }.getOrNull() ?: return
            when (type) {
                "auth_success" -> {
                    authenticated = true
                    reconnect_attempt = 0
                    start_heartbeat(marker)
                    catch_up_requests.trySend(Unit)
                }
                "auth_error" -> {
                    authenticated = false
                    if (org.astermail.android.mail.is_suspended_refusal(text)) {
                        stop_for_suspension(marker, token)
                        return
                    }
                    runCatching { webSocket.close(NORMAL_CLOSURE, null) }
                    recover_session(marker, token)
                }
                "session_revoked" -> end_active_link(marker, token)
                "ping" -> runCatching { webSocket.send(PONG_FRAME) }
                "new_mail" -> deliver_new_mail()
                "new_reaction" -> deliver_reaction(text)
                "mail_mutation" -> handle_mail_mutation(text)
                "guard" -> deliver_guard(text)
                "contacts_changed" -> runCatching {
                    org.astermail.android.contacts.sync.ContactSyncAccounts.notify_remote_updated()
                    org.astermail.android.contacts.sync.ContactSyncAccounts
                        .request_sync_current_async(this@PersistentPushService)
                }
                else -> Unit
            }
        }

        private fun handle_mail_mutation(text: String) {
            runCatching {
                val context = this@PersistentPushService
                val frame = JSONObject(text)
                val action = frame.optString("action")
                val raw_ids = frame.optJSONArray("item_ids")
                val ids = buildSet {
                    if (raw_ids != null) {
                        val limit = minOf(raw_ids.length(), MAX_MUTATION_ITEM_IDS)
                        for (index in 0 until limit) {
                            val id = raw_ids.optString(index)
                            if (MailPollingWorker.is_valid_notified_item_id(id)) add(id)
                        }
                    }
                }
                val shown = MailPollingWorker.active_message_item_ids(context).keys
                if (MailPollingWorker.should_reconcile_for_mutation(action, ids, shown)) {
                    MailPollingWorker.enqueue_reconcile(context)
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (stale()) return
            authenticated = false
            heartbeat_job?.cancel()
            val body = org.astermail.android.mail.upgrade_refusal_body(response)
            if (org.astermail.android.mail.is_suspended_upgrade_refusal(response?.code, body)) {
                stop_for_suspension(marker, token)
                return
            }
            schedule_reconnect()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (stale()) return
            authenticated = false
            heartbeat_job?.cancel()
            schedule_reconnect()
        }
    }

    private fun recover_session(marker: Long, token: String) {
        val now = System.currentTimeMillis()
        if (now - last_refresh_attempt_ms < REFRESH_COOLDOWN_MS) {
            schedule_reconnect()
            return
        }
        last_refresh_attempt_ms = now
        scope.launch {
            val refresher = runCatching {
                EntryPointAccessors
                    .fromApplication(applicationContext, SessionEntryPoint::class.java)
                    .session_refresher()
            }.getOrNull()
            val outcome = if (refresher == null) {
                RefreshOutcome.Transient
            } else {
                runCatching { refresher.refresh() }.getOrDefault(RefreshOutcome.Transient)
            }
            if (generation.get() != marker) return@launch
            if (outcome == RefreshOutcome.AuthFailed) {
                end_active_link(marker, token)
            } else {
                schedule_reconnect()
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "aster_persistent_push"
        const val FOREGROUND_NOTIFICATION_ID = 1100
        const val ACTION_STOP = "org.astermail.android.action.STOP_PERSISTENT_PUSH"

        private const val PREFS_NAME = "persistent_push_prefs"
        private const val KEY_ENABLED = "persistent_push_enabled"
        private const val NORMAL_CLOSURE = 1000
        private const val WAKE_LOCK_TAG = "aster:persistent_push"
        private const val WAKE_LOCK_TIMEOUT_MS = 30_000L
        private const val FETCH_TIMEOUT_MS = 90_000L
        private const val OTHER_WAKE_LOCK_MS = 20_000L
        private const val FETCH_WAKE_LOCK_TIMEOUT_MS = 100_000L
        private const val MIN_RECONNECT_DELAY_MS = 5_000L
        private const val MAX_RECONNECT_DELAY_MS = 300_000L
        private const val MAX_BACKOFF_STEPS = 6
        private const val HEARTBEAT_INTERVAL_MS = 240_000L
        private const val REFRESH_COOLDOWN_MS = 60_000L
        private const val SOCKET_PING_SECONDS = 45L
        private const val LINK_CHECK_SETTLE_MS = 3_000L
        private const val LINK_CHECK_REQUEST_CODE = FOREGROUND_NOTIFICATION_ID + 2
        private const val ACTION_LINK_CHECK = "org.astermail.android.action.CHECK_PUSH_LINK"
        private const val MAX_INBOUND_MESSAGE_CHARS = 65_536
        private const val MAX_MUTATION_ITEM_IDS = 500
        private const val WAKE_PAYLOAD = "{\"type\":\"wake\"}"
        private const val PING_FRAME = "{\"type\":\"ping\"}"
        private const val PONG_FRAME = "{\"type\":\"pong\"}"

        @Volatile
        var socket_live = false
            private set

        private val start_lock = Any()

        private var pending_starts = 0

        private var stop_requested = false

        private fun consume_start(): Boolean = synchronized(start_lock) {
            if (pending_starts > 0) pending_starts -= 1
            val stop_now = stop_requested
            if (pending_starts == 0) stop_requested = false
            stop_now
        }

        fun websocket_url(): String = websocket_url_for(BuildConfig.API_BASE_URL)

        fun is_enabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)

        fun set_enabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ENABLED, enabled)
                .apply()
            if (!enabled) stop(context) else start_if_enabled(context)
        }

        fun start_if_enabled(context: Context, account_changed: Boolean = false) {
            if (is_allowed(context)) start(context, account_changed)
        }

        fun is_allowed(context: Context): Boolean =
            persistent_push_allowed(is_enabled(context), LockdownStore.is_enabled(context))

        @Volatile
        private var lockdown_listener: SharedPreferences.OnSharedPreferenceChangeListener? = null

        fun watch_lockdown(context: Context) {
            if (lockdown_listener != null) return
            val app = context.applicationContext
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                if (is_enabled(app)) runCatching { if (is_allowed(app)) start(app) else stop(app) }
            }
            lockdown_listener = listener
            LockdownStore.register_listener(app, listener)
        }

        fun start(context: Context, account_changed: Boolean = false) {
            val intent = Intent(context.applicationContext, PersistentPushService::class.java)
                .putExtra("account_changed", account_changed)
            synchronized(start_lock) {
                val started = runCatching {
                    androidx.core.content.ContextCompat.startForegroundService(
                        context.applicationContext,
                        intent,
                    )
                }.isSuccess
                if (started) {
                    pending_starts += 1
                    stop_requested = false
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, PersistentPushService::class.java)
            synchronized(start_lock) {
                if (pending_starts > 0) {
                    stop_requested = true
                    return
                }
            }
            runCatching { context.applicationContext.stopService(intent) }
        }

        fun create_channel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                localized(context).getString(R.string.notif_channel_persistent_push_name),
                NotificationManager.IMPORTANCE_MIN,
            )
            channel.description = localized(context)
                .getString(R.string.notif_channel_persistent_push_description)
            channel.setShowBadge(false)
            channel.enableVibration(false)
            channel.setSound(null, null)
            manager.createNotificationChannel(channel)
        }
    }
}
