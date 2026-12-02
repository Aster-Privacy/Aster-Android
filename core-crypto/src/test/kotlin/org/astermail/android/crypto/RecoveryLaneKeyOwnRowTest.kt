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
import java.math.BigInteger
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLaneKey
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class RecoveryLaneKeyOwnRowTest {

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

    private val now = 1_800_000_000L

    private fun identity(): Pair<String, String> {
        val pair = RatchetCrypto.generate_p256_keypair()
        return RatchetCrypto.p256_private_to_jwk(pair.private_key) to RatchetCrypto.b64_encode(pair.public_raw)
    }

    private fun with_high_s(record: String): String {
        val bytes = RatchetCrypto.b64_decode(record)
        val n = ECNamedCurveTable.getByName("P-256").n
        val at = bytes.size - 32
        val s = BigInteger(1, bytes.copyOfRange(at, bytes.size))
        val raw = n.subtract(s).toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        val fixed = ByteArray(32 - raw.size) + raw
        return RatchetCrypto.b64_encode(bytes.copyOfRange(0, at) + fixed)
    }

    @Test
    fun a_record_signed_with_a_high_s_value_is_refused() {
        val (jwk, public) = identity()
        val built = RecoveryLaneKey.generate(jwk, public, now)
        try {
            assertNotNull(RecoveryLaneKey.verify_signature(built.record, public))
            assertNotNull(RecoveryLaneKey.verify_record(built.record, public, now))
            val flipped = with_high_s(built.record)
            assertNull(RecoveryLaneKey.verify_signature(flipped, public))
            assertNull(RecoveryLaneKey.verify_record(flipped, public, now))
        } finally {
            built.secret.wipe()
        }
    }

    @Test
    fun a_private_half_whose_post_quantum_secret_does_not_match_the_record_is_refused() {
        val (jwk, public) = identity()
        val built = RecoveryLaneKey.generate(jwk, public, now)
        val other = RatchetCrypto.ml_kem_768_generate_keypair()
        try {
            val genuine = RecoveryLaneKey.seal_private(jwk, built.record, built.secret)
            assertNotNull(RecoveryLaneKey.open_private(jwk, built.record, genuine)?.also { it.wipe() })
            val mismatched = RecoveryLaneKey.Secret(built.secret.key, built.secret.ec_private.copyOf(), other.secret_key)
            val sealed = RecoveryLaneKey.seal_private(jwk, built.record, mismatched)
            assertNull(RecoveryLaneKey.open_private(jwk, built.record, sealed))
        } finally {
            built.secret.wipe()
        }
    }

    @Test
    fun a_record_for_another_identity_is_refused_by_the_signature_check() {
        val (jwk, public) = identity()
        val (_, other_public) = identity()
        val built = RecoveryLaneKey.generate(jwk, public, now)
        try {
            assertNull(RecoveryLaneKey.verify_signature(built.record, other_public))
        } finally {
            built.secret.wipe()
        }
    }
}
