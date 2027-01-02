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
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.test.runTest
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
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLane
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetEncryptorIdentityPinTest {

    private val sender_email = "hello@astermail.org"
    private val recipient_email = "kchaos@aster.cx"

    private lateinit var state_store: RatchetStateStore
    private lateinit var session_key_store: SessionKeyStore
    private lateinit var ratchet_api: RatchetApi
    private lateinit var syncer: RatchetStateSyncer
    private lateinit var keys_api: KeysApi
    private lateinit var identity_pins: RatchetIdentityPinStore
    private lateinit var sender_key_heal: RatchetSenderKeyHeal

    private lateinit var recipient_identity_b64: String
    private lateinit var bundle: PrekeyBundleResponse
    private lateinit var conversation_id: String
    private lateinit var fixture_owner: PGPSecretKey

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
        sender_key_heal = mockk(relaxed = true)

        coEvery { state_store.load(any()) } returns null
        every { session_key_store.get_ratchet_identity_public_b64() } returns
            RatchetCrypto.b64_encode(sender_identity_kp.public_raw)
        every { session_key_store.get_ratchet_identity_jwk() } returns to_private_jwk(sender_identity_kp)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle
        every { identity_pins.is_prekey_binding_verified(any()) } returns false
        every { identity_pins.owner_key_pin(any()) } returns null
        coEvery { identity_pins.pin_owner_key_if_absent(any(), any()) } returns true

        fixture_owner = generate_pgp_key()
        bundle = bundle.copy(
            signed_prekey_signature = sign_binding(fixture_owner, bundle.kem_identity_key, bundle.signed_prekey),
        )
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(fixture_owner))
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

    private fun new_encryptor(): RatchetEncryptor = RatchetEncryptor(
        state_store,
        session_key_store,
        ratchet_api,
        syncer,
        ConversationLocks(),
        keys_api,
        identity_pins,
        account_only_directory(),
        sender_key_heal,
    )

    @Test
    fun `swapped prekey bundle identity blocks the send`() = runTest {
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.CHANGED

        var thrown: Throwable? = null
        try {
            new_encryptor().encrypt_confirmed(
                sender_email,
                listOf(recipient_email),
                "hello",
                allow_non_post_quantum = true,
                granted_identities = mapOf(recipient_email to recipient_identity_b64),
            )
        } catch (t: Throwable) {
            thrown = t
        }

        assertTrue(thrown is RatchetIdentityPinException)
        assertEquals(recipient_email, (thrown as RatchetIdentityPinException).recipient)
        coVerify(exactly = 0) { state_store.save(any()) }
        coVerify(exactly = 1) {
            identity_pins.flag_identity_change(conversation_id, recipient_email, recipient_identity_b64, any(), true)
        }
    }

    @Test
    fun `a new key without the address mark is checked against the account key and noted`() = runTest {
        every { identity_pins.is_address_rooted(conversation_id) } returns true
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "saved"
        every { identity_pins.fingerprint_of(recipient_identity_b64) } returns "served"
        every { identity_pins.owner_key_pin(any()) } returns
            PrekeyBindingVerifier.owner_fingerprint(public_armor(fixture_owner))

        var thrown: Throwable? = null
        try {
            new_encryptor().encrypt_confirmed(
                sender_email,
                listOf(recipient_email),
                "hello",
                allow_non_post_quantum = true,
                granted_identities = mapOf(recipient_email to recipient_identity_b64),
            )
        } catch (t: Throwable) {
            thrown = t
        }

        assertTrue(thrown is RecipientKeyUntrustedException)
        io.mockk.coVerifyOrder {
            identity_pins.record_identity_proof(recipient_email, recipient_identity_b64, any())
            identity_pins.flag_identity_change(conversation_id, recipient_email, recipient_identity_b64, any(), true)
        }
    }

    private suspend fun send_to_a_new_key(): Throwable? {
        every { identity_pins.is_address_rooted(conversation_id) } returns true
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "saved"
        every { identity_pins.fingerprint_of(recipient_identity_b64) } returns "served"
        every { identity_pins.owner_key_pin(any()) } returns
            PrekeyBindingVerifier.owner_fingerprint(public_armor(fixture_owner))
        return try {
            new_encryptor().encrypt_confirmed(
                sender_email,
                listOf(recipient_email),
                "hello",
                allow_non_post_quantum = true,
                granted_identities = mapOf(recipient_email to recipient_identity_b64),
            )
            null
        } catch (t: Throwable) {
            t
        }
    }

    @Test
    fun `a failed account key lookup stops the send without a note`() = runTest {
        val failures = listOf(
            java.io.IOException("offline"),
            org.astermail.android.api.ApiError.NetworkError,
            org.astermail.android.api.ApiError.ServerError(503),
            org.astermail.android.api.ApiError.RateLimited(),
        )
        for (failure in failures) {
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws failure

            val thrown = send_to_a_new_key()

            assertTrue("$failure", thrown != null && is_lookup_unavailable(thrown))
        }
        coVerify(exactly = 0) { identity_pins.flag_identity_change(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a missing account key shows the prompt with the note`() = runTest {
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
            org.astermail.android.api.ApiError.NotFoundError
        assertTrue(send_to_a_new_key() is RecipientKeyUntrustedException)

        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns PublicKeyResponse("kchaos", "")
        assertTrue(send_to_a_new_key() is RecipientKeyUntrustedException)

        coVerify(exactly = 2) {
            identity_pins.flag_identity_change(conversation_id, recipient_email, recipient_identity_b64, any(), true)
        }
        coVerify(exactly = 0) { identity_pins.record_identity_proof(any(), any(), any()) }
    }

    @Test
    fun `first contact bundle is pinned and sent`() = runTest {
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.FIRST_CONTACT

        val envelope = new_encryptor().encrypt_confirmed(
            sender_email,
            listOf(recipient_email),
            "hello",
            allow_non_post_quantum = true,
            granted_identities = mapOf(recipient_email to recipient_identity_b64),
        )

        assertNotNull(envelope)
        coVerify(exactly = 1) { identity_pins.pin_if_absent(conversation_id, any(), recipient_identity_b64) }
    }

    @Test
    fun `pinned identity that still matches is sent`() = runTest {
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.UNCHANGED

        val envelope = new_encryptor().encrypt_confirmed(
            sender_email,
            listOf(recipient_email),
            "hello",
            allow_non_post_quantum = true,
            granted_identities = mapOf(recipient_email to recipient_identity_b64),
        )

        assertNotNull(envelope)
        coVerify(exactly = 0) { identity_pins.flag_identity_change(any(), any(), any(), any(), any()) }
    }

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

    private suspend fun send(): Result<String?> = runCatching {
        new_encryptor().encrypt_confirmed(
            sender_email,
            listOf(recipient_email),
            "hello",
            allow_non_post_quantum = true,
            granted_identities = mapOf(recipient_email to recipient_identity_b64),
        )
    }

    @Test
    fun `valid prekey signature is verified and sent`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        assertNotNull(send().getOrThrow())
        coVerify(exactly = 1) { identity_pins.record_prekey_binding_verified(recipient_email) }
        coVerify(exactly = 1) {
            identity_pins.pin_owner_key_if_absent(recipient_email, PrekeyBindingVerifier.owner_fingerprint(public_armor(key))!!)
        }
    }

    @Test
    fun `first contact that cannot store the owner pin blocks the send`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))
        coEvery { identity_pins.pin_owner_key_if_absent(any(), any()) } returns false

        val thrown = send().exceptionOrNull()
        assertTrue(thrown is RatchetEncryptionException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `prekey signature over a different signed prekey blocks the send`() = runTest {
        val key = generate_pgp_key()
        val other_spk = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        serve_bundle(sign_binding(key, bundle.kem_identity_key, other_spk))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        val thrown = send().exceptionOrNull()
        assertTrue(thrown is RecipientKeyUntrustedException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `signed bundle whose owner key cannot be fetched falls back to pgp`() = runTest {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws RuntimeException("offline")

        assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
        coVerify(exactly = 0) { state_store.save(any()) }
        coVerify(exactly = 0) { identity_pins.pin_if_absent(any(), any(), any()) }
    }

    @Test
    fun `signature from a key the recipient does not publish falls back to pgp`() = runTest {
        val signer = generate_pgp_key()
        val published = generate_pgp_key()
        serve_bundle(sign_binding(signer, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(published))

        assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
        coVerify(exactly = 0) { state_store.save(any()) }
        coVerify(exactly = 0) { identity_pins.pin_owner_key_if_absent(any(), any()) }
    }

    @Test
    fun `unsigned bundle on first contact falls back to pgp`() = runTest {
        serve_bundle("")

        assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
        coVerify(exactly = 0) { state_store.save(any()) }
        coVerify(exactly = 0) { identity_pins.pin_if_absent(any(), any(), any()) }
        coVerify(exactly = 0) { identity_pins.pin_owner_key_if_absent(any(), any()) }
    }

    private fun pin_owner(key: PGPSecretKey) {
        every { identity_pins.owner_key_pin(recipient_email) } returns
            PrekeyBindingVerifier.owner_fingerprint(public_armor(key))
    }

    @Test
    fun `pinned owner key that still signs the bundle is sent`() = runTest {
        val key = generate_pgp_key()
        pin_owner(key)
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        assertNotNull(send().getOrThrow())
        coVerify(exactly = 0) { identity_pins.flag_owner_key_change(any(), any(), any()) }
    }

    @Test
    fun `server swapping the owner key and bundle together blocks the send`() = runTest {
        val pinned = generate_pgp_key()
        val swapped = generate_pgp_key()
        pin_owner(pinned)
        serve_bundle(sign_binding(swapped, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(swapped))

        val thrown = send().exceptionOrNull()
        assertTrue(thrown is RecipientKeyUntrustedException)
        coVerify(exactly = 0) { state_store.save(any()) }
        coVerify(exactly = 1) {
            identity_pins.flag_owner_key_change(
                recipient_email,
                PrekeyBindingVerifier.owner_fingerprint(public_armor(swapped))!!,
                any(),
            )
        }
    }

    @Test
    fun `unsigned bundle for a pinned owner never uses the ratchet`() = runTest {
        val key = generate_pgp_key()
        pin_owner(key)
        serve_bundle("")
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `unsigned bundle for a pinned owner whose served key changed blocks the send`() = runTest {
        val key = generate_pgp_key()
        pin_owner(key)
        serve_bundle("")
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(generate_pgp_key()))

        assertTrue(send().exceptionOrNull() is RecipientKeyUntrustedException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `bundle signed by another key for a pinned owner blocks the send`() = runTest {
        val key = generate_pgp_key()
        val signer = generate_pgp_key()
        pin_owner(key)
        serve_bundle(sign_binding(signer, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))

        val thrown = send().exceptionOrNull()
        assertTrue(thrown is RecipientKeyUntrustedException)
    }

    @Test
    fun `pinned owner key that cannot be fetched fails closed`() = runTest {
        val key = generate_pgp_key()
        pin_owner(key)
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws RuntimeException("offline")

        val thrown = send().exceptionOrNull()
        assertTrue(thrown is RatchetEncryptionException)
        assertTrue(thrown !is RecipientKeyUntrustedException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    private fun recipient_x3dh_version(envelope: String): Int? {
        val parsed = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString(RatchetEnvelope.serializer(), envelope)
        return parsed.recipients.values.single().x3dh_v
    }

    @Test
    fun `reused session sends the x3dh version its synced bootstrap was created with`() = runTest {
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.UNCHANGED
        val saved = slot<RatchetState>()
        coEvery { state_store.save(capture(saved)) } returns Unit

        val first = send().getOrThrow()
        assertNotNull(first)
        assertEquals(X3dh.VERSION_TRANSCRIPT_BOUND, recipient_x3dh_version(first!!))

        val synced = saved.captured
        synced.bootstrap = synced.bootstrap!!.copy(x3dh_version = X3dh.VERSION_KEY_BOUND)
        coEvery { state_store.load(conversation_id) } returns synced

        val second = send().getOrThrow()
        assertEquals(X3dh.VERSION_KEY_BOUND, recipient_x3dh_version(second!!))
    }

    @Test
    fun `bundle advertising transcript binding bootstraps with x3dh version 2`() = runTest {
        bundle = bundle.copy(x3dh_max_version = 2)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.UNCHANGED
        val saved = slot<RatchetState>()
        coEvery { state_store.save(capture(saved)) } returns Unit

        val first = send().getOrThrow()
        assertEquals(2, recipient_x3dh_version(first!!))
        assertEquals(2, saved.captured.bootstrap?.x3dh_version)

        coEvery { state_store.load(conversation_id) } returns saved.captured
        val second = send().getOrThrow()
        assertEquals(2, recipient_x3dh_version(second!!))
    }

    @Test
    fun `version one advertisement does not lower the transcript floor`() = runTest {
        bundle = bundle.copy(x3dh_max_version = 1)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns bundle
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.UNCHANGED
        val saved = slot<RatchetState>()
        coEvery { state_store.save(capture(saved)) } returns Unit

        val first = send().getOrThrow()
        assertEquals(X3dh.VERSION_TRANSCRIPT_BOUND, recipient_x3dh_version(first!!))
        assertEquals(X3dh.VERSION_TRANSCRIPT_BOUND, saved.captured.bootstrap?.x3dh_version)
    }

    private fun recipient_lane(envelope: String): RecoveryLaneData? {
        val parsed = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString(RatchetEnvelope.serializer(), envelope)
        return parsed.recipients.values.single().recovery
    }

    private suspend fun open_session_then_damage_sender_key(): String {
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.UNCHANGED
        val saved = slot<RatchetState>()
        coEvery { state_store.save(capture(saved)) } returns Unit
        assertNotNull(send().getOrThrow())
        coEvery { state_store.load(conversation_id) } answers { saved.captured }
        val good_jwk = session_key_store.get_ratchet_identity_jwk()!!
        every { session_key_store.get_ratchet_identity_jwk() } returns "{\"kty\":\"EC\"}"
        return good_jwk
    }

    @Test
    fun `a damaged sender identity key is healed before the recovery lane is sealed`() = runTest {
        val good_jwk = open_session_then_damage_sender_key()
        coEvery { sender_key_heal.heal() } answers {
            every { session_key_store.get_ratchet_identity_jwk() } returns good_jwk
            true
        }

        val lane = recipient_lane(send().getOrThrow()!!)

        coVerify(exactly = 1) { sender_key_heal.heal() }
        assertNotNull(lane?.sct)
        assertTrue((lane?.t ?: 0L) > 0L)
    }

    @Test
    fun `a sender identity key that cannot be healed sends without a recovery lane`() = runTest {
        open_session_then_damage_sender_key()
        coEvery { sender_key_heal.heal() } returns false
        mockkObject(RecoveryLane)
        try {
            val envelope = send().getOrThrow()

            assertNotNull(envelope)
            assertNull(recipient_lane(envelope!!))
            coVerify(exactly = 1) { sender_key_heal.heal() }
            verify(exactly = 0) { RecoveryLane.seal_unbound(any(), any(), any(), any()) }
        } finally {
            unmockkObject(RecoveryLane)
        }
    }

    @Test
    fun `a heal that returns the same damaged key sends without a recovery lane`() = runTest {
        open_session_then_damage_sender_key()
        coEvery { sender_key_heal.heal() } returns true
        mockkObject(RecoveryLane)
        try {
            val envelope = send().getOrThrow()

            assertNull(recipient_lane(envelope!!))
            verify(exactly = 0) { RecoveryLane.seal_unbound(any(), any(), any(), any()) }
        } finally {
            unmockkObject(RecoveryLane)
        }
    }

    @Test
    fun `a recovery lane that cannot be sealed is reported as a lane seal failure`() = runTest {
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.UNCHANGED
        mockkObject(RecoveryLane)
        try {
            every { RecoveryLane.seal(any(), any(), any(), any(), any(), any()) } throws
                IllegalArgumentException("seal failed")

            assertTrue(send().exceptionOrNull() is RecoveryLaneSealFailedException)
            coVerify(exactly = 0) { state_store.save(any()) }
        } finally {
            unmockkObject(RecoveryLane)
        }
    }

    @Test
    fun `a refused recipient lane key still blocks the send`() = runTest {
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.UNCHANGED
        mockkObject(RecoveryLane)
        try {
            every { RecoveryLane.seal(any(), any(), any(), any(), any(), any()) } throws
                RecipientLaneKeyRejectedException(recipient_email)

            assertTrue(send().exceptionOrNull() is RecipientLaneKeyRejectedException)
        } finally {
            unmockkObject(RecoveryLane)
        }
    }

    private suspend fun open_session() {
        every { identity_pins.fingerprint_of(any()) } answers { firstArg<String?>()?.let { "fp:$it" } }
        every { identity_pins.pinned_fingerprint(any()) } returns "fp:$recipient_identity_b64"
        serve_bundle(bundle.signed_prekey_signature)
        val saved = mutableListOf<RatchetState>()
        coEvery { state_store.save(capture(saved)) } answers { }
        assertNotNull(send().getOrThrow())
        assertEquals(recipient_identity_b64, saved.last().bootstrap?.recipient_identity_key)
        coEvery { state_store.load(any()) } answers {
            saved.last().let { it.copy(dh_keypair = it.dh_keypair.copy()) }
        }
    }

    private suspend fun send_plain(): Result<String?> = runCatching {
        new_encryptor().encrypt_confirmed(sender_email, listOf(recipient_email), "again", allow_non_post_quantum = true)
    }

    private fun header_number(envelope: String): Int =
        org.json.JSONObject(envelope).getJSONObject("recipients").let { it.getJSONObject(it.keys().next()) }
            .getJSONObject("header").getInt("message_number")

    @Test
    fun `an open session to a key other than the saved one stops the send`() = runTest {
        open_session()
        every { identity_pins.pinned_fingerprint(any()) } returns "fp:newer"
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns IdentityPinOutcome.CHANGED

        assertTrue(send_plain().exceptionOrNull() is RatchetIdentityPinException)
    }

    @Test
    fun `an open session to the saved key is reused`() = runTest {
        open_session()

        assertEquals(1, header_number(send_plain().getOrThrow()!!))
    }

    @Test
    fun `an open session waits for a comparison`() = runTest {
        open_session()
        every { identity_pins.requires_comparison(any(), any()) } returns true

        assertTrue(send_plain().exceptionOrNull() is RecipientComparisonRequiredException)
    }

    @Test
    fun `a new session waits for a comparison`() = runTest {
        every { identity_pins.evaluate(conversation_id, any(), recipient_identity_b64) } returns
            IdentityPinOutcome.UNCHANGED
        every { identity_pins.requires_comparison(any(), any()) } returns true

        assertTrue(send().exceptionOrNull() is RecipientComparisonRequiredException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `an open session to another accepted key of the contact is reused`() = runTest {
        open_session()
        every { identity_pins.pinned_fingerprint(any()) } returns "fp:sibling"

        assertEquals(1, header_number(send_plain().getOrThrow()!!))
    }
}
