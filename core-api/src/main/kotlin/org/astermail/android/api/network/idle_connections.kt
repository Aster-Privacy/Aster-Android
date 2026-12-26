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

package org.astermail.android.api.network

import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.WebSocket

const val STALE_CONNECTION_BACKGROUND_MS = 30_000L
const val STALE_CONNECTION_RESET_WAIT_MS = 250L

object idle_connections {

    private val pools = CopyOnWriteArrayList<WeakReference<ConnectionPool>>()
    private val sockets = CopyOnWriteArrayList<WeakReference<WebSocket>>()
    private val backgrounded_at_ms = AtomicLong(0L)

    @Volatile
    private var pending_reset: CountDownLatch? = null

    val await_reset = Interceptor { chain ->
        pending_reset?.let { latch ->
            try {
                latch.await(STALE_CONNECTION_RESET_WAIT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        chain.proceed(chain.request())
    }

    fun track(pool: ConnectionPool): ConnectionPool {
        pools.removeIf { it.get() == null }
        pools.add(WeakReference(pool))
        return pool
    }

    fun track_socket(socket: WebSocket): WebSocket {
        sockets.removeIf { it.get() == null }
        sockets.add(WeakReference(socket))
        return socket
    }

    fun release_socket(socket: WebSocket?) {
        sockets.removeIf { it.get() == null || it.get() === socket }
    }

    fun drop_all() {
        pools.forEach { ref -> ref.get()?.let { runCatching { it.evictAll() } } }
        pools.removeIf { it.get() == null }
        val dropped = ArrayList<WeakReference<WebSocket>>()
        sockets.removeIf { dropped.add(it) }
        dropped.forEach { ref -> ref.get()?.let { runCatching { it.cancel() } } }
    }

    fun note_background(now_elapsed_ms: Long) {
        backgrounded_at_ms.set(now_elapsed_ms)
    }

    fun note_foreground(now_elapsed_ms: Long): Boolean {
        val since = backgrounded_at_ms.getAndSet(0L)
        if (!stale_after_background(since, now_elapsed_ms)) return false
        drop_all()
        return true
    }

    fun note_foreground_async(now_elapsed_ms: Long, executor: Executor): Boolean {
        val since = backgrounded_at_ms.getAndSet(0L)
        if (!stale_after_background(since, now_elapsed_ms)) return false
        val latch = CountDownLatch(1)
        pending_reset = latch
        val finish = {
            latch.countDown()
            if (pending_reset === latch) pending_reset = null
        }
        val submitted = runCatching {
            executor.execute {
                try {
                    drop_all()
                } finally {
                    finish()
                }
            }
        }.isSuccess
        if (!submitted) finish()
        return true
    }
}

fun stale_after_background(backgrounded_at_ms: Long, now_elapsed_ms: Long): Boolean =
    backgrounded_at_ms > 0L && now_elapsed_ms - backgrounded_at_ms >= STALE_CONNECTION_BACKGROUND_MS
