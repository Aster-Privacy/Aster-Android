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
import kotlinx.serialization.json.Json
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLaneKey
import org.astermail.android.storage.SessionKeyStore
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetRecoveryLanePqTest {

    private val sender_email = "hello@astermail.org"
    private val recipient_email = "kchaos@aster.cx"
    private val pgp_passphrase = "recovery-lane-fixture"
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var state_store: RatchetStateStore
    private lateinit var session_key_store: SessionKeyStore
    private val account_a = "account-a"
    private val account_b = "account-b"
    private var active_account: String? = account_a
    private lateinit var ratchet_api: RatchetApi
    private lateinit var syncer: RatchetStateSyncer
    private lateinit var keys_api: KeysApi
    private lateinit var identity_pins: RatchetIdentityPinStore

    private val states = mutableMapOf<String, RatchetState>()
    private lateinit var conversation_id: String
    private lateinit var identity_b64: String
    private lateinit var recipient_identity_jwk: String
    private lateinit var spk_b64: String
    private lateinit var pq_identity_b64: String
    private lateinit var owner_key: PGPSecretKey

    @Before
    fun setup() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            if (secondArg<Int>() and Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        every { Base64.decode(any<String>(), any()) } answers {
            val value = firstArg<String>()
            if (secondArg<Int>() and Base64.URL_SAFE != 0) {
                val mod = value.length % 4
                java.util.Base64.getUrlDecoder().decode(if (mod == 0) value else value + "=".repeat(4 - mod))
            } else {
                java.util.Base64.getDecoder().decode(value)
            }
        }

        val sender_identity = RatchetCrypto.generate_p256_keypair()
        val recipient_identity = RatchetCrypto.generate_p256_keypair()
        recipient_identity_jwk = to_private_jwk(recipient_identity)
        identity_b64 = RatchetCrypto.b64_encode(recipient_identity.public_raw)
        RecoveryLaneKeyStore.clear()
        RecoveryLaneDrops.clear_all()
        spk_b64 = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        pq_identity_b64 = RatchetCrypto.b64_encode(RatchetCrypto.ml_kem_768_generate_keypair().public_key)
        conversation_id = X3dh.derive_conversation_id(sender_email, recipient_email)
        owner_key = generate_pgp_key()

        state_store = mockk(relaxed = true)
        session_key_store = mockk(relaxed = true)
        ratchet_api = mockk(relaxed = true)
        syncer = mockk(relaxed = true)
        keys_api = mockk(relaxed = true)
        identity_pins = mockk(relaxed = true)
        every { identity_pins.lane_key_pin(any()) } returns LaneSenderPin.UNPINNED
        coEvery { identity_pins.accept_bundle_keys(any(), any(), any(), any(), any()) } returns true

        coEvery { state_store.load(any()) } answers { states[firstArg()] }
        coEvery { state_store.save(any()) } answers {
            val state = firstArg<RatchetState>()
            states[state.conversation_id] = state
        }
        every { session_key_store.get_ratchet_identity_public_b64() } returns
            RatchetCrypto.b64_encode(sender_identity.public_raw)
        every { session_key_store.get_ratchet_identity_jwk() } returns to_private_jwk(sender_identity)
        active_account = account_a
        every { session_key_store.get_user_id() } answers { active_account }
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", armor { owner_key.publicKey.encode(it) })
        every { identity_pins.evaluate(conversation_id, any(), identity_b64) } returns IdentityPinOutcome.UNCHANGED
        every { identity_pins.is_prekey_binding_verified(any()) } returns false
        every { identity_pins.owner_key_pin(any()) } returns null
        coEvery { identity_pins.pin_owner_key_if_absent(any(), any()) } returns true
    }

    @After
    fun teardown() {
        RecoveryLaneKeyStore.clear()
        RecoveryLaneDrops.clear_all()
        unmockkStatic(Base64::class)
    }

    private fun to_private_jwk(kp: RatchetCrypto.EcKeyPair): String {
        val d = RatchetCrypto.private_to_raw_d(kp.private_key)
        val x = kp.public_raw.copyOfRange(1, 33)
        val y = kp.public_raw.copyOfRange(33, 65)
        return "{\"kty\":\"EC\",\"crv\":\"P-256\",\"x\":\"${RatchetCrypto.b64url_encode(x)}\",\"y\":\"${RatchetCrypto.b64url_encode(y)}\",\"d\":\"${RatchetCrypto.b64url_encode(d)}\"}"
    }

    private fun generate_pgp_key(): PGPSecretKey {
        val generator = Ed25519KeyPairGenerator()
        generator.init(Ed25519KeyGenerationParameters(java.security.SecureRandom()))
        val key_pair = BcPGPKeyPair(PublicKeyAlgorithmTags.EDDSA_LEGACY, generator.generateKeyPair(), java.util.Date())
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

    private fun serve_bundle(post_quantum: Boolean) {
        val text = if (post_quantum) {
            PrekeyBindingSigner.canonical_binding_v2(identity_b64, spk_b64, pq_identity_b64)
        } else {
            PrekeyBindingSigner.canonical_binding(identity_b64, spk_b64)
        }
        val armored = PrekeyBindingSigner.sign_cleartext(
            armored_secret_key = armor { owner_key.encode(it) },
            passphrase = pgp_passphrase.toCharArray(),
            text = text,
        )
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns PrekeyBundleResponse(
            user_id = "u_1",
            kem_identity_key = identity_b64,
            signed_prekey = spk_b64,
            signed_prekey_signature = java.util.Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8)),
            pq_kem_public_key = if (post_quantum) pq_identity_b64 else null,
        )
    }

    private fun account_only_directory(): AddressIdentityDirectory {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } coAnswers {
            ratchet_api.fetch_prekey_bundle(firstArg(), secondArg())
        }
        return AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins)
    }

    private suspend fun send(granted: Boolean = false): RatchetRecipientData {
        val envelope = RatchetEncryptor(
            state_store,
            session_key_store,
            ratchet_api,
            syncer,
            ConversationLocks(),
            keys_api,
            identity_pins,
            account_only_directory(),
            mockk<RatchetSenderKeyHeal>(relaxed = true),
        ).encrypt_confirmed(
            sender_email,
            listOf(recipient_email),
            "hello",
            allow_non_post_quantum = true,
            granted_identities = if (granted) mapOf(recipient_email to identity_b64) else null,
        )
        return json.decodeFromString(RatchetEnvelope.serializer(), envelope!!).recipients.getValue(recipient_email)
    }

    private fun claims_post_quantum_with_classical_lane(data: RatchetRecipientData): Boolean =
        data.pq_ciphertext != null && data.recovery?.kem_ct == null

    @Test
    fun `first post-quantum message seals a post-quantum recovery lane`() = runTest {
        serve_bundle(post_quantum = true)

        val first = send()

        assertNotNull(first.pq_ciphertext)
        assertNotNull(first.recovery?.kem_ct)
    }

    @Test
    fun `later bundle without the pq key keeps the post-quantum lane`() = runTest {
        serve_bundle(post_quantum = true)
        send()
        serve_bundle(post_quantum = false)

        val second = send()

        assertNotNull(second.pq_ciphertext)
        assertNotNull(second.recovery?.kem_ct)
    }

    @Test
    fun `session that lost its pq key never pairs a pq body with a classical lane`() = runTest {
        serve_bundle(post_quantum = true)
        send()
        val state = states.getValue(conversation_id)
        state.bootstrap = state.bootstrap!!.copy(recipient_pq_identity_key = null)
        serve_bundle(post_quantum = false)

        val second = runCatching { send() }

        second.onSuccess { assertFalse(claims_post_quantum_with_classical_lane(it)) }
    }

    @Test
    fun `classical session restarts as post-quantum once the recipient advertises a pq key`() = runTest {
        serve_bundle(post_quantum = false)
        val first = send()
        assertNull(first.pq_ciphertext)
        serve_bundle(post_quantum = true)

        val second = send()
        val third = send()

        assertNotNull(second.pq_ciphertext)
        assertNotNull(second.recovery?.kem_ct)
        assertNotEquals(first.ephemeral_key, second.ephemeral_key)
        assertEquals(second.ephemeral_key, third.ephemeral_key)
        assertFalse(claims_post_quantum_with_classical_lane(third))
    }

    private fun serve_lane_key() {
        val built = RecoveryLaneKey.generate(recipient_identity_jwk, identity_b64, System.currentTimeMillis() / 1000)
        built.secret.wipe()
        coEvery { ratchet_api.fetch_lane_key(identity_b64, recipient_email) } returns built.record
    }

    @Test
    fun `published lane key seals a keyed lane and pins the address`() = runTest {
        serve_bundle(post_quantum = true)
        serve_lane_key()

        val first = send()

        assertEquals(2, first.recovery?.v)
        assertNotNull(first.recovery?.lk)
        assertNull(first.recovery?.ciphertext)
        coVerify { identity_pins.pin_lane_key(recipient_email) }
    }

    @Test
    fun `pinned address without a lane key omits the lane instead of sealing v1`() = runTest {
        serve_bundle(post_quantum = true)
        coEvery { ratchet_api.fetch_lane_key(any(), any()) } returns null
        every { identity_pins.lane_key_pin(recipient_email) } returns LaneSenderPin.PINNED

        val first = send()

        assertNotNull(first.pq_ciphertext)
        assertNull(first.recovery)
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))
    }

    @Test
    fun `a dropped lane clears only when the compose that showed the notice sends with the key back`() = runTest {
        serve_bundle(post_quantum = true)
        coEvery { ratchet_api.fetch_lane_key(any(), any()) } returns null
        every { identity_pins.lane_key_pin(recipient_email) } returns LaneSenderPin.PINNED
        send()
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))

        RecoveryLaneKeyStore.clear()
        serve_lane_key()
        send()
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))

        RecoveryLaneDrops.mark_shown(account_a, "compose-a", listOf(recipient_email))
        send()
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))

        RecoveryLaneDrops.holding(account_a, "compose-b", listOf(recipient_email)) { send() }
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))

        RecoveryLaneDrops.holding(account_a, "compose-a", listOf(recipient_email)) { send() }
        assertFalse(RecoveryLaneDrops.is_dropped(account_a, recipient_email))
    }

    @Test
    fun `a dropped lane stays with the account that sent it`() = runTest {
        serve_bundle(post_quantum = true)
        coEvery { ratchet_api.fetch_lane_key(any(), any()) } returns null
        every { identity_pins.lane_key_pin(recipient_email) } returns LaneSenderPin.PINNED
        send()
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))
        assertFalse(RecoveryLaneDrops.is_dropped(account_b, recipient_email))

        active_account = account_b
        RecoveryLaneKeyStore.clear()
        serve_lane_key()
        RecoveryLaneDrops.mark_shown(account_b, "compose-b", listOf(recipient_email))
        RecoveryLaneDrops.holding(account_b, "compose-b", listOf(recipient_email)) { send() }
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))

        RecoveryLaneDrops.clear_account(account_b)
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))
    }

    @Test
    fun `a dropped lane files under the account that queued the send after a switch`() = runTest {
        serve_bundle(post_quantum = true)
        coEvery { ratchet_api.fetch_lane_key(any(), any()) } returns null
        every { identity_pins.lane_key_pin(recipient_email) } answers {
            active_account = account_b
            LaneSenderPin.PINNED
        }

        val refused = runCatching { with_queued_send_owner(account_a) { send() } }.exceptionOrNull()

        assertTrue(refused is QueuedSendOwnerChangedException)
        coVerify(exactly = 0) { state_store.save(any()) }
        coVerify(exactly = 0) { syncer.sync(any(), any()) }
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))
        assertFalse(RecoveryLaneDrops.is_dropped(account_b, recipient_email))
    }

    private fun assert_refused_before_write(refused: Throwable?) {
        assertTrue(refused is QueuedSendOwnerChangedException)
        coVerify(exactly = 0) { state_store.save(any()) }
        coVerify(exactly = 0) { syncer.sync(any(), any()) }
    }

    private fun switch_during_lane_key_fetch() {
        val built = RecoveryLaneKey.generate(recipient_identity_jwk, identity_b64, System.currentTimeMillis() / 1000)
        built.secret.wipe()
        coEvery { ratchet_api.fetch_lane_key(identity_b64, recipient_email) } coAnswers {
            active_account = account_b
            built.record
        }
    }

    @Test
    fun `a switch while the lane key loads stops a queued send before it is stored or synced`() = runTest {
        serve_bundle(post_quantum = true)
        switch_during_lane_key_fetch()

        val refused = runCatching { with_queued_send_owner(account_a) { send() } }.exceptionOrNull()

        assert_refused_before_write(refused)
    }

    @Test
    fun `a switch while the lane key loads stops an immediate send before it is stored or synced`() = runTest {
        serve_bundle(post_quantum = true)
        switch_during_lane_key_fetch()

        val refused = runCatching { send() }.exceptionOrNull()

        assert_refused_before_write(refused)
    }

    @Test
    fun `a switch while the session loads never claims the recipient bundle`() = runTest {
        serve_bundle(post_quantum = true)
        serve_lane_key()
        coEvery { state_store.load(any()) } answers {
            active_account = account_b
            states[firstArg()]
        }

        val refused = runCatching { with_queued_send_owner(account_a) { send(granted = true) } }.exceptionOrNull()

        assert_refused_before_write(refused)
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), recipient_email) }
        coVerify(exactly = 0) { ratchet_api.fetch_address_prekey_bundle(any(), recipient_email) }
    }

    @Test
    fun `a switch while the recipient bundle loads stops an immediate send before the handshake`() = runTest {
        serve_bundle(post_quantum = true)
        serve_lane_key()
        val served = ratchet_api.fetch_prekey_bundle("u", recipient_email)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } coAnswers {
            if (secondArg<String>() == recipient_email) active_account = account_b
            served
        }

        val refused = runCatching { send(granted = true) }.exceptionOrNull()

        assert_refused_before_write(refused)
        coVerify(exactly = 0) { ratchet_api.fetch_lane_key(any(), any()) }
    }

    @Test
    fun `a queued send is never sealed once the session holds another account`() = runTest {
        serve_bundle(post_quantum = true)
        coEvery { ratchet_api.fetch_lane_key(any(), any()) } returns null
        every { identity_pins.lane_key_pin(recipient_email) } returns LaneSenderPin.PINNED
        active_account = account_b

        val refused = runCatching { with_queued_send_owner(account_a) { send() } }.exceptionOrNull()

        assertTrue(refused is QueuedSendOwnerChangedException)
        coVerify(exactly = 0) { state_store.save(any()) }
        assertFalse(RecoveryLaneDrops.is_dropped(account_a, recipient_email))
        assertFalse(RecoveryLaneDrops.is_dropped(account_b, recipient_email))
    }

    @Test
    fun `a queued send still seals when the session account matches`() = runTest {
        serve_bundle(post_quantum = true)
        coEvery { ratchet_api.fetch_lane_key(any(), any()) } returns null
        every { identity_pins.lane_key_pin(recipient_email) } returns LaneSenderPin.PINNED
        active_account = account_a.uppercase()
        with_queued_send_owner(account_a) { send() }
        assertTrue(RecoveryLaneDrops.is_dropped(account_a, recipient_email))
    }

    @Test
    fun `a queued send is refused when the session account is unreadable`() = runTest {
        serve_bundle(post_quantum = true)
        serve_lane_key()
        active_account = null

        val refused = runCatching { with_queued_send_owner(account_a) { send(granted = true) } }.exceptionOrNull()

        assert_refused_before_write(refused)
        active_account = "  "
        val blank = runCatching { with_queued_send_owner(account_a) { send(granted = true) } }.exceptionOrNull()
        assertTrue(blank is QueuedSendOwnerChangedException)
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), recipient_email) }
    }

    @Test
    fun `the consent check and the seal claim the recipient bundle once`() = runTest {
        serve_bundle(post_quantum = true)
        serve_lane_key()

        send()

        coVerify(exactly = 1) { ratchet_api.fetch_prekey_bundle(any(), recipient_email) }
    }

    @Test
    fun `a switch during the consent check stops a queued send before the bundle is claimed`() = runTest {
        serve_bundle(post_quantum = true)
        serve_lane_key()
        coEvery { state_store.load(any()) } answers {
            active_account = account_b
            states[firstArg()]
        }

        val refused = runCatching { with_queued_send_owner(account_a) { send() } }.exceptionOrNull()

        assert_refused_before_write(refused)
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), recipient_email) }
    }

    @Test
    fun `a switch during the consent check stops an immediate send before the bundle is claimed`() = runTest {
        serve_bundle(post_quantum = true)
        serve_lane_key()
        coEvery { state_store.load(any()) } answers {
            active_account = account_b
            states[firstArg()]
        }

        val refused = runCatching { send() }.exceptionOrNull()

        assert_refused_before_write(refused)
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), recipient_email) }
    }

    @Test
    fun `unreadable pin omits the lane`() = runTest {
        serve_bundle(post_quantum = true)
        coEvery { ratchet_api.fetch_lane_key(any(), any()) } returns null
        every { identity_pins.lane_key_pin(recipient_email) } returns LaneSenderPin.UNREADABLE

        assertNull(send().recovery)
        assertFalse(RecoveryLaneDrops.is_dropped(account_a, recipient_email))
    }

    @Test
    fun `unpinned address without a lane key keeps the v1 lane`() = runTest {
        serve_bundle(post_quantum = true)
        coEvery { ratchet_api.fetch_lane_key(any(), any()) } returns null

        val first = send()

        assertEquals(1, first.recovery?.v)
        coVerify(exactly = 0) { identity_pins.pin_lane_key(any()) }
        assertFalse(RecoveryLaneDrops.is_dropped(account_a, recipient_email))
    }

    @Test
    fun `an unreadable post quantum history does not block a confirmed classical send`() = runTest {
        serve_bundle(post_quantum = false)
        every { identity_pins.is_post_quantum_established(any()) } throws IllegalStateException("unreadable")

        val sent = send()

        assertNull(sent.pq_ciphertext)
    }

    @Test
    fun `a failed lane key lookup stops the send instead of sealing v1`() = runTest {
        serve_bundle(post_quantum = true)
        coEvery { ratchet_api.fetch_lane_key(any(), any()) } throws java.io.IOException("offline")

        val failure = runCatching { send() }.exceptionOrNull()

        assertTrue(failure is RecipientLookupUnavailableException)
        coVerify(exactly = 0) { identity_pins.pin_lane_key(any()) }
    }
}
