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

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.astermail.android.api.ApiError
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemsListResponse
import org.astermail.android.storage.search.AsterDatabase
import org.astermail.android.storage.search.BodyBackfillRow
import org.astermail.android.storage.search.DecryptedMailDao
import org.astermail.android.storage.search.DecryptedMailEntity
import org.astermail.android.storage.search.InboxWindowRow
import org.astermail.android.storage.search.MessageBodyIndexDao
import org.astermail.android.storage.search.MessageBodyIndexEntity
import org.astermail.android.ui.search.parse_item_timestamp

private const val armored_prefix = "-----BEGIN PGP MESSAGE"
private const val snoozed_page_size = 200
private const val max_snoozed_pages = 50
private const val index_removal_chunk = 500

fun resumed_progress(known: Int, total: Int): Int =
    if (known <= 0 || total <= 0) 0 else minOf(known, total)

fun is_expired_mail(expires_at: String?, now_ms: Long): Boolean {
    val raw = expires_at?.trim().orEmpty()
    if (raw.isEmpty()) return false
    val millis = runCatching { java.time.Instant.parse(raw).toEpochMilli() }
        .recoverCatching { java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
        .recoverCatching { java.time.LocalDateTime.parse(raw).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }
        .getOrNull() ?: return false
    return millis <= now_ms
}

fun split_expired_rows(
    rows: List<DecryptedMailEntity>,
    now_ms: Long,
): Pair<List<DecryptedMailEntity>, List<String>> {
    val (expired, live) = rows.partition { is_expired_mail(it.expires_at, now_ms) }
    return live to expired.map { it.id }
}

fun index_rows_missing_from_page(
    rows: List<InboxWindowRow>,
    returned_ids: Set<String>,
    returned_thread_tokens: Set<String>,
    protected_ids: Set<String> = emptySet(),
): List<String> = rows.asSequence()
    .filterNot { it.id in returned_ids || it.id in protected_ids }
    .filterNot { it.thread_token != null && it.thread_token in returned_thread_tokens }
    .map { it.id }
    .toList()

fun index_ids_missing_from_server(
    candidate_ids: Collection<String>,
    server_ids: Set<String>,
    walked_ids: Set<String>,
): List<String> {
    if (!server_ids.containsAll(walked_ids)) return emptyList()
    return candidate_ids.filterNot { it in server_ids }
}

data class IndexProgress(
    val indexed: Int,
    val total: Int,
    val started_at_ms: Long,
    val waiting: Boolean = false,
)

internal fun body_index_progress_of(
    indexed: Int,
    skipped: Int,
    total: Int,
    started_at_ms: Long,
    waiting: Boolean = false,
): IndexProgress? {
    val handled = indexed.coerceAtLeast(0) + skipped.coerceAtLeast(0)
    if (total <= 0 || handled >= total) return null
    return IndexProgress(indexed = handled, total = total, started_at_ms = started_at_ms, waiting = waiting)
}

@Singleton
class SearchIndexManager @Inject constructor(
    private val db_provider: dagger.Lazy<AsterDatabase>,
    private val mail_api: MailApi,
    private val repository: MailRepository,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    @Volatile
    private var dao_cache: DecryptedMailDao? = null

    @Volatile
    private var body_dao_cache: MessageBodyIndexDao? = null

    private suspend fun dao(): DecryptedMailDao =
        dao_cache ?: org.astermail.android.di.database_open_gate.await("search index", db_provider).decrypted_mail_dao().also { dao_cache = it }

    private suspend fun body_dao(): MessageBodyIndexDao =
        body_dao_cache ?: org.astermail.android.di.database_open_gate.await("body index", db_provider).message_body_index_dao().also { body_dao_cache = it }

    private val _body_index_progress = MutableStateFlow<IndexProgress?>(null)
    val body_index_progress: StateFlow<IndexProgress?> = _body_index_progress.asStateFlow()

    private val _body_index_complete = MutableStateFlow(false)
    val body_index_complete: StateFlow<Boolean> = _body_index_complete.asStateFlow()

    @Volatile
    private var body_backfill_job: Job? = null

    private val body_failed_ids = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var body_cursor: BodyBackfillRow? = null

    @Volatile
    private var body_progress_published_at = 0L

    private val _index_ready = MutableStateFlow(false)
    val index_ready: StateFlow<Boolean> = _index_ready.asStateFlow()

    private val pause_prefs by lazy {
        context.getSharedPreferences("search_index", android.content.Context.MODE_PRIVATE)
    }

    private val _index_complete = MutableStateFlow(false)
    val index_complete: StateFlow<Boolean> = _index_complete.asStateFlow()

    private val _index_paused = MutableStateFlow(false)
    val index_paused: StateFlow<Boolean> = _index_paused.asStateFlow()

    private val _index_progress = MutableStateFlow<IndexProgress?>(null)
    val index_progress: StateFlow<IndexProgress?> = _index_progress.asStateFlow()

    private val epoch = java.util.concurrent.atomic.AtomicInteger(0)

    init {
        val startup_epoch = epoch.get()
        scope.launch {
            _index_paused.value = pause_prefs.getBoolean(KEY_INDEX_PAUSED, false)
            val completed = has_completed_build()
            mutex.withLock { if (epoch.get() == startup_epoch) _index_complete.value = completed }
            refresh_body_complete(startup_epoch)
        }
        scope.launch {
            index_ready.collect { ready -> if (ready) start_body_backfill() }
        }
    }

    fun start_body_backfill() {
        if (_index_paused.value) return
        if (body_backfill_job?.isActive == true) return
        val started_epoch = epoch.get()
        body_backfill_job = scope.launch {
            try {
                run_body_backfill(started_epoch)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("SearchIndexManager", "body index backfill stopped", error)
                }
            } finally {
                withContext(NonCancellable) {
                    if (!_index_paused.value) _body_index_progress.value = null
                }
            }
        }
    }

    private fun on_unmetered_network(): Boolean {
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        return runCatching {
            val network = manager.activeNetwork ?: return false
            val caps = manager.getNetworkCapabilities(network) ?: return false
            body_backfill_allowed(
                on_wifi = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI),
                on_ethernet = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET),
            )
        }.getOrDefault(false)
    }

    private fun emit_body_progress(indexed: Int, total: Int, started_at: Long, waiting: Boolean, force: Boolean) {
        val now = System.currentTimeMillis()
        val next = body_index_progress_of(indexed, body_failed_ids.size, total, started_at, waiting)
        if (next == null || should_publish_body_progress(body_progress_published_at, now, force)) {
            _body_index_progress.value = next
            body_progress_published_at = now
        }
    }

    private suspend fun fetch_thread_rows(
        thread_token: String,
        ids: List<String>,
        on_bodies: ((Map<String, String>) -> Unit)? = null,
    ): List<MessageBodyIndexEntity>? {
        val runtime = Runtime.getRuntime()
        if (!body_backfill_heap_allows(runtime.maxMemory(), runtime.totalMemory() - runtime.freeMemory())) return null
        return try {
            withTimeoutOrNull(BODY_BACKFILL_FETCH_TIMEOUT_MS) { repository.thread_body_index_rows(thread_token, ids, on_bodies) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            body_rows_after_fetch_failure(ids, error, System.currentTimeMillis())
        }
    }

    private suspend fun refresh_body_complete(expected_epoch: Int? = null) {
        val complete = runCatching { body_dao().unindexed_head(1).isEmpty() }.getOrDefault(false)
        mutex.withLock {
            if (expected_epoch == null || epoch.get() == expected_epoch) _body_index_complete.value = complete
        }
    }

    private suspend fun run_body_backfill(started_epoch: Int) {
        val started_at = _body_index_progress.value?.started_at_ms ?: System.currentTimeMillis()
        body_progress_published_at = 0L
        val gate = Semaphore(BODY_BACKFILL_PARALLEL_THREADS)
        while (epoch.get() == started_epoch && !_index_paused.value) {
            val total = body_dao().cached_mail_count()
            val indexed = body_dao().indexed_cached_count()
            if (body_index_progress_of(indexed, body_failed_ids.size, total, started_at) == null) {
                body_cursor = null
                refresh_body_complete(started_epoch)
                return
            }
            if (!on_unmetered_network()) {
                emit_body_progress(indexed, total, started_at, waiting = true, force = true)
                delay(BODY_BACKFILL_NETWORK_RECHECK_MS)
                continue
            }
            val cursor = body_cursor
            val rows = if (cursor == null) {
                body_dao().unindexed_head(BODY_BACKFILL_BATCH)
            } else {
                body_dao().unindexed_after(cursor.timestamp, cursor.id, BODY_BACKFILL_BATCH)
            }
            if (rows.isEmpty()) {
                body_cursor = null
                refresh_body_complete(started_epoch)
                return
            }
            emit_body_progress(indexed, total, started_at, waiting = false, force = true)
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            val batch_rows = coroutineScope {
                body_backfill_groups(rows, body_failed_ids).map { (thread_token, ids) ->
                    async {
                        gate.withPermit {
                            if (epoch.get() != started_epoch || _index_paused.value) return@withPermit emptyList()
                            val fetched = fetch_thread_rows(thread_token, ids)
                            if (fetched == null) {
                                body_failed_ids.addAll(ids)
                            } else {
                                done.addAndGet(ids.size)
                            }
                            emit_body_progress(indexed + done.get(), total, started_at, waiting = false, force = false)
                            fetched.orEmpty()
                        }
                    }
                }.awaitAll().flatten()
            }
            if (epoch.get() != started_epoch) return
            repository.store_body_index_rows(batch_rows)
            body_cursor = rows.last()
            yield()
        }
    }

    suspend fun body_hits(terms: Collection<String>): Map<String, Set<String>> = withContext(Dispatchers.IO) {
        terms.filter { it.isNotBlank() }.distinct().associateWith { term ->
            val expression = body_match_expression(term) ?: return@associateWith emptySet()
            runCatching { body_dao().match_ids(expression, body_search_match_limit).toHashSet() }
                .getOrDefault(emptySet())
        }
    }

    @Volatile
    private var is_building = false

    private val read_overlays = java.util.concurrent.CopyOnWriteArraySet<(String) -> Boolean?>()

    fun add_read_overlay(overlay: (String) -> Boolean?) {
        read_overlays.add(overlay)
    }

    fun remove_read_overlay(overlay: (String) -> Boolean?) {
        read_overlays.remove(overlay)
    }

    private fun pending_read(id: String): Boolean? = read_overlays.firstNotNullOfOrNull { it(id) }

    @Volatile
    private var build_job: Job? = null

    fun ensure_index_built() {
        if (is_building || _index_ready.value || _index_paused.value) return
        if (build_job?.isActive == true) return
        build_job = scope.launch {
            purge_bundle_poisoned()
            if (has_fresh_full_build() && dao().count() > 0) {
                if (!_index_ready.value) _index_ready.value = true
                return@launch
            }
            delay(STARTUP_BUILD_DELAY_MS)
            build_index_background()
        }
    }

    private fun has_fresh_full_build(): Boolean {
        val built_at = runCatching { pause_prefs.getLong(KEY_LAST_FULL_BUILD, 0L) }.getOrDefault(0L)
        val age = System.currentTimeMillis() - built_at
        return built_at > 0L && age in 0 until FULL_BUILD_FRESH_MS
    }

    private fun mark_full_build() {
        _index_complete.value = true
        runCatching {
            pause_prefs.edit()
                .putLong(KEY_LAST_FULL_BUILD, System.currentTimeMillis())
                .putBoolean(KEY_INDEX_COMPLETE, true)
                .apply()
        }
    }

    fun is_index_complete(): Boolean = has_completed_build()

    private fun has_completed_build(): Boolean =
        runCatching { pause_prefs.getBoolean(KEY_INDEX_COMPLETE, false) }.getOrDefault(false)

    private fun load_poisoned_ids(): MutableSet<String> {
        val recorded_at = runCatching { pause_prefs.getLong(KEY_POISONED_AT, 0L) }.getOrDefault(0L)
        val age = System.currentTimeMillis() - recorded_at
        if (recorded_at <= 0L || age !in 0 until POISONED_TTL_MS) return HashSet()
        return runCatching { pause_prefs.getStringSet(KEY_POISONED_IDS, null)?.toHashSet() }
            .getOrNull() ?: HashSet()
    }

    private fun save_poisoned_ids(ids: Set<String>, reset_clock: Boolean) {
        val capped = if (ids.size > MAX_POISONED_IDS) ids.take(MAX_POISONED_IDS).toHashSet() else HashSet(ids)
        runCatching {
            val editor = pause_prefs.edit().putStringSet(KEY_POISONED_IDS, capped)
            if (reset_clock) editor.putLong(KEY_POISONED_AT, System.currentTimeMillis())
            editor.apply()
        }
    }

    private fun forget_build_state() {
        _index_complete.value = false
        runCatching {
            pause_prefs.edit()
                .remove(KEY_LAST_FULL_BUILD)
                .remove(KEY_INDEX_COMPLETE)
                .remove(KEY_POISONED_IDS)
                .remove(KEY_POISONED_AT)
                .apply()
        }
        clear_walk_state()
    }

    private class WalkResume(
        val cursors: Map<Int, String>,
        val done: Set<Int>,
        val tail_cursors: Map<Int, String> = emptyMap(),
        val tail_frontiers: Map<Int, Set<String>> = emptyMap(),
        val tail_stamps: Map<Int, Long> = emptyMap(),
        val head_stamps: Map<Int, Long> = emptyMap(),
    )

    private suspend fun load_walk_resume(my_epoch: Int): WalkResume? {
        val saved_at = runCatching { pause_prefs.getLong(KEY_WALK_STATE_AT, 0L) }.getOrDefault(0L)
        if (saved_at <= 0L) return null
        val age = System.currentTimeMillis() - saved_at
        if (age !in 0 until WALK_STATE_TTL_MS) {
            clear_walk_state_guarded(my_epoch)
            return null
        }
        val owner = walk_owner() ?: return null
        if (runCatching { pause_prefs.getString(KEY_WALK_OWNER, null) }.getOrNull() != owner) {
            clear_walk_state_guarded(my_epoch)
            return null
        }
        val cursors = HashMap<Int, String>()
        val done = HashSet<Int>()
        val tail_cursors = HashMap<Int, String>()
        val tail_frontiers = HashMap<Int, Set<String>>()
        val tail_stamps = HashMap<Int, Long>()
        val head_stamps = HashMap<Int, Long>()
        index_scopes.indices.forEach { scope_index ->
            val dirty = runCatching {
                pause_prefs.getBoolean(KEY_WALK_HEAD_DIRTY_PREFIX + scope_index, false)
            }.getOrDefault(false)
            if (dirty) {
                drop_walk_scope(scope_index, my_epoch)
                return@forEach
            }
            runCatching { pause_prefs.getString(KEY_WALK_CURSOR_PREFIX + scope_index, null) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { cursors[scope_index] = it }
            if (runCatching { pause_prefs.getBoolean(KEY_WALK_DONE_PREFIX + scope_index, false) }.getOrDefault(false)) {
                done.add(scope_index)
            }
            runCatching { pause_prefs.getLong(KEY_WALK_HEAD_STAMP_PREFIX + scope_index, 0L) }.getOrDefault(0L)
                .takeIf { it > 0L }?.let { head_stamps[scope_index] = it }
            val tail_stamp = runCatching { pause_prefs.getLong(KEY_WALK_TAIL_STAMP_PREFIX + scope_index, 0L) }
                .getOrDefault(0L)
            runCatching { pause_prefs.getString(KEY_WALK_TAIL_CURSOR_PREFIX + scope_index, null) }.getOrNull()
                ?.takeIf { it.isNotBlank() && tail_stamp > 0L }
                ?.let { cursor ->
                    tail_cursors[scope_index] = cursor
                    tail_stamps[scope_index] = tail_stamp
                    tail_frontiers[scope_index] = runCatching {
                        pause_prefs.getStringSet(KEY_WALK_TAIL_FRONTIER_PREFIX + scope_index, emptySet())
                    }.getOrNull().orEmpty().toHashSet()
                }
        }
        return if (cursors.isEmpty() && done.isEmpty() && tail_cursors.isEmpty()) {
            null
        } else {
            WalkResume(cursors, done, tail_cursors, tail_frontiers, tail_stamps, head_stamps)
        }
    }

    private fun walk_owner(): String? =
        runCatching { repository.current_account_id() }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let(::walk_owner_tag)

    private suspend fun save_walk_cursor(scope_index: Int, cursor: String, head_stamp: Long?, my_epoch: Int) {
        mutex.withLock {
            if (epoch.get() != my_epoch) return@withLock
            runCatching {
                val editor = pause_prefs.edit()
                if (head_stamp != null) {
                    editor.putLong(KEY_WALK_HEAD_STAMP_PREFIX + scope_index, head_stamp)
                } else {
                    editor.remove(KEY_WALK_HEAD_STAMP_PREFIX + scope_index)
                }
                editor
                    .putString(KEY_WALK_CURSOR_PREFIX + scope_index, cursor)
                    .remove(KEY_WALK_DONE_PREFIX + scope_index)
                    .putLong(KEY_WALK_STATE_AT, System.currentTimeMillis())
                    .putString(KEY_WALK_OWNER, walk_owner())
                    .apply()
            }
        }
    }

    private suspend fun save_walk_tail(scope_index: Int, cursor: String, frontier: Set<String>, stamp: Long, my_epoch: Int) {
        mutex.withLock {
            if (epoch.get() != my_epoch) return@withLock
            runCatching {
                pause_prefs.edit()
                    .putString(KEY_WALK_TAIL_CURSOR_PREFIX + scope_index, cursor)
                    .putStringSet(KEY_WALK_TAIL_FRONTIER_PREFIX + scope_index, frontier)
                    .putLong(KEY_WALK_TAIL_STAMP_PREFIX + scope_index, stamp)
                    .remove(KEY_WALK_DONE_PREFIX + scope_index)
                    .putLong(KEY_WALK_STATE_AT, System.currentTimeMillis())
                    .putString(KEY_WALK_OWNER, walk_owner())
                    .apply()
            }
        }
    }

    private suspend fun drop_walk_tail(scope_index: Int, my_epoch: Int) {
        mutex.withLock {
            if (epoch.get() != my_epoch) return@withLock
            runCatching {
                pause_prefs.edit()
                    .remove(KEY_WALK_TAIL_CURSOR_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_FRONTIER_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_STAMP_PREFIX + scope_index)
                    .remove(KEY_WALK_HEAD_STAMP_PREFIX + scope_index)
                    .apply()
            }
        }
    }

    private suspend fun mark_walk_scope_done(scope_index: Int, my_epoch: Int) {
        mutex.withLock {
            if (epoch.get() != my_epoch) return@withLock
            runCatching {
                pause_prefs.edit()
                    .remove(KEY_WALK_CURSOR_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_CURSOR_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_FRONTIER_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_STAMP_PREFIX + scope_index)
                    .remove(KEY_WALK_HEAD_STAMP_PREFIX + scope_index)
                    .remove(KEY_WALK_HEAD_DIRTY_PREFIX + scope_index)
                    .putBoolean(KEY_WALK_DONE_PREFIX + scope_index, true)
                    .putLong(KEY_WALK_STATE_AT, System.currentTimeMillis())
                    .putString(KEY_WALK_OWNER, walk_owner())
                    .apply()
            }
        }
    }

    private suspend fun set_walk_head_dirty(scope_index: Int, dirty: Boolean, my_epoch: Int) {
        mutex.withLock {
            if (epoch.get() != my_epoch) return@withLock
            runCatching {
                val editor = pause_prefs.edit()
                if (dirty) {
                    editor.putBoolean(KEY_WALK_HEAD_DIRTY_PREFIX + scope_index, true)
                        .putLong(KEY_WALK_STATE_AT, System.currentTimeMillis())
                        .putString(KEY_WALK_OWNER, walk_owner())
                } else {
                    editor.remove(KEY_WALK_HEAD_DIRTY_PREFIX + scope_index)
                }
                editor.apply()
            }
        }
    }

    private suspend fun drop_walk_scope(scope_index: Int, my_epoch: Int) {
        mutex.withLock {
            if (epoch.get() != my_epoch) return@withLock
            runCatching {
                pause_prefs.edit()
                    .remove(KEY_WALK_CURSOR_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_CURSOR_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_FRONTIER_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_STAMP_PREFIX + scope_index)
                    .remove(KEY_WALK_HEAD_STAMP_PREFIX + scope_index)
                    .remove(KEY_WALK_DONE_PREFIX + scope_index)
                    .remove(KEY_WALK_HEAD_DIRTY_PREFIX + scope_index)
                    .apply()
            }
        }
    }

    private suspend fun clear_walk_state_guarded(my_epoch: Int) {
        mutex.withLock {
            if (epoch.get() == my_epoch) clear_walk_state()
        }
    }

    private fun clear_walk_state() {
        runCatching {
            val editor = pause_prefs.edit().remove(KEY_WALK_STATE_AT).remove(KEY_WALK_OWNER)
            index_scopes.indices.forEach { scope_index ->
                editor.remove(KEY_WALK_CURSOR_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_CURSOR_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_FRONTIER_PREFIX + scope_index)
                    .remove(KEY_WALK_TAIL_STAMP_PREFIX + scope_index)
                    .remove(KEY_WALK_HEAD_STAMP_PREFIX + scope_index)
                    .remove(KEY_WALK_DONE_PREFIX + scope_index)
                    .remove(KEY_WALK_HEAD_DIRTY_PREFIX + scope_index)
            }
            editor.apply()
        }
    }

    fun refresh_index() {
        if (_index_paused.value) return
        if (is_building || build_job?.isActive == true) return
        build_job = scope.launch { build_index_background() }
    }

    suspend fun refresh_index_and_wait() {
        if (_index_paused.value) return
        build_index_background()
        build_job?.takeIf { it.isActive }?.join()
    }

    internal var register_network_callback: (() -> Unit) -> () -> Unit = ::register_default_network_callback

    private fun register_default_network_callback(on_available: () -> Unit): () -> Unit {
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return {}
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                on_available()
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        return { runCatching { manager.unregisterNetworkCallback(callback) } }
    }

    private suspend fun await_network_available() {
        var unregister: (() -> Unit)? = null
        try {
            kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
                val resumed = java.util.concurrent.atomic.AtomicBoolean(false)
                unregister = register_network_callback {
                    if (resumed.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resumeWith(Result.success(Unit))
                    }
                }
            }
        } finally {
            unregister?.invoke()
        }
    }

    private suspend fun wait_for_network(may_retry: () -> Boolean): Boolean {
        var waited = 0L
        while (waited < NETWORK_WAIT_MS && may_retry()) {
            val arrived = try {
                withTimeoutOrNull(NETWORK_WAIT_SLICE_MS) { await_network_available() } != null
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                return false
            }
            if (arrived) return may_retry()
            waited += NETWORK_WAIT_SLICE_MS
        }
        return false
    }

    fun pause_indexing() {
        _index_paused.value = true
        pause_prefs.edit().putBoolean(KEY_INDEX_PAUSED, true).apply()
        build_job?.cancel()
        body_backfill_job?.cancel()
    }

    fun resume_indexing() {
        _index_paused.value = false
        pause_prefs.edit().putBoolean(KEY_INDEX_PAUSED, false).apply()
        if (_index_ready.value) start_body_backfill()
        if (is_building || build_job?.isActive == true) return
        build_job = scope.launch { build_index_background() }
    }

    fun on_items_loaded(items: List<InboxItem>) {
        val my_epoch = epoch.get()
        val cacheable = items.filter {
            val t = it.raw_item.item_type
            t == null || t == "received"
        }
        scope.launch {
            cache_items(cacheable, my_epoch)
            if (epoch.get() == my_epoch && !_index_ready.value) {
                _index_ready.value = dao().count() > 0
            }
            index_arrivals(items, my_epoch)
        }
    }

    private val arrival_mutex = Mutex()

    private val _folder_bodies_revision = MutableStateFlow(0)
    val folder_bodies_revision: StateFlow<Int> = _folder_bodies_revision.asStateFlow()

    private val folder_bodies_mutex = Mutex()

    suspend fun index_folder_bodies(items: List<InboxItem>) {
        val my_epoch = epoch.get()
        folder_bodies_mutex.withLock {
            val candidates = items.filter { !it.is_undecryptable && !it.thread_token.isNullOrBlank() }
            val indexed = candidates.map { it.id }.chunked(BODY_FOLDER_QUERY_CHUNK)
                .flatMapTo(HashSet()) { ids -> runCatching { body_dao().indexed_among(ids) }.getOrDefault(emptyList()) }
            val missing = candidates.filterNot { it.id in indexed || it.id in body_failed_ids }
            val gate = Semaphore(BODY_BACKFILL_PARALLEL_THREADS)
            for (batch in missing.groupBy { it.thread_token!! }.entries.chunked(BODY_ARRIVAL_THREADS)) {
                if (epoch.get() != my_epoch || _index_paused.value || !on_unmetered_network()) return@withLock
                val rows = coroutineScope {
                    batch.map { (thread_token, members) ->
                        async {
                            gate.withPermit {
                                val ids = members.map { it.id }
                                fetch_thread_rows(thread_token, ids) ?: run {
                                    body_failed_ids.addAll(ids)
                                    emptyList()
                                }
                            }
                        }
                    }.awaitAll().flatten()
                }
                if (epoch.get() != my_epoch) return@withLock
                if (rows.isEmpty()) continue
                repository.store_body_index_rows(rows)
                _folder_bodies_revision.update { it + 1 }
                yield()
            }
        }
    }

    private fun arrival_image_prefetch_wanted(): Boolean {
        val settings = org.astermail.android.ui.mail.remote_image_cache.current_settings(context)
        return settings.keep_images && settings.prefetch_on_arrival
    }

    private suspend fun index_arrivals(items: List<InboxItem>, my_epoch: Int) {
        if (_index_paused.value) return
        if (org.astermail.android.api.network.low_network_state.extend_timeouts()) return
        val candidates = items.asSequence()
            .filterNot { it.is_undecryptable }
            .filter { !it.thread_token.isNullOrBlank() }
            .take(BODY_ARRIVAL_WINDOW)
            .toList()
        if (candidates.isEmpty() || !arrival_mutex.tryLock()) return
        try {
            val indexed = runCatching { body_dao().indexed_among(candidates.map { it.id }).toHashSet() }
                .getOrDefault(emptySet())
            val missing = candidates.filterNot { it.id in indexed || it.id in body_failed_ids }
            val arrived_bodies = java.util.concurrent.ConcurrentHashMap<String, String>()
            val collect_bodies: ((Map<String, String>) -> Unit)? =
                if (arrival_image_prefetch_wanted()) { bodies -> arrived_bodies.putAll(bodies) } else null
            val threads = missing.groupBy { it.thread_token!! }.entries.take(BODY_ARRIVAL_THREADS)
            val gate = Semaphore(BODY_BACKFILL_PARALLEL_THREADS)
            val rows = coroutineScope {
                threads.map { (thread_token, members) ->
                    async {
                        gate.withPermit {
                            if (epoch.get() != my_epoch) return@withPermit emptyList()
                            val ids = members.map { it.id }
                            fetch_thread_rows(thread_token, ids, collect_bodies) ?: run {
                                body_failed_ids.addAll(ids)
                                emptyList()
                            }
                        }
                    }
                }.awaitAll().flatten()
            }
            if (epoch.get() == my_epoch) repository.store_body_index_rows(rows)
            if (arrived_bodies.isNotEmpty()) {
                val ordered = missing.asSequence()
                    .filterNot { it.is_spam || it.is_trashed }
                    .mapNotNull { arrived_bodies[it.id] }
                    .take(org.astermail.android.ui.mail.PREFETCH_MAX_MESSAGES)
                    .toList()
                scope.launch {
                    runCatching {
                        org.astermail.android.ui.mail.arrival_image_prefetch.on_bodies_arrived(
                            context,
                            { repository.cached_user_preferences() },
                            ordered,
                        )
                    }
                }
            }
        } finally {
            arrival_mutex.unlock()
        }
    }

    suspend fun get_warm_items(limit: Int): List<DecryptedMailEntity> {
        val protected_tokens = org.astermail.android.folders.folder_lock_store.protected_tokens()
        purge_bundle_poisoned()
        val (rows, expired_ids) = split_expired_rows(dao().get_warm_window(limit), System.currentTimeMillis())
        scope.launch {
            if (expired_ids.isNotEmpty()) runCatching { remove_items(expired_ids) }
            if (protected_tokens.isNotEmpty()) purge_folder_tokens(protected_tokens)
        }
        val visible = if (protected_tokens.isEmpty()) {
            rows
        } else {
            rows.filterNot { row ->
                row.labels.split(',').any { it.isNotBlank() && it in protected_tokens }
            }
        }
        return visible.map { row ->
            if (row.preview.startsWith(armored_prefix) || row.subject.startsWith(armored_prefix)) {
                row.copy(
                    preview = if (row.preview.startsWith(armored_prefix)) "" else row.preview,
                    subject = if (row.subject.startsWith(armored_prefix)) "" else row.subject,
                )
            } else {
                row
            }
        }
    }

    suspend fun get_items_by_ids(ids: Collection<String>): List<DecryptedMailEntity> {
        if (ids.isEmpty()) return emptyList()
        val protected_tokens = org.astermail.android.folders.folder_lock_store.protected_tokens()
        val now = System.currentTimeMillis()
        return ids.distinct().chunked(500).flatMap { chunk ->
            split_expired_rows(dao().get_by_ids(chunk), now).first
        }.filterNot { row ->
            is_index_poisoned(row.to_inbox_item()) ||
                row.preview.startsWith(armored_prefix) ||
                row.subject.startsWith(armored_prefix) ||
                (protected_tokens.isNotEmpty() && row.labels.split(',').any { it.isNotBlank() && it in protected_tokens })
        }
    }

    suspend fun get_cached_items(): List<DecryptedMailEntity> {
        purge_bundle_poisoned()
        val protected_tokens = org.astermail.android.folders.folder_lock_store.protected_tokens()
        if (protected_tokens.isNotEmpty()) purge_folder_tokens(protected_tokens)
        val (rows, expired_ids) = split_expired_rows(dao().get_all(), System.currentTimeMillis())
        if (expired_ids.isNotEmpty()) runCatching { remove_items(expired_ids) }
        if (protected_tokens.isEmpty()) return rows
        return rows.filterNot { row ->
            row.labels.split(',').any { it.isNotBlank() && it in protected_tokens }
        }
    }

    private val poison_purge_pending = java.util.concurrent.atomic.AtomicBoolean(true)

    private suspend fun purge_bundle_poisoned() {
        if (!poison_purge_pending.getAndSet(false)) return
        val placeholders = runCatching { dao().delete_placeholder_rows(legacy_placeholder_subjects) }
        if ((placeholders.getOrNull() ?: 0) > 0) {
            runCatching { pause_prefs.edit().remove(KEY_LAST_FULL_BUILD).apply() }
        }
        val purged = placeholders.isSuccess and
            runCatching { dao().clear_armored_previews() }.isSuccess and
            runCatching { dao().delete_bundle_poisoned() }.isSuccess and
            runCatching { dao().delete_blank_rows() }.isSuccess
        if (!purged) poison_purge_pending.set(true)
    }

    suspend fun reconcile_inbox_window(
        returned_ids: Set<String>,
        returned_thread_tokens: Set<String>,
        min_timestamp: String,
        whole_scope: Boolean = false,
        protected_ids: Set<String> = emptySet(),
    ) {
        if (!whole_scope && (returned_ids.isEmpty() || min_timestamp.isBlank())) return
        clear_window_absences(returned_ids)
        val rows = if (whole_scope) {
            dao().unlabeled_inbox_rows()
        } else {
            dao().inbox_window_rows_newer_than(min_timestamp)
        }
        val stale = index_rows_missing_from_page(rows, returned_ids, returned_thread_tokens, protected_ids)
        if (stale.isEmpty()) return
        val snoozed_ids = runCatching { collect_snoozed_ids() }.getOrNull() ?: return
        val candidates = stale.filterNot { it in snoozed_ids }
        val removable = record_window_absences(candidates)
        remove_index_rows(removable)
    }

    private suspend fun remove_index_rows(ids: List<String>) {
        ids.chunked(index_removal_chunk).forEach { dao().remove_items(it) }
    }

    private suspend fun collect_server_ids(started_at: Long, budget_ms: Long): Set<String>? {
        val ids = HashSet<String>()
        var cursor: String? = null
        var pages = 0
        while (pages < MAX_SERVER_ID_PAGES) {
            if (walk_clock() - started_at > budget_ms) return null
            val response = mail_api.list_messages(
                limit = SERVER_ID_PAGE_SIZE,
                cursor = cursor,
                item_type = "all",
                include_spam = true,
                include_trash = true,
                group_by_thread = false,
                skip_total = true,
                include_envelope = false,
            )
            response.items.forEach { ids.add(it.id) }
            pages++
            if (!response.has_more) return ids
            cursor = response.next_cursor ?: return null
        }
        return null
    }

    private suspend fun purge_ids_missing_from_server(
        start_ids: Set<String>,
        walked_ids: Set<String>,
        my_epoch: Int,
        started_at: Long,
        budget_ms: Long,
    ) {
        if (start_ids.isEmpty()) return
        val server_ids = collect_server_ids(started_at, budget_ms) ?: return
        if (epoch.get() != my_epoch) return
        val candidates = dao().unlabeled_ids().filter { it in start_ids }
        val missing = index_ids_missing_from_server(candidates, server_ids, walked_ids)
        if (missing.isEmpty() || epoch.get() != my_epoch) return
        remove_index_rows(missing)
    }

    private suspend fun collect_snoozed_ids(): HashSet<String> {
        val ids = HashSet<String>()
        var cursor: String? = null
        var pages = 0
        while (pages < max_snoozed_pages) {
            val response = mail_api.list_messages(
                limit = snoozed_page_size,
                cursor = cursor,
                item_type = "received",
                is_snoozed = true,
            )
            response.items.forEach { ids.add(it.id) }
            cursor = response.next_cursor
            pages++
            if (!response.has_more || cursor == null) return ids
        }
        throw IllegalStateException("snoozed listing exceeded the page budget")
    }

    private val window_absences: MutableMap<String, Int> by lazy { load_window_absences() }

    private fun load_window_absences(): MutableMap<String, Int> {
        val stored = runCatching { pause_prefs.getStringSet(KEY_WINDOW_ABSENCES, emptySet()) }
            .getOrNull()
            .orEmpty()
        val loaded = mutableMapOf<String, Int>()
        for (entry in stored) {
            val split = entry.lastIndexOf('|')
            if (split <= 0) continue
            val count = entry.substring(split + 1).toIntOrNull() ?: continue
            loaded[entry.substring(0, split)] = count
        }
        return loaded
    }

    private fun persist_window_absences() {
        val encoded = window_absences.entries
            .take(MAX_TRACKED_ABSENCES)
            .mapTo(HashSet()) { it.key + "|" + it.value }
        runCatching { pause_prefs.edit().putStringSet(KEY_WINDOW_ABSENCES, encoded).apply() }
    }

    fun last_inbox_sync_at(): Long =
        runCatching { pause_prefs.getLong(KEY_LAST_INBOX_SYNC, 0L) }.getOrDefault(0L)

    fun mark_inbox_synced() {
        runCatching { pause_prefs.edit().putLong(KEY_LAST_INBOX_SYNC, System.currentTimeMillis()).apply() }
    }

    fun expire_inbox_sync() {
        runCatching { pause_prefs.edit().remove(KEY_LAST_INBOX_SYNC).apply() }
    }

    private fun record_window_absences(ids: List<String>): List<String> {
        val confirmed = mutableListOf<String>()
        for (id in ids) {
            val count = (window_absences[id] ?: 0) + 1
            if (count >= WINDOW_ABSENCES_BEFORE_REMOVAL) {
                window_absences.remove(id)
                confirmed.add(id)
            } else {
                window_absences[id] = count
            }
        }
        if (ids.isNotEmpty()) persist_window_absences()
        return confirmed
    }

    private fun clear_window_absences(ids: Set<String>) {
        var changed = false
        for (id in ids) {
            if (window_absences.remove(id) != null) changed = true
        }
        if (changed) persist_window_absences()
    }

    suspend fun update_read(id: String, is_read: Boolean) = dao().update_read(id, is_read)

    suspend fun update_starred(id: String, is_starred: Boolean) = dao().update_starred(id, is_starred)

    suspend fun mark_trashed(ids: List<String>) = dao().mark_trashed(ids)

    suspend fun mark_archived(ids: List<String>) = dao().mark_archived(ids)

    suspend fun mark_unarchived(ids: List<String>) = dao().mark_unarchived(ids)

    suspend fun mark_spam(ids: List<String>) = dao().mark_spam(ids)

    suspend fun mark_unspam(ids: List<String>) = dao().mark_unspam(ids)

    suspend fun mark_restored(ids: List<String>) = dao().mark_restored(ids)

    suspend fun remove_items(ids: List<String>) {
        dao().remove_items(ids)
        ids.chunked(index_removal_chunk).forEach { runCatching { body_dao().delete_ids(it) } }
    }

    suspend fun add_tag_token(ids: List<String>, token: String) {
        if (ids.isEmpty() || token.isBlank()) return
        dao().add_tag_token(ids, token)
    }

    suspend fun remove_tag_token(ids: List<String>, token: String) {
        if (ids.isEmpty() || token.isBlank()) return
        dao().remove_tag_token(ids, token)
    }

    suspend fun add_label_token(ids: List<String>, token: String) {
        if (ids.isEmpty() || token.isBlank()) return
        dao().add_label_token(ids, token)
    }

    suspend fun remove_label_token(ids: List<String>, token: String) {
        if (ids.isEmpty() || token.isBlank()) return
        dao().remove_label_token(ids, token)
    }

    suspend fun clear() {
        build_job?.cancel()
        body_backfill_job?.cancel()
        mutex.withLock {
            epoch.incrementAndGet()
            dao().clear_all()
            runCatching { body_dao().clear_all() }
            body_failed_ids.clear()
            body_cursor = null
            _body_index_progress.value = null
            _body_index_complete.value = false
            forget_build_state()
            _index_ready.value = false
            _index_progress.value = null
        }
    }

    private data class IndexScope(
        val is_trashed: Boolean?,
        val is_archived: Boolean?,
        val is_spam: Boolean?,
        val item_type: String = "received",
        val archived_from_item: Boolean = false,
    )

    private val attachment_probe_batch = 50

    private val index_scopes = listOf(
        IndexScope(
            is_trashed = false,
            is_archived = false,
            is_spam = false,
            item_type = "all",
            archived_from_item = true,
        ),
        IndexScope(is_trashed = true, is_archived = null, is_spam = null),
        IndexScope(is_trashed = null, is_archived = true, is_spam = null),
        IndexScope(is_trashed = null, is_archived = null, is_spam = true),
    )

    internal var walk_clock: () -> Long = System::currentTimeMillis

    private suspend fun <T> retry_walk_request(may_retry: () -> Boolean, request: suspend () -> T): T {
        var attempt = 0
        var network_waits = 0
        while (true) {
            try {
                return request()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (!is_retryable_walk_error(error) || !may_retry()) throw error
                if (attempt < WALK_REQUEST_RETRY_DELAYS_MS.size) {
                    delay(WALK_REQUEST_RETRY_DELAYS_MS[attempt++])
                    if (!may_retry()) throw error
                } else if (is_network_walk_error(error) && network_waits < MAX_NETWORK_WAITS) {
                    network_waits++
                    if (!wait_for_network(may_retry)) throw error
                    attempt = 0
                } else {
                    throw error
                }
            }
        }
    }

    private suspend fun build_index_background() {
        val took_lock = mutex.withLock {
            if (is_building) false
            else { is_building = true; true }
        }
        if (!took_lock) return
        val my_epoch = epoch.get()
        suspend fun make_fills() = DeferredEnvelopeFills<IndexScope>(
            CoroutineScope(currentCoroutineContext()),
            { !_index_paused.value && epoch.get() == my_epoch },
        ) { repository.refill_missing_envelopes(it) }
        var fills = make_fills()
        var prefetch: PagePrefetch? = null
        var tail_job: Job? = null
        try {
            purge_bundle_poisoned()
            val existing_ids = dao().get_all_ids().toHashSet()
            val start_ids = HashSet(existing_ids)
            val walked_ids = HashSet<String>()
            val incremental = has_fresh_full_build() && existing_ids.isNotEmpty()
            val quiet = incremental || (has_completed_build() && existing_ids.isNotEmpty())
            val resume = if (quiet || existing_ids.isEmpty()) null else load_walk_resume(my_epoch)
            if (!quiet && resume == null) clear_walk_state_guarded(my_epoch)
            val poisoned_ids = load_poisoned_ids()
            val poisoned_before = poisoned_ids.size
            val poisoned_clock_reset = poisoned_ids.isEmpty()
            val added_ids = HashSet<String>()
            val page_size = 200
            val max_pages = 500
            val build_budget_ms = 10 * 60 * 1000L
            val started_at = walk_clock()
            var walk_complete = true
            var caught_up = true
            fun publish_walk_progress() {
                if (quiet || epoch.get() != my_epoch) return
                _index_progress.value = IndexProgress(
                    indexed = existing_ids.size,
                    total = 0,
                    started_at_ms = started_at,
                )
            }
            if (start_ids.isNotEmpty()) publish_walk_progress()
            fun release_unfilled(items: List<InboxItem>) {
                if (epoch.get() == my_epoch) items.forEach { poisoned_ids.remove(it.id) }
            }
            suspend fun persist_fills(ready: List<DeferredEnvelopeFills.Result<IndexScope>>) {
                for (fill in ready) {
                    if (_index_paused.value) {
                        release_unfilled(fill.items)
                        continue
                    }
                    release_unfilled(fill.items.filter { it.id in existing_ids })
                    val rows = fill.items.filter { it.id !in existing_ids }
                        .mapNotNull { fill.filled[it.id] }
                        .map { it.with_scope_flags(fill.key) }
                    if (rows.isEmpty()) continue
                    val persisted = cache_items(rows, my_epoch)
                    existing_ids.addAll(persisted)
                    added_ids.addAll(persisted)
                    if (epoch.get() == my_epoch) poisoned_ids.removeAll(persisted)
                }
            }
            suspend fun settle_fills(timeout_ms: Long): Boolean {
                val drained = fills.drain(timeout_ms)
                persist_fills(drained.ready)
                release_unfilled(drained.abandoned)
                fills.cancel()
                fills = make_fills()
                return drained.abandoned.isEmpty()
            }
            class ClassifiedPage(
                val scoped_items: List<MailItem>,
                val new_items: List<MailItem>,
                val known_ids: List<String>,
            )
            fun classify_page(response: MailItemsListResponse): ClassifiedPage {
                val scoped_items = response.items.filter { is_indexed_item_type(it.item_type) }
                response.items.mapTo(walked_ids) { it.id }
                val new_items = scoped_items.filter { it.id !in existing_ids && it.id !in poisoned_ids }
                val known_ids = scoped_items.map { it.id }.filter { it in existing_ids }
                return ClassifiedPage(scoped_items, new_items, known_ids)
            }
            suspend fun persist_page(response: MailItemsListResponse, classified: ClassifiedPage, scope: IndexScope) {
                val scoped_items = classified.scoped_items
                val new_items = classified.new_items
                val known_ids = classified.known_ids
                if (known_ids.isNotEmpty() && epoch.get() == my_epoch) {
                    val known_set = known_ids.toHashSet()
                    val known_items = scoped_items.filter { it.id in known_set }
                    refresh_known_flags(known_items)
                    when (scope.is_trashed) {
                        true -> dao().mark_trashed(known_ids)
                        false -> dao().mark_untrashed(known_ids)
                        else -> {}
                    }
                    if (scope.archived_from_item) {
                        val archived = known_items.filter { it.is_archived == true }.map { it.id }
                        val unarchived = known_items.filter { it.is_archived != true }.map { it.id }
                        if (archived.isNotEmpty()) dao().mark_archived(archived)
                        if (unarchived.isNotEmpty()) dao().mark_unarchived(unarchived)
                    } else {
                        when (scope.is_archived) {
                            true -> dao().mark_archived(known_ids)
                            false -> dao().mark_unarchived(known_ids)
                            else -> {}
                        }
                    }
                    when (scope.is_spam) {
                        true -> dao().mark_spam(known_ids)
                        false -> dao().mark_unspam(known_ids)
                        else -> {}
                    }
                }
                if (new_items.isNotEmpty()) {
                    val walk_page = repository.decrypt_items_for_index_walk(new_items)
                    val decrypted = walk_page.items.map { it.with_scope_flags(scope) }
                    val persisted = cache_items(decrypted, my_epoch)
                    existing_ids.addAll(persisted)
                    added_ids.addAll(persisted)
                    write_walk_bodies(walk_page.bodies, decrypted.filter { it.id in persisted }, my_epoch)
                    if (epoch.get() == my_epoch) {
                        decrypted.filter { is_index_poisoned(it) }.mapTo(poisoned_ids) { it.id }
                    }
                    decrypted.filter { it.is_envelope_missing }.let { missing ->
                        if (!fills.enqueue(scope, missing)) release_unfilled(missing)
                    }
                }
                publish_walk_progress()
            }
            for ((scope_index, scope) in index_scopes.withIndex()) {
                var cursor: String? = null
                var page = 0
                var scope_complete = false
                val saved_cursor = resume?.cursors?.get(scope_index)
                val finished_before = resume != null && scope_index in resume.done
                var head_catch_up = saved_cursor != null || finished_before
                var probing_saved = false
                var head_dirty_set = false
                suspend fun fetch_page(page_cursor: String?, page_index: Int, order: String? = null): MailItemsListResponse =
                    retry_walk_request({
                        epoch.get() == my_epoch && !_index_paused.value &&
                            walk_clock() - started_at <= build_budget_ms
                    }) {
                        mail_api.list_messages(
                            limit = page_size,
                            cursor = page_cursor,
                            item_type = scope.item_type,
                            is_trashed = scope.is_trashed,
                            is_archived = scope.is_archived,
                            is_spam = scope.is_spam,
                            order = order,
                            skip_total = if (page_index > 0 || order != null) true else null,
                        )
                    }
                var tail_enabled = scope_index == 0 && !quiet && !incremental && !finished_before
                val saved_tail_cursor = resume?.tail_cursors?.get(scope_index)
                var tail_frontier = resume?.tail_frontiers?.get(scope_index).orEmpty()
                val tail_seen = HashSet<String>()
                var tail_covered_all = false
                var tail_last_stamp = resume?.tail_stamps?.get(scope_index) ?: Long.MIN_VALUE
                var scope_complete_by_tail = false
                var resume_head_cursor: String? = null
                var head_frontier_stamp = resume?.head_stamps?.get(scope_index) ?: Long.MAX_VALUE
                var head_stamps_reliable = true
                var tail_resume: TailResume? = null
                var tail_pages: Channel<MailItemsListResponse>? = null
                fun stop_tail() {
                    tail_job?.cancel()
                    tail_job = null
                    tail_pages = null
                }
                fun abandon_tail() {
                    stop_tail()
                    tail_enabled = false
                    tail_covered_all = false
                    scope_complete_by_tail = false
                    tail_resume = null
                    tail_seen.clear()
                    tail_frontier = emptySet()
                }
                suspend fun process_tail_page(response: MailItemsListResponse): Boolean {
                    val stamps = response.items.map { parse_item_timestamp(it.message_ts ?: it.created_at ?: "") }
                        .filter { it > 0L }
                    val direction_unproven = response.items.size == 1 && response.has_more &&
                        tail_last_stamp == Long.MIN_VALUE
                    if (direction_unproven || !tail_page_in_order(stamps, response.items.size, tail_last_stamp)) {
                        drop_walk_tail(scope_index, my_epoch)
                        abandon_tail()
                        return false
                    }
                    val reached_head = !head_catch_up && !probing_saved && head_stamps_reliable && stamps.isNotEmpty() &&
                        head_frontier_stamp != Long.MAX_VALUE && stamps.last() > head_frontier_stamp
                    persist_page(response, classify_page(response), scope)
                    if (epoch.get() != my_epoch || _index_paused.value) {
                        stop_tail()
                        return false
                    }
                    response.items.mapTo(tail_seen) { it.id }
                    stamps.lastOrNull()?.let { tail_last_stamp = it }
                    val next = response.next_cursor
                    if (!response.has_more && response.items.isNotEmpty()) tail_covered_all = true
                    if (!reached_head && response.has_more && next != null && stamps.isNotEmpty()) {
                        val frontier_ids = response.items.mapTo(HashSet()) { it.id }
                        tail_resume = TailResume(next, frontier_ids, stamps.last())
                        if (!fills.unsettled()) save_walk_tail(scope_index, next, frontier_ids, stamps.last(), my_epoch)
                    }
                    return reached_head
                }
                suspend fun drain_tail() {
                    val channel = tail_pages ?: return
                    repeat(TAIL_PAGES_PER_TURN) {
                        if (epoch.get() != my_epoch || _index_paused.value) {
                            stop_tail()
                            return
                        }
                        val result = channel.tryReceive()
                        val response = result.getOrNull()
                        if (response == null) {
                            if (result.isClosed) {
                                stop_tail()
                            }
                            return
                        }
                        if (process_tail_page(response)) {
                            scope_complete_by_tail = true
                            stop_tail()
                            return
                        }
                        if (!tail_enabled) return
                    }
                }
                if (tail_enabled) {
                    val channel = Channel<MailItemsListResponse>(1)
                    tail_pages = channel
                    tail_job = CoroutineScope(currentCoroutineContext()).launch {
                        var tail_cursor = saved_tail_cursor
                        var tail_page = if (tail_cursor == null) 0 else 1
                        try {
                            while (true) {
                                if (epoch.get() != my_epoch || _index_paused.value ||
                                    walk_clock() - started_at > build_budget_ms
                                ) {
                                    break
                                }
                                val response = fetch_page(tail_cursor, tail_page, "asc")
                                channel.send(response)
                                val next = response.next_cursor
                                if (!response.has_more || response.items.isEmpty()) break
                                if (next == null) break
                                if (next == tail_cursor) break
                                tail_cursor = next
                                tail_page++
                            }
                            channel.close()
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Throwable) {
                            channel.close(error)
                        }
                    }
                }
                while (page < max_pages) {
                    if (walk_clock() - started_at > build_budget_ms) break
                    persist_fills(fills.take_ready())
                    drain_tail()
                    if (tail_enabled && !head_catch_up && !probing_saved && head_stamps_reliable &&
                        tail_last_stamp != Long.MIN_VALUE && head_frontier_stamp != Long.MAX_VALUE &&
                        tail_last_stamp > head_frontier_stamp
                    ) {
                        scope_complete_by_tail = true
                    }
                    if (tail_covered_all || scope_complete_by_tail) {
                        scope_complete_by_tail = true
                        break
                    }
                    prefetch?.let { stale ->
                        if (stale.cursor != cursor || stale.page != page) {
                            stale.response.cancel()
                            prefetch = null
                        }
                    }
                    val response = try {
                        val ready = prefetch
                        prefetch = null
                        if (ready != null) ready.response.await().getOrThrow() else fetch_page(cursor, page)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        if (!probing_saved || is_retryable_walk_error(error)) throw error
                        drop_walk_scope(scope_index, my_epoch)
                        abandon_tail()
                        resume_head_cursor = null
                        head_frontier_stamp = Long.MAX_VALUE
                        head_stamps_reliable = true
                        probing_saved = false
                        head_catch_up = false
                        cursor = null
                        page = 0
                        continue
                    }
                    if (probing_saved) {
                        probing_saved = false
                        if (response.items.isEmpty() && !response.has_more) {
                            drop_walk_scope(scope_index, my_epoch)
                            abandon_tail()
                            resume_head_cursor = null
                            head_frontier_stamp = Long.MAX_VALUE
                            head_stamps_reliable = true
                            head_catch_up = false
                            cursor = null
                            page = 0
                            continue
                        }
                    }
                    val classified = classify_page(response)
                    val new_items = classified.new_items
                    val known_ids = classified.known_ids
                    val upcoming_cursor = response.next_cursor
                    if (upcoming_cursor != null && response.has_more && page + 1 < max_pages &&
                        (new_items.isNotEmpty() || (!incremental && !head_catch_up)) &&
                        !_index_paused.value && walk_clock() - started_at <= build_budget_ms
                    ) {
                        val upcoming_page = page + 1
                        prefetch = PagePrefetch(
                            upcoming_cursor,
                            upcoming_page,
                            CoroutineScope(currentCoroutineContext()).async {
                                try {
                                    Result.success(fetch_page(upcoming_cursor, upcoming_page))
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (error: Throwable) {
                                    Result.failure(error)
                                }
                            },
                        )
                    }
                    persist_page(response, classified, scope)
                    if (!head_catch_up) {
                        val page_stamps = response.items.map { parse_item_timestamp(it.message_ts ?: it.created_at ?: "") }
                            .filter { it > 0L }
                        if (page_stamps.size == response.items.size && page_stamps.isNotEmpty() &&
                            page_stamps.zipWithNext().all { (newer, older) -> newer >= older } &&
                            page_stamps.first() <= head_frontier_stamp
                        ) {
                            head_frontier_stamp = page_stamps.last()
                        } else if (response.items.isNotEmpty()) {
                            head_stamps_reliable = false
                        }
                    }
                    if (tail_enabled && !head_catch_up &&
                        response.items.any { it.id in tail_seen || it.id in tail_frontier }
                    ) {
                        scope_complete_by_tail = true
                        break
                    }
                    if (head_catch_up && new_items.isNotEmpty() && !head_dirty_set) {
                        head_dirty_set = true
                        set_walk_head_dirty(scope_index, true, my_epoch)
                    }
                    if (!response.has_more) {
                        scope_complete = true
                        break
                    }
                    if (incremental && new_items.isEmpty()) break
                    if (head_catch_up && new_items.isEmpty() && known_ids.isNotEmpty()) {
                        head_catch_up = false
                        if (head_dirty_set) {
                            head_dirty_set = false
                            set_walk_head_dirty(scope_index, false, my_epoch)
                        }
                        if (finished_before) {
                            scope_complete = true
                            break
                        }
                        cursor = saved_cursor
                        probing_saved = true
                        page++
                        continue
                    }
                    val next_cursor = response.next_cursor
                    if (next_cursor == null) {
                        drop_walk_scope(scope_index, my_epoch)
                        resume_head_cursor = null
                        tail_resume = null
                        break
                    }
                    cursor = next_cursor
                    if (!head_catch_up && !quiet) resume_head_cursor = next_cursor
                    if (!head_catch_up && !quiet && !fills.unsettled()) {
                        save_walk_cursor(scope_index, next_cursor, head_frontier_stamp.takeIf { head_stamps_reliable && it != Long.MAX_VALUE }, my_epoch)
                    }
                    page++
                }
                prefetch?.response?.cancel()
                prefetch = null
                drain_tail()
                if (tail_enabled && (tail_covered_all || scope_complete_by_tail)) scope_complete = true
                stop_tail()
                val fills_clean = settle_fills(DEFERRED_FILL_DRAIN_MS)
                if (fills_clean && !scope_complete && !quiet && !_index_paused.value) {
                    resume_head_cursor?.let {
                        save_walk_cursor(scope_index, it, head_frontier_stamp.takeIf { head_stamps_reliable && it != Long.MAX_VALUE }, my_epoch)
                    }
                    tail_resume?.let { save_walk_tail(scope_index, it.cursor, it.frontier, it.stamp, my_epoch) }
                }
                if (scope_complete && !quiet && fills_clean) mark_walk_scope_done(scope_index, my_epoch)
                if (!scope_complete) walk_complete = false
                if (!scope_complete && !incremental) caught_up = false
            }
            if (epoch.get() == my_epoch && poisoned_ids.size != poisoned_before) {
                save_poisoned_ids(poisoned_ids, poisoned_clock_reset)
            }
            enrich_attachment_flags(my_epoch, if (incremental) added_ids else null)
            if (epoch.get() == my_epoch && walk_complete) {
                runCatching {
                    purge_ids_missing_from_server(start_ids, walked_ids, my_epoch, started_at, build_budget_ms)
                }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            }
            if (epoch.get() == my_epoch && walk_complete) {
                mutex.withLock {
                    if (epoch.get() == my_epoch) {
                        _index_ready.value = true
                        mark_full_build()
                        if (!quiet) clear_walk_state()
                    }
                }
            } else if (epoch.get() == my_epoch && incremental && caught_up) {
                _index_ready.value = true
            }
            if (epoch.get() == my_epoch && _index_ready.value) start_body_backfill()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("SearchIndexManager", "index build aborted", error)
            }
        } finally {
            prefetch?.response?.cancel()
            tail_job?.cancel()
            fills.cancel()
            withContext(NonCancellable) {
                mutex.withLock { is_building = false }
                _index_progress.value = null
                kotlinx.coroutines.withTimeoutOrNull(BODY_COMPLETE_CHECK_TIMEOUT_MS) { refresh_body_complete(my_epoch) }
            }
        }
    }

    private suspend fun write_walk_bodies(
        bodies: Map<String, MessageBodyIndexEntity>,
        items: List<InboxItem>,
        my_epoch: Int,
    ) {
        if (items.isEmpty() || bodies.isEmpty()) return
        if (_index_paused.value || epoch.get() != my_epoch) return
        try {
            mutex.withLock {
                if (epoch.get() == my_epoch && !_index_paused.value) {
                    val protected_tokens = org.astermail.android.folders.folder_lock_store.protected_tokens()
                    val rows = items
                        .filterNot { item ->
                            protected_tokens.isNotEmpty() &&
                                org.astermail.android.folders.inbox_item_folder_tokens(item)
                                    .any { it in protected_tokens }
                        }
                        .mapNotNull { bodies[it.id] }
                    if (rows.isNotEmpty()) {
                        body_dao().replace_all(rows)
                        body_failed_ids.removeAll(rows.mapTo(HashSet()) { it.message_id })
                    }
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        }
    }

    private fun is_indexed_item_type(item_type: String?): Boolean =
        item_type == null || item_type == "received"

    private fun InboxItem.with_scope_flags(scope: IndexScope): InboxItem = copy(
        is_trashed = scope.is_trashed ?: is_trashed,
        is_archived = if (scope.archived_from_item) is_archived else scope.is_archived ?: is_archived,
        is_spam = scope.is_spam ?: is_spam,
    )

    private companion object {
        const val BODY_BACKFILL_BATCH = 120
        const val BODY_BACKFILL_PARALLEL_THREADS = 2
        const val BODY_ARRIVAL_WINDOW = 25
        const val BODY_ARRIVAL_THREADS = 10
        const val BODY_FOLDER_QUERY_CHUNK = 500
        const val BODY_BACKFILL_FETCH_TIMEOUT_MS = 20_000L
        const val BODY_BACKFILL_NETWORK_RECHECK_MS = 30_000L
        const val KEY_INDEX_PAUSED = "index_paused"
        const val KEY_WINDOW_ABSENCES = "window_absences"
        const val KEY_LAST_INBOX_SYNC = "last_inbox_sync"
        const val KEY_LAST_FULL_BUILD = "last_full_build"
        const val KEY_INDEX_COMPLETE = "index_complete"
        const val KEY_POISONED_IDS = "poisoned_ids"
        const val KEY_POISONED_AT = "poisoned_at"
        const val FULL_BUILD_FRESH_MS = 6 * 60 * 60 * 1000L
        const val POISONED_TTL_MS = 24 * 60 * 60 * 1000L
        const val KEY_WALK_CURSOR_PREFIX = "walk_cursor_"
        const val KEY_WALK_DONE_PREFIX = "walk_done_"
        const val KEY_WALK_HEAD_DIRTY_PREFIX = "walk_head_dirty_"
        const val KEY_WALK_TAIL_CURSOR_PREFIX = "walk_tail_cursor_"
        const val KEY_WALK_TAIL_FRONTIER_PREFIX = "walk_tail_frontier_"
        const val KEY_WALK_TAIL_STAMP_PREFIX = "walk_tail_stamp_"
        const val KEY_WALK_HEAD_STAMP_PREFIX = "walk_head_stamp_"
        const val KEY_WALK_STATE_AT = "walk_state_at"
        const val KEY_WALK_OWNER = "walk_owner"
        const val WALK_STATE_TTL_MS = 24 * 60 * 60 * 1000L
        const val MAX_POISONED_IDS = 2000
        const val STARTUP_BUILD_DELAY_MS = 4000L
        val WALK_REQUEST_RETRY_DELAYS_MS = longArrayOf(1_000L, 3_000L, 9_000L)
        const val BODY_COMPLETE_CHECK_TIMEOUT_MS = 2_000L
        const val MAX_NETWORK_WAITS = 5
        const val TAIL_PAGES_PER_TURN = 2
        const val NETWORK_WAIT_SLICE_MS = 15_000L
        const val NETWORK_WAIT_MS = 300_000L
        const val DEFERRED_FILL_DRAIN_MS = 20_000L
        const val MAX_TRACKED_ABSENCES = 500
        const val WINDOW_ABSENCES_BEFORE_REMOVAL = 2
        const val SERVER_ID_PAGE_SIZE = 200
        const val MAX_SERVER_ID_PAGES = 500
    }

    data class AttachmentProbeResult(
        val found: Set<String>,
        val failed: List<String>,
    )

    suspend fun known_attachment_ids(): Set<String>? {
        return try {
            dao().ids_with_attachments().toSet()
        } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun probe_attachment_ids(ids: List<String>): AttachmentProbeResult {
        if (ids.isEmpty()) return AttachmentProbeResult(emptySet(), emptyList())
        val found = HashSet<String>()
        val failed = ArrayList<String>()
        for (batch in ids.chunked(attachment_probe_batch)) {
            repository.probe_messages_with_attachments(batch).fold(
                onSuccess = { found.addAll(it) },
                onFailure = { failed.addAll(batch) },
            )
        }
        if (found.isNotEmpty()) {
            runCatching { dao().mark_has_attachments(found.toList()) }
        }
        return AttachmentProbeResult(found, failed)
    }

    suspend fun resolve_attachment_ids(ids: List<String>): Set<String> {
        return probe_attachment_ids(ids).found
    }

    private suspend fun refresh_known_flags(items: List<MailItem>) {
        val read = items.filter { (pending_read(it.id) ?: it.is_read) == true }.map { it.id }
        val unread = items.filter { (pending_read(it.id) ?: it.is_read) == false }.map { it.id }
        val starred = items.filter { it.is_starred == true }.map { it.id }
        val unstarred = items.filter { it.is_starred == false }.map { it.id }
        val pinned = items.filter { it.is_pinned == true }.map { it.id }
        val unpinned = items.filter { it.is_pinned == false }.map { it.id }
        if (read.isNotEmpty()) dao().set_read(read, true)
        if (unread.isNotEmpty()) dao().set_read(unread, false)
        if (starred.isNotEmpty()) dao().set_starred(starred, true)
        if (unstarred.isNotEmpty()) dao().set_starred(unstarred, false)
        if (pinned.isNotEmpty()) dao().set_pinned(pinned, true)
        if (unpinned.isNotEmpty()) dao().set_pinned(unpinned, false)
    }

    private suspend fun enrich_attachment_flags(my_epoch: Int, only_ids: Set<String>?) {
        if (epoch.get() != my_epoch) return
        val candidates = dao().ids_without_attachments()
        val targets = if (only_ids == null) candidates else candidates.filter { it in only_ids }
        resolve_attachment_ids(targets)
    }

    suspend fun purge_folder_tokens(folder_tokens: Set<String>) {
        for (token in folder_tokens) {
            if (token.isBlank()) continue
            runCatching { dao().delete_by_folder_token(token) }
        }
    }

    private suspend fun cache_items(items: List<InboxItem>, my_epoch: Int): Set<String> {
        if (items.isEmpty()) return emptySet()
        val protected_tokens = org.astermail.android.folders.folder_lock_store.protected_tokens()
        val now_ms = System.currentTimeMillis()
        val indexable = items
            .filterNot { is_index_poisoned(it) }
            .filterNot { is_expired_mail(it.raw_item.expires_at, now_ms) }
            .filterNot { item ->
                protected_tokens.isNotEmpty() &&
                    org.astermail.android.folders.inbox_item_folder_tokens(item).any { it in protected_tokens }
            }
        if (indexable.isEmpty()) return emptySet()
        val entities = indexable.map { item ->
            DecryptedMailEntity(
                id = item.id,
                thread_token = item.thread_token,
                thread_message_count = item.thread_message_count,
                sender_name = item.sender_name,
                sender_email = item.sender_email,
                subject = item.subject,
                preview = item.preview,
                timestamp = item.timestamp,
                is_read = pending_read(item.id) ?: item.is_read,
                is_starred = item.is_starred,
                is_encrypted = item.is_encrypted,
                has_attachments = item.has_attachments,
                is_trashed = item.is_trashed,
                is_archived = item.is_archived,
                is_spam = item.is_spam,
                labels = item.labels.joinToString(","),
                indexed_at = System.currentTimeMillis(),
                category = item.category,
                received_on = item.received_on,
                display_sender_name = item.display_sender_name,
                display_sender_email = item.display_sender_email,
                to_addresses = item.to_addresses.joinToString(",").ifBlank { null },
                routing_token = item.routing_token,
                is_external = item.raw_item.is_external,
                system_origin = item.raw_item.system_origin,
                has_recipient_key = item.raw_item.has_recipient_key,
                is_pinned = item.raw_item.metadata?.is_pinned ?: false,
                tag_tokens = item.tag_tokens.joinToString(",").ifBlank { null },
                spf_result = item.raw_item.spf_result,
                dkim_result = item.raw_item.dkim_result,
                dmarc_result = item.raw_item.dmarc_result,
                sender_aligned = item.raw_item.sender_aligned,
                sender_verified = item.raw_item.sender_verified,
                sender_verified_domain = item.raw_item.sender_verified_domain,
                sender_verification = item.sender_verification,
                item_type = item.raw_item.item_type,
                expires_at = item.raw_item.expires_at,
            )
        }
        mutex.withLock {
            if (epoch.get() != my_epoch) return emptySet()
            dao().insert_all(entities)
            poison_purge_pending.set(true)
        }
        return indexable.map { it.id }.toSet()
    }
}

internal fun walk_owner_tag(account_id: String): String =
    java.security.MessageDigest.getInstance("SHA-256")
        .digest(account_id.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

private class TailResume(val cursor: String, val frontier: Set<String>, val stamp: Long)

private class PagePrefetch(
    val cursor: String?,
    val page: Int,
    val response: kotlinx.coroutines.Deferred<Result<MailItemsListResponse>>,
)

internal fun tail_page_in_order(stamps: List<Long>, item_count: Int, previous_stamp: Long): Boolean {
    if (item_count == 0) return true
    if (stamps.size != item_count) return false
    if (stamps.first() < previous_stamp) return false
    if (item_count == 1) return true
    if (stamps.zipWithNext().any { (older, newer) -> older > newer }) return false
    return stamps.first() < stamps.last()
}

internal fun is_network_walk_error(error: Throwable): Boolean =
    error is java.io.IOException || error is ApiError.NetworkError

internal fun is_retryable_walk_error(error: Throwable): Boolean =
    error is java.io.IOException ||
        error is ApiError.NetworkError ||
        error is ApiError.ServerError ||
        error is ApiError.RateLimited

internal fun is_index_poisoned(item: InboxItem): Boolean {
    if (item.is_undecryptable || item.is_envelope_missing || item.is_pgp_placeholder) return true
    return item.sender_email.isBlank() && item.subject.isBlank() && item.preview.isBlank()
}
