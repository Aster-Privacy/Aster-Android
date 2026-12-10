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

class RatchetEncryptorHandshakeFloorTest {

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
        HandshakeFloorSwitch.enforced_override = null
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
    private fun serve_signed_bundle() {
        val key = generate_pgp_key()
        serve_bundle(sign_binding(key, bundle.kem_identity_key, bundle.signed_prekey))
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", public_armor(key))
    }

    private suspend fun seal_with_fallback(on_pgp: () -> Unit): Result<String?> = runCatching {
        val encryptor = new_encryptor()
        seal_internal_body_granted(
            recipients = listOf(recipient_email),
            allow_non_post_quantum = true,
            seal_ratchet = { without_one_time ->
                encryptor.encrypt_confirmed(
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
            is_known_recipient = { encryptor.is_known_recipient(sender_email, it) },
        )
    }

    private suspend fun seal_with_guarded_fallback(on_pgp: () -> Unit): Result<String?> = runCatching {
        val encryptor = new_encryptor()
        withContext(PostQuantumConsent(mapOf(recipient_email to NO_BUNDLE_IDENTITY))) {
            seal_internal_body(
                recipients = listOf(recipient_email),
                allow_non_post_quantum = true,
                seal_ratchet = { without_one_time ->
                    encryptor.encrypt_confirmed(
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
                is_known_recipient = { encryptor.is_known_recipient(sender_email, it) },
                refuses_classical = { encryptor.refuses_classical_fallback(sender_email, it) },
            )
        }
    }

    @Test
    fun `switch off keeps refusing a dropped post quantum key as an unverified bundle`() = runTest {
        HandshakeFloorSwitch.enforced_override = false
        serve_signed_bundle()
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } returns true

        assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
    }

    @Test
    fun `switch on refuses a dropped post quantum key even with consent granted`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        serve_signed_bundle()
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } returns true

        val thrown = send().exceptionOrNull()
        assertTrue(thrown is HandshakeFloorRefusedException)
        assertEquals(recipient_email, (thrown as HandshakeFloorRefusedException).recipient)
        assertTrue(is_permanent_send_failure_cause(thrown))
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `switch off seals a first contact with a seen post quantum signature with pgp`() = runTest {
        HandshakeFloorSwitch.enforced_override = false
        serve_bundle("")
        every { identity_pins.is_address_rooted(any()) } returns false
        every { identity_pins.pinned_fingerprint(any()) } returns null
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } returns true
        var sealed_with_pgp = false

        val result = seal_with_guarded_fallback { sealed_with_pgp = true }

        assertEquals("pgp", result.getOrThrow())
        assertTrue(sealed_with_pgp)
    }

    @Test
    fun `switch on never seals with pgp once a signed post quantum key was seen`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        serve_bundle("")
        every { identity_pins.is_address_rooted(any()) } returns false
        every { identity_pins.pinned_fingerprint(any()) } returns null
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } returns true
        var sealed_with_pgp = false

        val result = seal_with_guarded_fallback { sealed_with_pgp = true }

        assertTrue(result.exceptionOrNull() is HandshakeFloorRefusedException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `switch on still seals a first contact without a seen post quantum signature with pgp`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        serve_bundle("")
        every { identity_pins.is_address_rooted(any()) } returns false
        every { identity_pins.pinned_fingerprint(any()) } returns null
        every { identity_pins.is_pq_signature_seen(any(), any()) } returns false
        var sealed_with_pgp = false

        val result = seal_with_fallback { sealed_with_pgp = true }

        assertEquals("pgp", result.getOrThrow())
        assertTrue(sealed_with_pgp)
    }

    @Test
    fun `switch on treats an unreadable seen signature record as seen`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        every { identity_pins.is_pq_signature_seen(any(), any()) } throws SecurityException("unreadable")

        assertTrue(new_encryptor().refuses_classical_fallback(sender_email, recipient_email))
    }

    @Test
    fun `the own address never refuses the classical copy`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        every { identity_pins.is_pq_signature_seen(any(), any()) } returns true

        assertFalse(new_encryptor().refuses_classical_fallback(sender_email, sender_email))
        assertTrue(new_encryptor().refuses_classical_fallback(sender_email, recipient_email))
    }

    @Test
    fun `switch off never refuses the classical fallback`() = runTest {
        HandshakeFloorSwitch.enforced_override = false
        every { identity_pins.is_pq_signature_seen(any(), any()) } returns true

        assertFalse(new_encryptor().refuses_classical_fallback(sender_email, recipient_email))
    }

    @Test
    fun `switch off leaves the coverage refusal list empty`() = runTest {
        HandshakeFloorSwitch.enforced_override = false
        serve_signed_bundle()
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } returns true

        val coverage = new_encryptor().check_post_quantum_coverage(sender_email, listOf(recipient_email))

        assertEquals(listOf(recipient_email), coverage.missing)
        assertTrue(coverage.refused.isEmpty())
    }

    @Test
    fun `switch on reports a contact with a seen signature as refused in coverage`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        serve_signed_bundle()
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } returns true

        val coverage = new_encryptor().check_post_quantum_coverage(sender_email, listOf(recipient_email))

        assertEquals(listOf(recipient_email), coverage.refused)
    }

    @Test
    fun `switch off maps a remembered account bound version to an unverified bundle`() = runTest {
        HandshakeFloorSwitch.enforced_override = false
        serve_signed_bundle()
        every { identity_pins.highest_advertised_x3dh_version(recipient_email, conversation_id) } returns HandshakeV5.VERSION

        assertTrue(send().exceptionOrNull() is UnverifiedPrekeyBundleException)
    }

    @Test
    fun `switch on refuses a bundle without account binding after an account bound handshake`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        serve_signed_bundle()
        every { identity_pins.highest_advertised_x3dh_version(recipient_email, conversation_id) } returns HandshakeV5.VERSION
        var sealed_with_pgp = false

        val result = seal_with_guarded_fallback { sealed_with_pgp = true }

        assertTrue(result.exceptionOrNull() is HandshakeFloorRefusedException)
        assertFalse(sealed_with_pgp)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `switch off starts a handshake below a remembered one time bound version`() = runTest {
        HandshakeFloorSwitch.enforced_override = false
        serve_signed_bundle()
        every { identity_pins.highest_advertised_x3dh_version(recipient_email, conversation_id) } returns X3dh.VERSION_ONE_TIME_BOUND

        assertTrue(is_ratchet_envelope(send().getOrThrow()))
    }

    @Test
    fun `switch on refuses a started handshake below the remembered version`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        serve_signed_bundle()
        every { identity_pins.highest_advertised_x3dh_version(recipient_email, conversation_id) } returns X3dh.VERSION_ONE_TIME_BOUND

        assertTrue(send().exceptionOrNull() is HandshakeFloorRefusedException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `switch off remembers the negotiated version of an unsigned advertisement`() = runTest {
        HandshakeFloorSwitch.enforced_override = false
        serve_signed_bundle()

        assertTrue(is_ratchet_envelope(send().getOrThrow()))
        coVerify(exactly = 1) { identity_pins.record_advertised_x3dh_version(recipient_email, conversation_id, any()) }
    }

    @Test
    fun `switch on never raises the remembered version without an account signature`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        serve_signed_bundle()

        assertTrue(is_ratchet_envelope(send().getOrThrow()))
        coVerify(exactly = 0) { identity_pins.record_advertised_x3dh_version(any(), any(), any()) }
    }
}
