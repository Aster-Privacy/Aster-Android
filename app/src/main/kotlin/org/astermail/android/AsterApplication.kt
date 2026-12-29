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

package org.astermail.android

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.astermail.android.api.BuildConfig as ApiBuildConfig
import org.astermail.android.security.LockdownStore
import org.astermail.android.storage.TokenStore

private val warm_ui_prefs_names = listOf(
    "aster_plan",
    org.astermail.android.ui.mail.STORAGE_NUDGE_PREFS,
    "aster_onboarding",
    "aster_toolbar",
    "aster_inbox_skeleton_geometry",
    "aster_sidebar",
    "aster_ui_metrics",
    "aster_favicon_misses",
)

@HiltAndroidApp
class AsterApplication : Application(), ImageLoaderFactory, androidx.work.Configuration.Provider {

    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder()
            .setInitializationExceptionHandler { report_work_initialization_failure() }
            .build()

    private fun report_work_initialization_failure() {
        runCatching {
            org.astermail.android.api.errors.ClientErrorReporter.report(
                feature = "app",
                error_code = "work_initialization_failed",
                severity = "warn",
            )
        }
    }

    private fun report_previous_exits() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return
        val activity_manager = getSystemService(android.app.ActivityManager::class.java) ?: return
        val prefs = getSharedPreferences("aster_exit_reports", MODE_PRIVATE)
        val last_seen = prefs.getLong("last_exit_timestamp", 0L)
        val exits = activity_manager.getHistoricalProcessExitReasons(packageName, 0, 16)
        if (exits.isEmpty()) return
        val can_report = org.astermail.android.api.errors.ClientErrorReporter.is_enabled() && run {
            if (!org.astermail.android.api.errors.ClientErrorReporter.is_configured()) {
                runCatching { EntryPointAccessors.fromApplication(this, ImageLoaderEntryPoint::class.java).labels_api() }
            }
            org.astermail.android.api.errors.ClientErrorReporter.is_configured()
        }
        val installed_at = runCatching { packageManager.getPackageInfo(packageName, 0).lastUpdateTime }
            .getOrDefault(0L)
        val plan = plan_exit_reports(exits.map { it.timestamp }, last_seen, installed_at, can_report) ?: return
        prefs.edit().putLong("last_exit_timestamp", plan.new_last_seen).apply()
        val wanted = plan.report.toHashSet()
        exits
            .filter { it.timestamp in wanted }
            .sortedBy { it.timestamp }
            .forEach { info -> report_exit(info) }
    }

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.R)
    private fun report_exit(info: android.app.ApplicationExitInfo) {
        when (info.reason) {
            android.app.ApplicationExitInfo.REASON_ANR -> {
                val trace = runCatching {
                    info.traceInputStream?.use { stream ->
                        stream.bufferedReader().readText().take(512 * 1024)
                    }
                }.getOrNull().orEmpty()
                val frames = org.astermail.android.api.errors.anr_main_thread_frames(trace)
                org.astermail.android.api.errors.ClientErrorReporter.report(
                    feature = "app",
                    error_code = org.astermail.android.api.errors.anr_error_code(info.description),
                    severity = "error",
                    route = org.astermail.android.api.errors.trace_route_of(frames) ?: "/app",
                )
            }
            android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> {
                org.astermail.android.api.errors.ClientErrorReporter.report(
                    feature = "app",
                    error_code = "native_crash",
                    severity = "error",
                    route = if (info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
                        "/app/foreground"
                    } else {
                        "/app/background"
                    },
                )
            }
        }
    }

    private fun install_crash_reporting() {
        runCatching {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching {
                    org.astermail.android.api.errors.ClientErrorReporter.report(
                        feature = "app",
                        error_code = org.astermail.android.api.errors.crash_error_code(error),
                        severity = "error",
                        route = org.astermail.android.api.errors.crash_trace_route(error),
                        wait_for_delivery = true,
                    )
                }
                previous?.uncaughtException(thread, error)
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            org.astermail.android.ui.theme.trim_theme_caches()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        runCatching { org.astermail.android.settings.app_language.apply_to_application(this) }
    }

    override fun onCreate() {
        super.onCreate()
        install_debug_strict_mode(BuildConfig.DEBUG)
        start_secure_prefs_warm()
        runCatching { org.astermail.android.settings.crash_reports.start(this) }
        install_crash_reporting()
        disable_compose_content_capture()
        runCatching {
            org.astermail.android.settings.app_language.migrate_to_platform(this)
            org.astermail.android.settings.app_language.apply_to_application(this)
        }
        runCatching { org.astermail.android.ui.common.apply_app_night_mode(this) }
        start_text_pattern_warm()
        start_category_patterns_warm()
        runCatching { start_inbox_prefetch() }
        org.astermail.android.ui.theme.custom_theme_image.init(this)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { org.astermail.android.ui.theme.theme_manifest.load_cached(this@AsterApplication) }
        }
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            org.astermail.android.ui.common.raster_painter_cache.prewarm(
                resources,
                intArrayOf(R.drawable.aster_wordmark, R.drawable.aster_logo, R.drawable.official_badge),
            )
        }
        org.astermail.android.ui.mail.AsterTimePreferences.set_use_24h(
            android.text.format.DateFormat.is24HourFormat(this),
        )
        runCatching {
            val ep = EntryPointAccessors.fromApplication(this, ImageLoaderEntryPoint::class.java)
            val resolver = ep.aster_profile_resolver()
            org.astermail.android.mail.AsterProfileResolverHolder.shared = resolver
            Thread {
                runCatching { resolver.attach_store(noBackupFilesDir) }
            }.apply { name = "aster-profile-store" }.start()
        }
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            org.astermail.android.storage.SecurePrefs.warm_complete.first { it }
            runCatching {
                EntryPointAccessors.fromApplication(this@AsterApplication, ImageLoaderEntryPoint::class.java)
                    .ratchet_vault_flush_triggers()
                    .start()
            }
        }
        runCatching {
            val contacts_repository = EntryPointAccessors
                .fromApplication(this, ImageLoaderEntryPoint::class.java)
                .contacts_repository()
            org.astermail.android.contacts.ContactPhotoDirectory.install { contacts_repository.get() }
            kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
            ).launch {
                org.astermail.android.contacts.keep_saved_names_current(
                    local_changes = org.astermail.android.contacts.sync.ContactSyncAccounts.local_changed,
                    remote_changes = org.astermail.android.contacts.sync.ContactSyncAccounts.remote_updated,
                    keys_changes = kotlinx.coroutines.flow.flow {
                        org.astermail.android.storage.SecurePrefs.warm_complete.first { it }
                        contacts_repository.get().names_wanted().collect { emit(it) }
                    },
                    refresh_from_cache = { contacts_repository.get().refresh_saved_names() },
                    refresh_from_server = { contacts_repository.get().refresh_saved_names_from_server() },
                    warm = { contacts_repository.get().warm_sender_trust() },
                )
            }
        }
        runCatching {
            org.astermail.android.mail.DemoPhishingContentHolder.shared = org.astermail.android.mail.DemoPhishingContent(
                subject = getString(R.string.demo_phish_subject),
                preview = getString(R.string.demo_phish_preview),
                body_greeting = getString(R.string.demo_phish_body_greeting),
                body_para1 = getString(R.string.demo_phish_body_para1),
                body_para2 = getString(R.string.demo_phish_body_para2),
                body_para3 = getString(R.string.demo_phish_body_para3),
                body_signoff = getString(R.string.demo_phish_body_signoff),
                body_signin_label = getString(R.string.demo_phish_body_signin_label),
            )
        }
        runCatching { org.astermail.android.network.low_network_monitor.start(this) }
        runCatching { org.astermail.android.contacts.sync.ContactSyncAccounts.start(this) }
        register_app_lock_lifecycle()
        register_stale_connection_reset()
        runCatching { register_folder_lock_hooks() }
        runCatching { seed_protected_folder_tokens() }
        start_deferred_startup()
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun disable_compose_content_capture() {
        androidx.compose.ui.contentcapture.ContentCaptureManager.isEnabled = false
    }

    private fun start_text_pattern_warm() {
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            runCatching { org.astermail.android.ui.mail.warm_inbox_order_patterns() }
        }, "aster-pattern-warm").start()
    }

    private fun start_secure_prefs_warm() {
        Thread {
            warm_ui_prefs()
            runCatching { org.astermail.android.ui.mail.favicon_miss_store.attach(this) }
            runCatching {
                org.astermail.android.storage.SecurePrefs.warm(
                    this,
                    startup_secure_prefs.first_frame,
                    startup_secure_prefs.deferred,
                ) {
                    for (name in startup_secure_prefs.sealed) {
                        runCatching {
                            org.astermail.android.storage.SealedPrefs.prime(
                                org.astermail.android.storage.SecurePrefs.open(this, name),
                            )
                        }
                    }
                }
            }
        }.apply { name = "aster-prefs-warm" }.start()
    }

    private fun warm_ui_prefs() {
        for (name in warm_ui_prefs_names) {
            runCatching { getSharedPreferences(name, MODE_PRIVATE).all }
        }
    }

    private fun start_database_open() {
        Thread {
            runCatching {
                EntryPointAccessors.fromApplication(this, ImageLoaderEntryPoint::class.java)
                    .database()
                    .get()
            }
        }.apply { name = "aster-db-open" }.start()
    }

    private fun start_category_patterns_warm() {
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            runCatching { org.astermail.android.mail.warm_category_patterns() }
        }.apply { name = "aster-category-warm" }.start()
    }

    private fun start_inbox_prefetch() {
        EntryPointAccessors.fromApplication(this, ImageLoaderEntryPoint::class.java)
            .folder_cache_store()
            .prefetch(org.astermail.android.mail.launch_folder_inbox)
    }

    private fun start_deferred_startup() {
        start_database_open()
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            runCatching {
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(5_000) {
                        org.astermail.android.storage.SecurePrefs.warm_complete.first { it }
                    }
                }
            }
            runCatching { prime_profile_resolver() }
            runCatching { report_previous_exits() }
            runCatching { org.astermail.android.util.purge_sensitive_export_files(this) }
            runCatching { org.astermail.android.auth.wipe_send_bodies(cacheDir) }
            runCatching { org.astermail.android.auth.wipe_stale_draft_attachments(cacheDir) }
            runCatching { org.astermail.android.mail.extraction.migrate_receipt_review(this) }
            runCatching { org.astermail.android.share.clear_opened_attachments(cacheDir) }
            runCatching { org.astermail.android.auth.remove_email_image_disk_cache(cacheDir) }
            runCatching { java.io.File(cacheDir, "image_cache").deleteRecursively() }
            runCatching { org.astermail.android.ui.mail.purge_legacy_skeleton_rows(this) }
            runCatching { org.astermail.android.di.StorageModule.delete_retired_prefs(this) }
            runCatching { org.astermail.android.notifications.MailPollingWorker.create_channel(this) }
            runCatching { org.astermail.android.notifications.LoginAlertNotifier.create_channel(this) }
            runCatching { org.astermail.android.notifications.MailPollingWorker.enqueue(this) }
            runCatching { org.astermail.android.auth.PendingSignOutWorker.enqueue_if_needed(this) }
            runCatching { org.astermail.android.crypto.storage_rotation.StorageRekeyWorker.enqueue_first_run(this) }
            runCatching {
                org.astermail.android.notifications.PersistentPushService.watch_lockdown(this)
                org.astermail.android.notifications.PersistentPushService.start_if_enabled(this)
            }
            runCatching { org.astermail.android.notifications.UnifiedPushState.sync_registration(this) }
            runCatching {
                EntryPointAccessors.fromApplication(this, ImageLoaderEntryPoint::class.java)
                    .mail_rules_local_apply()
                    .watch()
            }
        }.apply { name = "aster-startup" }.start()
    }

    private fun prime_profile_resolver() {
        val ep = EntryPointAccessors.fromApplication(this, ImageLoaderEntryPoint::class.java)
        val resolver = ep.aster_profile_resolver()
        org.astermail.android.mail.AsterProfileResolverHolder.shared = resolver
        for (acc in ep.account_store().get_all()) {
            resolver.prime(
                email = acc.email,
                display_name = acc.display_name,
                profile_picture = acc.profile_picture,
                profile_color = acc.profile_color,
            )
        }
    }

    private fun register_stale_connection_reset() {
        val connections = org.astermail.android.api.network.idle_connections
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_STOP ->
                        connections.note_background(android.os.SystemClock.elapsedRealtime())
                    androidx.lifecycle.Lifecycle.Event.ON_START -> {
                        org.astermail.android.ui.mail.AsterTimePreferences.note_clock()
                        connections.note_foreground_async(android.os.SystemClock.elapsedRealtime()) { task ->
                            Thread(task, "aster-connection-reset").start()
                        }
                    }
                    else -> {}
                }
            },
        )
        val connectivity = getSystemService(android.net.ConnectivityManager::class.java) ?: return
        runCatching {
            connectivity.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                @Volatile
                private var current: android.net.Network? = null

                @Volatile
                private var lost = false

                override fun onAvailable(network: android.net.Network) {
                    val previous = current
                    current = network
                    val switched = previous != null && previous != network
                    if (switched) connections.drop_all()
                    val regained = switched || (previous == null && lost)
                    lost = false
                    if (regained) org.astermail.android.mail.live_sync_hub.dispatch_network_regained()
                }

                override fun onLost(network: android.net.Network) {
                    if (current == network) current = null
                    lost = true
                    connections.drop_all()
                }
            })
        }
    }

    private fun register_app_lock_lifecycle() {
        val store = EntryPointAccessors.fromApplication(this, ImageLoaderEntryPoint::class.java).app_lock_store()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val expire = Runnable { if (store.is_store_open()) store.expire_in_background() }
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                        handler.removeCallbacks(expire)
                        if (store.is_store_open()) {
                            store.on_background()?.let { delay -> handler.postDelayed(expire, delay) }
                        }
                        org.astermail.android.ui.common.app_session.mark_backgrounded()
                        org.astermail.android.mail.ReactionHoldQueue.flush_all()
                    }
                    androidx.lifecycle.Lifecycle.Event.ON_START -> {
                        handler.removeCallbacks(expire)
                        if (store.is_store_open()) store.check_on_foreground()
                        org.astermail.android.ui.common.app_session.mark_foregrounded()
                        runCatching {
                            org.astermail.android.contacts.sync.ContactSyncAccounts.request_sync_current_async(this)
                        }
                    }
                    else -> {}
                }
            },
        )
    }

    private fun seed_protected_folder_tokens() {
        val tokens = org.astermail.android.notifications.MailPollingWorker.protected_folder_tokens(this) ?: return
        org.astermail.android.folders.folder_lock_store.seed_protected_tokens(tokens)
    }

    private fun register_folder_lock_hooks() {
        val scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
        )
        org.astermail.android.api.folder_unlock_resolver.register { request ->
            org.astermail.android.folders.folder_lock_store.resolve_unlock_header(request)
        }
        org.astermail.android.folders.folder_lock_store.register_remote_revoker { folder_id, unlock_token ->
            scope.launch {
                runCatching {
                    val ep = EntryPointAccessors.fromApplication(
                        this@AsterApplication,
                        ImageLoaderEntryPoint::class.java,
                    )
                    ep.labels_api().lock_folder(
                        folder_id,
                        org.astermail.android.api.labels.LockFolderRequest(
                            unlock_token = unlock_token,
                            all_sessions = false,
                        ),
                    )
                }
            }
        }
        org.astermail.android.folders.folder_lock_store.register_purge_hook { folder_tokens ->
            scope.launch {
                runCatching {
                    val ep = EntryPointAccessors.fromApplication(
                        this@AsterApplication,
                        ImageLoaderEntryPoint::class.java,
                    )
                    ep.search_index_manager().purge_folder_tokens(folder_tokens)
                }
            }
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ImageLoaderEntryPoint {
        fun token_store(): TokenStore
        fun lazy_token_store(): dagger.Lazy<TokenStore>
        fun account_store(): org.astermail.android.storage.AccountStore
        fun session_key_store(): org.astermail.android.storage.SessionKeyStore
        fun database(): dagger.Lazy<org.astermail.android.storage.search.AsterDatabase>
        fun folder_cache_store(): org.astermail.android.mail.FolderCacheStore
        fun aster_profile_resolver(): org.astermail.android.mail.AsterProfileResolver
        fun contacts_repository(): dagger.Lazy<org.astermail.android.contacts.ContactsRepository>
        fun labels_api(): org.astermail.android.api.labels.LabelsApi
        fun search_index_manager(): org.astermail.android.mail.SearchIndexManager
        fun app_lock_store(): org.astermail.android.security.AppLockStore
        fun lazy_auth_repository(): dagger.Lazy<org.astermail.android.auth.AuthRepository>
        fun ratchet_vault_flush_triggers(): org.astermail.android.mail.ratchet.RatchetVaultFlushTriggers
        fun mail_rules_local_apply(): org.astermail.android.mail_rules.MailRulesLocalApply
    }

    @Volatile
    var image_http_client: OkHttpClient? = null
        private set

    override fun newImageLoader(): ImageLoader {
        val ep = EntryPointAccessors.fromApplication(this, ImageLoaderEntryPoint::class.java)
        val token_store = ep.lazy_token_store()
        org.astermail.android.mail.AsterProfileResolverHolder.shared = ep.aster_profile_resolver()

        val api_host = runCatching { java.net.URI(ApiBuildConfig.API_BASE_URL).host.orEmpty() }
            .getOrDefault("")

        val image_dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 16
        }

        val ok_http = OkHttpClient.Builder()
            .dns(org.astermail.android.api.DualStackDns)
            .dispatcher(image_dispatcher)
            .connectTimeout(java.time.Duration.ofMillis(4_000))
            .readTimeout(java.time.Duration.ofSeconds(20))
            .callTimeout(java.time.Duration.ofSeconds(25))
            .connectionPool(org.astermail.android.api.network.idle_connections.track(okhttp3.ConnectionPool()))
            .addInterceptor(org.astermail.android.api.network.idle_connections.await_reset)
            .addInterceptor(bearer_interceptor(token_store, api_host))
            .addInterceptor(lockdown_interceptor(api_host))
            .addNetworkInterceptor(org.astermail.android.notifications.sender_picture_redirect_guard())
            .build()
        image_http_client = ok_http

        return ImageLoader.Builder(this)
            .okHttpClient(ok_http)
            .components {
                add(SvgDecoder.Factory())
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache(null)
            .crossfade(false)
            .respectCacheHeaders(true)
            .build()
    }

    private fun lockdown_interceptor(api_host: String): Interceptor =
        Interceptor { chain ->
            val request = chain.request()
            if (!LockdownStore.is_enabled(applicationContext)) return@Interceptor chain.proceed(request)
            val host = request.url.host
            val is_aster = api_host.isNotEmpty() &&
                (host == api_host || host.endsWith(".$api_host"))
            if (!is_aster) {
                return@Interceptor okhttp3.Response.Builder()
                    .request(request)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(403)
                    .message("Blocked by Lockdown Mode")
                    .body(ByteArray(0).toResponseBody(null))
                    .build()
            }
            chain.proceed(request)
        }

    private fun bearer_interceptor(token_store: dagger.Lazy<TokenStore>, api_host: String): Interceptor =
        Interceptor { chain ->
            val request = chain.request()
            val host = request.url.host
            val should_auth = api_host.isNotEmpty() &&
                (host == api_host || host.endsWith(".$api_host"))
            if (!should_auth || is_logo_request(request.url.encodedPath)) return@Interceptor chain.proceed(request)
            val token = token_store.get().access_token ?: return@Interceptor chain.proceed(request)
            val authed = request.newBuilder()
                .header("Authorization", "Bearer $token")
                .header(org.astermail.android.api.VAULT_LEVEL_HEADER, org.astermail.android.api.VAULT_LEVEL)
                .build()
            chain.proceed(authed) as Response
        }
}

private val logo_path = Regex("/api/images/v\\d+/favicon/.*")

internal fun is_logo_request(encoded_path: String): Boolean = logo_path.matches(encoded_path)
