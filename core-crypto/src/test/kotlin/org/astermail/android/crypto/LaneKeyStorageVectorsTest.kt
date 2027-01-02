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

package org.astermail.android.crypto

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLaneKey
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LaneKeyStorageVectorsTest {
    private val vectors = JSONObject(
        checkNotNull(javaClass.classLoader?.getResourceAsStream("lane_key_storage_vectors.json"))
            .bufferedReader()
            .use { it.readText() },
    )
    private val inputs = vectors.getJSONObject("inputs")
    private val sealed_private = vectors.getJSONObject("expected").getString("sealed_private")

    @Before
    fun set_up() {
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
    }

    @After
    fun tear_down() {
        unmockkStatic(android.util.Base64::class)
    }

    private fun seal_key(): ByteArray = RatchetCrypto.b64_decode(inputs.getString("prekey_seal_key"))

    private fun open(sealed: String, key: ByteArray?): RecoveryLaneKey.Secret? =
        RecoveryLaneKey.open_private(inputs.getString("identity_jwk"), inputs.getString("record"), sealed, key)

    @Test
    fun opens_the_shared_vector() {
        val secret = checkNotNull(open(sealed_private, seal_key()))
        assertEquals(inputs.getString("lane_ec_private"), RatchetCrypto.b64_encode(secret.ec_private))
        assertEquals(inputs.getString("lane_pq_secret"), RatchetCrypto.b64_encode(secret.pq_secret))
        assertTrue(RecoveryLaneKey.is_seal_key_sealed_private(sealed_private))
    }

    @Test
    fun does_not_open_with_the_identity_key_alone_or_another_seal_key() {
        val wrong = seal_key()
        wrong[0] = (wrong[0].toInt() xor 1).toByte()
        assertNull(open(sealed_private, null))
        assertNull(open(sealed_private, wrong))
    }

    @Test
    fun does_not_open_with_a_changed_version_byte() {
        val sealed = RatchetCrypto.b64_decode(sealed_private)
        sealed[0] = 4
        assertNull(open(RatchetCrypto.b64_encode(sealed), seal_key()))
    }

    @Test
    fun still_opens_the_identity_only_format_when_a_seal_key_is_held() {
        val legacy = JSONObject(
            checkNotNull(javaClass.classLoader?.getResourceAsStream("recovery_lane_keyed_vectors.json"))
                .bufferedReader()
                .use { it.readText() },
        )
        val before = legacy.getJSONObject("expected").getString("sealed_private")
        assertFalse(RecoveryLaneKey.is_seal_key_sealed_private(before))
        assertNotNull(open(before, seal_key()))
    }

    @Test
    fun `derives the shared storage seal keys`() {
        val cases = JSONObject(
            checkNotNull(javaClass.classLoader?.getResourceAsStream("lane_storage_seal_vectors.json"))
                .bufferedReader()
                .use { it.readText() },
        ).getJSONArray("cases")
        assertTrue(cases.length() > 0)
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            val secret = RatchetCrypto.b64_decode(case.getString("pq_identity_secret"))
            val record = case.getString("record")
            val seal_key = checkNotNull(RecoveryLaneKey.derive_storage_seal_key(secret, record))
            assertEquals(case.getString("seal_key"), RatchetCrypto.b64_encode(seal_key))
            assertNotNull(
                RecoveryLaneKey.open_private(
                    case.getString("identity_jwk"),
                    record,
                    case.getString("sealed_private"),
                    seal_key,
                ),
            )
            assertNull(RecoveryLaneKey.derive_storage_seal_key(secret.copyOf(2399), record))
            assertNull(RecoveryLaneKey.derive_storage_seal_key(secret, "AAAA"))
        }
    }
}
