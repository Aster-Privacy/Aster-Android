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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.astermail.android.auth.STORAGE_REKEY_PENDING

val DEFAULT_RESEAL_STEPS: List<ResealStep> by lazy {
    listOf(
        ratchet_states_step,
        aliases_step,
        domain_addresses_step,
        deleted_aliases_step,
        ghost_aliases_step,
        alias_directories_step,
        deleted_alias_directories_step,
        alias_items_step,
        contacts_step,
        contact_groups_step,
        contact_field_definitions_step,
        contact_extras_step,
        blocked_senders_step,
        allowed_senders_step,
        recent_recipients_step,
        profile_notes_step,
        external_accounts_step,
        signatures_step,
        templates_step,
        sync_sources_step,
        mail_metadata_step,
        escrow_step,
    )
}

enum class ResealRunStatus { NOT_NEEDED, DONE, INTERRUPTED, DEFERRED, SUPERSEDED, FAILED }

data class ResealRunResult(
    val status: ResealRunStatus,
    val counts: StepCounts,
    val reason: String? = null,
    val incomplete: List<String> = emptyList(),
    val retry_after_secs: Long? = null,
    val full_pass: Boolean = false,
    val blocked_total: Int = 0,
    val held_stale: Int = 0,
    val unsettled_ratchet: Int = 0,
    val openable_ratchet: Int = 0,
)

const val LEGACY_KEY_SWEEP_STEP = "legacy_key_sweep"
const val LEGACY_KEY_HELD_STALE = "held_stale"
const val LEGACY_KEY_ROWS_UNSETTLED = "legacy_key_rows_unsettled"
const val LEGACY_KEY_ROWS_UNREADABLE = "legacy_key_rows_unreadable"
const val BLOCKED_SWEEP_RETRY_MS = 24L * 60 * 60 * 1000
const val LEGACY_KEY_SWEEP_BLOCKED = "legacy_key_sweep_blocked"
const val HELD_MOVES_ID = "held_moves"
const val HELD_MOVES_UNAVAILABLE = "held_moves_unavailable"
const val HELD_MOVE_UNMATCHED = "held_move_unmatched"
const val PUBLIC_CONSTANT_SWEEP_STEP = "public_constant_sweep"
const val PUBLIC_CONSTANT_VERIFY_STEP = "public_constant_verify"
const val PUBLIC_CONSTANT_VERIFY_BLOCKED = "public_constant_verify_blocked"
const val PUBLIC_CONSTANT_RETIRE_REFUSED = "public_constant_retire_refused"
const val PUBLIC_CONSTANT_PASS_SEQ = "public_constant_pass_seq"

val KEY_KEPT_RECHECK_REASONS = setOf(
    LEGACY_KEY_ROWS_UNSETTLED,
    LEGACY_KEY_ROWS_UNREADABLE,
    LEGACY_KEY_SWEEP_BLOCKED,
    LEGACY_KEY_HELD_STALE,
)

val INCOMPLETE_SWEEP_STATUSES = setOf(
    ResealRunStatus.INTERRUPTED,
    ResealRunStatus.DEFERRED,
    ResealRunStatus.FAILED,
)

const val LEGACY_KEY_RETIRE_PENDING = "legacy_key_retire_pending"

fun needs_storage_reseal(view: VaultKeyView?): Boolean =
    view != null && view.data_kek_random && view.storage_rekey_state == STORAGE_REKEY_PENDING

