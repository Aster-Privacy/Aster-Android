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

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.SecureRandom
import java.util.Base64
import java.util.Date
import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.bcpg.BCPGOutputStream
import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.PublicKeyAlgorithmTags
import org.bouncycastle.bcpg.PublicKeyPacket
import org.bouncycastle.bcpg.SymmetricKeyAlgorithmTags
import org.bouncycastle.bcpg.sig.KeyFlags
import org.bouncycastle.crypto.generators.RSAKeyPairGenerator
import org.bouncycastle.crypto.params.RSAKeyGenerationParameters
import org.bouncycastle.openpgp.PGPKeyRingGenerator
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSecretKey
import org.bouncycastle.openpgp.PGPSecretKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureGenerator
import org.bouncycastle.openpgp.PGPSignatureSubpacketGenerator
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPBESecretKeyDecryptorBuilder
import org.bouncycastle.openpgp.operator.bc.BcPBESecretKeyEncryptorBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider
import org.bouncycastle.openpgp.operator.bc.BcPGPKeyPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrekeyBindingVerifierTest {

    private val alice_public = """-----BEGIN PGP PUBLIC KEY BLOCK-----

xjMEaq6IWRYJKwYBBAHaRw8BAQdAkJUqjVKsRCZhzRWVfregi55vIutiYNaL
cZvSZ/Yubq3NG2FsaWNlIDxhbGljZUBhc3Rlcm1haWwub3JnPsLAEwQTFgoA
hQWCaq6IWQMLCQcJEPUijgWpr9FDRRQAAAAAABwAIHNhbHRAbm90YXRpb25z
Lm9wZW5wZ3Bqcy5vcmf+95ApBWzP1iUQ5TqZo1JwI+AJrOg6ESl3pnSkyaBW
wQUVCggODAQWAAIBAhkBApsDAh4BFiEE0CJfAxGpe0iCXEW19SKOBamv0UMA
AIBZAQD/sVybEsRkpHtQgTEjWHDxPCKHHNb2rk1sPdn65SmbpQD+MzOjtRtB
ILwcXd3P8GRZu3YHO3QdceIBSMCUL/XRPg3OOARqrohZEgorBgEEAZdVAQUB
AQdADXdgHyDUEM2JL334PR51Nw/3OS/Q5+QKK3ZuSzZkThsDAQgHwr4EGBYK
AHAFgmquiFkJEPUijgWpr9FDRRQAAAAAABwAIHNhbHRAbm90YXRpb25zLm9w
ZW5wZ3Bqcy5vcmcbJiG8dmbqLK+lHLArbscsWGMpzcd7KD5aYkpXdpMTmAKb
DBYhBNAiXwMRqXtIglxFtfUijgWpr9FDAADnQAD/bfqDiGuawxnDcfGMCFMm
WqnPyuE1TzgA17iApPdj1Z4A/1ik7Zm7/slKjUjXVatTA32qlXdNT56ax8p8
rbivoagO
=FCov
-----END PGP PUBLIC KEY BLOCK-----
"""

    private val bob_public = """-----BEGIN PGP PUBLIC KEY BLOCK-----

xjMEaq6IWRYJKwYBBAHaRw8BAQdAE1/X0pSyfr4/HTQcrx1eHqof2Kti8WQ/
2f0oF/Pm3nbNF2JvYiA8Ym9iQGFzdGVybWFpbC5vcmc+wsATBBMWCgCFBYJq
rohZAwsJBwkQubxm5t12kdBFFAAAAAAAHAAgc2FsdEBub3RhdGlvbnMub3Bl
bnBncGpzLm9yZ3gpcvdslI5+x84KB05ckRC7Ba+xPRv7vgwIsDF4bFdpBRUK
CA4MBBYAAgECGQECmwMCHgEWIQSVp+9QFGZgxnfZ2zi5vGbm3XaR0AAAAeYA
+QFy5jwd+v8dF/pioFOnntJgEgA3zpJmJF83fUsAlFUgAQClf82HmHo1S2eE
Nb8uz2cWZewKMcpWhJ5tQSbbOGpEAc44BGquiFkSCisGAQQBl1UBBQEBB0Bm
KupT2OAIUUhsZDmzm0Gku1q/1K9HnTEqhsklOjh2IgMBCAfCvgQYFgoAcAWC
aq6IWQkQubxm5t12kdBFFAAAAAAAHAAgc2FsdEBub3RhdGlvbnMub3BlbnBn
cGpzLm9yZ8UvfWSiw6Qz1V5ORrunEBe+cb8+BansxTvM2sQnLf80ApsMFiEE
lafvUBRmYMZ32ds4ubxm5t12kdAAAHT6AP9jk1n819yj7e13PYLtAeLt1vFd
gRKzSyjwC70dx0oKjgEArFHdfXOpF3N8dKZ+VbVNDbxDd7Mp5meU2ARKw0x1
/ww=
=uIrV
-----END PGP PUBLIC KEY BLOCK-----
"""

    private val ik = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
    private val spk = "BwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwc="
    private val pq = "CQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQk="
    private val v1_signature = "LS0tLS1CRUdJTiBQR1AgU0lHTkVEIE1FU1NBR0UtLS0tLQpIYXNoOiBTSEE1MTIKCmFzdGVyLXJhdGNoZXQtcHJla2V5LXYxOkJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUT0uQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjPQotLS0tLUJFR0lOIFBHUCBTSUdOQVRVUkUtLS0tLQoKd3JzRUFSWUtBRzBGZ21xdWlGa0pFUFVpamdXcHI5RkRSUlFBQUFBQUFCd0FJSE5oYkhSQWJtOTBZWFJwCmIyNXpMbTl3Wlc1d1ozQnFjeTV2Y21jSTMvZ2JvbmhCaTNMQW5USDJvWnJ0dERtMjRSMmh5UTRrdWVVeQpwL2UwWkJZaEJOQWlYd01ScVh0SWdseEZ0ZlVpamdXcHI5RkRBQUIxYkFFQThQcGpDanlpWHZZMWxGMSsKZzJXd0FadUNQeHZxbCtvTG1valI5V3ExWFFFQkFLdEx4Y3JjZFFsWWZjV0VkYXg1SkMxMHB5TXdkaFZWCmFPMW9vSzJYT29vSQo9d0J5KwotLS0tLUVORCBQR1AgU0lHTkFUVVJFLS0tLS0K"
    private val v2_signature = "LS0tLS1CRUdJTiBQR1AgU0lHTkVEIE1FU1NBR0UtLS0tLQpIYXNoOiBTSEE1MTIKCmFzdGVyLXJhdGNoZXQtcHJla2V5LXYyOkJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUUVCQVFFQkFRRUJBUT0uQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjSEJ3Y0hCd2NIQndjPS5DUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrSkNRa0pDUWtKQ1FrPQotLS0tLUJFR0lOIFBHUCBTSUdOQVRVUkUtLS0tLQoKd3JzRUFSWUtBRzBGZ21xdWlGa0pFUFVpamdXcHI5RkRSUlFBQUFBQUFCd0FJSE5oYkhSQWJtOTBZWFJwCmIyNXpMbTl3Wlc1d1ozQnFjeTV2Y21lbTFMTFJ1d3FPRms1akM0emJKYmFwaStRRUltU3d1Q3kyWTdZZwowQ0lZOFJZaEJOQWlYd01ScVh0SWdseEZ0ZlVpamdXcHI5RkRBQUFuV1FEK1BkcU4ra1UzZUh2UGUrMVIKUDRNaFdIQk1NZ1h5RUNQeHovS0loRTQrbGVFQSt3UUZLV1dnOCtyVHZVT2lvd2FLZnR4anBNVkVvOU1VCkRlS2dudGp5YjVnQwo9eXowdAotLS0tLUVORCBQR1AgU0lHTkFUVVJFLS0tLS0K"
    private val legacy_signature = "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM="

    private fun armored(field: String): String = String(Base64.getDecoder().decode(field), Charsets.UTF_8)

    private fun rewrap(armored_text: String): String =
        Base64.getEncoder().encodeToString(armored_text.toByteArray(Charsets.UTF_8))

    private fun other_key(): String =
        Base64.getEncoder().encodeToString(ByteArray(65) { 5 })

    @Test
    fun web_v1_signature_verifies_against_the_owner_key() {
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(v1_signature, alice_public, ik, spk),
        )
    }

    @Test
    fun web_v1_signature_verifies_when_the_bundle_also_advertises_a_pq_key() {
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(v1_signature, alice_public, ik, spk, pq),
        )
    }

    @Test
    fun web_v2_signature_verifies_with_the_pq_identity_key() {
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(v2_signature, alice_public, ik, spk, pq),
        )
    }

    @Test
    fun only_a_verified_v2_signature_covers_the_pq_identity_key() {
        val v2 = PrekeyBindingVerifier.verify_binding(v2_signature, alice_public, ik, spk, pq)
        assertEquals(PrekeyBindingResult.VERIFIED, v2.result)
        assertEquals(true, v2.covers_pq_identity)

        val v1 = PrekeyBindingVerifier.verify_binding(v1_signature, alice_public, ik, spk, pq)
        assertEquals(PrekeyBindingResult.VERIFIED, v1.result)
        assertEquals(false, v1.covers_pq_identity)

        val swapped = PrekeyBindingVerifier.verify_binding(v2_signature, alice_public, ik, spk, other_key())
        assertEquals(PrekeyBindingResult.INVALID, swapped.result)
        assertEquals(false, swapped.covers_pq_identity)
    }

    @Test
    fun base64_wrapped_signatures_are_detected_as_pgp() {
        assertTrue(PrekeyBindingVerifier.is_pgp_signature(v1_signature))
        assertTrue(PrekeyBindingVerifier.is_pgp_signature(v2_signature))
        assertTrue(PrekeyBindingVerifier.is_pgp_signature(armored(v1_signature)))
    }

    @Test
    fun legacy_hash_and_blank_signatures_stay_unsigned_legacy() {
        assertFalse(PrekeyBindingVerifier.is_pgp_signature(legacy_signature))
        assertFalse(PrekeyBindingVerifier.is_pgp_signature(""))
        assertEquals(
            PrekeyBindingResult.UNSIGNED_LEGACY,
            PrekeyBindingVerifier.verify(legacy_signature, alice_public, ik, spk),
        )
        assertEquals(
            PrekeyBindingResult.UNSIGNED_LEGACY,
            PrekeyBindingVerifier.verify("", alice_public, ik, spk),
        )
    }

    @Test
    fun raw_armored_signature_still_verifies() {
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(armored(v1_signature), alice_public, ik, spk),
        )
    }

    @Test
    fun url_safe_or_unpadded_key_encoding_is_not_treated_as_tampering() {
        val url_safe_ik = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(Base64.getDecoder().decode(ik))
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(v1_signature, alice_public, url_safe_ik, spk),
        )
    }

    @Test
    fun swapped_signed_prekey_is_invalid() {
        assertEquals(
            PrekeyBindingResult.INVALID,
            PrekeyBindingVerifier.verify(v1_signature, alice_public, ik, other_key()),
        )
    }

    @Test
    fun swapped_identity_key_is_invalid() {
        assertEquals(
            PrekeyBindingResult.INVALID,
            PrekeyBindingVerifier.verify(v2_signature, alice_public, other_key(), spk, pq),
        )
    }

    @Test
    fun swapped_or_stripped_pq_key_under_a_v2_signature_is_invalid() {
        assertEquals(
            PrekeyBindingResult.INVALID,
            PrekeyBindingVerifier.verify(v2_signature, alice_public, ik, spk, other_key()),
        )
        assertEquals(
            PrekeyBindingResult.INVALID,
            PrekeyBindingVerifier.verify(v2_signature, alice_public, ik, spk, null),
        )
    }

    @Test
    fun edited_cleartext_fails_the_signature_check() {
        val text = armored(v1_signature)
        val tampered = text.replace("aster-ratchet-prekey-v1:" + ik, "aster-ratchet-prekey-v1:" + other_key())
        assertTrue(tampered != text)
        assertEquals(
            PrekeyBindingResult.INVALID,
            PrekeyBindingVerifier.verify(rewrap(tampered), alice_public, other_key(), spk),
        )
    }

    @Test
    fun signature_from_a_key_the_recipient_does_not_publish_is_unverifiable_not_invalid() {
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(v1_signature, bob_public, ik, spk),
        )
    }

    private val passphrase = "binding-test".toCharArray()

    private fun rsa_pair(created: Date = Date()): BcPGPKeyPair {
        val generator = RSAKeyPairGenerator()
        generator.init(RSAKeyGenerationParameters(BigInteger.valueOf(65537), SecureRandom(), 2048, 12))
        return BcPGPKeyPair(
            PublicKeyPacket.VERSION_4,
            PublicKeyAlgorithmTags.RSA_GENERAL,
            generator.generateKeyPair(),
            created,
        )
    }

    private fun ring_with_subkey(
        subkey_flags: Int?,
        primary_flags: Int? = KeyFlags.SIGN_DATA or KeyFlags.CERTIFY_OTHER,
    ): PGPSecretKeyRing {
        val master = rsa_pair()
        val generator = PGPKeyRingGenerator(
            PGPSignature.POSITIVE_CERTIFICATION,
            master,
            "owner <owner@astermail.org>",
            BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA1),
            PGPSignatureSubpacketGenerator().apply {
                if (primary_flags != null) setKeyFlags(false, primary_flags)
            }.generate(),
            null,
            BcPGPContentSignerBuilder(master.publicKey.algorithm, HashAlgorithmTags.SHA256),
            BcPBESecretKeyEncryptorBuilder(
                SymmetricKeyAlgorithmTags.AES_256,
                BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA256),
            ).build(passphrase),
        )
        generator.addSubKey(
            rsa_pair(),
            PGPSignatureSubpacketGenerator().apply {
                if (subkey_flags != null) setKeyFlags(false, subkey_flags)
            }.generate(),
            null,
            BcPGPContentSignerBuilder(PublicKeyAlgorithmTags.RSA_GENERAL, HashAlgorithmTags.SHA256),
        )
        return generator.generateSecretKeyRing()
    }

    private fun armor(write: (ArmoredOutputStream) -> Unit): String {
        val out = ByteArrayOutputStream()
        ArmoredOutputStream(out).use(write)
        return out.toString(Charsets.UTF_8.name())
    }

    private fun public_keys(ring: PGPSecretKeyRing): List<PGPPublicKey> = ring.publicKeys.asSequence().toList()

    private fun public_ring(armored_text: String): PGPPublicKeyRing =
        PGPPublicKeyRing(
            PGPUtil.getDecoderStream(armored_text.byteInputStream(Charsets.UTF_8)),
            BcKeyFingerprintCalculator(),
        )

    private fun signed_by_subkey(ring: PGPSecretKeyRing): String =
        signed_with(ring.secretKeys.asSequence().drop(1).first(), Date(), 0L)

    private fun signed_with(
        signer: PGPSecretKey,
        created: Date,
        lifetime_seconds: Long,
        type: Int = PGPSignature.CANONICAL_TEXT_DOCUMENT,
        hash: Int = HashAlgorithmTags.SHA256,
    ): String {
        val generator = PGPSignatureGenerator(
            BcPGPContentSignerBuilder(signer.publicKey.algorithm, hash),
        )
        generator.init(
            type,
            signer.extractPrivateKey(
                BcPBESecretKeyDecryptorBuilder(BcPGPDigestCalculatorProvider()).build(passphrase),
            ),
        )
        generator.setHashedSubpackets(
            PGPSignatureSubpacketGenerator().apply {
                setIssuerKeyID(false, signer.keyID)
                setSignatureCreationTime(false, created)
                if (lifetime_seconds > 0L) setSignatureExpirationTime(false, lifetime_seconds)
            }.generate(),
        )
        val text_bytes = PrekeyBindingSigner.canonical_binding(ik, spk).toByteArray(Charsets.UTF_8)
        generator.update(text_bytes)

        val out = ByteArrayOutputStream()
        val armored = ArmoredOutputStream(out)
        armored.beginClearText(hash)
        armored.write(text_bytes)
        armored.write('\n'.code)
        armored.endClearText()
        val packets = BCPGOutputStream(armored)
        generator.generate().encode(packets)
        packets.flush()
        armored.close()
        return rewrap(out.toString(Charsets.UTF_8.name()).replace("\r\n", "\n"))
    }

    @Test
    fun document_type_and_hash_policy_are_enforced() {
        val ring = ring_with_subkey(KeyFlags.SIGN_DATA)
        val owner = owner_public_of(ring)
        fun check(type: Int, hash: Int) = PrekeyBindingVerifier.verify(
            signed_with(primary_of(ring), Date(), 0L, type, hash), owner, ik, spk,
        )
        assertEquals(PrekeyBindingResult.VERIFIED, check(PGPSignature.BINARY_DOCUMENT, HashAlgorithmTags.SHA512))
        assertEquals(PrekeyBindingResult.UNVERIFIABLE, check(PGPSignature.STAND_ALONE, HashAlgorithmTags.SHA256))
        assertEquals(PrekeyBindingResult.UNVERIFIABLE, check(PGPSignature.CANONICAL_TEXT_DOCUMENT, HashAlgorithmTags.SHA1))
    }

    @Test
    fun only_primary_keys_may_sign_when_usage_flags_are_absent() {
        val ring = ring_with_subkey(null, null)
        val owner = owner_public_of(ring)
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(signed_with(primary_of(ring), Date(), 0L), owner, ik, spk),
        )
        assertEquals(PrekeyBindingResult.UNVERIFIABLE, PrekeyBindingVerifier.verify(signed_by_subkey(ring), owner, ik, spk))
    }

    @Test
    fun a_certify_only_primary_cannot_sign_a_bundle() {
        val ring = ring_with_subkey(KeyFlags.SIGN_DATA, KeyFlags.CERTIFY_OTHER)
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(signed_with(primary_of(ring), Date(), 0L), owner_public_of(ring), ik, spk),
        )
    }

    @Test
    fun signature_from_a_bound_signing_subkey_of_the_owner_key_verifies() {
        val ring = ring_with_subkey(KeyFlags.SIGN_DATA)
        val owner_public = armor { PGPPublicKeyRing(public_keys(ring)).encode(it) }
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(signed_by_subkey(ring), owner_public, ik, spk),
        )
    }

    @Test
    fun signature_from_a_subkey_without_the_signing_flag_is_unverifiable() {
        val ring = ring_with_subkey(KeyFlags.ENCRYPT_COMMS or KeyFlags.ENCRYPT_STORAGE)
        val owner_public = armor { PGPPublicKeyRing(public_keys(ring)).encode(it) }
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(signed_by_subkey(ring), owner_public, ik, spk),
        )
    }

    @Test
    fun signature_from_a_subkey_the_owner_key_never_certified_is_unverifiable() {
        val owner = ring_with_subkey(KeyFlags.SIGN_DATA)
        val other = ring_with_subkey(KeyFlags.SIGN_DATA)
        val grafted = PGPPublicKeyRing(listOf(public_keys(owner)[0], public_keys(other)[1]))
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(signed_by_subkey(other), armor { grafted.encode(it) }, ik, spk),
        )
    }

    @Test
    fun only_the_first_key_in_the_published_block_can_vouch_for_the_bundle() {
        val alice = public_ring(alice_public)
        val bob = public_ring(bob_public)
        val alice_after_bob = armor { bob.encode(it); alice.encode(it) }
        val alice_before_bob = armor { alice.encode(it); bob.encode(it) }
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(v1_signature, alice_after_bob, ik, spk),
        )
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(v1_signature, alice_before_bob, ik, spk),
        )
    }

    @Test
    fun missing_or_garbage_public_key_is_unverifiable_not_invalid() {
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(v1_signature, null, ik, spk),
        )
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(v1_signature, "not a key", ik, spk),
        )
    }

    @Test
    fun truncated_signature_block_is_unverifiable_not_invalid() {
        val text = armored(v1_signature)
        val truncated = text.substring(0, text.indexOf("-----BEGIN PGP SIGNATURE-----") + 40)
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(rewrap(truncated), alice_public, ik, spk),
        )
    }

    private val day_ms = 24L * 60L * 60L * 1000L

    private val day_seconds = 24L * 60L * 60L

    private fun days_from_now(days: Double): Date =
        Date(System.currentTimeMillis() + (days * day_ms).toLong())

    private fun dated_ring(
        created: Date,
        primary_lifetime_seconds: Long,
        subkey_lifetime_seconds: Long,
    ): PGPSecretKeyRing {
        val master = rsa_pair(created)
        val generator = PGPKeyRingGenerator(
            PGPSignature.POSITIVE_CERTIFICATION,
            master,
            "owner <owner@astermail.org>",
            BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA1),
            PGPSignatureSubpacketGenerator().apply {
                setKeyFlags(false, KeyFlags.SIGN_DATA or KeyFlags.CERTIFY_OTHER)
                if (primary_lifetime_seconds > 0L) setKeyExpirationTime(false, primary_lifetime_seconds)
            }.generate(),
            null,
            BcPGPContentSignerBuilder(master.publicKey.algorithm, HashAlgorithmTags.SHA256),
            BcPBESecretKeyEncryptorBuilder(
                SymmetricKeyAlgorithmTags.AES_256,
                BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA256),
            ).build(passphrase),
        )
        generator.addSubKey(
            rsa_pair(created),
            PGPSignatureSubpacketGenerator().apply {
                setKeyFlags(false, KeyFlags.SIGN_DATA)
                if (subkey_lifetime_seconds > 0L) setKeyExpirationTime(false, subkey_lifetime_seconds)
            }.generate(),
            null,
            BcPGPContentSignerBuilder(PublicKeyAlgorithmTags.RSA_GENERAL, HashAlgorithmTags.SHA256),
        )
        return generator.generateSecretKeyRing()
    }

    private fun owner_public_of(ring: PGPSecretKeyRing): String =
        armor { PGPPublicKeyRing(public_keys(ring)).encode(it) }

    private fun primary_of(ring: PGPSecretKeyRing): PGPSecretKey = ring.secretKey

    private fun subkey_of(ring: PGPSecretKeyRing): PGPSecretKey = ring.secretKeys.asSequence().drop(1).first()

    @Test
    fun signature_dated_more_than_a_day_ahead_is_unverifiable() {
        val ring = dated_ring(days_from_now(-3.0), 0L, 0L)
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(
                signed_with(primary_of(ring), days_from_now(2.0), 0L),
                owner_public_of(ring),
                ik,
                spk,
            ),
        )
    }

    @Test
    fun signature_dated_a_few_hours_ahead_still_verifies() {
        val ring = dated_ring(days_from_now(-3.0), 0L, 0L)
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(
                signed_with(primary_of(ring), days_from_now(0.25), 0L),
                owner_public_of(ring),
                ik,
                spk,
            ),
        )
    }

    @Test
    fun signature_made_after_the_primary_key_expired_is_unverifiable() {
        val ring = dated_ring(days_from_now(-3.0), day_seconds, 0L)
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(
                signed_with(primary_of(ring), days_from_now(-1.0), 0L),
                owner_public_of(ring),
                ik,
                spk,
            ),
        )
    }

    @Test
    fun signature_made_after_the_signing_subkey_expired_is_unverifiable() {
        val ring = dated_ring(days_from_now(-3.0), 0L, day_seconds)
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(
                signed_with(subkey_of(ring), days_from_now(-1.0), 0L),
                owner_public_of(ring),
                ik,
                spk,
            ),
        )
    }

    @Test
    fun signature_older_than_the_signing_key_is_unverifiable() {
        val ring = dated_ring(days_from_now(-1.0), 0L, 0L)
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(
                signed_with(primary_of(ring), days_from_now(-2.0), 0L),
                owner_public_of(ring),
                ik,
                spk,
            ),
        )
    }

    @Test
    fun signature_past_its_own_expiration_is_unverifiable() {
        val ring = dated_ring(days_from_now(-3.0), 0L, 0L)
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(
                signed_with(primary_of(ring), days_from_now(-2.0), day_seconds),
                owner_public_of(ring),
                ik,
                spk,
            ),
        )
    }

    @Test
    fun signature_within_its_own_expiration_verifies() {
        val ring = dated_ring(days_from_now(-3.0), 0L, 0L)
        assertEquals(
            PrekeyBindingResult.VERIFIED,
            PrekeyBindingVerifier.verify(
                signed_with(primary_of(ring), days_from_now(-1.0), 2L * day_seconds),
                owner_public_of(ring),
                ik,
                spk,
            ),
        )
    }

    @Test
    fun expired_keys_cannot_verify_newly_presented_bundles() {
        val ring = dated_ring(days_from_now(-3.0), day_seconds, day_seconds)
        val owner_public = owner_public_of(ring)
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(
                signed_with(subkey_of(ring), days_from_now(-2.5), 0L),
                owner_public,
                ik,
                spk,
            ),
        )
        assertEquals(
            PrekeyBindingResult.UNVERIFIABLE,
            PrekeyBindingVerifier.verify(
                signed_with(primary_of(ring), days_from_now(-2.5), 0L),
                owner_public,
                ik,
                spk,
            ),
        )
    }

    @Test
    fun a_forged_signature_dated_in_the_future_is_still_invalid() {
        val ring = dated_ring(days_from_now(-3.0), 0L, 0L)
        val text = armored(signed_with(primary_of(ring), days_from_now(2.0), 0L))
        val tampered = text.replace("aster-ratchet-prekey-v1:" + ik, "aster-ratchet-prekey-v1:" + other_key())
        assertTrue(tampered != text)
        assertEquals(
            PrekeyBindingResult.INVALID,
            PrekeyBindingVerifier.verify(rewrap(tampered), owner_public_of(ring), other_key(), spk),
        )
    }
}
