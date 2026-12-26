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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

const val THREAD_MESSAGE_DECRYPT_DEADLINE_MS = 12_000L
const val THREAD_PARTIAL_REPORT_MS = 600L

data class ThreadDecryptProgress<D>(
    val messages: List<D>,
    val pending: Int,
)

suspend fun <M, D> decrypt_thread_progressively(
    messages: List<M>,
    needs_refill: (M) -> Boolean,
    refill: suspend (List<M>) -> List<M>,
    decrypt: suspend (M) -> D,
    shows_early: (D) -> Boolean,
    on_partial: ((ThreadDecryptProgress<D>) -> Unit)? = null,
    decrypt_context: CoroutineContext = EmptyCoroutineContext,
    decrypt_deadline_ms: Long? = null,
    on_late: ((M) -> D)? = null,
): List<D> = coroutineScope {
    val settled = arrayOfNulls<Any>(messages.size)
    val done = BooleanArray(messages.size)
    val lock = Mutex()
    var remaining = messages.size

    var report: Job? = null

    suspend fun report_settled() {
        delay(THREAD_PARTIAL_REPORT_MS)
        lock.withLock {
            report = null
            val listener = on_partial ?: return@withLock
            if (remaining <= 0) return@withLock
            @Suppress("UNCHECKED_CAST")
            val shown = messages.indices
                .filter { done[it] }
                .map { settled[it] as D }
                .filter(shows_early)
            listener(ThreadDecryptProgress(shown, messages.size - shown.size))
        }
    }

    suspend fun settle(index: Int, value: D) {
        lock.withLock {
            settled[index] = value
            done[index] = true
            remaining--
            if (on_partial != null && remaining > 0 && report == null) {
                report = this@coroutineScope.launch { report_settled() }
            }
        }
    }

    suspend fun bounded(message: M): D {
        val deadline = decrypt_deadline_ms
        val late = on_late
        if (deadline == null || late == null) return withContext(decrypt_context) { decrypt(message) }
        val work = CoroutineScope(SupervisorJob() + decrypt_context).async { decrypt(message) }
        val value = withTimeoutOrNull(deadline) { work.await() }
        if (value != null || work.isCompleted) return value ?: work.await()
        work.cancel()
        return late(message)
    }

    val waiting = messages.indices.filter { needs_refill(messages[it]) }
    val waiting_set = waiting.toHashSet()
    val ready = messages.indices.filter { it !in waiting_set }.map { index ->
        async { settle(index, bounded(messages[index])) }
    }
    val late = async {
        if (waiting.isEmpty()) return@async
        val refilled = refill(waiting.map { messages[it] })
        waiting.mapIndexed { position, index ->
            val message = refilled.getOrNull(position) ?: messages[index]
            async { settle(index, bounded(message)) }
        }.awaitAll()
    }
    ready.awaitAll()
    late.await()
    report?.cancel()
    @Suppress("UNCHECKED_CAST")
    messages.indices.map { settled[it] as D }
}

internal fun show_partial_thread(
    shown: List<ThreadMessageDecrypted>,
    progress: ThreadDecryptProgress<ThreadMessageDecrypted>,
): ThreadDecryptProgress<ThreadMessageDecrypted>? {
    if (progress.messages.isEmpty() || progress.pending <= 0) return null
    val arrived = progress.messages.mapTo(HashSet()) { it.id }
    val kept = shown.filter { it.id !in arrived }
    val rows = kept.fold(retain_loaded_rows(shown, progress.messages)) { merged, row ->
        include_opened_message(merged, row)
    }
    return ThreadDecryptProgress(rows, (progress.pending - kept.size).coerceAtLeast(0))
}

internal fun late_thread_message(item: org.astermail.android.api.mail.ThreadMessageItem): ThreadMessageDecrypted =
    ThreadMessageDecrypted(
        id = item.id,
        sender_name = "",
        sender_email = "",
        to_label = "",
        timestamp = item.message_ts ?: item.created_at ?: "",
        body_text = "",
        body_html = null,
        is_encrypted = item.encrypted_envelope != null,
        is_read = item.is_read ?: true,
        raw_item = item,
        is_body_pending = true,
    )
