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

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HandshakeLegacyVectorTest {

    private lateinit var vectors: JSONObject

    private fun b64(name: String): ByteArray =
        java.util.Base64.getDecoder().decode(vectors.getString(name))

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun kem_shared(): ByteArray {
        val pair = RatchetCrypto.ml_kem_768_keypair_from_seed(b64("kem_seed"))
        return RatchetCrypto.ml_kem_768_decapsulate(b64("kem_ciphertext"), pair.secret_key)
    }

    private fun derive(version: Int?, mode: String): String {
        val pq_shared = if (mode == "none") null else kem_shared()
        return hex(
            X3dh.perform_receiver(
                receiver_identity_jwk = vectors.getString("receiver_identity_jwk"),
                receiver_signed_prekey_jwk = vectors.getString("receiver_signed_prekey_jwk"),
                sender_identity_raw = b64("sender_identity_raw"),
                sender_ephemeral_raw = b64("sender_ephemeral_raw"),
                pq_shared_secret = pq_shared,
                pq_from_identity = mode == "identity",
                x3dh_version = version,
                pq_ciphertext = if (mode == "none") null else b64("kem_ciphertext"),
                one_time_prekey_jwk = vectors.getString("receiver_one_time_prekey_jwk"),
                one_time_prekey_id = vectors.getInt("one_time_prekey_id"),
            ),
        )
    }

    @Before
    fun set_up() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            val flags = secondArg<Int>()
            if (flags and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            val flags = secondArg<Int>()
            if (flags and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
        val stream = checkNotNull(
            javaClass.classLoader?.getResourceAsStream("handshake_legacy_vectors.json"),
        )
        vectors = JSONObject(stream.bufferedReader().use { it.readText() })
    }

    @After
    fun tear_down() {
        unmockkStatic(android.util.Base64::class)
    }

    @Test
    fun kem_shared_secret_matches_the_web_vectors() {
        assertEquals(vectors.getString("kem_shared_secret"), java.util.Base64.getEncoder().encodeToString(kem_shared()))
    }

    @Test
    fun every_legacy_version_matches_the_web_output() {
        val legacy = vectors.getJSONArray("legacy")
        assertEquals(12, legacy.length())
        for (index in 0 until legacy.length()) {
            val case = legacy.getJSONObject(index)
            val version = case.getInt("version")
            val mode = case.getString("mode")
            assertEquals("v$version $mode", case.getString("expected_output"), derive(version, mode))
        }
    }

    @Test
    fun missing_version_reads_as_version_one() {
        val legacy = vectors.getJSONArray("legacy")
        for (index in 0 until legacy.length()) {
            val case = legacy.getJSONObject(index)
            if (case.getInt("version") != 1) continue
            val mode = case.getString("mode")
            assertEquals(case.getString("expected_output"), derive(null, mode))
        }
    }

    @Test
    fun unknown_versions_are_refused() {
        val rejected = vectors.getJSONArray("rejected_versions")
        val versions = (0 until rejected.length()).map { rejected.getInt(it) } + listOf(X3dh.READ_VERSION_MAX + 1, Int.MAX_VALUE)
        for (version in versions) {
            assertFalse(X3dh.is_readable_version(version))
            assertThrows(IllegalArgumentException::class.java) { derive(version, "none") }
        }
        assertTrue(X3dh.is_readable_version(null))
        for (version in 1..X3dh.READ_VERSION_MAX) assertTrue(X3dh.is_readable_version(version))
    }
}
