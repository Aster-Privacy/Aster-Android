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


package org.astermail.android.auth

import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.security.Security
import java.util.Date
import org.astermail.android.crypto.PgpDecryptor
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.PublicKeyAlgorithmTags
import org.bouncycastle.bcpg.PublicKeyPacket
import org.bouncycastle.bcpg.SymmetricKeyAlgorithmTags
import org.bouncycastle.bcpg.sig.KeyFlags
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openpgp.PGPKeyRingGenerator
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSecretKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureSubpacketGenerator
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPBESecretKeyEncryptorBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider
import org.bouncycastle.openpgp.operator.bc.BcPGPKeyPair
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class IdentityKeyHealTest {

    companion object {
        private const val day_ms = 24L * 60 * 60 * 1000
        private val passphrase = "heal test passphrase".toCharArray()

        @JvmStatic
        @BeforeClass
        fun register_provider() {
            if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
                Security.addProvider(BouncyCastleProvider())
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun key_with_expiry(created: Date, valid_seconds: Long): String {
        val rng = SecureRandom()
        val master_gen = Ed25519KeyPairGenerator().apply { init(Ed25519KeyGenerationParameters(rng)) }
        val sub_gen = X25519KeyPairGenerator().apply { init(X25519KeyGenerationParameters(rng)) }
        val master = BcPGPKeyPair(PublicKeyAlgorithmTags.EDDSA_LEGACY, master_gen.generateKeyPair(), created)
        val sub = BcPGPKeyPair(PublicKeyAlgorithmTags.ECDH, sub_gen.generateKeyPair(), created)
        val master_packets = PGPSignatureSubpacketGenerator().apply {
            setSignatureCreationTime(false, created)
            setKeyFlags(false, KeyFlags.SIGN_DATA or KeyFlags.CERTIFY_OTHER)
            setKeyExpirationTime(false, valid_seconds)
            setPrimaryUserID(false, true)
        }
        val sub_packets = PGPSignatureSubpacketGenerator().apply {
            setSignatureCreationTime(false, created)
            setKeyFlags(false, KeyFlags.ENCRYPT_COMMS or KeyFlags.ENCRYPT_STORAGE)
            setKeyExpirationTime(false, valid_seconds)
        }
        val generator = PGPKeyRingGenerator(
            PGPSignature.POSITIVE_CERTIFICATION,
            master,
            "Heal Test <heal@example.com>",
            BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA1),
            master_packets.generate(),
            null,
            BcPGPContentSignerBuilder(master.publicKey.algorithm, HashAlgorithmTags.SHA512),
            BcPBESecretKeyEncryptorBuilder(
                SymmetricKeyAlgorithmTags.AES_256,
                BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA256),
            ).build(passphrase),
        )
        generator.addSubKey(sub, sub_packets.generate(), null)
        val out = ByteArrayOutputStream()
        ArmoredOutputStream(out).use { generator.generateSecretKeyRing().encode(it) }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun ring_of(armored: String): PGPSecretKeyRing =
        PGPSecretKeyRing(PGPUtil.getDecoderStream(armored.byteInputStream()), BcKeyFingerprintCalculator())

    private fun public_of(armored_private: String): String {
        val out = ByteArrayOutputStream()
        ArmoredOutputStream(out).use { armored ->
            PGPPublicKeyRing(ring_of(armored_private).publicKeys.asSequence().toList()).encode(armored)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun fingerprint_of(armored: String): String =
        ring_of(armored).publicKey.fingerprint.joinToString("") { "%02x".format(it) }

    private fun expired_key(): String {
        val now = System.currentTimeMillis()
        return key_with_expiry(Date(now - 60 * day_ms), 30 * 24 * 60 * 60L)
    }

    @Test
    fun sealable_publishable_identity_key_is_left_alone() {
        PublishedKeyHolder.entries.filter { it == PublishedKeyHolder.IDENTITY_KEY }.forEach { holder ->
            assertEquals(IdentityKeyHeal.NONE, decide_identity_key_heal(holder, IdentityKeyState.PUBLISHABLE, true, false))
            assertEquals(IdentityKeyHeal.NONE, decide_identity_key_heal(holder, IdentityKeyState.PUBLISHABLE, null, false))
        }
    }

    @Test
    fun unsealable_publishable_identity_key_is_republished() {
        assertEquals(
            IdentityKeyHeal.REPUBLISH,
            decide_identity_key_heal(PublishedKeyHolder.IDENTITY_KEY, IdentityKeyState.PUBLISHABLE, false, false),
        )
    }

    @Test
    fun expired_identity_key_is_renewed_even_when_server_says_sealable() {
        assertEquals(
            IdentityKeyHeal.RENEW,
            decide_identity_key_heal(PublishedKeyHolder.IDENTITY_KEY, IdentityKeyState.EXPIRED, true, false),
        )
        assertEquals(
            IdentityKeyHeal.RENEW,
            decide_identity_key_heal(PublishedKeyHolder.IDENTITY_KEY, IdentityKeyState.EXPIRED, null, false),
        )
    }

    @Test
    fun known_bad_identity_key_gets_a_new_key_only_when_it_is_the_published_one() {
        assertEquals(
            IdentityKeyHeal.NEW_KEY,
            decide_identity_key_heal(PublishedKeyHolder.IDENTITY_KEY, IdentityKeyState.KNOWN_BAD, false, false),
        )
        assertEquals(
            IdentityKeyHeal.NONE,
            decide_identity_key_heal(PublishedKeyHolder.NOT_HELD, IdentityKeyState.KNOWN_BAD, false, false),
        )
    }

    @Test
    fun unreadable_identity_key_is_never_touched() {
        PublishedKeyHolder.entries.forEach { holder ->
            assertEquals(
                IdentityKeyHeal.NONE,
                decide_identity_key_heal(holder, IdentityKeyState.UNREADABLE, false, true),
            )
        }
    }

    @Test
    fun previous_key_is_republished_only_when_the_server_identity_matches() {
        assertEquals(
            IdentityKeyHeal.NONE,
            decide_identity_key_heal(PublishedKeyHolder.PREVIOUS_KEY, IdentityKeyState.PUBLISHABLE, true, false),
        )
        assertEquals(
            IdentityKeyHeal.REPUBLISH,
            decide_identity_key_heal(PublishedKeyHolder.PREVIOUS_KEY, IdentityKeyState.PUBLISHABLE, true, true),
        )
        assertEquals(
            IdentityKeyHeal.REPUBLISH,
            decide_identity_key_heal(PublishedKeyHolder.NOT_HELD, IdentityKeyState.PUBLISHABLE, true, false),
        )
    }

    @Test
    fun holder_follows_the_published_fingerprint() {
        assertEquals(PublishedKeyHolder.IDENTITY_KEY, published_key_holder("AB", true, "ab", listOf("cd")))
        assertEquals(PublishedKeyHolder.PREVIOUS_KEY, published_key_holder("CD", true, "ab", listOf(null, "cd")))
        assertEquals(PublishedKeyHolder.NOT_HELD, published_key_holder("EF", true, "ab", listOf("cd")))
        assertEquals(PublishedKeyHolder.IDENTITY_KEY, published_key_holder("EF", false, "ab", listOf("cd")))
        assertEquals(PublishedKeyHolder.IDENTITY_KEY, published_key_holder("EF", true, null, listOf("cd")))
        assertEquals(PublishedKeyHolder.PREVIOUS_KEY, published_key_holder("CD", true, null, listOf("cd")))
    }

    @Test
    fun classification_covers_fresh_expired_soon_expiring_and_unreadable_keys() {
        val now = System.currentTimeMillis()
        val fresh = PgpKeyGenerator.generate("Heal Test", "heal@example.com", passphrase).armored_private_key
        assertEquals(IdentityKeyState.PUBLISHABLE, classify_identity_key(fresh, now))
        assertEquals(IdentityKeyState.EXPIRED, classify_identity_key(expired_key(), now))
        val soon = key_with_expiry(Date(now - day_ms), 4 * 24 * 60 * 60L)
        assertEquals(IdentityKeyState.EXPIRED, classify_identity_key(soon, now))
        val later = key_with_expiry(Date(now - day_ms), 60 * 24 * 60 * 60L)
        assertEquals(IdentityKeyState.PUBLISHABLE, classify_identity_key(later, now))
        assertEquals(IdentityKeyState.UNREADABLE, classify_identity_key("not a key", now))
        assertEquals(IdentityKeyState.UNREADABLE, classify_identity_key(null, now))
    }

    @Test
    fun renewal_keeps_the_fingerprint_removes_expiry_and_old_mail_still_opens() {
        val now = System.currentTimeMillis()
        val old = expired_key()
        val renewed = assertNotNull_return(renew_identity_key_in_place(old, passphrase, now))

        assertEquals(fingerprint_of(old), fingerprint_of(renewed))
        assertEquals(IdentityKeyState.PUBLISHABLE, classify_identity_key(renewed, now))
        assertEquals(IdentityKeyState.PUBLISHABLE, classify_identity_key(renewed, now + 3650 * day_ms))

        val sealed_after = assertNotNull_return(PgpEncryptor.encrypt_to_keys("sealed after renewal", listOf(public_of(renewed))))
        assertEquals(
            "sealed after renewal",
            PgpDecryptor.decrypt_with_own_keys_status(sealed_after, listOf(old), passphrase)?.plaintext,
        )
        assertEquals(
            "sealed after renewal",
            PgpDecryptor.decrypt_with_own_keys_status(sealed_after, listOf(renewed), passphrase)?.plaintext,
        )
    }

    @Test
    fun renewal_refuses_a_wrong_passphrase_and_a_non_key() {
        val now = System.currentTimeMillis()
        assertNull(renew_identity_key_in_place(expired_key(), "wrong".toCharArray(), now))
        assertNull(renew_identity_key_in_place("not a key", passphrase, now))
    }

    @Test
    fun renewed_key_replaces_identity_key_and_keeps_the_old_armor() {
        val vault = JSONObject()
            .put("identity_key", "old-armor")
            .put("previous_keys", JSONArray(listOf("prev-1")))
            .put("legacy_identity_keys", JSONArray(listOf("legacy-1", "old-armor")))
        prepend_renewed_identity_key(vault, "renewed-armor")
        assertEquals("renewed-armor", vault.getString("identity_key"))
        assertEquals(listOf("old-armor", "legacy-1"), json_strings(vault.getJSONArray("legacy_identity_keys")))
        assertEquals(listOf("prev-1"), json_strings(vault.getJSONArray("previous_keys")))
        assertTrue(vault_identity_key_materials(vault).containsAll(listOf("renewed-armor", "old-armor", "legacy-1", "prev-1")))
    }

    @Test
    fun renewing_with_a_long_legacy_list_keeps_every_older_key() {
        val legacy = (1..40).map { "legacy-$it" }
        val vault = JSONObject()
            .put("identity_key", "old-armor")
            .put("legacy_identity_keys", JSONArray(legacy))
        prepend_renewed_identity_key(vault, "renewed-armor")
        assertEquals("renewed-armor", vault.getString("identity_key"))
        assertEquals(listOf("old-armor") + legacy, json_strings(vault.getJSONArray("legacy_identity_keys")))
    }

    @Test
    fun adding_a_new_key_to_a_full_history_keeps_every_older_key() {
        val previous = (1..MAX_PREVIOUS_IDENTITY_KEYS).map { "prev-$it" }
        val vault = JSONObject()
            .put("identity_key", "old-armor")
            .put("previous_keys", JSONArray(previous))
        prepend_new_identity_key(vault, "new-armor")
        assertEquals("old-armor", vault.getString("identity_key"))
        assertEquals(listOf("new-armor") + previous.dropLast(1), json_strings(vault.getJSONArray("previous_keys")))
        assertTrue(vault_identity_key_materials(vault).containsAll(previous + "new-armor" + "old-armor"))
    }

    @Test
    fun new_key_goes_first_in_previous_keys_and_the_identity_key_stays() {
        val vault = JSONObject()
            .put("identity_key", "old-armor")
            .put("previous_keys", JSONArray(listOf("prev-1", "new-armor")))
        prepend_new_identity_key(vault, "new-armor")
        assertEquals("old-armor", vault.getString("identity_key"))
        assertEquals(listOf("new-armor", "prev-1"), json_strings(vault.getJSONArray("previous_keys")))
    }

    @Test
    fun at_rest_seal_opens_with_its_key_and_not_with_another() {
        val recipient_passphrase = "at rest round trip".toCharArray()
        val recipient = PgpKeyGenerator.generate("Recipient", "recipient@example.com", recipient_passphrase)
        val plaintext = JSONObject()
            .put("subject", "pgp at rest round trip")
            .put("body_text", "line one\nline two")
            .put("from_email", "sender@example.com")
            .toString()
        val sealed_armor = checkNotNull(PgpEncryptor.encrypt_to_keys(plaintext, listOf(recipient.armored_public_key)))
        val stored_envelope_b64 = java.util.Base64.getEncoder().encodeToString(sealed_armor.toByteArray(Charsets.UTF_8))

        assertTrue(org.astermail.android.mail.is_server_pgp_seal(stored_envelope_b64, null))
        val armored = String(java.util.Base64.getMimeDecoder().decode(stored_envelope_b64), Charsets.UTF_8)
        assertTrue(armored.trimStart().startsWith("-----BEGIN PGP MESSAGE-----"))
        val opened = PgpDecryptor.decrypt_with_own_keys_status(
            armored,
            listOf(recipient.armored_private_key),
            recipient_passphrase,
        )
        assertEquals(plaintext, opened?.plaintext)

        val other = PgpKeyGenerator.generate("Other", "other@example.com", recipient_passphrase).armored_private_key
        val wrong = PgpDecryptor.decrypt_with_own_keys_status(armored, listOf(other), recipient_passphrase)
        assertNull(wrong?.plaintext)
        assertNotEquals(fingerprint_of(other), fingerprint_of(recipient.armored_private_key))
    }

    private fun <T> assertNotNull_return(value: T?): T {
        assertNotNull(value)
        return value!!
    }
}
