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

import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSecretKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureGenerator
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPBESecretKeyDecryptorBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactPublicKeyTest {

    private val passphrase = "correct horse battery staple"

    private fun generate(email: String) =
        PgpKeyGenerator.generate("Alice Example", email, passphrase.toCharArray())

    private fun ring(armored: String) =
        PGPPublicKeyRing(PGPUtil.getDecoderStream(armored.byteInputStream()), BcKeyFingerprintCalculator())

    private fun self_signatures(key: PGPPublicKey) =
        key.userIDs.asSequence().toList().flatMap { key.getSignaturesForID(it).asSequence().toList() }

    private fun assert_compact(published_armored: String, copy_armored: String) {
        val published = ring(published_armored)
        val copy = ring(copy_armored)
        val primary = copy.publicKey

        assertArrayEquals(published.publicKey.publicKeyPacket.encodedContents, primary.publicKeyPacket.encodedContents)
        assertEquals(listOf(COMPACT_KEY_USER_ID), primary.userIDs.asSequence().toList())
        assertFalse(primary.userAttributes.hasNext())
        assertFalse(primary.keySignatures.hasNext())
        assertFalse(copy_armored.contains("Alice"))

        val signature = self_signatures(primary).single()
        assertEquals(PGPSignature.POSITIVE_CERTIFICATION, signature.signatureType)
        assertTrue(PgpKeyValidity.strong_hash(signature.hashAlgorithm))
        signature.init(BcPGPContentVerifierBuilderProvider(), primary)
        assertTrue(signature.verifyCertification(COMPACT_KEY_USER_ID, primary))

        val newest = self_signatures(published.publicKey).maxOf { it.creationTime.time }
        val source = self_signatures(published.publicKey).filter { it.creationTime.time == newest }
        assertEquals(newest, signature.creationTime.time)
        assertTrue(
            source.any {
                it.hashedSubPackets.keyFlags == signature.hashedSubPackets.keyFlags &&
                    it.hashedSubPackets.keyExpirationTime == signature.hashedSubPackets.keyExpirationTime
            },
        )

        assertEquals(
            published.publicKeys.asSequence().map { it.keyID }.toList(),
            copy.publicKeys.asSequence().map { it.keyID }.toList(),
        )
        copy.publicKeys.asSequence().filter { !it.isMasterKey }.forEach {
            assertTrue(it.getSignaturesOfType(PGPSignature.SUBKEY_BINDING).hasNext())
        }
    }

    private fun revoke(key: PgpKeyPairResult, user_ids: Boolean): String {
        var published = ring(key.armored_public_key)
        val private_key = PGPSecretKeyRing(
            PGPUtil.getDecoderStream(key.armored_private_key.byteInputStream()),
            BcKeyFingerprintCalculator(),
        ).secretKey.extractPrivateKey(
            BcPBESecretKeyDecryptorBuilder(BcPGPDigestCalculatorProvider()).build(passphrase.toCharArray()),
        )
        val primary = published.publicKey
        val generator = PGPSignatureGenerator(
            BcPGPContentSignerBuilder(primary.algorithm, HashAlgorithmTags.SHA512),
            primary,
        )
        var revoked = primary
        if (user_ids) {
            generator.init(PGPSignature.CERTIFICATION_REVOCATION, private_key)
            primary.userIDs.asSequence().toList().forEach {
                revoked = PGPPublicKey.addCertification(revoked, it, generator.generateCertification(it, primary))
            }
        } else {
            generator.init(PGPSignature.KEY_REVOCATION, private_key)
            revoked = PGPPublicKey.addCertification(primary, generator.generateCertification(primary))
        }
        published = PGPPublicKeyRing.insertPublicKey(published, revoked)
        val out = java.io.ByteArrayOutputStream()
        org.bouncycastle.bcpg.ArmoredOutputStream(out).use { published.encode(it) }
        return out.toString("UTF-8")
    }

    private fun assert_refused_as_revoked(user_ids: Boolean) {
        val key = generate("alice@astermail.org")
        val published = revoke(key, user_ids)

        val refusal = assertThrows(IllegalArgumentException::class.java) {
            build_compact_public_key(published, key.armored_private_key, passphrase.toCharArray())
        }

        assertEquals("compact key source is revoked", refusal.message)
    }

    @Test
    fun copy_is_refused_for_a_revoked_key() = assert_refused_as_revoked(user_ids = false)

    @Test
    fun copy_is_refused_for_a_revoked_user_id() = assert_refused_as_revoked(user_ids = true)

    @Test
    fun copy_keeps_the_key_and_drops_every_address() {
        val key = generate("alice.example@astermail.org")

        val copy = build_compact_public_key(
            key.armored_public_key,
            key.armored_private_key,
            passphrase.toCharArray(),
        )

        assert_compact(key.armored_public_key, copy)
        assertEquals(emptyList<String>(), pgp_key_user_emails(copy).filter { it.contains('@') })
    }

    @Test
    fun copy_follows_the_newest_self_signature() {
        val key = generate("alice@astermail.org")
        Thread.sleep(1_100)
        val updated = requireNotNull(
            add_address_to_pgp_key(
                key.armored_private_key,
                passphrase.toCharArray(),
                "Alice Example",
                "other@astermail.org",
            ),
        )
        val published = PGPSecretKeyRing(
            PGPUtil.getDecoderStream(updated.byteInputStream()),
            BcKeyFingerprintCalculator(),
        )
        val out = java.io.ByteArrayOutputStream()
        org.bouncycastle.bcpg.ArmoredOutputStream(out).use { armored ->
            published.publicKeys.forEach { it.encode(armored) }
        }
        val published_armored = out.toString("UTF-8")

        val copy = build_compact_public_key(published_armored, updated, passphrase.toCharArray())

        assert_compact(published_armored, copy)
    }

    @Test
    fun copy_is_refused_for_another_private_key() {
        val published = generate("alice@astermail.org")
        val other = generate("someone@astermail.org")

        assertThrows(IllegalArgumentException::class.java) {
            build_compact_public_key(published.armored_public_key, other.armored_private_key, passphrase.toCharArray())
        }
    }
}
