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

package org.astermail.android.mail.ratchet

import kotlinx.coroutines.test.runTest
import org.astermail.android.crypto.PgpKeyGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandshakeV5ParityTest {

    private val passphrase = "parity-fixture".toCharArray()
    private val current by lazy { PgpKeyGenerator.generate("Me", "me@astermail.org", passphrase) }
    private val previous by lazy { PgpKeyGenerator.generate("Me", "me@astermail.org", passphrase) }
    private val other by lazy { PgpKeyGenerator.generate("Other", "other@astermail.org", passphrase) }

    private fun fp(fingerprint: String): ByteArray = HandshakeV5.fingerprint_bytes(fingerprint)!!

    @Test
    fun `a conflicted owner pin is recognized`() {
        assertTrue(owner_pin_conflicted("AAAA|BBBB"))
        assertFalse(owner_pin_conflicted("AAAA"))
        assertFalse(owner_pin_conflicted(null))
    }

    @Test
    fun `only account trust carries an account binding`() {
        assertTrue(account_binding_trusted(DirectoryTrust.ACCOUNT))
        assertFalse(account_binding_trusted(DirectoryTrust.DOWNGRADED))
        assertFalse(account_binding_trusted(DirectoryTrust.ENTRY))
        assertFalse(account_binding_trusted(DirectoryTrust.ENDORSED))
    }

    @Test
    fun `a dropped signed post quantum key reports a downgraded status`() {
        assertEquals(
            PostQuantumRecipientStatus.DOWNGRADED,
            post_quantum_status_with_floor(PostQuantumRecipientStatus.SUPPORTED, pq_signed_seen = true),
        )
        assertEquals(
            PostQuantumRecipientStatus.SUPPORTED,
            post_quantum_status_with_floor(PostQuantumRecipientStatus.SUPPORTED, pq_signed_seen = false),
        )
        assertEquals(
            PostQuantumRecipientStatus.UNSUPPORTED,
            post_quantum_status_with_floor(PostQuantumRecipientStatus.UNSUPPORTED, pq_signed_seen = false),
        )
    }

    @Test
    fun `a responder with a post quantum identity is never tried without one`() {
        val key = byteArrayOf(1, 2, 3)
        val targets = responder_pq_identity_targets(listOf(key))
        assertEquals(1, targets.size)
        assertArrayEquals(key, targets[0])
        assertEquals(listOf<ByteArray?>(null), responder_pq_identity_targets(emptyList()))
    }

    @Test
    fun `a cached owner fingerprint is refetched after its lifetime`() = runTest {
        var now = 0L
        var fetches = 0
        val cache = OwnerFingerprintCache(ttl_ms = 1_000L, clock = { now })
        val fetch: suspend (String) -> ByteArray? = { fetches++; byteArrayOf(fetches.toByte()) }

        cache.get("peer@astermail.org", fetch = fetch)
        cache.get("Peer@astermail.org", fetch = fetch)
        assertEquals(1, fetches)
        now = 1_001L
        assertArrayEquals(byteArrayOf(2), cache.get("peer@astermail.org", fetch = fetch))
        assertEquals(2, fetches)
    }

    @Test
    fun `an owner fingerprint lookup for a subaddress fetches the primary address`() = runTest {
        val fetched = mutableListOf<String>()
        val cache = OwnerFingerprintCache(clock = { 0L })
        val fetch: suspend (String) -> ByteArray? = { fetched.add(it); byteArrayOf(1) }

        assertArrayEquals(byteArrayOf(1), cache.get("Me+News@astermail.org", fetch = fetch))
        assertArrayEquals(byteArrayOf(1), cache.get("me@astermail.org", fetch = fetch))
        assertArrayEquals(byteArrayOf(1), cache.get("me+other@astermail.org", fetch = fetch))
        assertEquals(listOf("me@astermail.org"), fetched)
    }

    @Test
    fun `a fresh owner fingerprint lookup skips the cache`() = runTest {
        var fetches = 0
        val cache = OwnerFingerprintCache(clock = { 0L })
        val fetch: suspend (String) -> ByteArray? = { fetches++; byteArrayOf(fetches.toByte()) }

        cache.get("peer@astermail.org", fetch = fetch)
        assertArrayEquals(byteArrayOf(2), cache.get("peer@astermail.org", fresh = true, fetch = fetch))
        assertArrayEquals(byteArrayOf(2), cache.get("peer@astermail.org", fetch = fetch))
    }

    @Test
    fun `own owner fingerprint comes from the local key when the server names another`() {
        val chosen = local_owner_fingerprint(current.armored_private_key, null, fp(other.fingerprint))
        assertArrayEquals(fp(current.fingerprint), chosen)
    }

    @Test
    fun `own owner fingerprint follows the published key when a local key holds it`() {
        val chosen = local_owner_fingerprint(
            current.armored_private_key,
            listOf(previous.armored_private_key),
            fp(previous.fingerprint),
        )
        assertArrayEquals(fp(previous.fingerprint), chosen)
    }

    @Test
    fun `own owner fingerprint uses the local key when the server is unreachable`() {
        assertArrayEquals(fp(current.fingerprint), local_owner_fingerprint(current.armored_private_key, null, null))
        assertNull(local_owner_fingerprint(null, null, fp(other.fingerprint)))
    }
}
