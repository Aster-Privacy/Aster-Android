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

package org.astermail.android.auth

import kotlinx.coroutines.CancellationException
import org.astermail.android.api.ApiError
import org.astermail.android.api.recovery.ArchivedKeySetRewrap
import org.astermail.android.api.recovery.InactiveKeySetCodeUnlock
import org.astermail.android.api.recovery.ListInactiveKeySetsResponse
import org.astermail.android.api.recovery.RecoveryShareData

const val ARCHIVED_KEY_SETS_PENDING_CODE = "archived_key_sets_pending"
const val MAX_ARCHIVED_KEY_SET_MOVES = 32
const val MAX_CODES_PER_ARCHIVED_UNLOCK = 16

data class ArchivedKeySetMove(
    val archived_key_set_rewraps: List<ArchivedKeySetRewrap> = emptyList(),
    val archived_key_sets_kept: List<String> = emptyList(),
)

class ArchivedKeySetsRateLimitedException : Exception("archived key sets rate limited")

class ArchivedKeySetsUnreachableException(val count: Int) : Exception("archived key sets unreachable")

class ArchivedKeySetsListUnavailableException : Exception("archived key sets list unavailable")

fun is_archived_key_sets_pending(t: Throwable): Boolean =
    t is ApiError.Conflict && t.code == ARCHIVED_KEY_SETS_PENDING_CODE

suspend fun build_archived_key_set_move(
    old_codes: List<String>,
    list: suspend () -> ListInactiveKeySetsResponse,
    unlock: suspend (List<String>, ListInactiveKeySetsResponse) -> List<InactiveKeySetCodeUnlock>,
    open_key: (String, InactiveKeySetCodeUnlock) -> ByteArray,
    rewrap: suspend (ByteArray) -> List<RecoveryShareData>,
    used_codes: () -> Set<String> = { emptySet() },
): ArchivedKeySetMove {
    val listed = try {
        list()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: ApiError.RateLimited) {
        throw ArchivedKeySetsRateLimitedException()
    } catch (_: Throwable) {
        throw ArchivedKeySetsListUnavailableException()
    }
    val pending = linkedSetOf<String>().apply { addAll(listed.inactive_key_sets.map { it.id }) }
    if (pending.isEmpty()) return ArchivedKeySetMove()
    if (pending.size > MAX_ARCHIVED_KEY_SET_MOVES) {
        throw ArchivedKeySetsUnreachableException(pending.size - MAX_ARCHIVED_KEY_SET_MOVES)
    }
    val rewraps = mutableListOf<ArchivedKeySetRewrap>()

    val used = used_codes()
    val usable = old_codes.distinct().filter { it !in used }
    for (chunk in usable.chunked(MAX_CODES_PER_ARCHIVED_UNLOCK)) {
        if (pending.isEmpty()) break
        val unlocked = unlock_archived_chunk(chunk, listed, unlock)
        for (key_set in unlocked) {
            if (key_set.inactive_vault_id !in pending) continue
            val index = key_set.code_index
            val tried = if (index != null && index in chunk.indices) listOf(chunk[index]) else chunk
            for (code in tried) {
                var recovery_key: ByteArray? = null
                try {
                    recovery_key = open_key(code, key_set)
                    rewraps.add(ArchivedKeySetRewrap(key_set.inactive_vault_id, rewrap(recovery_key)))
                    pending.remove(key_set.inactive_vault_id)
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    continue
                } finally {
                    recovery_key?.fill(0)
                }
            }
        }
    }

    return ArchivedKeySetMove(rewraps, pending.toList())
}

private const val ARCHIVED_UNLOCK_ATTEMPTS = 2

private suspend fun unlock_archived_chunk(
    chunk: List<String>,
    listed: ListInactiveKeySetsResponse,
    unlock: suspend (List<String>, ListInactiveKeySetsResponse) -> List<InactiveKeySetCodeUnlock>,
): List<InactiveKeySetCodeUnlock> {
    repeat(ARCHIVED_UNLOCK_ATTEMPTS) {
        try {
            return unlock(chunk, listed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ApiError.RateLimited) {
            throw ArchivedKeySetsRateLimitedException()
        } catch (_: Throwable) {
        }
    }
    throw ArchivedKeySetsListUnavailableException()
}

class ArchivedKeySetMoveOnce(
    private val build: suspend () -> ArchivedKeySetMove?,
) {
    private var built = false
    private var move: ArchivedKeySetMove? = null

    suspend fun get(): ArchivedKeySetMove? {
        if (!built) {
            move = build()
            built = true
        }
        return move
    }

    fun invalidate() {
        built = false
        move = null
    }
}

fun open_archived_recovery_key(code: String, key_set: InactiveKeySetCodeUnlock): ByteArray {
    val decoder = java.util.Base64.getDecoder()
    return open_recovery_key_with_code(
        code,
        decoder.decode(key_set.encrypted_recovery_key),
        decoder.decode(key_set.recovery_key_nonce),
        decoder.decode(key_set.code_salt),
    )
}

suspend fun <T> retry_once_after_archived_pending(
    write: suspend () -> T,
    exhausted: () -> Throwable,
    on_pending: () -> Unit = {},
): T {
    try {
        return write()
    } catch (refused: ApiError.Conflict) {
        if (!is_archived_key_sets_pending(refused)) throw refused
    }
    on_pending()
    try {
        return write()
    } catch (refused: ApiError.Conflict) {
        if (!is_archived_key_sets_pending(refused)) throw refused
        throw exhausted()
    }
}
