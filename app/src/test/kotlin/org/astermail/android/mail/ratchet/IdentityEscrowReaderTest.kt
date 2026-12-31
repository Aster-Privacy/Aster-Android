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
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ratchet.PlaintextEscrowEntry
import org.astermail.android.api.ratchet.PlaintextEscrowPage
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.storage_rotation.EscrowOpen
import org.astermail.android.crypto.storage_rotation.ResealKeys
import org.astermail.android.crypto.storage_rotation.open_escrow_row
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IdentityEscrowReaderTest {
    private val vector = JSONObject(
        checkNotNull(javaClass.classLoader?.getResourceAsStream("identity_escrow_vector.json"))
            .bufferedReader()
            .use { it.readText() },
    )
    private val dedupe_key = vector.getString("dedupe_key")
    private val row_id = vector.getString("row_id")
    private val bound_id = MessageEscrow.bound_key(dedupe_key)
    private val other_d = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8"
    private val api = mockk<RatchetApi>(relaxed = true)
    private val state_store = mockk<RatchetStateStore>()
    private val history = mockk<RatchetStateStore.CopyHistory>()

    @Before
    fun setup() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        every { state_store.copy_history(any()) } returns history
        coEvery { history.remember() } returns true
        coEvery { history.allows_older() } returns true
        every { state_store.master_key_candidates() } answers { listOf(ByteArray(32) { 5 }) }
        every { state_store.identity_jwk_candidates() } returns listOf(jwk(vector.getString("jwk_d")))
        coEvery { api.fetch_plaintext_escrow(any()) } returns null
    }

    @After
    fun teardown() {
        unmockkStatic(Base64::class)
    }

    private fun jwk(d: String) = """{"kty":"EC","crv":"P-256","d":"$d"}"""

    private fun decoded(name: String) = java.util.Base64.getDecoder().decode(vector.getString(name))

    private fun key_for(name: String) = checkNotNull(derive_identity_escrow_key(jwk(vector.getString(name))))

    private fun serve(payload: ByteArray) {
        val nonce = ByteArray(12) { 7 }
        val sealed = RatchetCrypto.aes_gcm_encrypt(payload, key_for("jwk_d"), nonce, identity_escrow_aad(dedupe_key))
        coEvery { api.fetch_plaintext_escrow(row_id) } returns PlaintextEscrowEntry(
            row_id,
            java.util.Base64.getEncoder().encodeToString(sealed),
            java.util.Base64.getEncoder().encodeToString(nonce),
        )
    }

    private fun payload(sender: String = "peer@astermail.org") =
        MessageEscrow.encode_bound_payload(sender, "conv_1", "saved body", false)

    private suspend fun fetch() = MessageEscrow(state_store, api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1")

    @Test
    fun `the shared vector opens`() {
        assertEquals(row_id, identity_escrow_row_id(dedupe_key))
        val opened = RatchetCrypto.aes_gcm_decrypt(
            decoded("ciphertext"),
            key_for("jwk_d"),
            decoded("nonce"),
            identity_escrow_aad(dedupe_key),
        )
        assertEquals(vector.getString("payload"), String(opened, Charsets.UTF_8))
    }

    @Test
    fun `a scalar stored without its leading zero derives the same key`() {
        assertArrayEquals(key_for("jwk_d"), key_for("jwk_d_without_leading_zero"))
        assertNull(derive_identity_escrow_key(jwk("")))
        assertNull(derive_identity_escrow_key("not a key"))
    }

    @Test
    fun `opens the account copy when there is no storage bound copy`() = runTest {
        serve(payload())
        val opened = checkNotNull(fetch())
        assertEquals("saved body", opened.plaintext)
        assertTrue(opened.verified)
    }

    @Test
    fun `opens the account copy when no storage key is held`() = runTest {
        serve(payload())
        every { state_store.master_key_candidates() } answers { emptyList() }
        coEvery { api.fetch_plaintext_escrow(bound_id) } returns PlaintextEscrowEntry(bound_id, "AAAA", "oKGio6Slpqeoqaqr")
        assertEquals("saved body", fetch()?.plaintext)
    }

    @Test
    fun `tries a retained identity key`() = runTest {
        serve(payload())
        every { state_store.identity_jwk_candidates() } returns listOf(jwk(other_d), jwk(vector.getString("jwk_d")))
        assertEquals("saved body", fetch()?.plaintext)
    }

    @Test
    fun `refuses an account copy from another sender without reading older rows`() = runTest {
        serve(payload("other@astermail.org"))
        assertNull(fetch())
        coVerify(exactly = 1) { api.fetch_plaintext_escrow(row_id) }
        coVerify(exactly = 0) { api.fetch_plaintext_escrow(dedupe_key) }
    }

    @Test
    fun `refuses an account copy no held key opens without reading older rows`() = runTest {
        serve(payload())
        every { state_store.identity_jwk_candidates() } returns listOf(jwk(other_d))
        assertNull(fetch())
        coVerify(exactly = 1) { api.fetch_plaintext_escrow(row_id) }
        coVerify(exactly = 0) { api.fetch_plaintext_escrow(dedupe_key) }
    }

    @Test
    fun `the storage key rotation leaves account copies alone`() {
        val keys = mockk<ResealKeys>()
        assertEquals(EscrowOpen.Current, open_escrow_row(keys, row_id, "AAAA", "oKGio6Slpqeoqaqr"))
    }

    @Test
    fun `forgetting a message deletes its account copy`() = runTest {
        coEvery { api.list_plaintext_escrows(null) } returns PlaintextEscrowPage(
            listOf(PlaintextEscrowEntry("v4:aa:dh:1", "c", "n"), PlaintextEscrowEntry("v4:b:dh:2", "c", "n")),
            null,
        )
        coEvery { api.delete_plaintext_escrows(any()) } returns true
        MessageEscrow(state_store, api).forget(listOf("aa"))
        coVerify(exactly = 1) { api.delete_plaintext_escrows(listOf("v4:aa:dh:1")) }
    }
}
