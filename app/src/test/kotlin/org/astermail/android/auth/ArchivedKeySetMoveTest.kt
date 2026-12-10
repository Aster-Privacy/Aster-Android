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

import kotlinx.coroutines.runBlocking
import org.astermail.android.api.ApiError
import org.astermail.android.api.recovery.InactiveKeySetCodeUnlock
import org.astermail.android.api.recovery.InactiveKeySetInfo
import org.astermail.android.api.recovery.ListInactiveKeySetsResponse
import org.astermail.android.api.recovery.RecoveryShareData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ArchivedKeySetMoveTest {
    private fun listed(vararg ids: String) =
        ListInactiveKeySetsResponse(inactive_key_sets = ids.map { InactiveKeySetInfo(id = it) })

    private fun unlocked(id: String, code_index: Int? = null) = InactiveKeySetCodeUnlock(
        inactive_vault_id = id,
        encrypted_recovery_key = "k-$id",
        recovery_key_nonce = "n",
        code_salt = "s",
        encrypted_vault_backup = "",
        vault_backup_nonce = "",
        recovery_key_salt = "",
        code_index = code_index,
    )

    private fun share(tag: String) = RecoveryShareData(
        code_hash = tag,
        code_salt = "",
        encrypted_recovery_key = "",
        recovery_key_nonce = "",
    )

    @Test
    fun `sets opened by an older code move to the new codes`() = runBlocking {
        val opened_keys = mutableListOf<ByteArray>()
        val move = build_archived_key_set_move(
            old_codes = listOf("OLD-A", "OLD-B", "OLD-A"),
            list = { listed("set-1", "set-2") },
            unlock = { codes, _ -> assertEquals(listOf("OLD-A", "OLD-B"), codes); listOf(unlocked("set-1", 0), unlocked("set-2", 0), unlocked("other", 0)) },
            open_key = { _, _ -> ByteArray(32) { 7 }.also { opened_keys.add(it) } },
            rewrap = { key -> listOf(share("new-${key[0]}")) },
        )

        assertEquals(listOf("set-1", "set-2"), move.archived_key_set_rewraps.map { it.inactive_vault_id })
        assertEquals("new-7", move.archived_key_set_rewraps.first().recovery_shares.single().code_hash)
        assertTrue(move.archived_key_sets_kept.isEmpty())
        assertTrue(opened_keys.all { key -> key.all { it == 0.toByte() } })
    }

    @Test
    fun `sets no older code can open are kept under their old codes`() = runBlocking {
        val move = build_archived_key_set_move(
            old_codes = listOf("OLD-A"),
            list = { listed("set-1", "set-2", "set-3") },
            unlock = { _, _ -> listOf(unlocked("set-1"), unlocked("set-2")) },
            open_key = { _, set -> if (set.inactive_vault_id == "set-2") error("wrong code") else ByteArray(32) },
            rewrap = { emptyList() },
        )

        assertEquals(listOf("set-1"), move.archived_key_set_rewraps.map { it.inactive_vault_id })
        assertEquals(listOf("set-2", "set-3"), move.archived_key_sets_kept)
    }

    @Test
    fun `a vault without older codes keeps every archived set`() = runBlocking {
        val move = build_archived_key_set_move(
            old_codes = emptyList(),
            list = { listed("set-1", "set-2") },
            unlock = { _, _ -> fail(); emptyList() },
            open_key = { _, _ -> ByteArray(32) },
            rewrap = { emptyList() },
        )

        assertTrue(move.archived_key_set_rewraps.isEmpty())
        assertEquals(listOf("set-1", "set-2"), move.archived_key_sets_kept)
    }

    @Test
    fun `no archived sets sends empty lists`() = runBlocking {
        val none = build_archived_key_set_move(listOf("OLD"), { listed() }, { _, _ -> fail(); emptyList() }, { _, _ -> ByteArray(0) }, { emptyList() })

        assertEquals(ArchivedKeySetMove(), none)
    }

    @Test
    fun `a failed listing is a retryable error and not a pending save`() = runBlocking {
        try {
            build_archived_key_set_move(listOf("OLD"), { error("offline") }, { _, _ -> fail(); emptyList() }, { _, _ -> ByteArray(0) }, { emptyList() })
            fail()
        } catch (_: ArchivedKeySetsListUnavailableException) {
        }
    }

    @Test
    fun `a rate limit stops trying further codes and refuses the renewal`() = runBlocking {
        val tried = mutableListOf<String>()
        try {
            build_archived_key_set_move(
                old_codes = listOf("OLD-A", "OLD-B"),
                list = { listed("set-1") },
                unlock = { codes, _ -> tried.addAll(codes); throw ApiError.RateLimited() },
                open_key = { _, _ -> ByteArray(32) },
                rewrap = { emptyList() },
            )
            fail()
        } catch (_: ArchivedKeySetsRateLimitedException) {
        }
        assertEquals(listOf("OLD-A", "OLD-B"), tried)
    }

    @Test
    fun `every remaining code is tried while a set is still pending`() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val codes = (0 until 20).map { "OLD-$it" }
        val move = build_archived_key_set_move(
            old_codes = codes,
            list = { listed("set-1") },
            unlock = { chunk, _ -> calls.add(chunk); emptyList() },
            open_key = { _, _ -> ByteArray(32) },
            rewrap = { emptyList() },
        )

        assertEquals(listOf(codes.take(16), codes.drop(16)), calls)
        assertEquals(listOf("set-1"), move.archived_key_sets_kept)
    }

    @Test
    fun `older codes go to the server sixteen at a time and stop once every set opens`() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val codes = (0 until 40).map { "OLD-$it" }
        val move = build_archived_key_set_move(
            old_codes = codes,
            list = { listed("set-1", "set-2", "set-3") },
            unlock = { chunk, _ ->
                calls.add(chunk)
                when (calls.size) {
                    1 -> listOf(unlocked("set-1", 3))
                    2 -> listOf(unlocked("set-2", 0), unlocked("set-3", 15))
                    else -> fail().let { emptyList() }
                }
            },
            open_key = { _, _ -> ByteArray(32) },
            rewrap = { emptyList() },
        )

        assertEquals(listOf(codes.take(16), codes.subList(16, 32)), calls)
        assertEquals(listOf("set-1", "set-2", "set-3"), move.archived_key_set_rewraps.map { it.inactive_vault_id })
        assertTrue(move.archived_key_sets_kept.isEmpty())
    }

    @Test
    fun `the code index picks the code that opens a set`() = runBlocking {
        val opened_with = mutableListOf<String>()
        build_archived_key_set_move(
            old_codes = listOf("OLD-A", "OLD-B", "OLD-C"),
            list = { listed("set-1") },
            unlock = { _, _ -> listOf(unlocked("set-1", 2)) },
            open_key = { code, _ -> opened_with.add(code); ByteArray(32) },
            rewrap = { emptyList() },
        )

        assertEquals(listOf("OLD-C"), opened_with)
    }

    @Test
    fun `without a code index each code in the batch is tried until one opens the set`() = runBlocking {
        val opened_with = mutableListOf<String>()
        val move = build_archived_key_set_move(
            old_codes = listOf("OLD-A", "OLD-B", "OLD-C"),
            list = { listed("set-1") },
            unlock = { _, _ -> listOf(unlocked("set-1")) },
            open_key = { code, _ -> opened_with.add(code); if (code == "OLD-B") ByteArray(32) else error("wrong code") },
            rewrap = { emptyList() },
        )

        assertEquals(listOf("OLD-A", "OLD-B"), opened_with)
        assertEquals(listOf("set-1"), move.archived_key_set_rewraps.map { it.inactive_vault_id })
    }

    @Test
    fun `a batch that fails once is sent again and its sets still move`() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val codes = (0 until 17).map { "OLD-$it" }
        val move = build_archived_key_set_move(
            old_codes = codes,
            list = { listed("set-1", "set-2") },
            unlock = { chunk, _ ->
                calls.add(chunk)
                when (calls.size) {
                    1 -> throw ApiError.NetworkError
                    2 -> listOf(unlocked("set-1", 0))
                    else -> listOf(unlocked("set-2", 0))
                }
            },
            open_key = { _, _ -> ByteArray(32) },
            rewrap = { emptyList() },
        )

        assertEquals(3, calls.size)
        assertEquals(calls[0], calls[1])
        assertEquals(listOf("set-1", "set-2"), move.archived_key_set_rewraps.map { it.inactive_vault_id })
        assertEquals(emptyList<String>(), move.archived_key_sets_kept)
    }

    @Test
    fun `a batch that keeps failing refuses the renewal instead of keeping its sets`() = runBlocking {
        val calls = mutableListOf<List<String>>()
        try {
            build_archived_key_set_move(
                old_codes = (0 until 17).map { "OLD-$it" },
                list = { listed("set-1", "set-2") },
                unlock = { chunk, _ ->
                    calls.add(chunk)
                    throw ApiError.NetworkError
                },
                open_key = { _, _ -> ByteArray(32) },
                rewrap = { emptyList() },
            )
            org.junit.Assert.fail("a failed batch was treated as no match")
        } catch (_: ArchivedKeySetsListUnavailableException) {
        }
        assertEquals(2, calls.size)
    }

    @Test
    fun `used codes are never tried`() = runBlocking {
        val tried = mutableListOf<String>()
        val move = build_archived_key_set_move(
            old_codes = listOf("OLD-A", "OLD-B"),
            list = { listed("set-1") },
            unlock = { codes, _ -> tried.addAll(codes); listOf(unlocked("set-1")) },
            open_key = { _, _ -> ByteArray(32) },
            rewrap = { emptyList() },
            used_codes = { setOf("OLD-A") },
        )

        assertEquals(listOf("OLD-B"), tried)
        assertEquals(listOf("set-1"), move.archived_key_set_rewraps.map { it.inactive_vault_id })
    }

    @Test
    fun `more sets than one save can move keeps them all without unlocking`() = runBlocking {
        val ids = (0..MAX_ARCHIVED_KEY_SET_MOVES).map { "set-$it" }.toTypedArray()
        val move = build_archived_key_set_move(
            old_codes = listOf("OLD-A"),
            list = { listed(*ids) },
            unlock = { _, _ -> fail(); emptyList() },
            open_key = { _, _ -> ByteArray(32) },
            rewrap = { emptyList() },
        )
        assertEquals(emptyList<String>(), move.archived_key_set_rewraps.map { it.inactive_vault_id })
        assertEquals(ids.toList(), move.archived_key_sets_kept)
    }

    @Test
    fun `the move is built once and rebuilt only after invalidation`() = runBlocking {
        var builds = 0
        val once = ArchivedKeySetMoveOnce { builds += 1; ArchivedKeySetMove() }

        once.get()
        once.get()
        assertEquals(1, builds)
        once.invalidate()
        once.get()
        assertEquals(2, builds)
    }

    @Test
    fun `a pending refusal invalidates the move before the second save`() = runBlocking {
        val events = mutableListOf<String>()
        var attempts = 0
        retry_once_after_archived_pending(
            write = {
                attempts += 1
                events.add("write")
                if (attempts == 1) throw ApiError.Conflict("pending", ARCHIVED_KEY_SETS_PENDING_CODE)
                "saved"
            },
            exhausted = { IllegalStateException("exhausted") },
            on_pending = { events.add("invalidate") },
        )

        assertEquals(listOf("write", "invalidate", "write"), events)
    }

    @Test
    fun `a pending refusal rebuilds the save once`() = runBlocking {
        var attempts = 0
        val result = retry_once_after_archived_pending(
            write = {
                attempts += 1
                if (attempts == 1) throw ApiError.Conflict("pending", ARCHIVED_KEY_SETS_PENDING_CODE)
                "saved"
            },
            exhausted = { IllegalStateException("exhausted") },
        )

        assertEquals("saved", result)
        assertEquals(2, attempts)
    }

    @Test
    fun `a second pending refusal shows its own message`() = runBlocking {
        var attempts = 0
        try {
            retry_once_after_archived_pending<String>(
                write = {
                    attempts += 1
                    throw ApiError.Conflict("pending", ARCHIVED_KEY_SETS_PENDING_CODE)
                },
                exhausted = { ApiError.UnknownError("archived pending") },
            )
            fail()
        } catch (shown: ApiError.UnknownError) {
            assertEquals("archived pending", shown.detail)
        }
        assertEquals(2, attempts)
    }

    @Test
    fun `other conflicts are not retried here`() = runBlocking {
        var attempts = 0
        try {
            retry_once_after_archived_pending<String>(
                write = {
                    attempts += 1
                    throw ApiError.Conflict("changed", "VAULT_CHANGED")
                },
                exhausted = { IllegalStateException("exhausted") },
            )
            fail()
        } catch (shown: ApiError.Conflict) {
            assertEquals("VAULT_CHANGED", shown.code)
        }
        assertEquals(1, attempts)
    }
}
