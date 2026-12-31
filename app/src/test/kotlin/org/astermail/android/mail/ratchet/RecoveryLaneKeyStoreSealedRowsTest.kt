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
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ratchet.OwnLaneKeyRow
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class RecoveryLaneKeyStoreSealedRowsTest {
    private val vectors = JSONObject(
        checkNotNull(javaClass.classLoader?.getResourceAsStream("lane_key_storage_vectors.json"))
            .bufferedReader()
            .use { it.readText() },
    )
    private val inputs = vectors.getJSONObject("inputs")
    private val jwk = inputs.getString("identity_jwk")
    private val public = inputs.getString("identity_public")
    private val id = inputs.getLong("lane_key_id")
    private val api = mockk<RatchetApi>()
    private val session = mockk<SessionKeyStore>(relaxed = true)

    private fun seal_key(): ByteArray = RatchetCrypto.b64_decode(inputs.getString("prekey_seal_key"))

    private fun store(): RecoveryLaneKeyStore {
        val row = OwnLaneKeyRow(
            inputs.getString("record"),
            vectors.getJSONObject("expected").getString("sealed_private"),
        )
        coEvery { api.fetch_own_lane_keys(any()) } returns listOf(row)
        coEvery { api.put_lane_key(any()) } returns true
        return RecoveryLaneKeyStore(api, session).also { it.use_clock { 1_798_000_000_000L } }
    }

    @Before
    fun clear_cache() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            if (secondArg<Int>() and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
        every { android.util.Base64.encodeToString(any<ByteArray>(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            if (secondArg<Int>() and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        RecoveryLaneKeyStore.clear()
    }

    @After
    fun release_mocks() {
        RecoveryLaneKeyStore.clear()
        unmockkStatic(android.util.Base64::class)
    }

    @Test
    fun `opens a sealed own row with the held seal key`() = runTest {
        every { session.get_prekey_seal_key() } answers { seal_key() }
        assertNotNull(store().own_lane_key_secret(jwk, public, id))
    }

    @Test
    fun `reloads the vault when no seal key is held`() = runTest {
        every { session.get_prekey_seal_key() } returns null
        val store = store()
        store.use_server_seal_key { seal_key() }
        assertNotNull(store.own_lane_key_secret(jwk, public, id))
    }

    @Test
    fun `does not remember a row it could not open`() = runTest {
        every { session.get_prekey_seal_key() } returns null
        val store = store()
        assertNull(store.own_lane_key_secret(jwk, public, id))
        every { session.get_prekey_seal_key() } answers { seal_key() }
        assertNotNull(store.own_lane_key_secret(jwk, public, id))
    }

    @Test
    fun `asks for the vault again thirty seconds after a failed reload`() = runTest {
        every { session.get_prekey_seal_key() } returns null
        val store = store()
        var now = 1_798_000_000_000L
        var reloads = 0
        store.use_clock { now }
        store.use_server_seal_key { if (++reloads == 1) null else seal_key() }
        assertNull(store.own_lane_key_secret(jwk, public, id))
        now += 29_000L
        assertNull(store.own_lane_key_secret(jwk, public, id))
        assertEquals(1, reloads)
        now += 2_000L
        assertNotNull(store.own_lane_key_secret(jwk, public, id))
    }

    @Test
    fun `a sealed own row counts as current and publishes nothing`() = runTest {
        every { session.get_prekey_seal_key() } answers { seal_key() }
        assertFalse(store().ensure_lane_key_current(jwk, public))
        coVerify(exactly = 0) { api.put_lane_key(any()) }
    }
}
