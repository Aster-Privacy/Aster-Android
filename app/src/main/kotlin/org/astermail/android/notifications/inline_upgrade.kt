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

package org.astermail.android.notifications

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal const val INLINE_UPGRADE_RESERVE_MS = 10_000L
internal val INLINE_UPGRADE_PAUSES_MS = listOf(1_500L, 3_000L, 5_000L, 8_000L, 12_000L, 20_000L)

internal data class UpgradeTarget(val item_id: String?, val account_tag: String)

internal class UpgradeTargets {
    private val pending = LinkedHashMap<String, UpgradeTarget>()

    fun add(target: UpgradeTarget) = synchronized(pending) {
        pending[key_of(target)] = target
    }

    fun take_all(): List<UpgradeTarget> = synchronized(pending) {
        val all = pending.values.toList()
        pending.clear()
        all
    }

    private fun key_of(target: UpgradeTarget): String = "${target.account_tag}:${target.item_id.orEmpty()}"
}

internal fun inline_upgrade_budget_ms(fetch_timeout_ms: Long, elapsed_ms: Long): Long =
    (fetch_timeout_ms - elapsed_ms - INLINE_UPGRADE_RESERVE_MS).coerceAtLeast(0L)

internal suspend fun drive_inline_upgrades(
    targets: List<UpgradeTarget>,
    attempt: suspend (UpgradeTarget) -> Boolean,
    on_finished: (UpgradeTarget) -> Unit,
    budget_ms: Long,
    clock: () -> Long,
    pause: suspend (Long) -> Unit,
    pauses_ms: List<Long> = INLINE_UPGRADE_PAUSES_MS,
): List<UpgradeTarget> {
    val pending = targets.distinct().toMutableList()
    val started = clock()
    for (wait in pauses_ms) {
        if (pending.isEmpty()) break
        val remaining = budget_ms - (clock() - started)
        if (remaining <= wait) break
        pause(wait)
        val iterator = pending.iterator()
        while (iterator.hasNext()) {
            val target = iterator.next()
            val left = budget_ms - (clock() - started)
            if (left <= 0L) break
            val finished = try {
                withTimeoutOrNull(left) { attempt(target) } == true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            }
            if (finished) {
                iterator.remove()
                runCatching { on_finished(target) }
            }
        }
    }
    return pending
}
