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

import android.content.SharedPreferences
import android.util.Base64
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetIdentityResponse
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLane
import org.astermail.android.crypto.storage_rotation.VaultDraft
import org.astermail.android.crypto.storage_rotation.VaultUpdater
import org.astermail.android.crypto.storage_rotation.VaultUpdates
import org.astermail.android.storage.SecurePrefs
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
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetDecryptorTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val sender_email = "hello@astermail.org"
    private val recipient_email = "kchaos@aster.cx"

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
            val s = firstArg<String>()
            val flags = secondArg<Int>()
            if (flags and Base64.URL_SAFE != 0) {
                var padded = s
                val mod = padded.length % 4
                if (mod != 0) padded += "=".repeat(4 - mod)
                java.util.Base64.getUrlDecoder().decode(padded)
            } else {
                java.util.Base64.getDecoder().decode(s)
            }
        }
    }

    @After
    fun teardown() {
        unmockkObject(SecurePrefs)
        unmockkStatic(Base64::class)
    }

    private val pin_values = mutableMapOf<String, Any?>()

    private fun fake_pin_prefs(unreadable_prefix: String? = null): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            pin_values[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.putBoolean(any(), any()) } answers {
            pin_values[firstArg()] = secondArg<Boolean>()
            editor
        }
        every { editor.putInt(any(), any()) } answers {
            pin_values[firstArg()] = secondArg<Int>()
            editor
        }
        every { editor.remove(any()) } answers {
            pin_values.remove(firstArg<String>())
            editor
        }
        every { editor.clear() } answers {
            pin_values.clear()
            editor
        }
        every { editor.commit() } returns true
        every { editor.apply() } returns Unit
        val prefs = mockk<SharedPreferences>()
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers {
            if (unreadable_prefix != null && firstArg<String>().startsWith(unreadable_prefix)) {
                throw SecurityException("unreadable")
            }
            pin_values[firstArg()] as? String ?: secondArg<String?>()
        }
        every { prefs.getBoolean(any(), any()) } answers {
            pin_values[firstArg()] as? Boolean ?: secondArg<Boolean>()
        }
        every { prefs.getInt(any(), any()) } answers {
            pin_values[firstArg()] as? Int ?: secondArg<Int>()
        }
        every { prefs.contains(any()) } answers { pin_values.containsKey(firstArg<String>()) }
        every { prefs.all } answers { pin_values.toMap() }
        return prefs
    }

    private fun real_pin_store(unreadable_prefix: String? = null): RatchetIdentityPinStore {
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns fake_pin_prefs(unreadable_prefix)
        return RatchetIdentityPinStore(mockk(relaxed = true), SessionKeyStore(null))
    }

    private fun stateful_store(saved: MutableList<RatchetState> = mutableListOf()): RatchetStateStore {
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } answers { saved.lastOrNull()?.let { deep_copy(it) } }
        coEvery { state_store.save(any()) } answers { saved += deep_copy(firstArg()) }
        return state_store
    }

    private fun to_private_jwk(kp: RatchetCrypto.EcKeyPair): String {
        val d = RatchetCrypto.private_to_raw_d(kp.private_key)
        val x = kp.public_raw.copyOfRange(1, 33)
        val y = kp.public_raw.copyOfRange(33, 65)
        return "{\"kty\":\"EC\",\"crv\":\"P-256\",\"x\":\"${RatchetCrypto.b64url_encode(x)}\",\"y\":\"${RatchetCrypto.b64url_encode(y)}\",\"d\":\"${RatchetCrypto.b64url_encode(d)}\"}"
    }

    private fun deep_copy(state: RatchetState): RatchetState =
        state.copy(
            dh_keypair = state.dh_keypair.copy(),
            skipped_message_keys = state.skipped_message_keys.toMutableList(),
        )

    private fun envelope_json(
        sender_identity_raw: ByteArray,
        recipient_data: RatchetRecipientData,
        address: String = recipient_email,
    ): String {
        val envelope = RatchetEnvelope(
            type = "double_ratchet_v2",
            sender_identity_key = RatchetCrypto.b64_encode(sender_identity_raw),
            recipients = mapOf(address to recipient_data),
        )
        return json.encodeToString(envelope)
    }

    private fun new_decryptor(
        state_store: RatchetStateStore,
        session_key_store: SessionKeyStore,
        ratchet_api: RatchetApi,
        syncer: RatchetStateSyncer,
        auth_repo: AuthRepository,
        plaintext_cache: RatchetPlaintextCache = mockk(relaxed = true),
        identity_pins: RatchetIdentityPinStore = pin_store(),
        escrow: MessageEscrow = escrow_returning(null),
        keys_api: KeysApi = mockk(relaxed = true),
        lane_vault: LaneReplayVault = MemoryLaneReplayVault(),
    ): RatchetDecryptor = RatchetDecryptor(
        state_store,
        session_key_store,
        ratchet_api,
        syncer,
        ConversationLocks(),
        dagger.Lazy { auth_repo },
        identity_pins,
        plaintext_cache,
        escrow,
        AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins),
        keys_api,
        lane_vault,
    )

    private fun escrow_returning(
        plaintext: String?,
        unconfirmed_sender: Boolean = false,
        verified: Boolean = true,
    ): MessageEscrow {
        val escrow = mockk<MessageEscrow>(relaxed = true)
        coEvery { escrow.fetch(any()) } returns plaintext
        coEvery { escrow.fetch_bound(any(), any(), any()) } returns plaintext?.let {
            EscrowedPlaintext(plaintext = it, verified = verified, unconfirmed_sender = unconfirmed_sender || !verified)
        }
        return escrow
    }

    private companion object {
        const val LANE_SENT_AT = 1_790_000_000_000L
    }

    private fun pin_store(
        replayed_bootstrap: Boolean = false,
        continuity: SenderIdentityContinuity = SenderIdentityContinuity.NEW,
    ): RatchetIdentityPinStore {
        val identity_pins = mockk<RatchetIdentityPinStore>(relaxed = true)
        every { identity_pins.sender_continuity(any(), any(), any()) } returns continuity
        coEvery { identity_pins.is_replayed_bootstrap(any(), any()) } returns replayed_bootstrap
        coEvery { identity_pins.claim_bootstrap(any(), any(), any(), any(), any()) } returns BootstrapClaim.FIRST
        coEvery { identity_pins.record_pq_prekey_consumed(any(), any()) } returns true
        coEvery { identity_pins.record_ec_prekey_consumed(any(), any()) } returns true
        coEvery { identity_pins.record(any(), any(), any(), any()) } returns IdentityPinOutcome.UNCHANGED
        every { identity_pins.lane_sender_pin(any()) } returns LaneSenderPin.UNPINNED
        coEvery { identity_pins.claim_lane_nonce(any(), any(), any(), any(), any(), any()) } returns
            LaneReplayClaim(LaneFreshness.FRESH, LaneReplay.EMPTY, false)
        return identity_pins
    }

    private data class ReceiverKeys(
        val identity_jwk: String,
        val identity_public_b64: String,
        val spk_jwk: String,
        val spk_public_b64: String,
    )

    private class Fixture(
        val conversation_id: String,
        val sender_identity_raw: ByteArray,
        val sender_state: RatchetState,
        val sender_ephemeral_raw: ByteArray,
        val receiver_keys: ReceiverKeys,
        val sender_identity_jwk: String,
    )

    private fun build_fixture(address: String = recipient_email): Fixture {
        val sender_identity_kp = RatchetCrypto.generate_p256_keypair()
        val receiver_identity_kp = RatchetCrypto.generate_p256_keypair()
        val receiver_spk_kp = RatchetCrypto.generate_p256_keypair()

        val sender_identity_jwk = to_private_jwk(sender_identity_kp)
        val receiver_identity_jwk = to_private_jwk(receiver_identity_kp)
        val receiver_spk_jwk = to_private_jwk(receiver_spk_kp)
        val receiver_spk_public_b64 = RatchetCrypto.b64_encode(receiver_spk_kp.public_raw)
        val receiver_identity_public_b64 = RatchetCrypto.b64_encode(receiver_identity_kp.public_raw)

        val conversation_id = X3dh.derive_conversation_id(address, sender_email)

        val sender_result = X3dh.perform_sender(
            sender_identity_jwk = sender_identity_jwk,
            recipient_identity_raw = receiver_identity_kp.public_raw,
            recipient_signed_prekey_raw = receiver_spk_kp.public_raw,
        )

        val sender_state = DoubleRatchet.init_sender(
            conversation_id = conversation_id,
            shared_secret = sender_result.shared_secret,
            remote_signed_prekey_raw_b64 = receiver_spk_public_b64,
        )

        return Fixture(
            conversation_id = conversation_id,
            sender_identity_raw = sender_identity_kp.public_raw,
            sender_state = sender_state,
            sender_ephemeral_raw = sender_result.ephemeral_public_raw,
            receiver_keys = ReceiverKeys(
                receiver_identity_jwk,
                receiver_identity_public_b64,
                receiver_spk_jwk,
                receiver_spk_public_b64,
            ),
            sender_identity_jwk = sender_identity_jwk,
        )
    }

    private fun receiver_state_from(fixture: Fixture): RatchetState {
        val shared = X3dh.perform_receiver(
            receiver_identity_jwk = fixture.receiver_keys.identity_jwk,
            receiver_signed_prekey_jwk = fixture.receiver_keys.spk_jwk,
            sender_identity_raw = fixture.sender_identity_raw,
            sender_ephemeral_raw = fixture.sender_ephemeral_raw,
        )
        return X3dh.init_receiver_state(
            conversation_id = fixture.conversation_id,
            shared_secret = shared,
            own_signed_prekey_jwk = fixture.receiver_keys.spk_jwk,
            own_signed_prekey_public_b64 = fixture.receiver_keys.spk_public_b64,
        )
    }

    private fun recipient_data_for(fixture: Fixture, enc: DoubleRatchet.EncryptResult): RatchetRecipientData =
        RatchetRecipientData(
            ephemeral_key = RatchetCrypto.b64_encode(fixture.sender_ephemeral_raw),
            header = enc.header,
            ciphertext = RatchetCrypto.b64_encode(enc.ciphertext),
            nonce = RatchetCrypto.b64_encode(enc.nonce),
        )

    private fun seed_session_key_store(session_key_store: SessionKeyStore, keys: ReceiverKeys) {
        session_key_store.put_ratchet_keys(
            keys.identity_jwk,
            keys.identity_public_b64,
            keys.spk_jwk,
            keys.spk_public_b64,
        )
    }

    @Test
    fun `fresh bootstrap decrypts successfully with correct recipient keys`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        val auth_repo = mockk<AuthRepository>(relaxed = true)

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(state_store, session_key_store, ratchet_api, syncer, auth_repo)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals("hello kchaos", result)
    }

    @Test
    fun `a device without ratchet keys opens the escrowed copy`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "from escrow")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val decryptor = new_decryptor(
            mockk(relaxed = true),
            SessionKeyStore(null),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            escrow = escrow_returning("from escrow"),
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_escrow")

        assertEquals("from escrow", result)
    }

    @Test
    fun `a device without ratchet keys and no escrow stays undecryptable`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "nothing")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val decryptor = new_decryptor(
            mockk(relaxed = true),
            SessionKeyStore(null),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_none")

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
    }

    @Test
    fun `fresh bootstrap recovers via vault refresh when local keys are stale`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello again")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val ratchet_api = mockk<RatchetApi>(relaxed = true)

        val session_key_store = SessionKeyStore(null)
        val stale_identity_kp = RatchetCrypto.generate_p256_keypair()
        val stale_spk_kp = RatchetCrypto.generate_p256_keypair()
        session_key_store.put_ratchet_keys(
            to_private_jwk(stale_identity_kp),
            RatchetCrypto.b64_encode(stale_identity_kp.public_raw),
            to_private_jwk(stale_spk_kp),
            RatchetCrypto.b64_encode(stale_spk_kp.public_raw),
        )

        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } coAnswers {
            seed_session_key_store(session_key_store, fixture.receiver_keys)
            true
        }

        val decryptor = new_decryptor(state_store, session_key_store, ratchet_api, syncer, auth_repo)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals("hello again", result)
        coVerify(exactly = 1) { auth_repo.try_refresh_vault_keys() }
    }

    @Test
    fun `continuation message with corrupted local ratchet state recovers via server refetch`() = runTest {
        val fixture = build_fixture()

        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture)
        val plaintext0 = DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0))
        assertEquals("first message", plaintext0)

        val server_state = deep_copy(receiver_state)
        val stale_state = deep_copy(receiver_state)
        val corrupt_kp = RatchetCrypto.generate_p256_keypair()
        stale_state.dh_keypair = stale_state.dh_keypair.copy(
            secret_key = RatchetCrypto.b64_encode(RatchetCrypto.private_to_raw_d(corrupt_kp.private_key)),
        )

        val reply_state = deep_copy(receiver_state)
        val enc_reply = DoubleRatchet.encrypt(reply_state, "reply from kchaos")
        val plaintext_reply = DoubleRatchet.decrypt(fixture.sender_state, recipient_data_for(fixture, enc_reply))
        assertEquals("reply from kchaos", plaintext_reply)

        val enc2 = DoubleRatchet.encrypt(fixture.sender_state, "third message")
        assertTrue(enc2.header.dh_public != stale_state.dh_remote_public)
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc2))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns stale_state
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(fixture.conversation_id) } returns server_state
        coEvery { syncer.sync(any(), any()) } returns true
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        val auth_repo = mockk<AuthRepository>(relaxed = true)

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(state_store, session_key_store, ratchet_api, syncer, auth_repo)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals("third message", result)
        coVerify(exactly = 1) { syncer.fetch_from_server(fixture.conversation_id) }
    }

    @Test
    fun `continuation message stays undecryptable when server has no recovery state`() = runTest {
        val fixture = build_fixture()

        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture)
        val plaintext0 = DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0))
        assertEquals("first message", plaintext0)

        val stale_state = deep_copy(receiver_state)
        val corrupt_kp = RatchetCrypto.generate_p256_keypair()
        stale_state.dh_keypair = stale_state.dh_keypair.copy(
            secret_key = RatchetCrypto.b64_encode(RatchetCrypto.private_to_raw_d(corrupt_kp.private_key)),
        )

        val reply_state = deep_copy(receiver_state)
        val enc_reply = DoubleRatchet.encrypt(reply_state, "reply from kchaos")
        val plaintext_reply = DoubleRatchet.decrypt(fixture.sender_state, recipient_data_for(fixture, enc_reply))
        assertEquals("reply from kchaos", plaintext_reply)

        val enc2 = DoubleRatchet.encrypt(fixture.sender_state, "third message")
        assertTrue(enc2.header.dh_public != stale_state.dh_remote_public)
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc2))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns stale_state
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(fixture.conversation_id) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } returns false

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(state_store, session_key_store, ratchet_api, syncer, auth_repo)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
    }

    @Test
    fun `server state that cannot decrypt the message is never persisted locally`() = runTest {
        val fixture = build_fixture()

        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture)
        val plaintext0 = DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0))
        assertEquals("first message", plaintext0)

        val stale_state = deep_copy(receiver_state)
        val corrupt_kp = RatchetCrypto.generate_p256_keypair()
        stale_state.dh_keypair = stale_state.dh_keypair.copy(
            secret_key = RatchetCrypto.b64_encode(RatchetCrypto.private_to_raw_d(corrupt_kp.private_key)),
        )
        val bogus_server_state = deep_copy(stale_state)
        val bogus_kp = RatchetCrypto.generate_p256_keypair()
        bogus_server_state.dh_keypair = bogus_server_state.dh_keypair.copy(
            secret_key = RatchetCrypto.b64_encode(RatchetCrypto.private_to_raw_d(bogus_kp.private_key)),
        )

        val reply_state = deep_copy(receiver_state)
        val enc_reply = DoubleRatchet.encrypt(reply_state, "reply from kchaos")
        val plaintext_reply = DoubleRatchet.decrypt(fixture.sender_state, recipient_data_for(fixture, enc_reply))
        assertEquals("reply from kchaos", plaintext_reply)

        val enc2 = DoubleRatchet.encrypt(fixture.sender_state, "third message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc2))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns stale_state
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(fixture.conversation_id) } returns bogus_server_state
        coEvery { syncer.sync(any(), any()) } returns true
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } returns false

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(state_store, session_key_store, ratchet_api, syncer, auth_repo)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { state_store.save(bogus_server_state) }
    }

    private fun lane_only_body(
        fixture: Fixture,
        binding: RecoveryLaneBinding = RecoveryLaneBinding.NONE,
    ): Pair<String, RatchetState> {
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture)
        assertEquals("first message", DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0)))

        val stale_state = deep_copy(receiver_state)
        val corrupt_kp = RatchetCrypto.generate_p256_keypair()
        stale_state.dh_keypair = stale_state.dh_keypair.copy(
            secret_key = RatchetCrypto.b64_encode(RatchetCrypto.private_to_raw_d(corrupt_kp.private_key)),
        )

        val reply_state = deep_copy(receiver_state)
        val enc_reply = DoubleRatchet.encrypt(reply_state, "reply from kchaos")
        DoubleRatchet.decrypt(fixture.sender_state, recipient_data_for(fixture, enc_reply))

        val enc2 = DoubleRatchet.encrypt(fixture.sender_state, "third message")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc2).copy(recovery = lane_for(fixture, enc2, binding)),
        )
        return body to stale_state
    }

    private fun lane_decryptor(
        fixture: Fixture,
        stale_state: RatchetState,
        plaintext_cache: RatchetPlaintextCache,
        escrow: MessageEscrow,
        identity_pins: RatchetIdentityPinStore = pin_store(),
        lane_vault: LaneReplayVault = MemoryLaneReplayVault(),
    ): RatchetDecryptor {
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns stale_state
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(fixture.conversation_id) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } returns false
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)
        return new_decryptor(
            state_store,
            session_key_store,
            mockk(relaxed = true),
            syncer,
            auth_repo,
            plaintext_cache,
            identity_pins = identity_pins,
            escrow = escrow,
            lane_vault = lane_vault,
        )
    }

    private suspend fun lane_cache_flag(binding: RecoveryLaneBinding, continuity: SenderIdentityContinuity): Boolean {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, binding)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val flag = slot<Boolean>()
        coEvery { plaintext_cache.put("msg_lane", "third message", capture(flag), any(), any()) } returns Unit
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning(null),
            pin_store(continuity = continuity),
        )

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))
        assertTrue(flag.isCaptured)
        return flag.captured
    }

    @Test
    fun `a sender-bound lane from a pinned sender is cached as authenticated`() = runTest {
        assertFalse(lane_cache_flag(binding = RecoveryLaneBinding.TRANSCRIPT, continuity = SenderIdentityContinuity.KNOWN))
    }

    @Test
    fun `a sender-bound lane from a new sender keeps the warning`() = runTest {
        assertTrue(lane_cache_flag(binding = RecoveryLaneBinding.TRANSCRIPT, continuity = SenderIdentityContinuity.NEW))
    }

    private fun without_sender_part(body: String): String {
        val envelope = json.decodeFromString<RatchetEnvelope>(body)
        return json.encodeToString(
            envelope.copy(
                recipients = envelope.recipients.mapValues { (_, data) ->
                    data.copy(recovery = data.recovery?.copy(sct = null, snonce = null))
                },
            ),
        )
    }

    private suspend fun known_sender_store(fixture: Fixture): RatchetIdentityPinStore {
        val store = real_pin_store()
        store.remember_sender_identity(sender_email, RatchetCrypto.b64_encode(fixture.sender_identity_raw))
        return store
    }

    @Test
    fun `a replayed sender-bound lane keeps the warning`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), known_sender_store(fixture))

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))
        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_copy"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", false, any(), any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_copy", "third message", true, any(), any()) }
    }

    @Test
    fun `a lane without its sender part shows its body as unverified once the sender has sent a bound lane`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), known_sender_store(fixture))

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))
        val planted = decryptor.try_decrypt(without_sender_part(body), listOf(recipient_email), sender_email, "msg_planted")

        assertEquals("third message", planted)
        coVerify(exactly = 1) { plaintext_cache.put("msg_planted", "third message", true, any(), any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_planted", any(), false, any(), any()) }
    }

    @Test
    fun `a lane without its sender part still opens with the warning from an unpinned sender`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), known_sender_store(fixture))

        assertEquals(
            "third message",
            decryptor.try_decrypt(without_sender_part(body), listOf(recipient_email), sender_email, "msg_planted"),
        )
        coVerify(exactly = 1) { plaintext_cache.put("msg_planted", "third message", true, any(), any()) }
    }

    @Test
    fun `a lane without its sender part keeps the warning for a pinned sender`() = runTest {
        assertTrue(lane_cache_flag(binding = RecoveryLaneBinding.NONE, continuity = SenderIdentityContinuity.KNOWN))
    }

    @Test
    fun `an older sender-bound lane from a known sender key is cached as authenticated without a pin`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.LEGACY)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val store = known_sender_store(fixture)
        val lane_vault = MemoryLaneReplayVault()
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), store, lane_vault)

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", false, any(), any()) }
        assertEquals(LaneSenderPin.UNPINNED, store.lane_sender_pin(sender_email))
        assertEquals(1, lane_vault.queued.size)
    }

    @Test
    fun `an older sender-bound lane from an unknown sender key keeps the warning`() = runTest {
        assertTrue(lane_cache_flag(binding = RecoveryLaneBinding.LEGACY, continuity = SenderIdentityContinuity.NEW))
    }

    @Test
    fun `an older sender-bound lane keeps the warning once the sender is pinned`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.LEGACY)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val store = known_sender_store(fixture)
        store.pin_lane_sender(sender_email)
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), store)

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", true, any(), any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_lane", any(), false, any(), any()) }
    }

    @Test
    fun `a confirmed transcript lane pins the sender`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val store = known_sender_store(fixture)
        val decryptor = lane_decryptor(fixture, stale_state, mockk(relaxed = true), escrow_returning(null), store)

        assertEquals(LaneSenderPin.UNPINNED, store.lane_sender_pin(sender_email))
        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))
        assertEquals(LaneSenderPin.PINNED, store.lane_sender_pin(sender_email))
    }

    @Test
    fun `a lane at or below the saved floor keeps the warning`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val lane_vault = MemoryLaneReplayVault(mutableMapOf(sender_email to LaneReplayRecord(LANE_SENT_AT, emptyList())))
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning(null),
            known_sender_store(fixture),
            lane_vault,
        )

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", true, any(), any()) }
        assertTrue(lane_vault.queued.isEmpty())
    }

    @Test
    fun `the replay record follows the account to a new device through the vault`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val lane_vault = MemoryLaneReplayVault()

        val first_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val first = lane_decryptor(
            fixture,
            stale_state,
            first_cache,
            escrow_returning(null),
            known_sender_store(fixture),
            lane_vault,
        )
        assertEquals("third message", first.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))
        coVerify(exactly = 1) { first_cache.put("msg_lane", "third message", false, any(), any()) }
        assertEquals(1, lane_vault.queued.size)
        assertEquals(sender_email, lane_vault.queued.single().first)

        val second_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val second = lane_decryptor(
            fixture,
            stale_state,
            second_cache,
            escrow_returning(null),
            known_sender_store(fixture),
            lane_vault,
        )
        assertEquals("third message", second.try_decrypt(body, listOf(recipient_email), sender_email, "msg_copy"))
        assertEquals("third message", second.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))

        coVerify(exactly = 1) { second_cache.put("msg_copy", "third message", true, any(), any()) }
        coVerify(exactly = 1) { second_cache.put("msg_lane", "third message", false, any(), any()) }
    }

    private fun stored_lane_vault(load: () -> JSONObject): LaneReplayVault {
        val draft = mockk<VaultDraft>()
        every { draft.vault } answers { load() }
        val updater = mockk<VaultUpdater>(relaxed = true)
        coEvery { updater.latest() } answers { draft }
        val updates = mockk<VaultUpdates>()
        every { updates.session() } returns updater
        val session = mockk<SessionKeyStore>(relaxed = true)
        every { session.get_user_id() } returns "user-1"
        return LaneReplayVault(updates, session)
    }

    @Test
    fun `a lane at or below the shared floor of dropped senders keeps the warning`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val lane_vault = stored_lane_vault {
            JSONObject().put(
                "lane_replay",
                JSONObject().put("*", JSONObject().put("f", LANE_SENT_AT).put("e", JSONArray())),
            )
        }
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning(null),
            known_sender_store(fixture),
            lane_vault,
        )

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", true, any(), any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_lane", any(), false, any(), any()) }
    }

    @Test
    fun `a lane keeps the warning when the replay record cannot be fetched and none is saved here`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val lane_vault = stored_lane_vault { throw IllegalStateException("offline") }
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning(null),
            known_sender_store(fixture),
            lane_vault,
        )

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", true, any(), any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_lane", any(), false, any(), any()) }
    }

    @Test
    fun `a lane uses the record saved here when the replay record cannot be fetched`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val store = known_sender_store(fixture)
        val first_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val first = lane_decryptor(fixture, stale_state, first_cache, escrow_returning(null), store)
        assertEquals("third message", first.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))
        coVerify(exactly = 1) { first_cache.put("msg_lane", "third message", false, any(), any()) }

        val second_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val second = lane_decryptor(
            fixture,
            stale_state,
            second_cache,
            escrow_returning(null),
            store,
            stored_lane_vault { throw IllegalStateException("offline") },
        )
        assertEquals("third message", second.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))
        assertEquals("third message", second.try_decrypt(body, listOf(recipient_email), sender_email, "msg_copy"))

        coVerify(exactly = 1) { second_cache.put("msg_lane", "third message", false, any(), any()) }
        coVerify(exactly = 1) { second_cache.put("msg_copy", "third message", true, any(), any()) }
    }

    @Test
    fun `an escrow hit is used before the recovery lane and stays authenticated`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning("third message from escrow")

        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals("third message from escrow", result)
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message from escrow", false, false, any()) }
        coVerify(exactly = 0) { plaintext_cache.put(any(), any(), true, any(), any()) }
        verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `recovery lane plaintext is never uploaded to the escrow`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning(null)

        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals("third message", result)
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", true, false, any()) }
        coVerify(atLeast = 1) {
            escrow.fetch_bound(match { it.startsWith("msg_lane:") }, sender_email, fixture.conversation_id)
        }
        verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `an authenticated decrypt uploads the plaintext to the escrow`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)
        val escrow = escrow_returning(null)

        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            escrow = escrow,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_chain")

        assertEquals("hello kchaos", result)
        val expected_key = "msg_chain:${enc0.header.dh_public}:${enc0.header.message_number}"
        verify(exactly = 1) {
            escrow.upload_bound_in_background(expected_key, "hello kchaos", sender_email, fixture.conversation_id, true, any())
        }
    }

    @Test
    fun `an escrow entry without a sender binding is shown as unverified`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning("third message from escrow", verified = false)

        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals("third message from escrow", result)
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message from escrow", true, true, any()) }
        coVerify(exactly = 0) { plaintext_cache.put(any(), any(), false, any(), any()) }
    }

    @Test
    fun `the escrow is queried and cached with the sender and conversation binding`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning("third message from escrow")

        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow)
        decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane")

        coVerify(atLeast = 1) { escrow.fetch_bound(any(), sender_email, fixture.conversation_id) }
        coVerify(exactly = 1) {
            plaintext_cache.put(
                "msg_lane",
                "third message from escrow",
                false,
                false,
                PlaintextBinding(sender_email, fixture.conversation_id),
            )
        }
    }

    @Test
    fun `an unbound escrow entry never upgrades an unverified message`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unauthenticated("msg_lane") } returns true
        val escrow = escrow_returning("swapped text", verified = false)

        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow)
        val result = decryptor.upgrade_from_escrow(body, listOf(recipient_email), sender_email, "msg_lane")

        assertNull(result)
        coVerify(exactly = 0) { plaintext_cache.put(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `an unauthenticated cache entry is upgraded from the escrow once`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unauthenticated("msg_lane") } returns true
        val escrow = escrow_returning("third message")

        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow)
        val first = decryptor.upgrade_from_escrow(body, listOf(recipient_email), sender_email, "msg_lane")
        val second = decryptor.upgrade_from_escrow(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals("third message", first)
        assertNull(second)
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", false, false, any()) }
        coVerify(exactly = 1) { escrow.fetch_bound(any(), sender_email, fixture.conversation_id) }
        verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `an authenticated cache entry never queries the escrow`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unauthenticated(any()) } returns false
        val escrow = escrow_returning("third message")

        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow)
        val result = decryptor.upgrade_from_escrow(body, listOf(recipient_email), sender_email, "msg_lane")

        assertNull(result)
        coVerify(exactly = 0) { escrow.fetch(any()) }
        coVerify(exactly = 0) { escrow.fetch_bound(any(), any(), any()) }
    }

    @Test
    fun `recovery lane decrypts a continuation message the ratchet state cannot`() = runTest {
        val fixture = build_fixture()

        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture)
        assertEquals("first message", DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0)))

        val stale_state = deep_copy(receiver_state)
        val corrupt_kp = RatchetCrypto.generate_p256_keypair()
        stale_state.dh_keypair = stale_state.dh_keypair.copy(
            secret_key = RatchetCrypto.b64_encode(RatchetCrypto.private_to_raw_d(corrupt_kp.private_key)),
        )

        val reply_state = deep_copy(receiver_state)
        val enc_reply = DoubleRatchet.encrypt(reply_state, "reply from kchaos")
        DoubleRatchet.decrypt(fixture.sender_state, recipient_data_for(fixture, enc_reply))

        val enc2 = DoubleRatchet.encrypt(fixture.sender_state, "third message")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc2).copy(recovery = lane_for(fixture, enc2)),
        )

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns stale_state
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(fixture.conversation_id) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } returns false

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = new_decryptor(state_store, session_key_store, ratchet_api, syncer, auth_repo, plaintext_cache)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals("third message", result)
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", true, any(), any()) }
    }

    @Test
    fun `recovery lane decrypts a continuation message that carries no bootstrap key`() = runTest {
        val fixture = build_fixture()

        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture)
        assertEquals("first message", DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0)))

        val stale_state = deep_copy(receiver_state)
        val corrupt_kp = RatchetCrypto.generate_p256_keypair()
        stale_state.dh_keypair = stale_state.dh_keypair.copy(
            secret_key = RatchetCrypto.b64_encode(RatchetCrypto.private_to_raw_d(corrupt_kp.private_key)),
        )

        val reply_state = deep_copy(receiver_state)
        val enc_reply = DoubleRatchet.encrypt(reply_state, "reply from kchaos")
        DoubleRatchet.decrypt(fixture.sender_state, recipient_data_for(fixture, enc_reply))

        val enc2 = DoubleRatchet.encrypt(fixture.sender_state, "third message")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc2).copy(ephemeral_key = null, recovery = lane_for(fixture, enc2)),
        )

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns stale_state
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(fixture.conversation_id) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } returns false

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = new_decryptor(state_store, session_key_store, ratchet_api, syncer, auth_repo, plaintext_cache)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals("third message", result)
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", true, any(), any()) }
    }

    @Test
    fun `message addressed to an alias decrypts for the primary address`() = runTest {
        val alias_email = "support@aster.cx"
        val fixture = build_fixture(alias_email)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "sent to the alias")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0), alias_email)

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } returns false

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(state_store, session_key_store, ratchet_api, syncer, auth_repo)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals("sent to the alias", result)
    }

    @Test
    fun `envelope with no openable entry stays undecryptable`() = runTest {
        val fixture = build_fixture("stranger@aster.cx")
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "not for you")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0), "stranger@aster.cx")

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } returns false

        val session_key_store = SessionKeyStore(null)
        val other_identity_kp = RatchetCrypto.generate_p256_keypair()
        val other_spk_kp = RatchetCrypto.generate_p256_keypair()
        session_key_store.put_ratchet_keys(
            to_private_jwk(other_identity_kp),
            RatchetCrypto.b64_encode(other_identity_kp.public_raw),
            to_private_jwk(other_spk_kp),
            RatchetCrypto.b64_encode(other_spk_kp.public_raw),
        )

        val decryptor = new_decryptor(state_store, session_key_store, ratchet_api, syncer, auth_repo)
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
    }

    @Test
    fun `recovery lane size does not grow with the message body`() {
        val fixture = build_fixture()

        val small = DoubleRatchet.encrypt(fixture.sender_state, "hi")
        val large = DoubleRatchet.encrypt(fixture.sender_state, "x".repeat(100_000))

        val small_lane = json.encodeToString(lane_for(fixture, small))
        val large_lane = json.encodeToString(lane_for(fixture, large))

        assertEquals(small_lane.length, large_lane.length)
    }

    private fun lane_for(
        fixture: Fixture,
        enc: DoubleRatchet.EncryptResult,
        binding: RecoveryLaneBinding = RecoveryLaneBinding.NONE,
    ): RecoveryLaneData {
        val recipient_keys = RecoveryLane.RecipientKeys(fixture.receiver_keys.identity_public_b64, null)
        val sealed = when (binding) {
            RecoveryLaneBinding.TRANSCRIPT -> RecoveryLane.seal(
                RatchetCrypto.b64_encode(enc.message_key),
                fixture.conversation_id,
                RatchetCrypto.b64_encode(fixture.sender_identity_raw),
                recipient_keys,
                fixture.sender_identity_jwk,
                RecoveryLane.Transcript(
                    dh_public = enc.header.dh_public,
                    previous_chain_length = enc.header.previous_chain_length,
                    message_number = enc.header.message_number,
                    nonce = RatchetCrypto.b64_encode(enc.nonce),
                    sent_at = LANE_SENT_AT,
                ),
            )
            RecoveryLaneBinding.LEGACY -> LegacyLaneFixture.seal(
                RatchetCrypto.b64_encode(enc.message_key),
                fixture.conversation_id,
                RatchetCrypto.b64_encode(fixture.sender_identity_raw),
                fixture.sender_identity_jwk,
                fixture.receiver_keys.identity_public_b64,
                fixture.receiver_keys.identity_jwk,
            )
            RecoveryLaneBinding.NONE -> RecoveryLane.seal_unbound(
                RatchetCrypto.b64_encode(enc.message_key),
                fixture.conversation_id,
                RatchetCrypto.b64_encode(fixture.sender_identity_raw),
                recipient_keys,
            )
        }
        return RecoveryLaneData(
            v = sealed.v,
            epk = sealed.epk,
            kem_ct = sealed.kem_ct,
            ciphertext = sealed.ciphertext,
            nonce = sealed.nonce,
            rid = sealed.rid,
            sct = sealed.sct,
            snonce = sealed.snonce,
            t = sealed.t,
        )
    }

    @Test
    fun `plaintext is cached before the advanced ratchet state is persisted`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            mockk(relaxed = true),
            syncer,
            mockk(relaxed = true),
            plaintext_cache,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_1")

        assertEquals("hello kchaos", result)
        coVerifyOrder {
            plaintext_cache.put("msg_1", "hello kchaos", any(), any(), any())
            state_store.save(any())
            syncer.sync(any(), any())
        }
    }

    @Test
    fun `plaintext survives a failure while persisting the advanced ratchet state`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "durable body")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        coEvery { state_store.save(any()) } throws RuntimeException("process died")
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            mockk(relaxed = true),
            syncer,
            mockk(relaxed = true),
            plaintext_cache,
        )
        decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_2")

        coVerify(exactly = 1) { plaintext_cache.put("msg_2", "durable body", any(), any(), any()) }
    }

    @Test
    fun `recovery lane decrypt never touches the identity pin`() = runTest {
        val fixture = build_fixture()

        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture)
        assertEquals("first message", DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0)))

        val stale_state = deep_copy(receiver_state)
        val corrupt_kp = RatchetCrypto.generate_p256_keypair()
        stale_state.dh_keypair = stale_state.dh_keypair.copy(
            secret_key = RatchetCrypto.b64_encode(RatchetCrypto.private_to_raw_d(corrupt_kp.private_key)),
        )

        val reply_state = deep_copy(receiver_state)
        val enc_reply = DoubleRatchet.encrypt(reply_state, "reply from kchaos")
        DoubleRatchet.decrypt(fixture.sender_state, recipient_data_for(fixture, enc_reply))

        val enc2 = DoubleRatchet.encrypt(fixture.sender_state, "third message")
        val unrelated_identity = RatchetCrypto.generate_p256_keypair().public_raw
        val body = envelope_json(
            unrelated_identity,
            recipient_data_for(fixture, enc2).copy(ephemeral_key = null, recovery = lane_for_sender(fixture, enc2, unrelated_identity)),
        )

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns stale_state
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(fixture.conversation_id) } returns null
        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } returns false
        val identity_pins = pin_store()

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            mockk(relaxed = true),
            syncer,
            auth_repo,
            identity_pins = identity_pins,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals("third message", result)
        coVerify(exactly = 0) { identity_pins.record(any(), any(), any(), any()) }
    }

    @Test
    fun `chained decrypt never records the unauthenticated envelope identity`() = runTest {
        val fixture = build_fixture()

        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture)
        assertEquals("first message", DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0)))

        val enc1 = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc1))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns receiver_state
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.sync(any(), any()) } returns true
        val identity_pins = pin_store(replayed_bootstrap = true)

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            mockk(relaxed = true),
            syncer,
            mockk(relaxed = true),
            identity_pins = identity_pins,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals("second message", result)
        coVerify(exactly = 0) { identity_pins.record(any(), any(), any(), any()) }
    }

    @Test
    fun `new bootstrap records the sender identity and remembers the ephemeral key`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val identity_pins = pin_store()

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            identity_pins = identity_pins,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals("hello kchaos", result)
        coVerify(exactly = 1) {
            identity_pins.record(fixture.conversation_id, sender_email, any(), any())
        }
        val ephemeral_b64 = RatchetCrypto.b64_encode(fixture.sender_ephemeral_raw)
        coVerify(exactly = 1) { identity_pins.record_bootstrap(fixture.conversation_id, ephemeral_b64) }
    }

    @Test
    fun `reopening an already accepted bootstrap does not flag the sender identity`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val receiver_state = receiver_state_from(fixture)
        assertEquals("hello kchaos", DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0)))
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns receiver_state
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.sync(any(), any()) } returns true
        val identity_pins = pin_store(replayed_bootstrap = true)

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            mockk(relaxed = true),
            syncer,
            mockk(relaxed = true),
            identity_pins = identity_pins,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals("hello kchaos", result)
        coVerify(exactly = 0) { identity_pins.record(any(), any(), any(), any()) }
    }

    private fun lane_for_sender(
        fixture: Fixture,
        enc: DoubleRatchet.EncryptResult,
        sender_identity_raw: ByteArray,
    ): RecoveryLaneData {
        val sealed = RecoveryLane.seal_unbound(
            RatchetCrypto.b64_encode(enc.message_key),
            fixture.conversation_id,
            RatchetCrypto.b64_encode(sender_identity_raw),
            RecoveryLane.RecipientKeys(fixture.receiver_keys.identity_public_b64, null),
        )
        return RecoveryLaneData(
            v = sealed.v,
            epk = sealed.epk,
            kem_ct = sealed.kem_ct,
            ciphertext = sealed.ciphertext,
            nonce = sealed.nonce,
            rid = sealed.rid,
        )
    }

    private fun chain_decryptor(
        fixture: Fixture,
        state_store: RatchetStateStore,
        identity_pins: RatchetIdentityPinStore,
        plaintext_cache: RatchetPlaintextCache,
        escrow: MessageEscrow,
        session_key_store: SessionKeyStore = SessionKeyStore(null).also {
            seed_session_key_store(it, fixture.receiver_keys)
        },
        ratchet_api: RatchetApi = directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
    ): RatchetDecryptor {
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        return new_decryptor(
            state_store,
            session_key_store,
            ratchet_api,
            syncer,
            mockk(relaxed = true),
            plaintext_cache,
            identity_pins,
            escrow,
        )
    }

    @Test
    fun `a known sender key is verified on the second message`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val enc1 = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val first_body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val second_body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc1).copy(ephemeral_key = null),
        )
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning(null)
        val decryptor = chain_decryptor(fixture, stateful_store(), real_pin_store(), plaintext_cache, escrow)

        assertEquals(
            "first message",
            decryptor.try_decrypt(first_body, listOf(recipient_email), sender_email, "msg_first"),
        )
        assertEquals(
            "second message",
            decryptor.try_decrypt(second_body, listOf(recipient_email), sender_email, "msg_second"),
        )

        coVerify(exactly = 1) { plaintext_cache.put("msg_first", "first message", false, true, any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_second", "second message", false, false, any()) }
        val first_key = "msg_first:${enc0.header.dh_public}:${enc0.header.message_number}"
        val second_key = "msg_second:${enc1.header.dh_public}:${enc1.header.message_number}"
        verify(exactly = 1) {
            escrow.upload_bound_in_background(first_key, "first message", sender_email, fixture.conversation_id, true, any())
        }
        verify(exactly = 1) {
            escrow.upload_bound_in_background(second_key, "second message", sender_email, fixture.conversation_id, false, any())
        }
    }

    @Test
    fun `a first contact whose key the directory publishes stays unconfirmed`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning(null)
        val identity_pins = real_pin_store()
        val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow)

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_new"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_new", "hello kchaos", false, true, any()) }
        verify(exactly = 1) {
            escrow.upload_bound_in_background(any(), "hello kchaos", sender_email, fixture.conversation_id, true, any())
        }
        assertTrue(identity_pins.unacknowledged_changes.value.isEmpty())
    }

    private suspend fun first_contact_outcome(
        directory_for: (String) -> RatchetApi,
    ): Pair<Boolean, SenderIdentityContinuity> {
        val fixture = build_fixture()
        val ratchet_api = directory_for(RatchetCrypto.b64_encode(fixture.sender_identity_raw))
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first contact")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val identity_pins = real_pin_store()
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(),
            identity_pins,
            plaintext_cache,
            escrow_returning(null),
            ratchet_api = ratchet_api,
        )

        assertEquals("first contact", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first_contact"))

        val unconfirmed = slot<Boolean>()
        coVerify(exactly = 1) {
            plaintext_cache.put("msg_first_contact", "first contact", false, capture(unconfirmed), any())
        }
        assertTrue(identity_pins.unacknowledged_changes.value.isEmpty())
        return unconfirmed.captured to identity_pins.sender_continuity(
            fixture.conversation_id,
            sender_email,
            RatchetCrypto.b64_encode(fixture.sender_identity_raw),
        )
    }

    @Test
    fun `a first contact whose key the directory does not publish is unconfirmed and not remembered`() = runTest {
        val other_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

        assertEquals(true to SenderIdentityContinuity.NEW, first_contact_outcome { directory_publishing(null) })
        assertEquals(true to SenderIdentityContinuity.NEW, first_contact_outcome { directory_publishing(other_identity) })
    }

    @Test
    fun `a first contact stays unconfirmed when the directory cannot be reached`() = runTest {
        assertEquals(
            true to SenderIdentityContinuity.NEW,
            first_contact_outcome {
                mockk<RatchetApi>(relaxed = true).also { api ->
                    coEvery { api.fetch_own_ratchet_identity(any(), any()) } throws java.io.IOException("offline")
                    coEvery { api.fetch_identity_history(any(), any()) } throws java.io.IOException("offline")
                }
            },
        )
    }

    @Test
    fun `a first contact whose key is in the directory history is unconfirmed and remembered`() = runTest {
        val current_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

        assertEquals(
            true to SenderIdentityContinuity.KNOWN,
            first_contact_outcome { sender_identity ->
                directory_publishing(current_identity).also { api ->
                    coEvery { api.fetch_identity_history(any(), any()) } returns listOf(current_identity, sender_identity)
                }
            },
        )
    }

    @Test
    fun `a first contact whose key the directory publishes is remembered for the next message`() = runTest {
        assertEquals(
            true to SenderIdentityContinuity.KNOWN,
            first_contact_outcome { sender_identity -> directory_publishing(sender_identity) },
        )
    }

    @Test
    fun `a first contact is unconfirmed until a later message from the same key`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val enc1 = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val first_body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val second_body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc1).copy(ephemeral_key = null),
        )
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = chain_decryptor(fixture, stateful_store(), real_pin_store(), plaintext_cache, escrow_returning(null))

        decryptor.try_decrypt(first_body, listOf(recipient_email), sender_email, "msg_first")
        decryptor.try_decrypt(second_body, listOf(recipient_email), sender_email, "msg_second")

        val first_unconfirmed = slot<Boolean>()
        val second_unconfirmed = slot<Boolean>()
        coVerify { plaintext_cache.put("msg_first", "first message", false, capture(first_unconfirmed), any()) }
        coVerify { plaintext_cache.put("msg_second", "second message", false, capture(second_unconfirmed), any()) }
        assertEquals(
            "a first contact the directory vouches for must stay unconfirmed",
            true,
            first_unconfirmed.captured,
        )
        assertEquals(false, second_unconfirmed.captured)
    }

    @Test
    fun `a changed sender key is unverified and records a rotation notice`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning(null)
        val identity_pins = real_pin_store()
        val earlier_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        identity_pins.remember_sender_identity(sender_email, earlier_identity)
        val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow)

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_changed"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_changed", "hello kchaos", false, true, any()) }
        verify(exactly = 1) {
            escrow.upload_bound_in_background(any(), "hello kchaos", sender_email, fixture.conversation_id, true, any())
        }
        val change = identity_pins.unacknowledged_changes.value.single()
        assertEquals(fixture.conversation_id, change.conversation_id)
        assertEquals(sender_email, change.sender_email)
        assertTrue(change.previous_fingerprint != change.current_fingerprint)
        assertEquals(
            SenderIdentityContinuity.CHANGED,
            identity_pins.sender_continuity(
                fixture.conversation_id,
                sender_email,
                RatchetCrypto.b64_encode(fixture.sender_identity_raw),
            ),
        )
    }

    @Test
    fun `the own vault identity key of the account is verified`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "note to self")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning(null)
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)
        val own_previous = JSONArray().put(
            JSONObject().put("ratchet_identity_public", RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
        )
        session_key_store.put_ratchet_previous_keys(own_previous.toString())
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(),
            real_pin_store(),
            plaintext_cache,
            escrow,
            session_key_store,
        )

        assertEquals("note to self", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_self"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_self", "note to self", false, false, any()) }
        verify(exactly = 1) {
            escrow.upload_bound_in_background(any(), "note to self", sender_email, fixture.conversation_id, false, any())
        }
    }

    @Test
    fun `a lane upgrade keeps the escrowed unconfirmed flag and does not upload again`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unauthenticated("msg_lane") } returns true
        val escrow = escrow_returning("third message", unconfirmed_sender = true)

        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow)
        val upgraded = decryptor.upgrade_from_escrow(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals("third message", upgraded)
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", false, true, any()) }
        verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a bootstrap binds the envelope sender key to the session`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val saved = mutableListOf<RatchetState>()
        val decryptor = chain_decryptor(fixture, stateful_store(saved), real_pin_store(), mockk(relaxed = true), escrow_returning(null))

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_bound"))

        assertEquals(RatchetCrypto.b64_encode(fixture.sender_identity_raw), saved.single().remote_identity_key)
    }

    @Test
    fun `a session start message opened again under another message id is refused`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val saved = mutableListOf<RatchetState>()
        val decryptor = chain_decryptor(fixture, stateful_store(saved), real_pin_store(), mockk(relaxed = true), escrow_returning(null))

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first"))
        val replayed = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_second")

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, replayed)
        assertEquals(1, saved.size)
    }

    @Test
    fun `a session start message seen before stops without trying a saved copy`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val escrow = escrow_returning("saved copy")
        val decryptor = chain_decryptor(fixture, stateful_store(), real_pin_store(), mockk(relaxed = true), escrow)

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first"))
        val replayed = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_second")

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, replayed)
        coVerify(exactly = 0) { escrow.fetch_bound(any(), any(), any()) }
    }

    @Test
    fun `a session start message opened again under its own id keeps the session`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val saved = mutableListOf<RatchetState>()
        val decryptor = chain_decryptor(fixture, stateful_store(saved), real_pin_store(), mockk(relaxed = true), escrow_returning(null))

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first"))
        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first"))

        assertEquals(1, saved.size)
    }

    @Test
    fun `a sender that starts over after a session start message is seen again still replaces the session`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val saved = mutableListOf<RatchetState>()
        val decryptor = chain_decryptor(fixture, stateful_store(saved), real_pin_store(), mockk(relaxed = true), escrow_returning(null))
        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first"))
        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_second"))

        val restart = X3dh.perform_sender(
            sender_identity_jwk = fixture.sender_identity_jwk,
            recipient_identity_raw = RatchetCrypto.b64_decode(fixture.receiver_keys.identity_public_b64),
            recipient_signed_prekey_raw = RatchetCrypto.b64_decode(fixture.receiver_keys.spk_public_b64),
        )
        val restarted = Fixture(
            conversation_id = fixture.conversation_id,
            sender_identity_raw = fixture.sender_identity_raw,
            sender_state = DoubleRatchet.init_sender(
                conversation_id = fixture.conversation_id,
                shared_secret = restart.shared_secret,
                remote_signed_prekey_raw_b64 = fixture.receiver_keys.spk_public_b64,
            ),
            sender_ephemeral_raw = restart.ephemeral_public_raw,
            receiver_keys = fixture.receiver_keys,
            sender_identity_jwk = fixture.sender_identity_jwk,
        )
        val enc_restarted = DoubleRatchet.encrypt(restarted.sender_state, "starting over")
        val restarted_body = envelope_json(restarted.sender_identity_raw, recipient_data_for(restarted, enc_restarted))

        assertEquals("starting over", decryptor.try_decrypt(restarted_body, listOf(recipient_email), sender_email, "msg_third"))
        assertEquals(2, saved.size)
    }

    @Test
    fun `a chained message uses the session sender key over the envelope label`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val enc1 = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val first_body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val other_identity_raw = RatchetCrypto.generate_p256_keypair().public_raw
        val second_body = envelope_json(
            other_identity_raw,
            recipient_data_for(fixture, enc1).copy(ephemeral_key = null),
        )
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val identity_pins = real_pin_store()
        val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow_returning(null))

        assertEquals("first message", decryptor.try_decrypt(first_body, listOf(recipient_email), sender_email, "msg_first"))
        assertEquals("second message", decryptor.try_decrypt(second_body, listOf(recipient_email), sender_email, "msg_second"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_second", "second message", false, false, any()) }
        assertTrue(identity_pins.unacknowledged_changes.value.isEmpty())
        assertEquals(
            SenderIdentityContinuity.KNOWN,
            identity_pins.sender_continuity(fixture.conversation_id, sender_email, RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
        )
    }

    @Test
    fun `a session without a bound sender key adopts a known envelope key`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "chained message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val saved = mutableListOf(receiver_state_from(fixture))
        assertNull(saved.single().remote_identity_key)
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, RatchetCrypto.b64_encode(fixture.sender_identity_raw))
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, mockk(relaxed = true), escrow_returning(null))

        assertEquals("chained message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_legacy"))

        assertEquals(RatchetCrypto.b64_encode(fixture.sender_identity_raw), saved.last().remote_identity_key)
    }

    @Test
    fun `a session without a bound sender key leaves an unknown envelope key unbound`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "chained message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val saved = mutableListOf(receiver_state_from(fixture))
        val decryptor = chain_decryptor(fixture, stateful_store(saved), real_pin_store(), mockk(relaxed = true), escrow_returning(null))

        assertEquals("chained message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_legacy"))

        assertNull(saved.last().remote_identity_key)
    }

    @Test
    fun `a cached message settles against the session sender key`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "cached message")
        val other_identity_raw = RatchetCrypto.generate_p256_keypair().public_raw
        val body = envelope_json(other_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val bound_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val saved = mutableListOf(receiver_state_from(fixture).apply { remote_identity_key = bound_identity })
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, bound_identity)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unconfirmed("msg_cached") } returns true
        every { plaintext_cache.is_sender_unauthenticated("msg_cached") } returns false
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, plaintext_cache, escrow_returning(null))

        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_cached")

        verify(exactly = 1) { plaintext_cache.confirm_sender("msg_cached") }
    }

    @Test
    fun `a cached message without a session sender key stays unconfirmed`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "cached message")
        val remembered_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val saved = mutableListOf(receiver_state_from(fixture))
        assertNull(saved.single().remote_identity_key)
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, remembered_identity)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unconfirmed("msg_unbound") } returns true
        every { plaintext_cache.is_sender_unauthenticated("msg_unbound") } returns false
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, plaintext_cache, escrow_returning(null))

        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_unbound")

        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
    }

    @Test
    fun `an own identity key on the envelope label alone does not confirm a cached message`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "cached message")
        val own_identity_raw = RatchetCrypto.b64_decode(fixture.receiver_keys.identity_public_b64)
        val body = envelope_json(own_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val saved = mutableListOf(receiver_state_from(fixture))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unconfirmed("msg_own_label") } returns true
        every { plaintext_cache.is_sender_unauthenticated("msg_own_label") } returns false
        val decryptor = chain_decryptor(fixture, stateful_store(saved), real_pin_store(), plaintext_cache, escrow_returning(null))

        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_own_label")

        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
    }

    @Test
    fun `an unreadable sender history still consults the pinned key`() = runTest {
        val identity_pins = real_pin_store(unreadable_prefix = "hist_")
        val conversation_id = X3dh.derive_conversation_id(recipient_email, sender_email)
        val pinned_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        val other_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        identity_pins.pin_if_absent(conversation_id, sender_email, pinned_identity)

        assertEquals(
            SenderIdentityContinuity.KNOWN,
            identity_pins.sender_continuity(conversation_id, sender_email, pinned_identity),
        )
        assertEquals(
            SenderIdentityContinuity.CHANGED,
            identity_pins.sender_continuity(conversation_id, sender_email, other_identity),
        )
    }

    @Test
    fun `an unreadable sender history is never overwritten`() = runTest {
        val identity_pins = real_pin_store(unreadable_prefix = "hist_")
        val identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

        identity_pins.remember_sender_identity(sender_email, identity)

        assertTrue(pin_values.keys.none { it.startsWith("hist_") })
    }

    @Test
    fun `a known contact reached from another address keeps its identity pin`() = runTest {
        val identity_pins = real_pin_store()
        val first_conversation = X3dh.derive_conversation_id(recipient_email, sender_email)
        val second_conversation = X3dh.derive_conversation_id("second@aster.cx", sender_email)
        val known_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        val served_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        identity_pins.remember_sender_identity(sender_email, known_identity)

        assertEquals(
            IdentityPinOutcome.CHANGED,
            identity_pins.evaluate(second_conversation, sender_email, served_identity),
        )
        assertEquals(
            IdentityPinOutcome.FIRST_CONTACT,
            identity_pins.evaluate(second_conversation, sender_email, known_identity),
        )
        assertEquals(
            IdentityPinOutcome.FIRST_CONTACT,
            identity_pins.evaluate(first_conversation, "new@aster.cx", served_identity),
        )
    }

    @Test
    fun `a first outgoing pin is remembered for the contact address`() = runTest {
        val identity_pins = real_pin_store()
        val first_conversation = X3dh.derive_conversation_id(recipient_email, sender_email)
        val second_conversation = X3dh.derive_conversation_id("second@aster.cx", sender_email)
        val pinned_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        val served_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        identity_pins.pin_if_absent(first_conversation, sender_email, pinned_identity)

        assertEquals(
            IdentityPinOutcome.CHANGED,
            identity_pins.evaluate(second_conversation, sender_email, served_identity),
        )
        assertEquals(
            SenderIdentityContinuity.CHANGED,
            identity_pins.sender_continuity(second_conversation, sender_email, served_identity),
        )
    }

    @Test
    fun `an unreadable contact history never yields a first contact`() = runTest {
        val identity_pins = real_pin_store(unreadable_prefix = "hist_")
        val conversation_id = X3dh.derive_conversation_id(recipient_email, sender_email)
        val identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

        assertEquals(
            IdentityPinOutcome.CHANGED,
            identity_pins.evaluate(conversation_id, sender_email, identity),
        )
    }

    private fun fixture_for_receiver(
        receiver: ReceiverKeys,
        sender_identity_kp: RatchetCrypto.EcKeyPair = RatchetCrypto.generate_p256_keypair(),
    ): Fixture {
        val conversation_id = X3dh.derive_conversation_id(recipient_email, sender_email)
        val sender_result = X3dh.perform_sender(
            sender_identity_jwk = to_private_jwk(sender_identity_kp),
            recipient_identity_raw = RatchetCrypto.b64_decode(receiver.identity_public_b64),
            recipient_signed_prekey_raw = RatchetCrypto.b64_decode(receiver.spk_public_b64),
        )
        val sender_state = DoubleRatchet.init_sender(
            conversation_id = conversation_id,
            shared_secret = sender_result.shared_secret,
            remote_signed_prekey_raw_b64 = receiver.spk_public_b64,
        )
        return Fixture(
            conversation_id = conversation_id,
            sender_identity_raw = sender_identity_kp.public_raw,
            sender_state = sender_state,
            sender_ephemeral_raw = sender_result.ephemeral_public_raw,
            receiver_keys = receiver,
            sender_identity_jwk = to_private_jwk(sender_identity_kp),
        )
    }

    private class EstablishedSession(
        val receiver: ReceiverKeys,
        val sender_identity_kp: RatchetCrypto.EcKeyPair,
        val established_identity_b64: String,
        val saved: MutableList<RatchetState>,
    )

    private fun established_session(): EstablishedSession {
        val receiver_identity_kp = RatchetCrypto.generate_p256_keypair()
        val receiver_spk_kp = RatchetCrypto.generate_p256_keypair()
        val receiver = ReceiverKeys(
            to_private_jwk(receiver_identity_kp),
            RatchetCrypto.b64_encode(receiver_identity_kp.public_raw),
            to_private_jwk(receiver_spk_kp),
            RatchetCrypto.b64_encode(receiver_spk_kp.public_raw),
        )
        val sender_identity_kp = RatchetCrypto.generate_p256_keypair()
        val original = fixture_for_receiver(receiver, sender_identity_kp)
        val established_identity_b64 = RatchetCrypto.b64_encode(original.sender_identity_raw)
        val state = receiver_state_from(original).also { it.remote_identity_key = established_identity_b64 }
        return EstablishedSession(receiver, sender_identity_kp, established_identity_b64, mutableListOf(state))
    }

    private suspend fun receive_bootstrap(
        session: EstablishedSession,
        bootstrap: Fixture,
        plaintext: String,
        continuity: SenderIdentityContinuity,
        ratchet_api: RatchetApi,
        syncer: RatchetStateSyncer = mockk(relaxed = true),
        plaintext_cache: RatchetPlaintextCache = mockk(relaxed = true),
        identity_pins: RatchetIdentityPinStore = pin_store(continuity = continuity),
        keys_api: KeysApi = mockk(relaxed = true),
    ): String? {
        coEvery { syncer.fetch_from_server(any()) } returns null
        val enc = DoubleRatchet.encrypt(bootstrap.sender_state, plaintext)
        val body = envelope_json(bootstrap.sender_identity_raw, recipient_data_for(bootstrap, enc))
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, session.receiver)
        val decryptor = new_decryptor(
            stateful_store(session.saved),
            session_key_store,
            ratchet_api,
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            keys_api = keys_api,
        )
        return decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "message-1")
    }

    private fun directory_publishing(identity_b64: String?): RatchetApi {
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } returns if (identity_b64 == null) {
            OwnRatchetIdentityLookup.NotFound
        } else {
            OwnRatchetIdentityLookup.Found(RatchetIdentityResponse(kem_identity_key = identity_b64, signed_prekey = "spk"))
        }
        return ratchet_api
    }

    @Test
    fun `an unconfirmed identity cannot replace an established session by bootstrapping`() = runTest {
        val session = established_session()
        val intruder = fixture_for_receiver(session.receiver)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val result = receive_bootstrap(
            session,
            intruder,
            "forged",
            SenderIdentityContinuity.CHANGED,
            directory_publishing(session.established_identity_b64),
            syncer,
            plaintext_cache,
        )

        assertEquals("forged", result)
        assertEquals(1, session.saved.size)
        assertEquals(session.established_identity_b64, session.saved.last().remote_identity_key)
        coVerify(exactly = 0) { syncer.sync(any(), any()) }
        coVerify { plaintext_cache.put("message-1", "forged", false, true, any()) }
    }

    @Test
    fun `a directory confirmed identity replaces an established session`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)

        val result = receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            directory_publishing(rotated_b64),
        )

        assertEquals("rotated", result)
        assertEquals(rotated_b64, session.saved.last().remote_identity_key)
    }

    @Test
    fun `a remembered identity replaces an established session`() = runTest {
        val session = established_session()
        val remembered = fixture_for_receiver(session.receiver)
        val remembered_b64 = RatchetCrypto.b64_encode(remembered.sender_identity_raw)

        receive_bootstrap(
            session,
            remembered,
            "remembered",
            SenderIdentityContinuity.KNOWN,
            directory_publishing(null),
        )

        assertEquals(remembered_b64, session.saved.last().remote_identity_key)
    }

    @Test
    fun `the same identity starting a new chain replaces an established session`() = runTest {
        val session = established_session()
        val restarted = fixture_for_receiver(session.receiver, session.sender_identity_kp)

        val result = receive_bootstrap(
            session,
            restarted,
            "restarted",
            SenderIdentityContinuity.NEW,
            directory_publishing(null),
        )

        assertEquals("restarted", result)
        assertEquals(2, session.saved.size)
        assertEquals(session.established_identity_b64, session.saved.last().remote_identity_key)
    }

    private val owner_passphrase = "decryptor-owner-fixture"

    private class OwnerKey(val armored_public: String, val fingerprint: String, val armored_secret: String)

    private fun owner_key(): OwnerKey {
        val generator = Ed25519KeyPairGenerator()
        generator.init(Ed25519KeyGenerationParameters(java.security.SecureRandom()))
        val key_pair = BcPGPKeyPair(PublicKeyAlgorithmTags.EDDSA_LEGACY, generator.generateKeyPair(), java.util.Date())
        val digests = BcPGPDigestCalculatorProvider()
        val subpackets = PGPSignatureSubpacketGenerator()
        subpackets.setKeyFlags(false, KeyFlags.CERTIFY_OTHER or KeyFlags.SIGN_DATA)
        val secret = PGPSecretKey(
            PGPSignature.DEFAULT_CERTIFICATION,
            key_pair,
            "Fixture <$sender_email>",
            digests.get(HashAlgorithmTags.SHA1),
            subpackets.generate(),
            null,
            BcPGPContentSignerBuilder(key_pair.publicKey.algorithm, HashAlgorithmTags.SHA256),
            BcPBESecretKeyEncryptorBuilder(SymmetricKeyAlgorithmTags.AES_256, digests.get(HashAlgorithmTags.SHA256))
                .build(owner_passphrase.toCharArray()),
        )
        val armored_public = armor { secret.publicKey.encode(it) }
        return OwnerKey(
            armored_public = armored_public,
            fingerprint = PrekeyBindingVerifier.owner_fingerprint(armored_public)!!,
            armored_secret = armor { secret.encode(it) },
        )
    }

    private fun armor(write: (ArmoredOutputStream) -> Unit): String {
        val out = java.io.ByteArrayOutputStream()
        ArmoredOutputStream(out).use(write)
        return out.toString(Charsets.UTF_8.name())
    }

    private fun binding_signed_by(owner: OwnerKey, identity_b64: String): String {
        val armored = PrekeyBindingSigner.sign_cleartext(
            armored_secret_key = owner.armored_secret,
            passphrase = owner_passphrase.toCharArray(),
            text = PrekeyBindingSigner.canonical_binding(identity_b64, "spk"),
        )
        return java.util.Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8))
    }

    private fun sender_publishing(directory_identity_b64: String, bundle_identity_b64: String, signature: String): RatchetApi {
        val ratchet_api = directory_publishing(directory_identity_b64)
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns null
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns PrekeyBundleResponse(
            user_id = "u_sender",
            kem_identity_key = bundle_identity_b64,
            signed_prekey = "spk",
            signed_prekey_signature = signature,
        )
        return ratchet_api
    }

    private fun serving_owner_key(owner: OwnerKey): KeysApi {
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        return keys_api
    }

    private fun bound_pins(owner_pin: String?, binding_verified: Boolean): RatchetIdentityPinStore {
        val pins = pin_store(continuity = SenderIdentityContinuity.CHANGED)
        every { pins.owner_key_pin(any()) } returns owner_pin
        every { pins.is_prekey_binding_verified(any()) } returns binding_verified
        return pins
    }

    private fun assert_refused(session: EstablishedSession, plaintext_cache: RatchetPlaintextCache, plaintext: String) {
        assertEquals(1, session.saved.size)
        assertEquals(session.established_identity_b64, session.saved.last().remote_identity_key)
        coVerify { plaintext_cache.put("message-1", plaintext, false, true, any()) }
    }

    @Test
    fun `a changed identity with a verified binding under the pinned owner key replaces a bound session`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)
        val owner = owner_key()

        val result = receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            sender_publishing(rotated_b64, rotated_b64, binding_signed_by(owner, rotated_b64)),
            identity_pins = bound_pins(owner.fingerprint, binding_verified = true),
            keys_api = serving_owner_key(owner),
        )

        assertEquals("rotated", result)
        assertEquals(rotated_b64, session.saved.last().remote_identity_key)
    }

    @Test
    fun `a changed identity with a verified binding replaces a bound session that has no owner pin`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)
        val owner = owner_key()

        receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            sender_publishing(rotated_b64, rotated_b64, binding_signed_by(owner, rotated_b64)),
            identity_pins = bound_pins(null, binding_verified = true),
            keys_api = serving_owner_key(owner),
        )

        assertEquals(rotated_b64, session.saved.last().remote_identity_key)
    }

    @Test
    fun `a changed identity signed by an owner key other than the pinned one is refused`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)
        val pinned = owner_key()
        val served = owner_key()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val result = receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            sender_publishing(rotated_b64, rotated_b64, binding_signed_by(served, rotated_b64)),
            plaintext_cache = plaintext_cache,
            identity_pins = bound_pins(pinned.fingerprint, binding_verified = true),
            keys_api = serving_owner_key(served),
        )

        assertEquals("rotated", result)
        assert_refused(session, plaintext_cache, "rotated")
    }

    @Test
    fun `a changed identity is refused when the bound sender bundle carries another identity`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)
        val owner = owner_key()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            sender_publishing(
                rotated_b64,
                session.established_identity_b64,
                binding_signed_by(owner, session.established_identity_b64),
            ),
            plaintext_cache = plaintext_cache,
            identity_pins = bound_pins(null, binding_verified = true),
            keys_api = serving_owner_key(owner),
        )

        assert_refused(session, plaintext_cache, "rotated")
    }

    @Test
    fun `a changed identity with an unsigned bundle is refused once an owner key is pinned`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)
        val owner = owner_key()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            sender_publishing(rotated_b64, rotated_b64, "legacy-signature"),
            plaintext_cache = plaintext_cache,
            identity_pins = bound_pins(owner.fingerprint, binding_verified = false),
            keys_api = serving_owner_key(owner),
        )

        assert_refused(session, plaintext_cache, "rotated")
    }

    @Test
    fun `a changed identity with a forged binding is refused for a bound sender`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)
        val served = owner_key()
        val forger = owner_key()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            sender_publishing(rotated_b64, rotated_b64, binding_signed_by(forger, rotated_b64)),
            plaintext_cache = plaintext_cache,
            identity_pins = bound_pins(null, binding_verified = true),
            keys_api = serving_owner_key(served),
        )

        assert_refused(session, plaintext_cache, "rotated")
    }

    @Test
    fun `a changed identity from a sender never bound or pinned still replaces the session`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)
        val keys_api = mockk<KeysApi>(relaxed = true)

        receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            sender_publishing(rotated_b64, rotated_b64, "legacy-signature"),
            identity_pins = bound_pins(null, binding_verified = false),
            keys_api = keys_api,
        )

        assertEquals(rotated_b64, session.saved.last().remote_identity_key)
        coVerify(exactly = 0) { keys_api.get_recipient_public_key(any(), any()) }
    }

    @Test
    fun `a changed identity without directory confirmation is refused even with a verified binding`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)
        val owner = owner_key()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            sender_publishing(session.established_identity_b64, rotated_b64, binding_signed_by(owner, rotated_b64)),
            plaintext_cache = plaintext_cache,
            identity_pins = bound_pins(owner.fingerprint, binding_verified = true),
            keys_api = serving_owner_key(owner),
        )

        assert_refused(session, plaintext_cache, "rotated")
    }

    @Test
    fun `a new identity replaces an established session only when the directory confirms it`() = runTest {
        val confirmed_session = established_session()
        val confirmed = fixture_for_receiver(confirmed_session.receiver)
        val confirmed_b64 = RatchetCrypto.b64_encode(confirmed.sender_identity_raw)
        receive_bootstrap(
            confirmed_session,
            confirmed,
            "confirmed",
            SenderIdentityContinuity.NEW,
            directory_publishing(confirmed_b64),
        )
        assertEquals(confirmed_b64, confirmed_session.saved.last().remote_identity_key)

        val unconfirmed_session = established_session()
        val unconfirmed = fixture_for_receiver(unconfirmed_session.receiver)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        receive_bootstrap(
            unconfirmed_session,
            unconfirmed,
            "unconfirmed",
            SenderIdentityContinuity.NEW,
            directory_publishing(null),
            plaintext_cache = plaintext_cache,
        )
        assert_refused(unconfirmed_session, plaintext_cache, "unconfirmed")
    }
}
