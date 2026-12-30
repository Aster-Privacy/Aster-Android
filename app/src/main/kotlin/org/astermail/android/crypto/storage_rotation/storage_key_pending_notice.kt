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

package org.astermail.android.crypto.storage_rotation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val SAVED_CHATS_NOTICE_STEP = "saved_chats_notice"
const val SAVED_ITEMS_NOTICE_STEP = "saved_items_notice"

private const val NOTICE_SINCE = "since"
private const val NOTICE_SHOWN = "shown"

private val DELAYED_NOTICE_REASONS = setOf(LEGACY_KEY_SWEEP_BLOCKED, LEGACY_KEY_HELD_STALE)

val STORAGE_KEY_PENDING_RETRY_DELAYS_SECS = longArrayOf(60, 300, 900, 1800)

fun is_storage_key_pending(outcome: StorageVaultOutcome): Boolean =
    outcome is StorageVaultOutcome.Skipped && outcome.reason == VAULT_CAS_UNSUPPORTED

object StorageKeyPendingNotice {
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending.asStateFlow()
    private var announced = false
    private val _saved_chats_pending = MutableStateFlow(false)
    val saved_chats_pending: StateFlow<Boolean> = _saved_chats_pending.asStateFlow()
    private val saved_chats_announced = HashSet<String>()
    private val _saved_items_pending = MutableStateFlow(false)
    val saved_items_pending: StateFlow<Boolean> = _saved_items_pending.asStateFlow()
    private val saved_items_announced = HashSet<String>()
    private var record_saved_chats_shown: (() -> Unit)? = null
    private var record_saved_items_shown: (() -> Unit)? = null

    fun observe(outcome: StorageVaultOutcome) {
        synchronized(this) {
            if (is_storage_key_pending(outcome)) {
                if (!announced) _pending.value = true
                announced = true
            } else if (outcome !is StorageVaultOutcome.Skipped) {
                announced = false
                _pending.value = false
            }
        }
    }

    fun observe_sweep(
        result: ResealRunResult,
        user_id: String = "",
        key_set: String = "",
        shown: ProgressStore? = null,
        items_shown: ProgressStore? = null,
        now_ms: Long = System.currentTimeMillis(),
    ) {
        synchronized(this) {
            if (result.reason == LEGACY_KEY_ROWS_UNREADABLE || result.reason in DELAYED_NOTICE_REASONS) {
                observe_saved_items(result.reason in DELAYED_NOTICE_REASONS, user_id, key_set, items_shown, now_ms)
            } else if (result.status == ResealRunStatus.DONE && result.reason != LEGACY_KEY_ROWS_UNSETTLED) {
                saved_items_announced.remove(user_id)
                _saved_items_pending.value = false
            }
            if (result.reason == LEGACY_KEY_ROWS_UNSETTLED) {
                val seen = runCatching { shown?.load()?.key_id }.getOrNull() == key_set
                if (saved_chats_announced.add(user_id) && !seen) {
                    record_saved_chats_shown = { runCatching { shown?.save(ResealProgress(key_set)) } }
                    _saved_chats_pending.value = true
                }
            } else if (result.status == ResealRunStatus.DONE) {
                saved_chats_announced.remove(user_id)
                _saved_chats_pending.value = false
            }
        }
    }

    private fun observe_saved_items(
        delayed: Boolean,
        user_id: String,
        key_set: String,
        store: ProgressStore?,
        now: Long,
    ) {
        val saved = runCatching { store?.load() }.getOrNull()?.takeIf { it.key_id == key_set }
        if (saved != null && NOTICE_SHOWN in saved.steps) return
        val since = saved?.steps?.get(NOTICE_SINCE)?.cursor?.toLongOrNull()?.coerceAtMost(now) ?: now
        val steps = mutableMapOf(NOTICE_SINCE to StepProgress(cursor = since.toString()))
        val due = !delayed || now - since >= BLOCKED_SWEEP_RETRY_MS
        if (due && saved_items_announced.add(user_id)) {
            val shown_steps = steps + (NOTICE_SHOWN to StepProgress())
            record_saved_items_shown = {
                runCatching { store?.save(ResealProgress(key_set, steps = shown_steps.toMutableMap())) }
            }
            _saved_items_pending.value = true
        }
        runCatching { store?.save(ResealProgress(key_set, steps = steps)) }
    }

    fun consume_saved_items() {
        synchronized(this) {
            record_saved_items_shown?.invoke()
            record_saved_items_shown = null
        }
        _saved_items_pending.value = false
    }

    fun consume_saved_chats() {
        synchronized(this) {
            record_saved_chats_shown?.invoke()
            record_saved_chats_shown = null
        }
        _saved_chats_pending.value = false
    }

    fun consume() {
        _pending.value = false
    }

    fun reset() {
        synchronized(this) {
            announced = false
            _pending.value = false
            saved_chats_announced.clear()
            _saved_chats_pending.value = false
            saved_items_announced.clear()
            _saved_items_pending.value = false
            record_saved_chats_shown = null
            record_saved_items_shown = null
        }
    }
}