suspend fun run_legacy_key_sweep(
    view: VaultKeyView,
    api: ResealApi,
    store: ProgressStore,
    legacy_keys: List<ByteArray>,
    retire: () -> Boolean,
    still_current: (suspend () -> Boolean)? = null,
    sleep: suspend (Long) -> Unit = { delay(it) },
    is_cancelled: () -> Boolean = { false },
    steps: List<ResealStep> = DEFAULT_RESEAL_STEPS,
    gate: (suspend () -> RekeyGateDecision)? = null,
    refused_old_keys: List<ByteArray> = emptyList(),
    constant_materials: () -> List<String?> = { emptyList() },
    extra_old_keys: List<ByteArray> = emptyList(),
    held_old_keys: List<ByteArray> = emptyList(),
    held_moves: ProgressStore,
    owner_id: String? = null,
    settled_sweep: ProgressStore? = null,
    blocked_sweep: ProgressStore? = null,
    key_in_use: Boolean = true,
    set_aside: suspend (List<ByteArray>) -> Boolean = { false },
    now_ms: () -> Long = System::currentTimeMillis,
): ResealRunResult {
    if (legacy_keys.isEmpty()) return ResealRunResult(ResealRunStatus.NOT_NEEDED, StepCounts())
    val sweep_id = legacy_sweep_id(view, legacy_keys + extra_old_keys)
    if (runCatching { settled_sweep?.load()?.key_id }.getOrNull() == sweep_id) {
        return ResealRunResult(ResealRunStatus.NOT_NEEDED, StepCounts())
    }
    val now = now_ms()
    val blocked = load_blocked_sweep(blocked_sweep, now)
    if (blocked != null && blocked.sweep_id == sweep_id && now - blocked.last_try < BLOCKED_SWEEP_RETRY_MS) {
        return ResealRunResult(ResealRunStatus.NOT_NEEDED, StepCounts(), blocked.reason)
    }
    val result = run_storage_reseal(
        view = view,
        api = api,
        store = store,
        finish = { StorageRekeyFinish.DONE },
        still_current = still_current,
        sleep = sleep,
        is_cancelled = is_cancelled,
        steps = steps,
        extra_old_keys = legacy_keys + extra_old_keys,
        gate = gate,
        sweep = true,
        refused_old_keys = refused_old_keys,
        constant_materials = constant_materials,
        held_old_keys = held_old_keys,
        tally = true,
        swept_old_keys = legacy_keys,
        blocking = ::sweep_blocked_rows,
        held_moves = held_moves,
        owner_id = owner_id,
    )
    if (result.status != ResealRunStatus.DONE) return result
    if (result.held_stale > 0) return result.copy(status = ResealRunStatus.INTERRUPTED, reason = LEGACY_KEY_HELD_STALE)
    if (result.blocked_total > 0) {
        if (!only_unreadable_rows(result)) {
            return result.copy(status = ResealRunStatus.INTERRUPTED, reason = LEGACY_KEY_SWEEP_BLOCKED)
        }
        val reason = if (result.unsettled_ratchet > 0) LEGACY_KEY_ROWS_UNSETTLED else LEGACY_KEY_ROWS_UNREADABLE
        save_blocked_sweep(blocked_sweep, BlockedSweep(sweep_id, now, reason))
        return result.copy(reason = reason)
    }
    if (result.unsettled_ratchet > 0) {
        if (!key_in_use && result.openable_ratchet == 0) {
            settled_sweep?.save(ResealProgress(sweep_id, blocked = result.unsettled_ratchet))
            blocked_sweep?.clear()
            return result.copy(reason = LEGACY_KEY_ROWS_UNSETTLED)
        }
        save_blocked_sweep(blocked_sweep, BlockedSweep(sweep_id, now, LEGACY_KEY_ROWS_UNSETTLED))
        return result.copy(reason = LEGACY_KEY_ROWS_UNSETTLED)
    }
    if (key_in_use && !runCatching { set_aside(legacy_keys) }.getOrDefault(false)) {
        return ResealRunResult(ResealRunStatus.INTERRUPTED, result.counts, LEGACY_KEY_RETIRE_PENDING)
    }
    if (runCatching { retire() }.getOrDefault(false)) {
        settled_sweep?.save(ResealProgress(sweep_id))
        blocked_sweep?.clear()
        return result
    }
    return ResealRunResult(ResealRunStatus.INTERRUPTED, result.counts, LEGACY_KEY_RETIRE_PENDING)
}

