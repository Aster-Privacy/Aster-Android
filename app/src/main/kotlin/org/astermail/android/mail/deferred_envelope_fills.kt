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

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class DeferredEnvelopeFills<K>(
    scope: CoroutineScope,
    private val active: () -> Boolean,
    private val refill: suspend (List<InboxItem>) -> Map<String, InboxItem>,
) {
    class Result<K>(val key: K, val items: List<InboxItem>, val filled: Map<String, InboxItem>)

    class Drained<K>(val ready: List<Result<K>>, val abandoned: List<InboxItem>)

    private sealed interface Message<out K>

    private class Fill<K>(val key: K, val items: List<InboxItem>) : Message<K>

    private class Barrier(val reached: CompletableDeferred<Unit>) : Message<Nothing>

    private val queue = Channel<Message<K>>(Channel.UNLIMITED)
    private val results = ConcurrentLinkedQueue<Result<K>>()
    private val outstanding = ConcurrentHashMap.newKeySet<Fill<K>>()

    @Volatile
    private var closed = false

    private val worker: Job = scope.launch {
        for (message in queue) {
            when (message) {
                is Barrier -> message.reached.complete(Unit)
                is Fill -> {
                    if (!active()) continue
                    val filled = try {
                        refill(message.items)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        emptyMap()
                    }
                    if (closed) return@launch
                    results.add(Result(message.key, message.items, filled))
                    outstanding.remove(message)
                }
            }
        }
    }

    fun enqueue(key: K, items: List<InboxItem>): Boolean {
        if (items.isEmpty()) return true
        if (closed || outstanding.size >= MAX_OUTSTANDING_BATCHES) return false
        val fill = Fill(key, items)
        outstanding.add(fill)
        if (queue.trySend(fill).isSuccess) return true
        outstanding.remove(fill)
        return false
    }

    fun unsettled(): Boolean = outstanding.isNotEmpty() || results.isNotEmpty()

    fun take_ready(): List<Result<K>> {
        val ready = ArrayList<Result<K>>()
        while (true) ready.add(results.poll() ?: break)
        return ready
    }

    suspend fun drain(timeout_ms: Long): Drained<K> {
        if (!closed) {
            val barrier = Barrier(CompletableDeferred())
            if (queue.trySend(barrier).isSuccess &&
                withTimeoutOrNull(timeout_ms) { barrier.reached.await() } == null
            ) {
                shutdown()
                withTimeoutOrNull(SHUTDOWN_JOIN_MS) { worker.join() }
            }
        }
        val ready = take_ready()
        val abandoned = outstanding.flatMap { it.items }
        outstanding.clear()
        return Drained(ready, abandoned)
    }

    fun cancel() {
        shutdown()
    }

    private fun shutdown() {
        closed = true
        queue.close()
        worker.cancel()
    }

    private companion object {
        const val MAX_OUTSTANDING_BATCHES = 20
        const val SHUTDOWN_JOIN_MS = 2_000L
    }
}
