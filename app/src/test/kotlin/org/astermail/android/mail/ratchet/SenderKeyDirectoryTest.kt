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

package org.astermail.android.mail.ratchet

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetIdentityHistoryEntry
import org.astermail.android.api.ratchet.RatchetIdentityResponse
import org.astermail.android.api.ratchet.RatchetLookupThrottledException
import org.astermail.android.api.ratchet.parse_retry_after_ms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SenderKeyDirectoryTest {
    private val sender = "bob@astermail.org"
    private val old_key = "old-key"
    private val new_key = "new-key"
    private val first_seen = "2026-01-01T00:00:00Z"
    private val rotated_at = "2026-06-01T00:00:00Z"
    private val rotated_at_us = SenderKeyRetirement.published_at_us(rotated_at)!!
    private val received_long_after = rotated_at_us + 24L * 60L * 60L * 1_000_000L

    private class Clock(var now: Long = 1_000_000L) {
        fun advance(ms: Long) {
            now += ms
        }
    }

    private class Published(var key: String?, var history: List<RatchetIdentityHistoryEntry>)

    private fun publishing(state: Published): RatchetApi {
        val api = mockk<RatchetApi>(relaxed = true)
        coEvery { api.fetch_own_ratchet_identity(any(), any()) } answers {
            state.key?.let { OwnRatchetIdentityLookup.Found(RatchetIdentityResponse(kem_identity_key = it, signed_prekey = "spk")) }
                ?: OwnRatchetIdentityLookup.NotFound
        }
        coEvery { api.fetch_identity_history(any(), any()) } answers { state.history }
        return api
    }

    private fun only(key: String, since: String = first_seen, until: String = rotated_at) =
        listOf(RatchetIdentityHistoryEntry(key, since, until))

    private fun rotated(): List<RatchetIdentityHistoryEntry> = listOf(
        RatchetIdentityHistoryEntry(old_key, first_seen, rotated_at),
        RatchetIdentityHistoryEntry(new_key, rotated_at, rotated_at),
    )

    private fun directory(api: RatchetApi, clock: Clock, scope: () -> String? = { "user-1" }) =
        SenderKeyDirectory(api, scope, clock = { clock.now })

    private suspend fun SenderKeyDirectory.check(key: String, received_at_us: Long? = received_long_after) =
        standing("bob", sender, key, received_at_us)

    @Test
    fun `many messages from one sender cause one lookup of each kind`() = runTest {
        val api = publishing(Published(old_key, only(old_key)))
        val keys = directory(api, Clock())

        repeat(50) { assertEquals(SenderKeyStanding.CURRENT, keys.check(old_key)) }

        coVerify(exactly = 1) { api.fetch_own_ratchet_identity(any(), any()) }
        coVerify(exactly = 1) { api.fetch_identity_history(any(), any()) }
    }

    @Test
    fun `concurrent lookups for one sender share one request`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val api = publishing(Published(old_key, only(old_key)))
        coEvery { api.fetch_own_ratchet_identity(any(), any()) } coAnswers {
            gate.await()
            OwnRatchetIdentityLookup.Found(RatchetIdentityResponse(kem_identity_key = old_key, signed_prekey = "spk"))
        }
        val keys = directory(api, Clock())

        val checks = List(20) { async { keys.check(old_key) } }
        runCurrent()
        gate.complete(Unit)

        assertEquals(List(20) { SenderKeyStanding.CURRENT }, checks.awaitAll())
        coVerify(exactly = 1) { api.fetch_own_ratchet_identity(any(), any()) }
        coVerify(exactly = 1) { api.fetch_identity_history(any(), any()) }
    }

    @Test
    fun `a canceled leader hands the lookup to a waiting caller`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val api = publishing(Published(old_key, only(old_key)))
        coEvery { api.fetch_own_ratchet_identity(any(), any()) } coAnswers {
            calls++
            if (calls == 1) gate.await()
            OwnRatchetIdentityLookup.Found(RatchetIdentityResponse(kem_identity_key = old_key, signed_prekey = "spk"))
        }
        val keys = directory(api, Clock())

        val leader = async { keys.check(old_key) }
        runCurrent()
        val follower = async { keys.check(old_key) }
        runCurrent()
        leader.cancel()

        assertEquals(SenderKeyStanding.CURRENT, follower.await())
        assertEquals(2, calls)
    }

    @Test
    fun `signing out or rotating keys drops every cached lookup`() = runTest {
        val api = publishing(Published(old_key, only(old_key)))
        val keys = directory(api, Clock())

        keys.check(old_key)
        SenderKeyInvalidation.invalidate_all()
        keys.check(old_key)

        coVerify(exactly = 2) { api.fetch_own_ratchet_identity(any(), any()) }
        coVerify(exactly = 2) { api.fetch_identity_history(any(), any()) }
    }

    @Test
    fun `switching accounts drops every cached lookup`() = runTest {
        var account = "user-1"
        val api = publishing(Published(old_key, only(old_key)))
        val keys = directory(api, Clock()) { account }

        keys.check(old_key)
        account = "user-2"
        keys.check(old_key)

        coVerify(exactly = 2) { api.fetch_own_ratchet_identity(any(), any()) }
    }

    @Test
    fun `a rotated key is caught once the cache expires`() = runTest {
        val clock = Clock()
        val state = Published(old_key, only(old_key))
        val keys = directory(publishing(state), clock)

        assertEquals(SenderKeyStanding.CURRENT, keys.check(old_key))
        state.key = new_key
        state.history = rotated()
        clock.advance(SENDER_KEY_TTL_MS + 1)

        assertEquals(SenderKeyStanding.RETIRED, keys.check(old_key))
    }

    @Test
    fun `a forced refresh catches a rotated key before the cache expires`() = runTest {
        val state = Published(old_key, only(old_key))
        val keys = directory(publishing(state), Clock())

        assertEquals(SenderKeyStanding.CURRENT, keys.check(old_key))
        state.key = new_key
        state.history = rotated()
        keys.invalidate(sender)

        assertEquals(SenderKeyStanding.RETIRED, keys.check(old_key))
    }

    @Test
    fun `a key the cache does not know is checked against a fresh lookup once`() = runTest {
        val state = Published(old_key, only(old_key))
        val api = publishing(state)
        val keys = directory(api, Clock())

        assertEquals(SenderKeyStanding.CURRENT, keys.check(old_key))
        state.key = new_key
        state.history = rotated()

        assertEquals(SenderKeyStanding.CURRENT, keys.check(new_key))
        assertEquals(SenderKeyStanding.CURRENT, keys.check(new_key))
        coVerify(exactly = 2) { api.fetch_own_ratchet_identity(any(), any()) }
    }

    @Test
    fun `an untrusted key stays untrusted and is not looked up again within the time limit`() = runTest {
        val api = publishing(Published(old_key, only(old_key)))
        val keys = directory(api, Clock())

        repeat(10) { assertEquals(SenderKeyStanding.UNLISTED, keys.check("forged-key")) }

        coVerify(exactly = 1) { api.fetch_own_ratchet_identity(any(), any()) }
        coVerify(exactly = 1) { api.fetch_identity_history(any(), any()) }
    }

    @Test
    fun `a new key is checked again while the key history is unreachable`() = runTest {
        val state = Published(old_key, only(old_key))
        val api = publishing(state)
        coEvery { api.fetch_identity_history(any(), any()) } returns null
        val keys = directory(api, Clock())

        assertEquals(SenderKeyStanding.UNAVAILABLE, keys.check(new_key))
        state.key = new_key

        assertEquals(SenderKeyStanding.CURRENT, keys.check(new_key))
        coVerify(exactly = 2) { api.fetch_own_ratchet_identity(any(), any()) }
    }

    @Test
    fun `a failed lookup is not cached and never confirms a key`() = runTest {
        val api = publishing(Published(old_key, only(old_key)))
        coEvery { api.fetch_own_ratchet_identity(any(), any()) } returns OwnRatchetIdentityLookup.Unavailable
        coEvery { api.fetch_identity_history(any(), any()) } returns null
        val keys = directory(api, Clock())

        assertEquals(SenderKeyStanding.UNAVAILABLE, keys.check(old_key))
        assertEquals(SenderKeyStanding.UNAVAILABLE, keys.check(old_key))

        coVerify(exactly = 2) { api.fetch_identity_history(any(), any()) }
    }

    @Test
    fun `a throttled lookup waits for the server's retry time before asking again`() = runTest {
        val clock = Clock()
        val api = publishing(Published(old_key, only(old_key)))
        coEvery { api.fetch_own_ratchet_identity(any(), any()) } throws RatchetLookupThrottledException(30_000L)
        coEvery { api.fetch_identity_history(any(), any()) } throws RatchetLookupThrottledException(30_000L)
        val keys = directory(api, clock)

        assertEquals(SenderKeyStanding.UNAVAILABLE, keys.check(old_key))
        repeat(10) {
            clock.advance(2_000L)
            assertEquals(SenderKeyStanding.UNAVAILABLE, keys.check(old_key))
        }
        coVerify(exactly = 1) { api.fetch_own_ratchet_identity(any(), any()) }
        coVerify(exactly = 0) { api.fetch_identity_history(any(), any()) }

        clock.advance(10_001L)
        keys.check(old_key)
        coVerify(exactly = 2) { api.fetch_own_ratchet_identity(any(), any()) }
    }

    @Test
    fun `repeated throttling without a retry time backs off exponentially`() = runTest {
        val clock = Clock()
        val api = publishing(Published(old_key, only(old_key)))
        coEvery { api.fetch_own_ratchet_identity(any(), any()) } throws RatchetLookupThrottledException(null)
        val keys = directory(api, clock)

        keys.check(old_key)
        clock.advance(SENDER_KEY_BACKOFF_BASE_MS - 1)
        keys.check(old_key)
        coVerify(exactly = 1) { api.fetch_own_ratchet_identity(any(), any()) }

        clock.advance(1)
        keys.check(old_key)
        coVerify(exactly = 2) { api.fetch_own_ratchet_identity(any(), any()) }

        clock.advance(2 * SENDER_KEY_BACKOFF_BASE_MS - 1)
        keys.check(old_key)
        coVerify(exactly = 2) { api.fetch_own_ratchet_identity(any(), any()) }

        clock.advance(1)
        keys.check(old_key)
        coVerify(exactly = 3) { api.fetch_own_ratchet_identity(any(), any()) }
    }

    @Test
    fun `retry after headers in seconds and dates are understood`() {
        assertEquals(120_000L, parse_retry_after_ms("120"))
        assertEquals(30_000L, parse_retry_after_ms("Thu, 01 Jan 1970 00:00:40 GMT", now_ms = 10_000L))
        assertEquals(0L, parse_retry_after_ms("Thu, 01 Jan 1970 00:00:01 GMT", now_ms = 10_000L))
        assertNull(parse_retry_after_ms("soon"))
        assertNull(parse_retry_after_ms("-5"))
        assertNull(parse_retry_after_ms(null))
    }
}