private fun only_unreadable_rows(result: ResealRunResult): Boolean =
    result.full_pass && result.blocked_total == result.counts.unreadable - result.counts.unreadable_ratchet

private class BlockedSweep(val sweep_id: String, val last_try: Long, val reason: String)

private const val BLOCKED_SWEEP_LAST_TRY = "last_try"
private const val BLOCKED_SWEEP_UNREADABLE = "unreadable"

private fun load_blocked_sweep(store: ProgressStore?, now: Long): BlockedSweep? {
    val saved = runCatching { store?.load() }.getOrNull() ?: return null
    val last_try = saved.steps[BLOCKED_SWEEP_LAST_TRY]?.cursor?.toLongOrNull() ?: return null
    val reason = if (BLOCKED_SWEEP_UNREADABLE in saved.steps) LEGACY_KEY_ROWS_UNREADABLE else LEGACY_KEY_ROWS_UNSETTLED
    return BlockedSweep(saved.key_id, minOf(last_try, now), reason)
}

private fun save_blocked_sweep(store: ProgressStore?, blocked: BlockedSweep) {
    val steps = mutableMapOf(BLOCKED_SWEEP_LAST_TRY to StepProgress(cursor = blocked.last_try.toString()))
    if (blocked.reason == LEGACY_KEY_ROWS_UNREADABLE) steps[BLOCKED_SWEEP_UNREADABLE] = StepProgress()
    store?.save(ResealProgress(blocked.sweep_id, steps = steps))
}

