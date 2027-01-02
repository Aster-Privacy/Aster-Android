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
import kotlinx.coroutines.withContext
import org.astermail.android.api.ApiError
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.PublicKeyAlgorithmTags
import org.bouncycastle.bcpg.SymmetricKeyAlgorithmTags
import org.bouncycastle.bcpg.sig.KeyFlags
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.openpgp.PGPSecretKey
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureSubpacketGenerator
import org.bouncycastle.openpgp.operator.bc.BcPBESecretKeyEncryptorBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider
import org.bouncycastle.openpgp.operator.bc.BcPGPKeyPair
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.PgpDecryptor
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.mail.is_permanent_send_failure_cause
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetEncryptorStrictBundleTest {

    private val sender_email = "hello@astermail.org"
    private val recipient_email = "kchaos@aster.cx"

    private lateinit var state_store: RatchetStateStore
    private lateinit var session_key_store: SessionKeyStore
    private lateinit var ratchet_api: RatchetApi
    private lateinit var syncer: RatchetStateSyncer
    private lateinit var keys_api: KeysApi
    private lateinit var identity_pins: RatchetIdentityPinStore

    private lateinit var recipient_identity_b64: String
    private lateinit var bundle: PrekeyBundleResponse
    private lateinit var conversation_id: String

    @Before
    fun setup() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            val flags = secondArg<Int>()
            if (flags and Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        every { Base64.decode(any<String>(), any()) } answers {
            val value = firstArg<String>()
            val flags = secondArg<Int>()
            if (flags and Base64.URL_SAFE != 0) {
                var padded = value
                val mod = padded.length % 4
                if (mod != 0) padded += "=".repeat(4 - mod)
                java.util.Base64.getUrlDecoder().decode(padded)
            } else {
                java.util.Base64.getDecoder().decode(value)
            }
        }

        val sender_identity_kp = RatchetCrypto.generate_p256_keypair()
        val recipient_identity_kp = RatchetCrypto.generate_p256_keypair()
        val recipient_spk_kp = RatchetCrypto.generate_p256_keypair()

        recipient_identity_b64 = RatchetCrypto.b64_encode(recipient_identity_kp.public_raw)
        conversation_id = X3dh.derive_conversation_id(sender_email, recipient_email)

        bundle = PrekeyBundleResponse(
            user_id = "u_1",
            kem_identity_key = recipient_identity_b64,
            signed_prekey = RatchetCrypto.b64_encode(recipient_spk_kp.public_raw),
            signed_prekey_signature = "",
        )

        state_store = mockk(relaxed = true)
        session_key_store = mockk(relaxed = true)
        ratchet_api = mockk(relaxed = true)
        syncer = mockk(relaxed = true)
        keys_api = mockk(relaxed = true)
        identity_pins = mockk(relaxed = true)
        every { identity_pins.lane_key_pin(any()) } returns LaneSenderPin.UNPINNED
        coEvery { identity_pins.accept_bundle_keys(any(), any(), any(), any(), any()) } returns true

        coEvery { state_store.load(any()) } returns null
        every { session_key_store.get_ratchet_identity_public_b64() } returns
            RatchetCrypto.b64_encode(sender_identity_kp.public_raw)
        every { session_key_store.get_ratchet_identity_jwk() } returns to_private_jwk(sender_identity_kp)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle
        every { identity_pins.is_prekey_binding_verified(any()) } returns false
        every { identity_pins.owner_key_pin(any()) } returns null
        coEvery { identity_pins.pin_owner_key_if_absent(any(), any()) } returns true
    }

    @After
    fun teardown() {
        unmockkStatic(Base64::class)
    }

    private fun to_private_jwk(kp: RatchetCrypto.EcKeyPair): String {
        val d = RatchetCrypto.private_to_raw_d(kp.private_key)
        val x = kp.public_raw.copyOfRange(1, 33)
        val y = kp.public_raw.copyOfRange(33, 65)
        return "{\"kty\":\"EC\",\"crv\":\"P-256\",\"x\":\"${RatchetCrypto.b64url_encode(x)}\",\"y\":\"${RatchetCrypto.b64url_encode(y)}\",\"d\":\"${RatchetCrypto.b64url_encode(d)}\"}"
    }

    private fun account_only_directory(): AddressIdentityDirectory {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } coAnswers {
            ratchet_api.fetch_prekey_bundle(firstArg(), secondArg())
        }
        return AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins)
    }

    private fun new_encryptor(strict: Boolean = true): RatchetEncryptor = RatchetEncryptor(
        state_store,
        session_key_store,
        ratchet_api,
        syncer,
        ConversationLocks(),
        keys_api,
        identity_pins,
        account_only_directory(),
        mockk<RatchetSenderKeyHeal>(relaxed = true),
    ).also { it.require_verified_prekey_bundle = strict }

    private val pgp_passphrase = "prekey-binding-fixture"

    private fun generate_pgp_key(): PGPSecretKey {
        val generator = Ed25519KeyPairGenerator()
        generator.init(Ed25519KeyGenerationParameters(java.security.SecureRandom()))
        val key_pair = BcPGPKeyPair(
            PublicKeyAlgorithmTags.EDDSA_LEGACY,
            generator.generateKeyPair(),
            java.util.Date(),
        )
        val digests = BcPGPDigestCalculatorProvider()
        val subpackets = PGPSignatureSubpacketGenerator()
        subpackets.setKeyFlags(false, KeyFlags.CERTIFY_OTHER or KeyFlags.SIGN_DATA)
        return PGPSecretKey(
            PGPSignature.DEFAULT_CERTIFICATION,
            key_pair,
            "Fixture <fixture@astermail.org>",
            digests.get(HashAlgorithmTags.SHA1),
            subpackets.generate(),
            null,
            BcPGPContentSignerBuilder(key_pair.publicKey.algorithm, HashAlgorithmTags.SHA256),
            BcPBESecretKeyEncryptorBuilder(SymmetricKeyAlgorithmTags.AES_256, digests.get(HashAlgorithmTags.SHA256))
                .build(pgp_passphrase.toCharArray()),
        )
    }

    private fun armor(write: (ArmoredOutputStream) -> Unit): String {
        val out = java.io.ByteArrayOutputStream()
        ArmoredOutputStream(out).use(write)
        return out.toString(Charsets.UTF_8.name())
    }

    private fun sign_binding(key: PGPSecretKey, ik: String, spk: String): String {
        val armored = PrekeyBindingSigner.sign_cleartext(
            armored_secret_key = armor { key.encode(it) },
            passphrase = pgp_passphrase.toCharArray(),
            text = PrekeyBindingSigner.canonical_binding(ik, spk),
        )
        return java.util.Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8))
    }

    private fun public_armor(key: PGPSecretKey): String = armor { key.publicKey.encode(it) }

    private fun serve_bundle(signature: String) {
        bundle = bundle.copy(signed_prekey_signature = signature)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.UNCHANGED
    }

    private suspend fun send(strict: Boolean = true): Result<String?> = runCatching {
        new_encryptor(strict).encrypt_confirmed(
            sender_email,
            listOf(recipient_email),
            "hello",
            allow_non_post_quantum = true,
            granted_identities = mapOf(recipient_email to recipient_identity_b64),
        )
    }

    private suspend fun send_without_consent(strict: Boolean = true): Result<String?> = runCatching {
        new_encryptor(strict).encrypt_confirmed(
            sender_email,
            listOf(recipient_email),
            "hello",
            allow_non_post_quantum = false,
        )
    }

    private fun pin_owner(key: PGPSecretKey) {
        every { identity_pins.owner_key_pin(recipient_email) } returns
            PrekeyBindingVerifier.owner_fingerprint(public_armor(key))
    }


    private val fallback_passphrase = "pgp-fallback-fixture"

    private fun is_ratchet_envelope(sealed: String?): Boolean =
        sealed != null && sealed.contains("double_ratchet_v2")

    @Test
    fun `encryptor follows the policy switch by default`() {
        val encryptor = RatchetEncryptor(
            state_store,
            session_key_store,
            ratchet_api,
            syncer,
            ConversationLocks(),
            keys_api,
            identity_pins,
            account_only_directory(),
            mockk<RatchetSenderKeyHeal>(relaxed = true),
        )
        assertEquals(PrekeyBundlePolicy.require_verified_prekey_bundle, encryptor.require_verified_prekey_bundle)
    }

    @Test
    fun `verified bundle uses the ratchet in strict mode`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        assertTrue(is_ratchet_envelope(send().getOrThrow()))
        coVerify(exactly = 1) { identity_pins.record_prekey_binding_verified(recipient_email) }
    }

    @Test
    fun `a coverage check on a first signed bundle writes no pins`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        val coverage = new_encryptor().check_post_quantum_coverage(sender_email, listOf(recipient_email))

        assertTrue(coverage.unavailable.isEmpty())
        coVerify(exactly = 0) { identity_pins.pin_owner_key_if_absent(any(), any()) }
        coVerify(exactly = 0) { identity_pins.record_prekey_binding_verified(any()) }
        coVerify(exactly = 0) { identity_pins.pin_if_absent(any(), any(), any()) }
        coVerify(exactly = 0) { identity_pins.replace_pin(any(), any(), any()) }
        coVerify(exactly = 0) { identity_pins.mark_address_rooted(any(), any()) }
    }

    @Test
    fun `a send after a coverage check still pins the owner key`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))
        val encryptor = new_encryptor()

        encryptor.check_post_quantum_coverage(sender_email, listOf(recipient_email))
        runCatching { encryptor.encrypt_envelope(sender_email, listOf(recipient_email), "hello") }

        coVerify(exactly = 1) { identity_pins.pin_owner_key_if_absent(recipient_email, any()) }
    }

    @Test
    fun `verified bundle without a signed post quantum key is refused once one was seen`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } returns true

        assertTrue(send().exceptionOrNull() is HandshakeFloorRefusedException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `coverage reports a downgrade when a signed post quantum key was seen and is now missing`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } returns true

        val coverage = new_encryptor(true).check_post_quantum_coverage(sender_email, listOf(recipient_email))

        assertEquals(listOf(recipient_email), coverage.missing)
        assertEquals(listOf(recipient_email), coverage.downgraded)
    }

    @Test
    fun `coverage reports a downgrade when the seen signature record cannot be read`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } throws SecurityException("unreadable")

        val coverage = new_encryptor(true).check_post_quantum_coverage(sender_email, listOf(recipient_email))

        assertEquals(listOf(recipient_email), coverage.missing)
        assertEquals(listOf(recipient_email), coverage.downgraded)
    }

    @Test
    fun `signed key policy refuses a verified bundle without a signed post quantum key`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))
        X3dh.require_signed_ratchet_keys = true
        try {
            assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
        } finally {
            X3dh.require_signed_ratchet_keys = false
        }
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `unsigned bundle is refused in strict mode before any state changes`() = runTest {
        serve_bundle("")

        val thrown = send().exceptionOrNull()
        assertTrue(thrown is UnverifiedPrekeyBundleException)
        assertEquals(recipient_email, (thrown as UnverifiedPrekeyBundleException).recipient)
        coVerify(exactly = 0) { state_store.save(any()) }
        coVerify(exactly = 0) { identity_pins.pin_if_absent(any(), any(), any()) }
        coVerify(exactly = 0) { identity_pins.pin_owner_key_if_absent(any(), any()) }
    }

    @Test
    fun `bundle signed by a key the recipient does not publish is refused in strict mode`() = runTest {
        val signer = generate_pgp_key()
        val published = generate_pgp_key()
        serve_bundle(sign_binding(signer, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(published))

        assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `signed bundle whose owner key cannot be fetched is refused in strict mode`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws RuntimeException("offline")

        assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
    }

    @Test
    fun `unsigned bundle for a pinned owner whose key still matches falls back in strict mode`() = runTest {
        val key = generate_pgp_key()
        pin_owner(key)
        serve_bundle("")
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
        coVerify(exactly = 0) { identity_pins.flag_owner_key_change(any(), any(), any()) }
    }

    @Test
    fun `swapped owner key is still refused in strict mode`() = runTest {
        val pinned = generate_pgp_key()
        val swapped = generate_pgp_key()
        pin_owner(pinned)
        serve_bundle(sign_binding(swapped, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(swapped))

        val thrown = send().exceptionOrNull()
        assertTrue(thrown is RecipientKeyUntrustedException)
        coVerify(exactly = 1) { identity_pins.flag_owner_key_change(recipient_email, any(), any()) }
    }

    @Test
    fun `signature over a different prekey is still refused in strict mode`() = runTest {
        val key = generate_pgp_key()
        val other_spk = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        serve_bundle(sign_binding(key, bundle.kem_identity_key, other_spk))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        assertTrue(send().exceptionOrNull() is RecipientKeyUntrustedException)
    }

    @Test
    fun `switch off keeps sending unsigned bundles with the ratchet`() = runTest {
        serve_bundle("")

        assertTrue(is_ratchet_envelope(send(strict = false).getOrThrow()))
    }

    @Test
    fun `switch off keeps sending bundles signed by an unpublished key`() = runTest {
        val signer = generate_pgp_key()
        val published = generate_pgp_key()
        serve_bundle(sign_binding(signer, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(published))

        assertTrue(is_ratchet_envelope(send(strict = false).getOrThrow()))
    }

    @Test
    fun `switch off keeps refusing unsigned bundles for a pinned owner`() = runTest {
        val key = generate_pgp_key()
        pin_owner(key)
        serve_bundle("")
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        assertTrue(send(strict = false).exceptionOrNull() is RecipientKeyUntrustedException)
    }

    @Test
    fun `strict send to an unsigned bundle is sealed with the recipient pgp key`() = runTest {
        serve_bundle("")
        val recipient_key = PgpKeyGenerator.generate("Recipient", recipient_email, fallback_passphrase.toCharArray())
        val sender_key = PgpKeyGenerator.generate("Sender", sender_email, fallback_passphrase.toCharArray())
        val encryptor = new_encryptor()

        val sealed = seal_internal_body_granted(
            recipients = listOf(recipient_email),
            allow_non_post_quantum = true,
            seal_ratchet = {
                encryptor.encrypt_confirmed(sender_email, listOf(recipient_email), "wrapped body", allow_non_post_quantum = true, granted_identities = mapOf(recipient_email to recipient_identity_b64))
            },
            seal_pgp = {
                seal_pgp_for_recipients(
                    recipients = listOf(recipient_email),
                    own_public_key = sender_key.armored_public_key,
                    fetch_public_key = { recipient_key.armored_public_key },
                    is_owner_key_trusted = encryptor::owner_key_matches_pin,
                    require_usable_key = { _, _ -> },
                    require_compared = { },
                    can_encrypt_to = PgpEncryptor::can_encrypt_to,
                    encrypt_and_sign = { keys ->
                        PgpEncryptor.encrypt_and_sign(
                            "wrapped body",
                            keys,
                            sender_key.armored_private_key,
                            fallback_passphrase.toCharArray(),
                        )
                    },
                )
            },
        )

        assertNotNull(sealed)
        assertTrue(sealed!!.startsWith("-----BEGIN PGP"))
        assertEquals(
            "wrapped body",
            PgpDecryptor.decrypt(sealed, recipient_key.armored_private_key, fallback_passphrase.toCharArray()),
        )
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `strict send with no recipient key fails with a missing key error`() = runTest {
        serve_bundle("")
        val sender_key = PgpKeyGenerator.generate("Sender", sender_email, fallback_passphrase.toCharArray())
        val encryptor = new_encryptor()

        val thrown = runCatching {
            seal_internal_body_granted(
                recipients = listOf(recipient_email),
                allow_non_post_quantum = true,
                seal_ratchet = {
                    encryptor.encrypt_confirmed(sender_email, listOf(recipient_email), "wrapped body", allow_non_post_quantum = true, granted_identities = mapOf(recipient_email to recipient_identity_b64))
                },
                seal_pgp = {
                    seal_pgp_for_recipients(
                        recipients = listOf(recipient_email),
                        own_public_key = sender_key.armored_public_key,
                        fetch_public_key = { null },
                        is_owner_key_trusted = encryptor::owner_key_matches_pin,
                        require_usable_key = { _, _ -> },
                        require_compared = { },
                        can_encrypt_to = PgpEncryptor::can_encrypt_to,
                        encrypt_and_sign = { "unused" },
                    )
                },
            )
        }.exceptionOrNull()

        assertTrue(thrown is RecipientPublicKeyMissingException)
    }

    @Test
    fun `pgp fallback refuses an owner key first pinned during the same send`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))
        val encryptor = new_encryptor()

        assertTrue(encryptor.owner_key_matches_pin(recipient_email, public_armor(key)))
        encryptor.encrypt_confirmed(sender_email, listOf(recipient_email), "hello", allow_non_post_quantum = true, granted_identities = mapOf(recipient_email to recipient_identity_b64))

        coVerify(exactly = 1) { identity_pins.pin_owner_key_if_absent(recipient_email, any()) }
        assertTrue(!encryptor.owner_key_matches_pin(recipient_email, public_armor(key)))
    }

    @Test
    fun `pgp fallback refuses a key that does not match the pinned owner`() {
        val pinned = PgpKeyGenerator.generate("Recipient", recipient_email, fallback_passphrase.toCharArray())
        val other = PgpKeyGenerator.generate("Other", recipient_email, fallback_passphrase.toCharArray())
        every { identity_pins.owner_key_pin(recipient_email) } returns
            PrekeyBindingVerifier.owner_fingerprint(pinned.armored_public_key)
        val encryptor = new_encryptor()

        assertTrue(encryptor.owner_key_matches_pin(recipient_email, pinned.armored_public_key))
        assertTrue(!encryptor.owner_key_matches_pin(recipient_email, other.armored_public_key))
    }

    @Test
    fun `a pinned peer that used a post quantum key needs consent before a bundle without one is used`() = runTest {
        serve_bundle("")
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "pinned"
        every { identity_pins.is_post_quantum_established(conversation_id) } returns true

        val failure = send_without_consent(strict = false).exceptionOrNull()

        assertTrue(failure is PostQuantumUnavailableException)
        assertEquals(listOf(recipient_email), (failure as PostQuantumUnavailableException).recipients)
        assertEquals(
            listOf(recipient_email),
            new_encryptor(false).check_post_quantum_coverage(sender_email, listOf(recipient_email)).downgraded,
        )
    }

    @Test
    fun `a pinned peer that used a post quantum key is reachable once the downgrade is confirmed`() = runTest {
        serve_bundle("")
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "pinned"
        every { identity_pins.is_post_quantum_established(conversation_id) } returns true

        assertTrue(is_ratchet_envelope(send(strict = false).getOrThrow()))
    }

    @Test
    fun `a rooted peer that used a post quantum key needs consent before a bundle without one is used`() = runTest {
        serve_bundle("")
        every { identity_pins.is_address_rooted(conversation_id) } returns true
        every { identity_pins.is_post_quantum_established(conversation_id) } returns true

        val failure = send_without_consent(strict = false).exceptionOrNull()

        assertTrue(failure is PostQuantumUnavailableException)
        assertTrue(is_ratchet_envelope(send(strict = false).getOrThrow()))
    }

    private suspend fun send_with_consent(
        encryptor: RatchetEncryptor,
        consent: PostQuantumConsent,
    ): Result<String?> = runCatching {
        withContext(consent) {
            encryptor.encrypt_envelope(sender_email, listOf(recipient_email), "hello", allow_non_post_quantum = true)
        }
    }

    @Test
    fun `consent given for the identity shown in the prompt lets the send through`() = runTest {
        serve_bundle("")
        val encryptor = new_encryptor(false)
        val granted = encryptor.check_post_quantum_coverage(sender_email, listOf(recipient_email)).consent()

        assertEquals(mapOf(recipient_email to recipient_identity_b64), granted)
        assertTrue(is_ratchet_envelope(send_with_consent(encryptor, PostQuantumConsent(granted)).getOrThrow()))
    }

    @Test
    fun `a refused send reports the identity it would have used so the prompt can bind to it`() = runTest {
        serve_bundle("")

        val failure = runCatching {
            new_encryptor(false).encrypt_envelope(
                sender_email,
                listOf(recipient_email),
                "hello",
                allow_non_post_quantum = true,
            )
        }.exceptionOrNull()

        assertTrue(failure is PostQuantumUnavailableException)
        assertEquals(
            mapOf(recipient_email to recipient_identity_b64),
            (failure as PostQuantumUnavailableException).identities,
        )
    }

    private suspend fun refused_send(): PostQuantumUnavailableException {
        val failure = send_without_consent(false).exceptionOrNull()
        assertTrue("expected a refused send but got $failure", failure is PostQuantumUnavailableException)
        return failure as PostQuantumUnavailableException
    }

    @Test
    fun `a refused send for a recipient without a key reports only a missing key`() = runTest {
        serve_bundle("")

        val refusal = refused_send()

        assertEquals(listOf(recipient_email), refusal.recipients)
        assertEquals(emptyList<String>(), refusal.unverified)
        assertEquals(emptyList<String>(), refusal.downgraded)
    }

    @Test
    fun `a refused send for an advertised key that is not signed reports it as unverified`() = runTest {
        val pq_key = RatchetCrypto.b64_encode(RatchetCrypto.ml_kem_768_generate_keypair().public_key)
        bundle = bundle.copy(pq_kem_public_key = pq_key)
        serve_bundle("")

        val refusal = refused_send()

        assertEquals(listOf(recipient_email), refusal.recipients)
        assertEquals(listOf(recipient_email), refusal.unverified)
        assertEquals(emptyList<String>(), refusal.downgraded)
        assertEquals(listOf(recipient_email), refusal.coverage().unverified)
    }

    @Test
    fun `a refused send for an established recipient without a key reports a downgrade`() = runTest {
        serve_bundle("")
        every { identity_pins.is_post_quantum_established(conversation_id) } returns true
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "pinned"

        val refusal = refused_send()

        assertEquals(listOf(recipient_email), refusal.recipients)
        assertEquals(listOf(recipient_email), refusal.downgraded)
        assertEquals(emptyList<String>(), refusal.unverified)
        assertEquals(listOf(recipient_email), refusal.coverage().downgraded)
    }

    @Test
    fun `a refused send on a session whose keys could not be checked reports them as unverified`() = runTest {
        serve_bundle("")
        val saved = mutableListOf<RatchetState>()
        coEvery { state_store.save(capture(saved)) } returns Unit
        assertTrue(is_ratchet_envelope(send(false).getOrThrow()))
        coEvery { state_store.load(conversation_id) } returns saved.last { it.conversation_id == conversation_id }
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } throws java.io.IOException("offline")

        val refusal = refused_send()

        assertEquals(listOf(recipient_email), refusal.recipients)
        assertEquals(listOf(recipient_email), refusal.unverified)
        assertEquals(emptyList<String>(), refusal.downgraded)
    }

    @Test
    fun `a confirmed send with no consent in scope is refused`() = runTest {
        serve_bundle("")
        val encryptor = new_encryptor(false)
        encryptor.check_post_quantum_coverage(sender_email, listOf(recipient_email))

        val failure = runCatching {
            encryptor.encrypt_envelope(sender_email, listOf(recipient_email), "hello", allow_non_post_quantum = true)
        }.exceptionOrNull()

        assertTrue(failure is PostQuantumUnavailableException)
    }

    @Test
    fun `consent given for a different identity is refused and asked again`() = runTest {
        serve_bundle("")
        val other_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

        val failure = send_with_consent(
            new_encryptor(false),
            PostQuantumConsent(mapOf(recipient_email to other_identity)),
        ).exceptionOrNull()

        assertTrue(failure is PostQuantumUnavailableException)
        assertEquals(listOf(recipient_email), (failure as PostQuantumUnavailableException).recipients)
    }

    @Test
    fun `a queued send saved before consent was recorded is refused and asked again`() = runTest {
        serve_bundle("")

        val failure = send_with_consent(
            new_encryptor(false),
            post_quantum_consent_from_row(allow_non_post_quantum = true, consent_json_value = null)!!,
        ).exceptionOrNull()

        assertTrue(failure is PostQuantumUnavailableException)
        assertEquals(listOf(recipient_email), (failure as PostQuantumUnavailableException).recipients)
    }

    @Test
    fun `a pinned peer that never used a post quantum key still gets the ratchet`() = runTest {
        serve_bundle("")
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "pinned"
        every { identity_pins.is_post_quantum_established(conversation_id) } returns false

        assertTrue(is_ratchet_envelope(send(strict = false).getOrThrow()))
    }

    private fun withhold_entry() {
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns null
        every { identity_pins.is_address_rooted(any()) } returns false
        every { identity_pins.pinned_fingerprint(any()) } returns null
    }

    private suspend fun seal_with_fallback(on_pgp: () -> Unit): Result<String?> = runCatching {
        seal_internal_body_granted(
            recipients = listOf(recipient_email),
            allow_non_post_quantum = true,
            seal_ratchet = { without_one_time ->
                new_encryptor().encrypt_confirmed(
                    sender_email,
                    listOf(recipient_email),
                    "hello",
                    true,
                    without_one_time,
                    granted_identities = mapOf(recipient_email to recipient_identity_b64),
                )
            },
            seal_pgp = {
                on_pgp()
                "pgp"
            },
            is_known_recipient = { new_encryptor().is_known_recipient(sender_email, it) },
        )
    }

    @Test
    fun `an unsigned bundle for a pinned recipient is refused instead of sealed with pgp`() = runTest {
        serve_bundle("")
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "pinned"
        var sealed_with_pgp = false

        val result = seal_with_fallback { sealed_with_pgp = true }

        assertTrue(result.exceptionOrNull() is UnverifiedPrekeyBundleException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `an unsigned bundle for a first contact is still sealed with pgp`() = runTest {
        serve_bundle("")
        every { identity_pins.is_address_rooted(any()) } returns false
        every { identity_pins.pinned_fingerprint(any()) } returns null
        var sealed_with_pgp = false

        val result = seal_with_fallback { sealed_with_pgp = true }

        assertEquals("pgp", result.getOrThrow())
        assertTrue(sealed_with_pgp)
    }

    @Test
    fun `a recipient seen for the first time with no entry is sealed with pgp`() = runTest {
        withhold_entry()
        var sealed_with_pgp = false

        val result = seal_with_fallback { sealed_with_pgp = true }

        assertEquals("pgp", result.getOrThrow())
        assertTrue(sealed_with_pgp)
    }

    @Test
    fun `a recipient with an identity pin and no entry is refused instead of sealed with pgp`() = runTest {
        withhold_entry()
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "pinned"
        var sealed_with_pgp = false

        val thrown = seal_with_fallback { sealed_with_pgp = true }.exceptionOrNull()

        assertTrue(thrown is RecipientEntryWithheldException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `an address rooted recipient with no entry is refused instead of sealed with pgp`() = runTest {
        withhold_entry()
        every { identity_pins.is_address_rooted(conversation_id) } returns true
        var sealed_with_pgp = false

        val thrown = seal_with_fallback { sealed_with_pgp = true }.exceptionOrNull()

        assertTrue(thrown is RecipientEntryWithheldException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `a recipient pinned while writing from another alias with no entry is refused`() = runTest {
        withhold_entry()
        every { identity_pins.is_peer_pinned(recipient_email) } returns true
        var sealed_with_pgp = false

        val thrown = seal_with_fallback { sealed_with_pgp = true }.exceptionOrNull()

        assertTrue(thrown is RecipientEntryWithheldException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `a recipient with an owner pin and no entry is refused instead of sealed with pgp`() = runTest {
        withhold_entry()
        every { identity_pins.owner_key_pin(recipient_email) } returns "owner"
        var sealed_with_pgp = false

        val thrown = seal_with_fallback { sealed_with_pgp = true }.exceptionOrNull()

        assertTrue(thrown is RecipientEntryWithheldException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `an unreadable pin store with no entry asks for a retry instead of sealing with pgp`() = runTest {
        withhold_entry()
        every { identity_pins.pinned_fingerprint(conversation_id) } throws IllegalStateException("store")
        var sealed_with_pgp = false

        val thrown = seal_with_fallback { sealed_with_pgp = true }.exceptionOrNull()

        assertTrue(thrown is RecipientLookupUnavailableException)
        assertFalse(is_permanent_send_failure_cause(thrown))
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `an unreadable owner pin next to a stored identity pin is still refused`() = runTest {
        withhold_entry()
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "pinned"
        every { identity_pins.owner_key_pin(recipient_email) } throws IllegalStateException("store")
        var sealed_with_pgp = false

        val thrown = seal_with_fallback { sealed_with_pgp = true }.exceptionOrNull()

        assertTrue(thrown is RecipientEntryWithheldException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `a failed entry lookup for a pinned recipient is retried and never sealed with pgp`() = runTest {
        withhold_entry()
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "pinned"
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } throws ApiError.ServerError(503)
        var sealed_with_pgp = false

        val thrown = seal_with_fallback { sealed_with_pgp = true }.exceptionOrNull()

        assertTrue(thrown is RecipientLookupUnavailableException)
        assertFalse(is_permanent_send_failure_cause(thrown))
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `an unreadable pin store while classifying an entry is not read as an unknown recipient`() = runTest {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns bundle.copy(address_scoped = true)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle.copy(address_scoped = true)
        every { identity_pins.pinned_fingerprint(conversation_id) } throws IllegalStateException("store")
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins)

        val thrown = runCatching {
            directory.resolve_recipient_bundle("kchaos", recipient_email, conversation_id)
        }.exceptionOrNull()

        assertTrue(thrown is RecipientLookupUnavailableException)
    }

    @Test
    fun `an unreadable root flag for an account bundle is not read as unrooted`() = runTest {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns bundle
        every { identity_pins.is_address_rooted(conversation_id) } throws IllegalStateException("store")
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins)

        val thrown = runCatching {
            directory.resolve_recipient_bundle("kchaos", recipient_email, conversation_id)
        }.exceptionOrNull()

        assertTrue(thrown is RecipientLookupUnavailableException)
    }

    private suspend fun seal_to_open_key(standing: AccountKeyStanding, on_pgp: () -> Unit): Result<String?> {
        val served = public_armor(generate_pgp_key())
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns PublicKeyResponse("kchaos", served)
        every { identity_pins.is_peer_pinned(recipient_email) } returns true
        coEvery { identity_pins.hold_unconfirmed_account_key(recipient_email) } returns true
        every { identity_pins.account_key_standing(recipient_email, any()) } returns standing
        val encryptor = new_encryptor()
        return runCatching {
            seal_internal_body_granted(
                recipients = listOf(recipient_email),
                allow_non_post_quantum = true,
                seal_ratchet = {
                    encryptor.encrypt_confirmed(
                        sender_email,
                        listOf(recipient_email),
                        "wrapped body",
                        allow_non_post_quantum = true,
                        granted_identities = mapOf(recipient_email to recipient_identity_b64),
                    )
                },
                seal_pgp = {
                    on_pgp()
                    "pgp"
                },
                is_known_recipient = { encryptor.refuses_account_key(sender_email, it) },
            )
        }
    }

    @Test
    fun `a contact with no published keys is reviewed before the account key is used`() = runTest {
        withhold_entry()
        var sealed_with_pgp = false

        val refused = seal_to_open_key(AccountKeyStanding.UNPROVEN) { sealed_with_pgp = true }.exceptionOrNull()

        assertTrue(refused is AccountKeyReviewException)
        assertTrue((refused as AccountKeyReviewException).fingerprint.isNotBlank())
        assertFalse(sealed_with_pgp)
        assertEquals("pgp", seal_to_open_key(AccountKeyStanding.APPROVED) { sealed_with_pgp = true }.getOrThrow())
        assertTrue(sealed_with_pgp)
    }

    @Test
    fun `an approved account key keeps working until the contact publishes keys again`() = runTest {
        withhold_entry()
        val served = public_armor(generate_pgp_key())
        val fingerprint = PrekeyBindingVerifier.owner_fingerprint(served)!!
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns PublicKeyResponse("kchaos", served)
        val values = java.util.concurrent.ConcurrentHashMap<String, Any>()
        io.mockk.mockkObject(org.astermail.android.storage.SecurePrefs)
        every { org.astermail.android.storage.SecurePrefs.open(any(), any()) } returns map_prefs(values)
        every { session_key_store.get_user_id() } returns "user_1"
        every { session_key_store.get_user_email() } returns sender_email
        identity_pins = RatchetIdentityPinStore(mockk(relaxed = true), session_key_store)
        identity_pins.remember_sender_identity(recipient_email, recipient_identity_b64)
        identity_pins.record(conversation_id, recipient_email, recipient_identity_b64, 1L)
        suspend fun refused() = new_encryptor().refuses_account_key(sender_email, recipient_email)

        assertTrue(runCatching { refused() }.exceptionOrNull() is AccountKeyReviewException)
        assertTrue(identity_pins.approve_account_key("user_1", recipient_email, fingerprint))
        assertFalse(refused())
        identity_pins.settle_account_key("user_1", recipient_email, fingerprint)
        assertFalse(refused())
        identity_pins.remember_account_only(recipient_email, null)
        assertTrue(refused())
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    private fun map_prefs(values: MutableMap<String, Any>): android.content.SharedPreferences {
        val editor = mockk<android.content.SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers { values[firstArg()] = secondArg<String>(); editor }
        every { editor.putBoolean(any(), any()) } answers { values[firstArg()] = secondArg<Boolean>(); editor }
        every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
        every { editor.commit() } returns true
        every { editor.apply() } returns Unit
        val prefs = mockk<android.content.SharedPreferences>()
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers { values[firstArg<String>()] as? String ?: secondArg<String?>() }
        every { prefs.getBoolean(any(), any()) } answers { values[firstArg<String>()] as? Boolean ?: secondArg<Boolean>() }
        every { prefs.contains(any()) } answers { values.containsKey(firstArg<String>()) }
        every { prefs.all } answers { values.toMap() }
        return prefs
    }

    @Test
    fun `a failed lookup asks for no review`() = runTest {
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } throws java.io.IOException("offline")
        var sealed_with_pgp = false

        val refused = seal_to_open_key(AccountKeyStanding.UNPROVEN) { sealed_with_pgp = true }.exceptionOrNull()

        assertFalse(refused is AccountKeyReviewException)
        assertFalse(is_permanent_send_failure_cause(refused))
        assertFalse(sealed_with_pgp)
    }

    private fun open_real_pins(values: MutableMap<String, Any>) {
        io.mockk.mockkObject(org.astermail.android.storage.SecurePrefs)
        every { org.astermail.android.storage.SecurePrefs.open(any(), any()) } returns map_prefs(values)
        every { session_key_store.get_user_id() } returns "user_1"
        every { session_key_store.get_user_email() } returns sender_email
        identity_pins = RatchetIdentityPinStore(mockk(relaxed = true), session_key_store)
    }

    private fun serve_account_key(key: PGPSecretKey): String {
        val served = public_armor(key)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns PublicKeyResponse("kchaos", served)
        return PrekeyBindingVerifier.owner_fingerprint(served)!!
    }

    private fun keep_sessions(): MutableList<RatchetState> {
        val saved = mutableListOf<RatchetState>()
        coEvery { state_store.save(capture(saved)) } returns Unit
        coEvery { state_store.load(any()) } answers { saved.lastOrNull() }
        return saved
    }

    private suspend fun send_with_signed_bundle(key: PGPSecretKey) {
        bundle = bundle.copy(
            signed_prekey_signature = sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey),
        )
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle
        assertTrue(is_ratchet_envelope(send().getOrThrow()))
    }

    private suspend fun assert_reused_without_vouching(sessions: List<RatchetState>, served: String) {
        val ephemeral = sessions.last().bootstrap!!.ephemeral_key
        assertTrue(is_ratchet_envelope(send().getOrThrow()))
        assertEquals(ephemeral, sessions.last().bootstrap!!.ephemeral_key)
        attachment_key_verdict(identity_pins, recipient_email, served, known_contact = false)
        assertEquals(AccountKeyStanding.UNPROVEN, identity_pins.account_key_standing(recipient_email, served))
        assertEquals(served, identity_pins.attachment_key_pin(recipient_email))
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `text saves its key at once and marks the contact once it is accepted`() = runTest {
        for (is_accepted in listOf(false, true)) {
            coEvery { state_store.load(any()) } returns null
            open_real_pins(java.util.concurrent.ConcurrentHashMap())
            val key = generate_pgp_key()
            val served = serve_account_key(key)
            settling_account_keys(identity_pins, "user_1", { sent: Boolean -> sent }) {
                send_with_signed_bundle(key)
                assertFalse(identity_pins.was_sent_to(recipient_email))
                assertEquals(AccountKeyStanding.SAVED, identity_pins.file_key_standing(recipient_email, served))
                is_accepted
            }
            assertEquals(is_accepted, identity_pins.was_sent_to(recipient_email))
            assertEquals(AccountKeyStanding.SAVED, identity_pins.file_key_standing(recipient_email, served))
        }
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `text on a saved session marks the contact as written to`() = runTest {
        for (is_answered in listOf(true, false)) {
            val sessions = keep_sessions()
            open_real_pins(java.util.concurrent.ConcurrentHashMap())
            val key = generate_pgp_key()
            serve_account_key(key)
            send_with_signed_bundle(key)
            val ephemeral = sessions.last().bootstrap!!.ephemeral_key

            open_real_pins(java.util.concurrent.ConcurrentHashMap())
            if (!is_answered) {
                coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")
            }
            assertTrue(is_ratchet_envelope(send(strict = is_answered).getOrThrow()))
            assertEquals(ephemeral, sessions.last().bootstrap!!.ephemeral_key)
            assertTrue(identity_pins.was_sent_to(recipient_email))

            val served = serve_account_key(key)
            assertEquals(
                if (is_answered) AccountKeyStanding.SAVED else AccountKeyStanding.UNPROVEN,
                identity_pins.file_key_standing(recipient_email, served),
            )
            assertEquals(
                AccountKeyStanding.UNPROVEN,
                identity_pins.file_key_standing(recipient_email, "ABCD".repeat(10)),
            )
        }
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `text in a session goes out when a message named another account key`() = runTest {
        coEvery { state_store.load(any()) } returns null
        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        val key = generate_pgp_key()
        val served = serve_account_key(key)
        val sessions = keep_sessions()
        send_with_signed_bundle(key)
        identity_pins.remember_sender_identity(recipient_email, recipient_identity_b64)
        identity_pins.record_owner_evidence(recipient_email, recipient_identity_b64, "ab".repeat(20))
        assertEquals(AccountKeyStanding.UNPROVEN, identity_pins.account_key_standing(recipient_email, served))
        assertEquals(AccountKeyStanding.UNPROVEN, identity_pins.file_key_standing(recipient_email, served))

        val ephemeral = sessions.last().bootstrap!!.ephemeral_key
        for (has_session in listOf(true, false)) {
            if (!has_session) coEvery { state_store.load(any()) } returns null
            var sealed_with_pgp = false
            val sealed = seal_with_fallback { sealed_with_pgp = true }.getOrThrow()
            assertTrue(is_ratchet_envelope(sealed))
            assertFalse(sealed_with_pgp)
            assertEquals(has_session, sessions.last().bootstrap!!.ephemeral_key == ephemeral)
        }
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `signing in again with synced sessions leaves a served account key unproven`() = runTest {
        val key = generate_pgp_key()
        val sessions = keep_sessions()
        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        serve_account_key(key)
        send_with_signed_bundle(key)

        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        val served = serve_account_key(generate_pgp_key())
        assert_reused_without_vouching(sessions, served)
    }

    @Test
    fun `a saved session that cannot be opened leaves a served account key unproven`() = runTest {
        val key = generate_pgp_key()
        coEvery { state_store.load(any()) } returns null
        coEvery { state_store.is_saved(any()) } returns true
        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        val served = serve_account_key(key)
        send_with_signed_bundle(key)

        assertEquals(AccountKeyStanding.UNPROVEN, identity_pins.account_key_standing(recipient_email, served))
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `text to a contact of an earlier account at this address waits for one review`() = runTest {
        for (had_account_key in listOf(true, false)) {
            val key = generate_pgp_key()
            coEvery { state_store.load(any()) } returns null
            open_real_pins(java.util.concurrent.ConcurrentHashMap())
            val served = serve_account_key(key)
            every { session_key_store.get_user_id() } returns "user_0"
            if (had_account_key) {
                identity_pins.pin_owner_key_if_absent(recipient_email, "ABCD".repeat(10))
            } else {
                identity_pins.mark_sent_to(recipient_email, null)
            }
            identity_pins.keep_for_return("user_0", sender_email)
            every { session_key_store.get_user_id() } returns "user_1"
            bundle = bundle.copy(
                signed_prekey_signature = sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey),
            )
            coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle

            repeat(2) {
                val review = send().exceptionOrNull() as AccountKeyReviewException
                assertEquals(served, review.fingerprint)
                assertEquals(AccountKeyReviewKind.UNCONFIRMED, review.kind)
            }
            assertFalse(identity_pins.was_sent_to(recipient_email))

            assertTrue(identity_pins.approve_account_key("user_1", recipient_email, served))
            settling_account_keys(identity_pins, "user_1", { _: Unit -> false }) { send_with_signed_bundle(key) }
            settling_account_keys(identity_pins, "user_1", { _: Unit -> true }) { send_with_signed_bundle(key) }
            assertEquals(AccountKeyStanding.PROVEN, identity_pins.account_key_standing(recipient_email, served))
            assertFalse(identity_pins.awaits_return_review(recipient_email))
            send_with_signed_bundle(key)
        }
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `a contact of an earlier account is not written to until an account key can be reviewed`() = runTest {
        val key = generate_pgp_key()
        val sessions = keep_sessions()
        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        serve_account_key(key)
        send_with_signed_bundle(key)
        val missing = org.astermail.android.api.ApiError.NotFoundError

        for (has_session in listOf(true, false)) {
            open_real_pins(java.util.concurrent.ConcurrentHashMap())
            every { session_key_store.get_user_id() } returns "user_0"
            identity_pins.mark_sent_to(recipient_email, null)
            identity_pins.keep_for_return("user_0", sender_email)
            every { session_key_store.get_user_id() } returns "user_1"
            if (!has_session) sessions.clear()
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws missing

            repeat(2) { assertTrue(send().exceptionOrNull() is RecipientKeyMissingException) }
            assertTrue(identity_pins.awaits_return_review(recipient_email))

            val served = serve_account_key(key)
            assertEquals(served, (send().exceptionOrNull() as AccountKeyReviewException).fingerprint)
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")
            assertTrue(send().exceptionOrNull() is RecipientLookupUnavailableException)
        }
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `text that was sealed but not sent leaves the file review to whoever wrote first`() = runTest {
        val key = generate_pgp_key()
        for (wrote_first in listOf(true, false)) {
            coEvery { state_store.load(any()) } returns null
            open_real_pins(java.util.concurrent.ConcurrentHashMap())
            val served = serve_account_key(key)
            if (wrote_first) identity_pins.remember_sender_identity(recipient_email, recipient_identity_b64)
            repeat(2) {
                settling_account_keys(identity_pins, "user_1", { _: Unit -> false }) { send_with_signed_bundle(key) }
            }

            assertFalse(identity_pins.was_sent_to(recipient_email))
            assertEquals(
                if (wrote_first) AccountKeyStanding.UNPROVEN else AccountKeyStanding.SAVED,
                identity_pins.file_key_standing(recipient_email, served),
            )
            if (wrote_first) {
                assertEquals(AccountKeyReviewKind.FIRST_FILE, identity_pins.file_review_kind(recipient_email, served))
            }
        }
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `text after a first text never uses an unreviewed account key when published keys go missing`() = runTest {
        for (wrote_first in listOf(true, false)) {
            coEvery { state_store.load(any()) } returns null
            open_real_pins(java.util.concurrent.ConcurrentHashMap())
            val key = generate_pgp_key()
            serve_account_key(key)
            if (wrote_first) identity_pins.remember_sender_identity(recipient_email, recipient_identity_b64)
            settling_account_keys(identity_pins, "user_1", { _: Unit -> true }) { send_with_signed_bundle(key) }

            coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns null
            var sealed_with_pgp = false
            assertTrue(seal_with_fallback { sealed_with_pgp = true }.isFailure)
            val refusal = runCatching { new_encryptor().refuses_account_key(sender_email, recipient_email) }
            if (wrote_first) {
                assertTrue(refusal.exceptionOrNull() is AccountKeyReviewException)
            } else {
                assertEquals(true, refusal.getOrThrow())
            }
            assertFalse(sealed_with_pgp)
        }
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `a key first saved for a saved session does not vouch for other addresses`() = runTest {
        val key = generate_pgp_key()
        suspend fun vouches(has_session: Boolean): Boolean {
            coEvery { state_store.load(any()) } returns null
            coEvery { state_store.is_saved(any()) } returns has_session
            open_real_pins(java.util.concurrent.ConcurrentHashMap())
            val served = serve_account_key(key)
            send_with_signed_bundle(key)
            assertEquals(served, identity_pins.owner_key_pin(recipient_email))
            return identity_pins.owner_key_authorizes_siblings(recipient_email, served)
        }

        assertTrue(vouches(has_session = false))
        assertFalse(vouches(has_session = true))
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `a saved session counts when an earlier recipient has no published keys`() = runTest {
        withhold_entry()
        val newcomer = "newcomer@astermail.org"
        coEvery { state_store.load(any()) } returns null
        coEvery { state_store.is_saved(any()) } answers {
            firstArg<String>() == X3dh.derive_conversation_id(sender_email, recipient_email)
        }
        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        val served = serve_account_key(generate_pgp_key())

        val refused = runCatching {
            new_encryptor().encrypt_confirmed(
                sender_email,
                listOf(newcomer, recipient_email),
                "wrapped body",
                allow_non_post_quantum = true,
                granted_identities = emptyMap(),
            )
        }.exceptionOrNull()

        assertTrue(refused.toString(), refused is RecipientEntryMissingException)
        assertEquals(AccountKeyStanding.FIRST_CONTACT, identity_pins.account_key_standing(newcomer, served))
        assertEquals(AccountKeyStanding.UNPROVEN, identity_pins.account_key_standing(recipient_email, served))
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `a session read that fails stops the send and saves no key`() = runTest {
        val key = generate_pgp_key()
        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        serve_account_key(key)
        bundle = bundle.copy(
            signed_prekey_signature = sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey),
        )
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle
        coEvery { state_store.load(any()) } throws IllegalStateException("unreadable")

        val sent = send()

        assertTrue(sent.isFailure || sent.getOrNull() == null)
        assertEquals(null, identity_pins.owner_key_pin(recipient_email))
        assertEquals(null, identity_pins.attachment_key_pin(recipient_email))
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `signing in again with synced sessions and earlier mail leaves a served account key unproven`() = runTest {
        val key = generate_pgp_key()
        val sessions = keep_sessions()
        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        serve_account_key(key)
        send_with_signed_bundle(key)

        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        identity_pins.remember_sender_identity(recipient_email, recipient_identity_b64)
        val served = serve_account_key(key)
        assertEquals(
            AttachmentKeyVerdict.ALLOWED,
            attachment_key_verdict(identity_pins, recipient_email, served, known_contact = true),
        )
        assertEquals(AccountKeyStanding.UNPROVEN, identity_pins.account_key_standing(recipient_email, served))
        assert_reused_without_vouching(sessions, served)
    }

    @Test
    fun `a session kept from an earlier version leaves a served account key unproven`() = runTest {
        val key = generate_pgp_key()
        val sessions = keep_sessions()
        val values = java.util.concurrent.ConcurrentHashMap<String, Any>()
        open_real_pins(values)
        serve_account_key(key)
        send_with_signed_bundle(key)
        values.keys.filter { it.contains("owner") || it.contains("attachkey_") || it.contains("sentto_") }
            .forEach { values.remove(it) }

        val served = serve_account_key(generate_pgp_key())
        assert_reused_without_vouching(sessions, served)
    }

    @Test
    fun `a first text sent without an account key leaves the next served key unproven`() = runTest {
        val sessions = keep_sessions()
        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")
        assertTrue(is_ratchet_envelope(send(strict = false).getOrThrow()))

        val served = serve_account_key(generate_pgp_key())
        val ephemeral = sessions.last().bootstrap!!.ephemeral_key
        assertTrue(is_ratchet_envelope(send(strict = false).getOrThrow()))
        assertEquals(ephemeral, sessions.last().bootstrap!!.ephemeral_key)
        attachment_key_verdict(identity_pins, recipient_email, served, known_contact = false)
        assertEquals(AccountKeyStanding.UNPROVEN, identity_pins.account_key_standing(recipient_email, served))
        assertEquals(AccountKeyStanding.UNPROVEN, identity_pins.file_key_standing(recipient_email, served))
        assertEquals(null, identity_pins.attachment_key_pin(recipient_email))
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    @Test
    fun `a different key served after an approval is reviewed again`() = runTest {
        withhold_entry()
        val approved = serve_account_key(generate_pgp_key())
        open_real_pins(java.util.concurrent.ConcurrentHashMap())
        identity_pins.remember_sender_identity(recipient_email, recipient_identity_b64)
        identity_pins.record(conversation_id, recipient_email, recipient_identity_b64, 1L)
        runCatching { new_encryptor().refuses_account_key(sender_email, recipient_email) }
        identity_pins.approve_account_key("user_1", recipient_email, approved)
        assertFalse(new_encryptor().refuses_account_key(sender_email, recipient_email))
        identity_pins.settle_account_key("user_1", recipient_email, approved)

        val served = serve_account_key(generate_pgp_key())
        assertEquals(AccountKeyStanding.UNPROVEN, identity_pins.account_key_standing(recipient_email, served))
        val refused = runCatching { new_encryptor().refuses_account_key(sender_email, recipient_email) }
            .exceptionOrNull() as? AccountKeyReviewException
        assertEquals(served, refused?.fingerprint)
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }
}
