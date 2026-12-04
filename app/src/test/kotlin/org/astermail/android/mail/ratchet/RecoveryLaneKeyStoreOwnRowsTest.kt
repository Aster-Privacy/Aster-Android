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

import android.util.Base64
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ratchet.OwnLaneKeyRow
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLaneKey
import org.astermail.android.mail.is_permanent_send_failure_cause
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RecoveryLaneKeyStoreOwnRowsTest {

    private val now_ms = 1_800_000_000_000L

    @Before
    fun set_up() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            if (secondArg<Int>() and Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        every { Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            if (secondArg<Int>() and Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
        RecoveryLaneKeyStore.clear()
    }

    @After
    fun tear_down() {
        RecoveryLaneKeyStore.clear()
        unmockkStatic(Base64::class)
    }

    private fun identity(): Pair<String, String> {
        val pair = RatchetCrypto.generate_p256_keypair()
        return RatchetCrypto.p256_private_to_jwk(pair.private_key) to RatchetCrypto.b64_encode(pair.public_raw)
    }

    private fun row(signing_jwk: String, claimed_public: String): OwnLaneKeyRow {
        val built = RecoveryLaneKey.generate(signing_jwk, claimed_public, now_ms / 1000)
        return try {
            OwnLaneKeyRow(built.record, RecoveryLaneKey.seal_private(signing_jwk, built.record, built.secret))
        } finally {
            built.secret.wipe()
        }
    }

    private fun store_with(rows: List<OwnLaneKeyRow>, api: RatchetApi): RecoveryLaneKeyStore {
        coEvery { api.fetch_own_lane_keys(any()) } returns rows
        coEvery { api.put_lane_key(any()) } returns true
        return RecoveryLaneKeyStore(api).also { it.use_clock { now_ms } }
    }

    @Test
    fun `an own row that this identity did not sign does not count as a current lane key`() = runTest {
        val (jwk, public) = identity()
        val (other_jwk, _) = identity()
        val api = mockk<RatchetApi>()
        val store = store_with(listOf(row(other_jwk, public)), api)

        assertFalse(store.has_current_lane_key(jwk, public))
        assertTrue(store.ensure_lane_key_current(jwk, public))
        coVerify(exactly = 1) { api.put_lane_key(any()) }
    }

    @Test
    fun `an own row whose private half this device cannot open does not count`() = runTest {
        val (jwk, public) = identity()
        val genuine = row(jwk, public)
        val (other_jwk, _) = identity()
        val unreadable = OwnLaneKeyRow(genuine.record, row(other_jwk, public).sealed_private)
        val api = mockk<RatchetApi>()
        val store = store_with(listOf(unreadable), api)

        assertFalse(store.has_current_lane_key(jwk, public))
        assertTrue(store.ensure_lane_key_current(jwk, public))
        coVerify(exactly = 1) { api.put_lane_key(any()) }
    }

    @Test
    fun `a signed and openable own row keeps the current lane key`() = runTest {
        val (jwk, public) = identity()
        val api = mockk<RatchetApi>()
        val genuine = row(jwk, public)
        val store = store_with(listOf(genuine), api)

        assertTrue(store.has_current_lane_key(jwk, public))
        assertFalse(store.ensure_lane_key_current(jwk, public))
        coVerify(exactly = 0) { api.put_lane_key(any()) }
        val id = RecoveryLaneKey.parse_record(genuine.record)!!.key.lane_key_id
        assertNotNull(store.own_lane_key_secret(jwk, public, id))
    }

    @Test
    fun `a failed recipient lane key lookup is retried on the next send`() = runTest {
        val (jwk, public) = identity()
        val built = RecoveryLaneKey.generate(jwk, public, now_ms / 1000)
        built.secret.wipe()
        val api = mockk<RatchetApi>()
        var calls = 0
        coEvery { api.fetch_lane_key(public, "bob@example.com") } answers {
            calls += 1
            if (calls == 1) throw java.io.IOException("unavailable") else built.record
        }
        val store = RecoveryLaneKeyStore(api).also { it.use_clock { now_ms } }

        val failure = runCatching { store.fetch_recipient_lane_key(public, "bob@example.com") }.exceptionOrNull()
        assertTrue(failure is RecipientLookupUnavailableException)
        assertEquals("bob@example.com", (failure as RecipientLookupUnavailableException).recipient)
        assertNotNull(store.fetch_recipient_lane_key(public, "bob@example.com"))
        coVerify(exactly = 2) { api.fetch_lane_key(public, "bob@example.com") }
    }

    @Test
    fun `a record that fails verification is refused and not retried as unavailable`() = runTest {
        val (jwk, public) = identity()
        val (other_jwk, _) = identity()
        val forged = RecoveryLaneKey.generate(other_jwk, public, now_ms / 1000)
        forged.secret.wipe()
        val genuine = RecoveryLaneKey.generate(jwk, public, now_ms / 1000)
        genuine.secret.wipe()
        val api = mockk<RatchetApi>()
        var calls = 0
        coEvery { api.fetch_lane_key(public, "bob@example.com") } answers {
            calls += 1
            if (calls == 1) forged.record else genuine.record
        }
        val store = RecoveryLaneKeyStore(api).also { it.use_clock { now_ms } }

        val failure = runCatching { store.fetch_recipient_lane_key(public, "bob@example.com") }.exceptionOrNull()
        assertTrue(failure is RecipientLaneKeyRejectedException)
        assertFalse(is_lookup_unavailable(failure!!))
        assertTrue(is_permanent_send_failure_cause(RatchetEncryptionException("bob@example.com", "recovery lane unavailable", failure)))
        assertNotNull(store.fetch_recipient_lane_key(public, "bob@example.com"))
    }

    @Test
    fun `a confirmed absent recipient lane key is cached`() = runTest {
        val (_, public) = identity()
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_lane_key(public, "bob@example.com") } returns null
        val store = RecoveryLaneKeyStore(api).also { it.use_clock { now_ms } }

        assertNull(store.fetch_recipient_lane_key(public, "bob@example.com"))
        assertNull(store.fetch_recipient_lane_key(public, "bob@example.com"))
        coVerify(exactly = 1) { api.fetch_lane_key(public, "bob@example.com") }
    }

    @Test
    fun `the recipient lane key cache is keyed by identity and address`() = runTest {
        val (_, public) = identity()
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_lane_key(public, any()) } returns null
        val store = RecoveryLaneKeyStore(api).also { it.use_clock { now_ms } }

        assertNull(store.fetch_recipient_lane_key(public, " Bob@Example.com "))
        assertNull(store.fetch_recipient_lane_key(public, "bob@example.com"))
        assertNull(store.fetch_recipient_lane_key(public, "carol@example.com"))
        coVerify(exactly = 1) { api.fetch_lane_key(public, "bob@example.com") }
        coVerify(exactly = 1) { api.fetch_lane_key(public, "carol@example.com") }
    }

    @Test
    fun `a lane secret already handed out survives a cache clear`() = runTest {
        val (jwk, public) = identity()
        val api = mockk<RatchetApi>()
        val genuine = row(jwk, public)
        val store = store_with(listOf(genuine), api)
        val id = RecoveryLaneKey.parse_record(genuine.record)!!.key.lane_key_id

        val first = store.own_lane_key_secret(jwk, public, id)!!
        val second = store.own_lane_key_secret(jwk, public, id)!!
        RecoveryLaneKeyStore.clear()

        assertTrue(first.ec_private.any { it != 0.toByte() })
        assertTrue(second.ec_private.any { it != 0.toByte() })
        first.wipe()
        assertTrue(second.pq_secret.any { it != 0.toByte() })
    }

    @Test
    fun `concurrent lane key rotations upload a single key`() = runTest {
        val (jwk, public) = identity()
        val api = mockk<RatchetApi>()
        var rows = emptyList<OwnLaneKeyRow>()
        val gate = CompletableDeferred<Unit>()
        coEvery { api.fetch_own_lane_keys(any()) } answers { rows }
        coEvery { api.put_lane_key(any()) } coAnswers {
            gate.await()
            val request = firstArg<org.astermail.android.api.ratchet.UploadLaneKeyRequest>()
            rows = rows + OwnLaneKeyRow(request.record, request.sealed_private)
            true
        }
        val store = RecoveryLaneKeyStore(api).also { it.use_clock { now_ms } }

        val first = async { store.ensure_lane_key_current(jwk, public) }
        val second = async { store.ensure_lane_key_current(jwk, public) }
        testScheduler.runCurrent()
        gate.complete(Unit)

        assertEquals(listOf(true, false), listOf(first.await(), second.await()))
        coVerify(exactly = 1) { api.put_lane_key(any()) }
    }
}