suspend fun run_storage_reseal(
    view: VaultKeyView,
    api: ResealApi,
    store: ProgressStore,
    finish: suspend (String) -> StorageRekeyFinish,
    still_current: (suspend () -> Boolean)? = null,
    sleep: suspend (Long) -> Unit = { delay(it) },
    is_cancelled: () -> Boolean = { false },
    steps: List<ResealStep> = DEFAULT_RESEAL_STEPS,
    extra_old_keys: List<ByteArray> = emptyList(),
    gate: (suspend () -> RekeyGateDecision)? = null,
    sweep: Boolean = false,
    refused_old_keys: List<ByteArray> = emptyList(),
    include_constants: Boolean = false,
    constant_materials: () -> List<String?> = { emptyList() },
    tally: Boolean = false,
    poisoned: Boolean = false,
    pass_seq: Long? = null,
    escrow_holds: EscrowHoldTracker? = null,
    held_old_keys: List<ByteArray> = emptyList(),
    swept_old_keys: List<ByteArray> = emptyList(),
    blocking: (StepCounts) -> Int = ::blocked_rows,
    held_moves: ProgressStore? = null,
    owner_id: String? = null,
): ResealRunResult {
    val counts = StepCounts()
    val data_kek = view.data_kek
    val wanted = if (sweep) view.data_kek_random else needs_storage_reseal(view)
    if (!wanted || data_kek.isNullOrEmpty()) {
        return ResealRunResult(ResealRunStatus.NOT_NEEDED, counts)
    }
    if (gate != null) {
        val decision = runCatching { gate() }.getOrElse {
            RekeyGateDecision.Wait("status_unavailable", REKEY_RATE_LIMIT_WAIT_SECS)
        }
        if (decision is RekeyGateDecision.Wait) {
            return ResealRunResult(ResealRunStatus.DEFERRED, counts, decision.reason, retry_after_secs = decision.retry_after_secs)
        }
    }
    val keys = runCatching {
        build_reseal_keys(
            view,
            extra_old_keys,
            refused_old_keys,
            include_constants,
            constant_materials(),
            held_old_keys,
        )
    }.getOrNull()
        ?: return ResealRunResult(ResealRunStatus.FAILED, counts, "keys_unavailable")
    var tally_progress: ResealProgress? = null
    var prior_blocked = 0
    try {
        val stored = runCatching { store.load() }.getOrNull()
        val same_seq = pass_seq == null || stored?.steps?.get(PUBLIC_CONSTANT_PASS_SEQ)?.cursor == pass_seq.toString()
        val resumed = stored != null && stored.key_id == keys.key_id && same_seq && !(pass_seq != null && poisoned)
        val progress = if (resumed) stored!! else ResealProgress(keys.key_id)
        if (pass_seq != null) progress.steps[PUBLIC_CONSTANT_PASS_SEQ] = StepProgress(cursor = pass_seq.toString())
        if (tally) {
            prior_blocked = saturating_add(if (resumed) progress.blocked.coerceAtLeast(0) else 0, if (poisoned) 1 else 0)
            tally_progress = progress
        }
        var held_unavailable = false
        val held_list = held_moves?.let { held_store ->
            runCatching { held_store.load_checked()?.hash_moves ?: mutableListOf() }.getOrElse {
                held_unavailable = true
                mutableListOf()
            }
        }
        if (held_unavailable) return ResealRunResult(ResealRunStatus.INTERRUPTED, counts, HELD_MOVES_UNAVAILABLE)
        val ctx = ResealContext(
            keys = keys,
            api = api,
            progress = progress,
            persist = {
                if (tally) progress.blocked = saturating_add(prior_blocked, blocking(counts))
                store.save(progress)
                if (held_moves != null && held_list != null && !held_unavailable) save_held_moves(held_moves, held_list)
            },
            sleep = sleep,
            is_cancelled = is_cancelled,
            still_current = still_current,
            counts = counts,
            escrow_holds = escrow_holds?.also { it.open(keys.key_id) },
            swept_old_keys = swept_old_keys,
            held_moves = held_list,
            owner_id = owner_id,
        )
        val incomplete_steps = ArrayList<String>()
        val carried = held_list?.toList().orEmpty()
        ctx.persist()
        for (step in steps) {
            if (ctx.is_cancelled()) {
                return ResealRunResult(ResealRunStatus.INTERRUPTED, counts, "cancelled")
            }
            when (step.run(ctx)) {
                StepResult.DONE -> Unit
                StepResult.INCOMPLETE -> incomplete_steps.add(step.name)
                StepResult.INTERRUPTED -> return ResealRunResult(ResealRunStatus.INTERRUPTED, counts, step.name)
            }
        }
        val unmatched = retry_held_moves(ctx, carried)
        if (progress.hash_moves.isNotEmpty()) {
            return ResealRunResult(ResealRunStatus.INTERRUPTED, counts, "hash_moves")
        }
        if (incomplete_steps.isNotEmpty()) {
            return ResealRunResult(ResealRunStatus.INTERRUPTED, counts, "incomplete", incomplete_steps)
        }
        if (unmatched > 0) {
            return ResealRunResult(ResealRunStatus.INTERRUPTED, counts, HELD_MOVE_UNMATCHED)
        }
        val finished = finish(data_kek)
        if (finished == StorageRekeyFinish.FAILED) {
            return ResealRunResult(ResealRunStatus.FAILED, counts, "finish")
        }
        tally_progress = null
        val held_stale = progress.held_stale
        val unsettled_ratchet = progress.steps[RATCHET_STATES_STEP]?.unsettled_rows ?: 0
        val openable_ratchet = progress.steps[RATCHET_STATES_STEP]?.openable_rows ?: 0
        store.clear()
        val status = if (finished == StorageRekeyFinish.SUPERSEDED) ResealRunStatus.SUPERSEDED else ResealRunStatus.DONE
        return ResealRunResult(
            status,
            counts,
            full_pass = !resumed || pass_seq != null,
            blocked_total = saturating_add(prior_blocked, blocking(counts)),
            held_stale = held_stale,
            unsettled_ratchet = unsettled_ratchet,
            openable_ratchet = openable_ratchet,
        )
    } catch (deferred: ResealDeferred) {
        return ResealRunResult(ResealRunStatus.DEFERRED, counts, deferred.reason, retry_after_secs = deferred.retry_after_secs)
    } catch (interrupted: ResealInterrupted) {
        return ResealRunResult(ResealRunStatus.INTERRUPTED, counts, interrupted.message)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (caught: Throwable) {
        return ResealRunResult(ResealRunStatus.FAILED, counts, caught::class.simpleName ?: "error")
    } finally {
        tally_progress?.let { progress ->
            progress.blocked = saturating_add(prior_blocked, blocking(counts))
            runCatching { store.save(progress) }
        }
        keys.dispose()
    }
}

fun blocked_rows(counts: StepCounts): Int =
    saturating_add(saturating_add(counts.unreadable, counts.skipped), saturating_add(counts.conflicts, counts.rejected))

private fun save_held_moves(store: ProgressStore, moves: List<HashMove>) {
    if (moves.isEmpty()) store.clear() else store.save(ResealProgress(HELD_MOVES_ID, hash_moves = moves.toMutableList()))
}

fun sweep_blocked_rows(counts: StepCounts): Int =
    saturating_add(
        counts.unreadable - counts.unreadable_ratchet,
        saturating_add(counts.skipped, saturating_add(counts.conflicts, counts.rejected - counts.rejected_ratchet)),
    )

internal fun saturating_add(a: Int, b: Int): Int {
    val sum = a.toLong() + b.toLong()
    return if (sum > Int.MAX_VALUE) Int.MAX_VALUE else sum.toInt()
}

suspend fun run_public_constant_verify(
    view: VaultKeyView,
    api: ResealApi,
    store: ProgressStore,
    use_pending: () -> Boolean,
    use_seq: () -> Long,
    clear_use: (Long) -> Unit,
    retire: () -> Boolean,
    still_current: (suspend () -> Boolean)? = null,
    sleep: suspend (Long) -> Unit = { delay(it) },
    is_cancelled: () -> Boolean = { false },
    identity_materials: () -> List<String?> = { emptyList() },
    steps: List<ResealStep> = DEFAULT_RESEAL_STEPS + PublicConstantProbeStep(identity_materials),
    gate: (suspend () -> RekeyGateDecision)? = null,
    refused_old_keys: List<ByteArray> = emptyList(),
    escrow_holds: EscrowHoldTracker? = null,
    extra_old_keys: List<ByteArray> = emptyList(),
    held_old_keys: List<ByteArray> = emptyList(),
    owner_id: String? = null,
): ResealRunResult {
    val seen_seq = use_seq()
    val poisoned = use_pending()
    val result = run_storage_reseal(
        view = view,
        api = api,
        store = store,
        finish = { StorageRekeyFinish.DONE },
        still_current = still_current,
        sleep = sleep,
        is_cancelled = is_cancelled,
        steps = steps,
        gate = gate,
        sweep = true,
        refused_old_keys = refused_old_keys,
        include_constants = true,
        constant_materials = identity_materials,
        tally = true,
        poisoned = poisoned,
        pass_seq = seen_seq,
        escrow_holds = escrow_holds,
        extra_old_keys = extra_old_keys,
        held_old_keys = held_old_keys,
        owner_id = owner_id,
    )
    if (result.status != ResealRunStatus.DONE) return result
    escrow_holds?.finish_pass()
    clear_use(seen_seq)
    if (!result.full_pass || result.blocked_total > 0 || use_seq() != seen_seq || use_pending()) {
        return result.copy(reason = PUBLIC_CONSTANT_VERIFY_BLOCKED)
    }
    if (!runCatching(retire).getOrDefault(false)) {
        return result.copy(status = ResealRunStatus.INTERRUPTED, reason = PUBLIC_CONSTANT_RETIRE_REFUSED)
    }
    escrow_holds?.clear()
    return result
}
