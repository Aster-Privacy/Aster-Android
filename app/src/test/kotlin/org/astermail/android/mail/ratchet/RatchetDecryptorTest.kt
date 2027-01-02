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
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.astermail.android.api.ratchet.EscrowUpload
import org.astermail.android.api.ratchet.PlaintextEscrowEntry
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetIdentityHistoryEntry
import org.astermail.android.api.ratchet.RatchetIdentityResponse
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.AddressKeySet
import org.astermail.android.crypto.ratchet.AddressKeySource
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetDecryptorTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val sender_email = "hello@astermail.org"
    private val recipient_email = "kchaos@aster.cx"
    private val alias_email = "post@aster.cx"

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
        MinimumHandshakeSwitch.enforced_override = null
        MinimumHandshakeSwitch.since_ms_override = null
        DoubleRatchet.require_key_commitment = false
        unmockkObject(SecurePrefs)
        unmockkStatic(Base64::class)
    }

    private val pin_values = mutableMapOf<String, Any?>()
    private var pin_index_unreadable = false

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
        every { prefs.all } answers {
            if (pin_index_unreadable) throw SecurityException("unreadable")
            pin_values.toMap()
        }
        return prefs
    }

    private fun opener_of(identity_key: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(identity_key.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun with_case_twin(body: String): String {
        val envelope = json.decodeFromString<RatchetEnvelope>(body)
        val recipient = envelope.recipients.getValue(recipient_email)
        return json.encodeToString(
            envelope.copy(recipients = mapOf(recipient_email to recipient, recipient_email.uppercase() to recipient)),
        )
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
        primary_known: Boolean = true,
    ): RatchetDecryptor = RatchetDecryptor(
        state_store,
        session_key_store.also { store ->
            if (primary_known && store.get_user_email().isNullOrBlank()) store.put_user_email(recipient_email)
        },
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
        flagged: Boolean = false,
        account_bound: Boolean = false,
    ): MessageEscrow {
        val escrow = mockk<MessageEscrow>(relaxed = true)
        coEvery { escrow.fetch(any()) } returns plaintext
        coEvery { escrow.fetch_bound(any(), any(), any()) } returns plaintext?.let {
            EscrowedPlaintext(
                plaintext = it,
                verified = verified,
                unconfirmed_sender = unconfirmed_sender || !verified,
                flagged = flagged,
                account_bound = account_bound && verified,
            )
        }
        return escrow
    }

    private companion object {
        const val LANE_SENT_AT = 1_790_000_000_000L
        const val FLOOR_AT = 1_780_000_000_000_000L
        const val AFTER_FLOOR = FLOOR_AT + 60_000_000L
        const val RETIRED_AT = 1_790_000_000_000_000L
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
        every { identity_pins.account_bound_floor_at(any(), any()) } returns 0L
        coEvery { identity_pins.claim_lane_nonce(any(), any(), any(), any(), any(), any(), any()) } returns
            LaneReplayClaim(LaneFreshness.FRESH, LaneReplay.EMPTY, false)
        coEvery { identity_pins.seed_lane_nonce(any(), any(), any(), any(), any(), any(), any()) } returns null
        coEvery { identity_pins.judge_delivery(any(), any(), any(), any(), any(), any(), any()) } returns DeliveryVerdict.FIRST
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

    private class FixtureKeys(
        val sender_identity: RatchetCrypto.EcKeyPair = RatchetCrypto.generate_p256_keypair(),
        val receiver_identity: RatchetCrypto.EcKeyPair = RatchetCrypto.generate_p256_keypair(),
        val receiver_spk: RatchetCrypto.EcKeyPair = RatchetCrypto.generate_p256_keypair(),
    )

    private fun account_keys_of(keys: FixtureKeys): ReceiverKeys = ReceiverKeys(
        to_private_jwk(keys.receiver_identity),
        RatchetCrypto.b64_encode(keys.receiver_identity.public_raw),
        to_private_jwk(keys.receiver_spk),
        RatchetCrypto.b64_encode(keys.receiver_spk.public_raw),
    )

    private fun build_fixture(
        address: String = recipient_email,
        x3dh_version: Int = X3dh.VERSION_LEGACY,
        account_binding: HandshakeV5.Binding? = null,
        keys: FixtureKeys = FixtureKeys(),
        address_keys: AddressKeySet? = null,
    ): Fixture {
        val sender_identity_kp = keys.sender_identity
        val sender_identity_jwk = to_private_jwk(sender_identity_kp)
        val account = account_keys_of(keys)
        val receiver_identity_jwk = address_keys?.identity_jwk ?: account.identity_jwk
        val receiver_identity_public_b64 = address_keys?.identity_public ?: account.identity_public_b64
        val receiver_spk_jwk = address_keys?.signed_prekey_jwk ?: account.spk_jwk
        val receiver_spk_public_b64 = address_keys?.signed_prekey_public ?: account.spk_public_b64

        val conversation_id = X3dh.derive_conversation_id(address, sender_email)

        val sender_result = X3dh.perform_sender(
            sender_identity_jwk = sender_identity_jwk,
            recipient_identity_raw = java.util.Base64.getDecoder().decode(receiver_identity_public_b64),
            recipient_signed_prekey_raw = java.util.Base64.getDecoder().decode(receiver_spk_public_b64),
            x3dh_version = x3dh_version,
            account_binding = account_binding,
        )

        val sender_state = DoubleRatchet.init_sender(
            conversation_id = conversation_id,
            shared_secret = sender_result.shared_secret,
            remote_signed_prekey_raw_b64 = receiver_spk_public_b64,
        )
        sender_state.session_binding = sender_result.session_binding?.let { RatchetCrypto.b64_encode(it) }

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
    fun `a first session whose replay check cannot decide opens unverified without being adopted`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))

        val saved = mutableListOf<RatchetState>()
        val state_store = stateful_store(saved)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val identity_pins = pin_store()
        coEvery { identity_pins.claim_bootstrap(any(), any(), any(), any(), any()) } returns BootstrapClaim.UNKNOWN
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            mockk(relaxed = true),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_unknown_claim")

        assertEquals("hello kchaos", result)
        assertTrue(saved.isEmpty())
        coVerify(exactly = 1) { plaintext_cache.put("msg_unknown_claim", "hello kchaos", any(), true, any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_unknown_claim", "hello kchaos", any(), false, any()) }
    }

    private class OpeningMarks {
        val unauthenticated = HashMap<String, Boolean>()
        val unconfirmed = HashMap<String, Boolean>()
        val openers = HashMap<String, String?>()
        val confirmed = ArrayList<String>()
        val undecided = HashSet<String>()
    }

    private fun tracking_cache(marks: OpeningMarks): RatchetPlaintextCache {
        val cache = mockk<RatchetPlaintextCache>(relaxed = true)
        coEvery { cache.put(any(), any(), any(), any(), any()) } answers {
            val id = firstArg<String>()
            marks.unauthenticated[id] = thirdArg()
            marks.unconfirmed[id] = arg(3)
        }
        every { cache.is_sender_unauthenticated(any()) } answers { marks.unauthenticated[firstArg<String?>()] == true }
        every { cache.is_sender_unconfirmed(any()) } answers { marks.unconfirmed[firstArg<String?>()] == true }
        coEvery { cache.record_opening_key(any(), any(), any()) } answers { marks.openers[firstArg()] = thirdArg() }
        every { cache.opening_key(any()) } answers { marks.openers[firstArg<String?>()] }
        every { cache.confirm_sender(any()) } answers {
            val id = firstArg<String>()
            marks.confirmed += id
            marks.unconfirmed[id] = false
        }
        every { cache.mark_undecided(any()) } answers { marks.undecided += firstArg<String>() }
        every { cache.is_undecided(any()) } answers { firstArg<String?>() in marks.undecided }
        return cache
    }

    private fun undecided_pins(continuity: SenderIdentityContinuity, floor: Long? = null): RatchetIdentityPinStore =
        pin_store(continuity = continuity).also { mocked ->
            coEvery { mocked.claim_bootstrap(any(), any(), any(), any(), any()) } returns BootstrapClaim.UNKNOWN
            every { mocked.account_bound_floor_at(any(), any()) } returns floor
        }

    private fun undecided_decryptor(
        fixture: Fixture,
        saved: MutableList<RatchetState>,
        identity_pins: RatchetIdentityPinStore,
        plaintext_cache: RatchetPlaintextCache,
        account: ReceiverKeys,
        escrow: MessageEscrow = escrow_returning(null),
        lane_vault: LaneReplayVault = MemoryLaneReplayVault(),
    ): RatchetDecryptor {
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, account)
        return new_decryptor(
            stateful_store(saved),
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            escrow = escrow,
            lane_vault = lane_vault,
        )
    }

    @Test
    fun `an undecided session start stays unverified on every later read`() = runTest {
        val keys = FixtureKeys()
        val account = account_keys_of(keys)
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )
        val saved = mutableListOf<RatchetState>()
        val marks = OpeningMarks()
        val decryptor = undecided_decryptor(
            fixture,
            saved,
            undecided_pins(SenderIdentityContinuity.KNOWN),
            tracking_cache(marks),
            account,
        )

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_undecided"))
        assertTrue(saved.isEmpty())
        val bound_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        saved += receiver_state_from(fixture).apply { remote_identity_key = bound_identity }
        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_undecided")
        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_undecided")

        assertTrue(marks.confirmed.isEmpty())
        assertEquals(true, marks.unconfirmed["msg_undecided"])
        assertEquals(true, marks.unauthenticated["msg_undecided"])
        assertNull(marks.openers["msg_undecided"])
    }

    @Test
    fun `an undecided session start under a changed key stays held and flags the rotation`() = runTest {
        val keys = FixtureKeys()
        val account = account_keys_of(keys)
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )
        val identity_pins = undecided_pins(SenderIdentityContinuity.CHANGED)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = undecided_decryptor(fixture, mutableListOf(), identity_pins, plaintext_cache, account)

        val sender_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_changed"))

        verify(exactly = 1) { plaintext_cache.mark_sender_held("msg_changed") }
        verify(exactly = 1) { plaintext_cache.record_held_identity("msg_changed", any()) }
        coVerify(exactly = 1) { identity_pins.flag_sender_rotation(any(), sender_email, sender_identity, any()) }
    }

    @Test
    fun `a later message of an undecided session start stays unverified and is not kept`() = runTest {
        val keys = FixtureKeys()
        val account = account_keys_of(keys)
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val enc1 = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val first_body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )
        val second_body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc1).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )
        val saved = mutableListOf<RatchetState>()
        val marks = OpeningMarks()
        val decryptor = undecided_decryptor(
            fixture,
            saved,
            undecided_pins(SenderIdentityContinuity.KNOWN, floor = 0L),
            tracking_cache(marks),
            account,
        )

        assertEquals("first message", decryptor.try_decrypt(first_body, listOf(recipient_email), sender_email, "msg_first"))
        assertTrue(saved.isEmpty())
        assertEquals("second message", decryptor.try_decrypt(second_body, listOf(recipient_email), sender_email, "msg_second"))

        assertTrue(saved.isEmpty())
        assertEquals(true, marks.unauthenticated["msg_first"])
        assertEquals(true, marks.unauthenticated["msg_second"])
        assertEquals(true, marks.unconfirmed["msg_second"])
        assertNull(marks.openers["msg_second"])
    }

    @Test
    fun `an escrow copy never upgrades an undecided session start`() = runTest {
        val keys = FixtureKeys()
        val account = account_keys_of(keys)
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )
        val marks = OpeningMarks()
        val decryptor = undecided_decryptor(
            fixture,
            mutableListOf(),
            undecided_pins(SenderIdentityContinuity.KNOWN),
            tracking_cache(marks),
            account,
            escrow_returning("hello kchaos"),
        )

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_undecided"))
        assertNull(decryptor.upgrade_from_escrow(body, listOf(recipient_email), sender_email, "msg_undecided"))

        assertEquals(true, marks.unauthenticated["msg_undecided"])
        assertEquals(true, marks.unconfirmed["msg_undecided"])
    }

    @Test
    fun `an escrow copy never upgrades an undecided session start after its cache marks are gone`() = runTest {
        val keys = FixtureKeys()
        val account = account_keys_of(keys)
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )
        val marks = OpeningMarks()
        val identity_pins = undecided_pins(SenderIdentityContinuity.KNOWN)
        coEvery { identity_pins.bootstrap_pending(sender_email, "msg_undecided") } returns true
        val decryptor = undecided_decryptor(
            fixture,
            mutableListOf(),
            identity_pins,
            tracking_cache(marks),
            account,
            escrow_returning("hello kchaos"),
        )

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_undecided"))
        marks.undecided.clear()
        assertNull(decryptor.upgrade_from_escrow(body, listOf(recipient_email), sender_email, "msg_undecided"))

        assertEquals(true, marks.unauthenticated["msg_undecided"])
    }

    private suspend fun open_with_recipient_keys(keys: List<String>, with_ratchet_keys: Boolean): Pair<String, MessageEscrow> {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val recipient = recipient_data_for(fixture, enc0)
        val body = json.encodeToString(
            RatchetEnvelope(
                type = "double_ratchet_v2",
                sender_identity_key = RatchetCrypto.b64_encode(fixture.sender_identity_raw),
                recipients = keys.associateWith { recipient },
            ),
        )
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val session_key_store = SessionKeyStore(null)
        if (with_ratchet_keys) seed_session_key_store(session_key_store, fixture.receiver_keys)
        val escrow = mockk<MessageEscrow>(relaxed = true)
        coEvery { escrow.fetch_bound(any(), any(), any()) } returns null
        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            mockk(relaxed = true),
            syncer,
            mockk(relaxed = true),
            escrow = escrow,
        )
        return decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_case") to escrow
    }

    @Test
    fun `an envelope with recipient keys that differ only in case is refused before any opening path`() = runTest {
        assertEquals("hello kchaos", open_with_recipient_keys(listOf(recipient_email), with_ratchet_keys = true).first)

        for (with_ratchet_keys in listOf(true, false)) {
            for (keys in listOf(
                listOf(recipient_email, "KChaos@aster.cx"),
                listOf("KCHAOS@aster.cx", recipient_email),
                listOf(recipient_email, " kchaos@ASTER.cx", alias_email),
                listOf(alias_email, "Post@aster.cx"),
            )) {
                val (result, escrow) = open_with_recipient_keys(keys, with_ratchet_keys)
                assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
                coVerify(exactly = 0) { escrow.fetch_bound(any(), any(), any()) }
            }
        }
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
    fun `saved copies claiming one identity key are grouped by their own senders`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "from escrow")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val identity_pins = pin_store()
        val tags = mutableListOf<String>()
        coEvery { identity_pins.judge_delivery(any(), any(), capture(tags), any(), any(), any(), any()) } returns DeliveryVerdict.FIRST

        val decryptor = new_decryptor(
            mockk(relaxed = true),
            SessionKeyStore(null),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            identity_pins = identity_pins,
            escrow = escrow_returning("from escrow"),
        )
        decryptor.try_decrypt(body, listOf(recipient_email), "first@example.org", "msg_group_a")
        decryptor.try_decrypt(body, listOf(recipient_email), "second@example.org", "msg_group_b")

        assertEquals(2, tags.size)
        assertTrue(tags[0] != tags[1])
    }

    @Test
    fun `a message opened from its saved copy records its delivery`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "from escrow")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val identity_pins = pin_store()

        val decryptor = new_decryptor(
            mockk(relaxed = true),
            SessionKeyStore(null),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            identity_pins = identity_pins,
            escrow = escrow_returning("from escrow"),
        )
        assertEquals("from escrow", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_escrow"))

        coVerify { identity_pins.judge_delivery(any(), DeliveryLog.item("msg_escrow"), any(), any(), true, any(), any()) }
    }

    @Test
    fun `a saved copy claiming our own identity key still records its delivery`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "from escrow")
        val own_identity_raw = RatchetCrypto.b64_decode(fixture.receiver_keys.identity_public_b64)
        val body = envelope_json(own_identity_raw, recipient_data_for(fixture, enc0))
        val identity_pins = pin_store()
        val session_key_store = SessionKeyStore(null).also { seed_session_key_store(it, fixture.receiver_keys) }

        val decryptor = new_decryptor(
            mockk(relaxed = true),
            session_key_store,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            identity_pins = identity_pins,
            escrow = escrow_returning("from escrow"),
        )
        assertEquals("from escrow", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_escrow_own"))

        coVerify { identity_pins.judge_delivery(any(), DeliveryLog.item("msg_escrow_own"), DeliveryLog.group_tag(null, sender_email), any(), true, any(), any()) }
    }

    @Test
    fun `a saved copy whose sealed bytes arrived under another item reads unverified`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "from escrow")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val identity_pins = pin_store()
        coEvery { identity_pins.judge_delivery(any(), any(), any(), any(), any(), any(), any()) } returns DeliveryVerdict.REPEAT
        val marks = OpeningMarks()

        val decryptor = new_decryptor(
            mockk(relaxed = true),
            SessionKeyStore(null),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            plaintext_cache = tracking_cache(marks),
            identity_pins = identity_pins,
            escrow = escrow_returning("from escrow"),
        )
        assertEquals("from escrow", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_moved"))

        assertEquals(true, marks.unauthenticated["msg_moved"])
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

    private suspend fun reopen_on_new_device(restarted: Boolean): Pair<RatchetStateStore, RatchetStateSyncer> {
        val keys = FixtureKeys()
        val fixture = build_fixture(keys = keys)

        val opening = recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "first message"))
        val server_state = receiver_state_from(fixture)
        assertEquals("first message", DoubleRatchet.decrypt(server_state, opening))
        val reply = recipient_data_for(fixture, DoubleRatchet.encrypt(server_state, "reply"))
        assertEquals("reply", DoubleRatchet.decrypt(fixture.sender_state, reply))
        val third = recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "third message"))
        assertEquals("third message", DoubleRatchet.decrypt(server_state, third))
        assertTrue(server_state.dh_remote_public != opening.header.dh_public)

        val next = if (restarted) build_fixture(keys = keys) else fixture
        val delivered = if (restarted) {
            recipient_data_for(next, DoubleRatchet.encrypt(next.sender_state, "restarted"))
        } else {
            opening
        }
        val body = envelope_json(next.sender_identity_raw, delivered)

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(fixture.conversation_id) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(fixture.conversation_id) } returns server_state
        coEvery { syncer.sync(any(), any()) } returns true
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)

        val decryptor = new_decryptor(state_store, session_key_store, mockk(relaxed = true), syncer, mockk(relaxed = true))
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email)

        assertEquals(if (restarted) "restarted" else "first message", result)
        return state_store to syncer
    }

    @Test
    fun `reopened first message leaves the synced session in place`() = runTest {
        val (state_store, syncer) = reopen_on_new_device(restarted = false)

        coVerify(exactly = 0) { syncer.sync(any(), any()) }
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `new session is saved when the synced session never received its key`() = runTest {
        val (state_store, syncer) = reopen_on_new_device(restarted = true)

        coVerify(exactly = 1) { syncer.sync(any(), any()) }
        coVerify(exactly = 1) { state_store.save(any()) }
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
        reshape: (RatchetRecipientData) -> RatchetRecipientData = { it },
        lane_sender: String = RatchetCrypto.b64_encode(fixture.sender_identity_raw),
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
            reshape(recipient_data_for(fixture, enc2).copy(recovery = lane_for(fixture, enc2, binding, lane_sender))),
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
        keys_api: KeysApi = mockk(relaxed = true),
        primary: String? = null,
        ratchet_api: RatchetApi = directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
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
        primary?.let { session_key_store.put_user_email(it) }
        return new_decryptor(
            state_store,
            session_key_store,
            ratchet_api,
            syncer,
            auth_repo,
            plaintext_cache,
            identity_pins = identity_pins,
            escrow = escrow,
            keys_api = keys_api,
            lane_vault = lane_vault,
        )
    }

    private suspend fun known_lane_outcome(
        received_at_us: Long?,
        directory_for: (String) -> RatchetApi,
    ): Pair<Boolean, LaneSenderPin> {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val flag = slot<Boolean>()
        coEvery { plaintext_cache.put("msg_lane", "third message", capture(flag), any(), any()) } returns Unit
        val store = known_sender_store(fixture)
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning(null),
            store,
            ratchet_api = directory_for(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
        )

        assertEquals(
            "third message",
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane", received_at_us),
        )
        assertTrue(flag.isCaptured)
        return flag.captured to store.lane_sender_pin(sender_email)
    }

    @Test
    fun `a lane from a remembered key the directory publishes as current is authenticated and pins the sender`() = runTest {
        assertEquals(false to LaneSenderPin.PINNED, known_lane_outcome(null) { identity -> directory_publishing(identity) })
    }

    @Test
    fun `a lane from a remembered key the directory cannot be reached for opens unverified without a pin`() = runTest {
        assertEquals(
            true to LaneSenderPin.UNPINNED,
            known_lane_outcome(RETIRED_AT - 60_000_000L) {
                mockk<RatchetApi>(relaxed = true).also { api ->
                    coEvery { api.fetch_own_ratchet_identity(any(), any()) } throws java.io.IOException("offline")
                    coEvery { api.fetch_identity_history(any(), any()) } throws java.io.IOException("offline")
                }
            },
        )
    }

    @Test
    fun `a lane from a remembered key the directory does not list opens unverified without a pin`() = runTest {
        val other_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

        assertEquals(
            true to LaneSenderPin.UNPINNED,
            known_lane_outcome(RETIRED_AT - 60_000_000L) {
                directory_publishing(other_identity).also { api ->
                    coEvery { api.fetch_identity_history(any(), any()) } returns listOf(
                        RatchetIdentityHistoryEntry(other_identity, rfc3339(RETIRED_AT), rfc3339(RETIRED_AT)),
                    )
                }
            },
        )
    }

    @Test
    fun `a lane from a remembered history key inside its window is authenticated`() = runTest {
        assertEquals(
            false to LaneSenderPin.PINNED,
            known_lane_outcome(RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US) { identity -> retired_directory(identity) },
        )
    }

    @Test
    fun `a lane from a remembered history key past its window opens unverified without a pin`() = runTest {
        assertEquals(
            true to LaneSenderPin.UNPINNED,
            known_lane_outcome(RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US + 1L) { identity -> retired_directory(identity) },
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

    private fun lane_body_with_live_state(fixture: Fixture): Triple<String, RatchetState, RatchetState> {
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture).apply {
            remote_identity_key = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        }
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
            recipient_data_for(fixture, enc2).copy(recovery = lane_for(fixture, enc2, RecoveryLaneBinding.TRANSCRIPT)),
        )
        return Triple(body, deep_copy(receiver_state), stale_state)
    }

    @Test
    fun `a message opened through the session is a replay when its lane opens under another item`() = runTest {
        val fixture = build_fixture()
        val (body, live_state, stale_state) = lane_body_with_live_state(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val store = known_sender_store(fixture)
        val lane_vault = MemoryLaneReplayVault()
        val live = lane_decryptor(fixture, live_state, plaintext_cache, escrow_returning(null), store, lane_vault)

        assertEquals("third message", live.try_decrypt(body, listOf(recipient_email), sender_email, "msg_live"))

        val stale = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), store, lane_vault)

        assertEquals("third message", stale.try_decrypt(body, listOf(recipient_email), sender_email, "msg_copy"))

        coVerify(exactly = 0) { plaintext_cache.put("msg_live", "third message", true, any(), any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_copy", "third message", true, any(), any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_copy", "third message", false, any(), any()) }
    }

    @Test
    fun `a lane claiming our own identity key is still judged against earlier deliveries`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, lane_sender = fixture.receiver_keys.identity_public_b64)
        val envelope = json.decodeFromString<RatchetEnvelope>(body)
        val claimed = json.encodeToString(envelope.copy(sender_identity_key = fixture.receiver_keys.identity_public_b64))
        val identity_pins = spyk(known_sender_store(fixture))
        val stale = chain_lane_decryptor(fixture, stale_state, identity_pins)

        assertEquals("third message", stale.try_decrypt(claimed, listOf(recipient_email), sender_email, "msg_lane_own"))

        coVerify { identity_pins.judge_delivery(any(), DeliveryLog.item("msg_lane_own"), any(), any(), any(), any(), any()) }
    }

    private fun chain_lane_decryptor(fixture: Fixture, stale_state: RatchetState, identity_pins: RatchetIdentityPinStore): RatchetDecryptor =
        lane_decryptor(fixture, stale_state, mockk(relaxed = true), escrow_returning(null), identity_pins, MemoryLaneReplayVault())

    private fun reopens_from_the_stored_copy(unreadable_row: Boolean) = runBlocking {
        val fixture = build_fixture()
        val (body, live_state, stale_state) = lane_body_with_live_state(fixture)
        var stored = JsonObject(mapOf("body" to JsonPrimitive(body)))
        val removed = CompletableDeferred<Unit>()
        val escrow_api = mockk<RatchetApi>(relaxed = true)
        coEvery { escrow_api.upload_plaintext_escrow_durable(any()) } returns EscrowUpload.Stored(true)
        coEvery { escrow_api.fetch_plaintext_escrow(any()) } returns
            if (unreadable_row) PlaintextEscrowEntry("row", "AAAA", "AAAAAAAAAAAAAAAA") else null
        val escrow_state = mockk<RatchetStateStore>(relaxed = true)
        every { escrow_state.write_master_key() } answers { ByteArray(32) { 1 } }
        every { escrow_state.master_key_candidates() } answers { listOf(ByteArray(32) { 1 }) }
        val escrow = MessageEscrow(escrow_state, escrow_api)
        val store = known_sender_store(fixture)

        val first = lane_decryptor(fixture, live_state, mockk(relaxed = true), escrow, store)
        first.use_lane_stripper {
            RecoveryLaneStrip.without_recovery_lanes(stored)?.let { stripped -> stored = stripped }
            removed.complete(Unit)
            true
        }
        assertEquals("third message", first.try_decrypt(body, listOf(recipient_email), sender_email, "msg_keep"))
        coVerify(timeout = 5_000, atLeast = 1) { escrow_api.upload_plaintext_escrow_durable(any()) }
        withTimeoutOrNull(1_000) { removed.await() }

        val second = lane_decryptor(fixture, stale_state, mockk(relaxed = true), escrow, store)
        val reopened = stored["body"]!!.jsonPrimitive.content
        assertEquals("third message", second.try_decrypt(reopened, listOf(recipient_email), sender_email, "msg_keep"))
    }

    @Test
    fun `an opened message still opens when its saved copy is missing`() {
        reopens_from_the_stored_copy(unreadable_row = false)
    }

    @Test
    fun `an opened message still opens when its saved copy cannot be read`() {
        reopens_from_the_stored_copy(unreadable_row = true)
    }

    private fun with_lane(body: String, change: (RecoveryLaneData?) -> RecoveryLaneData?): String {
        val envelope = json.decodeFromString<RatchetEnvelope>(body)
        return json.encodeToString(
            envelope.copy(recipients = envelope.recipients.mapValues { (_, data) -> data.copy(recovery = change(data.recovery)) }),
        )
    }

    private suspend fun session_open_then_lane_copy(first_delivery: (String) -> String): OpeningMarks {
        val fixture = build_fixture()
        val (body, live_state, stale_state) = lane_body_with_live_state(fixture)
        val marks = OpeningMarks()
        val store = known_sender_store(fixture)
        val lane_vault = MemoryLaneReplayVault()
        val live = lane_decryptor(fixture, live_state, tracking_cache(marks), escrow_returning(null), store, lane_vault)

        assertEquals("third message", live.try_decrypt(first_delivery(body), listOf(recipient_email), sender_email, "msg_live"))
        assertEquals(false, marks.unauthenticated["msg_live"])

        val stale = lane_decryptor(fixture, stale_state, tracking_cache(marks), escrow_returning(null), store, lane_vault)

        assertEquals("third message", stale.try_decrypt(body, listOf(recipient_email), sender_email, "msg_copy"))
        return marks
    }

    @Test
    fun `a message opened through the session without its lane is a repeat when the full copy arrives under another item`() = runTest {
        val marks = session_open_then_lane_copy { body -> with_lane(body) { null } }

        assertEquals(true, marks.unauthenticated["msg_copy"])
        assertEquals(true, marks.unconfirmed["msg_copy"])
    }

    @Test
    fun `a message opened through the session with a changed lane is a repeat when the full copy arrives under another item`() = runTest {
        val changed = RatchetCrypto.b64_encode(ByteArray(24) { 7 })
        val marks = session_open_then_lane_copy { body -> with_lane(body) { it?.copy(snonce = changed) } }

        assertEquals(true, marks.unauthenticated["msg_copy"])
        assertEquals(true, marks.unconfirmed["msg_copy"])
    }

    @Test
    fun `the same sealed message opened through the session under another item reads as a repeat`() = runTest {
        val fixture = build_fixture()
        val (body, live_state, _) = lane_body_with_live_state(fixture)
        val stripped = with_lane(body) { null }
        val marks = OpeningMarks()
        val store = known_sender_store(fixture)
        val first = lane_decryptor(fixture, deep_copy(live_state), tracking_cache(marks), escrow_returning(null), store)
        val second = lane_decryptor(fixture, deep_copy(live_state), tracking_cache(marks), escrow_returning(null), store)

        assertEquals("third message", first.try_decrypt(stripped, listOf(recipient_email), sender_email, "msg_a"))
        assertEquals("third message", second.try_decrypt(stripped, listOf(recipient_email), sender_email, "msg_b"))

        assertEquals(false, marks.unauthenticated["msg_a"])
        assertEquals(true, marks.unauthenticated["msg_b"])
        assertEquals(true, marks.unconfirmed["msg_b"])
    }

    @Test
    fun `an undecided session start records its lane as unvouched`() = runTest {
        val keys = FixtureKeys()
        val account = account_keys_of(keys)
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(
                x3dh_v = X3dh.VERSION_KEY_BOUND,
                recovery = lane_for(fixture, enc0, RecoveryLaneBinding.TRANSCRIPT),
            ),
        )
        val pins = undecided_pins(SenderIdentityContinuity.KNOWN)
        val decryptor = undecided_decryptor(fixture, mutableListOf(), pins, tracking_cache(OpeningMarks()), account)

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_undecided"))

        coVerify(exactly = 1) { pins.seed_lane_nonce(any(), any(), any(), any(), any(), any(), false) }
        coVerify(exactly = 0) { pins.seed_lane_nonce(any(), any(), any(), any(), any(), any(), true) }
    }

    @Test
    fun `a session start lane is not recorded once the account changed while it was being judged`() = runTest {
        val keys = FixtureKeys()
        val account = account_keys_of(keys)
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(
                x3dh_v = X3dh.VERSION_KEY_BOUND,
                recovery = lane_for(fixture, enc0, RecoveryLaneBinding.TRANSCRIPT),
            ),
        )
        val pins = undecided_pins(SenderIdentityContinuity.KNOWN)
        val decryptor = undecided_decryptor(
            fixture,
            mutableListOf(),
            pins,
            tracking_cache(OpeningMarks()),
            account,
            lane_vault = SwitchingLaneVault(),
        )

        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_undecided"))

        coVerify(exactly = 0) { pins.seed_lane_nonce(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a lane for a message whose session start was undecided opens unverified and stays marked`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val marks = OpeningMarks()
        marks.undecided += "msg_lane"
        val decryptor = lane_decryptor(fixture, stale_state, tracking_cache(marks), escrow_returning(null), known_sender_store(fixture))

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))

        assertEquals(true, marks.unauthenticated["msg_lane"])
        assertEquals(true, marks.unconfirmed["msg_lane"])
        assertTrue("msg_lane" in marks.undecided)
    }

    private class SwitchingLaneVault(
        private val keys: SessionKeyStore = SessionKeyStore(null).also { it.put_user_id("user1") },
    ) : LaneReplayVault(mockk(relaxed = true), keys) {
        private var account = 1

        override suspend fun record(sender_email: String): LaneReplayRecord {
            account += 1
            keys.put_user_id("user$account")
            return LaneReplay.EMPTY
        }

        override suspend fun stored_senders(): List<String> = emptyList()
    }

    @Test
    fun `a lane is not recorded once the account changed while it was being judged`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val pins = spyk(known_sender_store(fixture))
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            tracking_cache(OpeningMarks()),
            escrow_returning(null),
            pins,
            SwitchingLaneVault(),
        )

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))

        coVerify(exactly = 0) { pins.claim_lane_nonce(any(), any(), any(), any(), any(), any(), any()) }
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
    fun `a lane without its sender part is refused once the sender has sent a bound lane`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), known_sender_store(fixture))

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))
        val planted = decryptor.try_decrypt(without_sender_part(body), listOf(recipient_email), sender_email, "msg_planted")

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, planted)
        coVerify(exactly = 0) { plaintext_cache.put("msg_planted", any(), any(), any(), any()) }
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
    fun `a lane without its sender part keeps the warning for a known but unpinned sender`() = runTest {
        assertTrue(lane_cache_flag(binding = RecoveryLaneBinding.NONE, continuity = SenderIdentityContinuity.KNOWN))
    }

    @Test
    fun `a pinned sender with no sender binding is refused without caching plaintext`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.NONE)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val store = known_sender_store(fixture)
        store.pin_lane_sender(sender_email)
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), store)
        assertEquals(
            RATCHET_UNDECRYPTABLE_SENTINEL,
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"),
        )
        coVerify(exactly = 0) { plaintext_cache.put(any(), any(), any(), any(), any()) }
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
    fun `a session with committed messages keeps the warning on an older lane`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        stale_state.key_committed = true
        val store = known_sender_store(fixture)
        val cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(fixture, stale_state, cache, escrow_returning(null), store)

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))
        assertEquals(LaneSenderPin.UNPINNED, store.lane_sender_pin(sender_email))
        coVerify(exactly = 1) { cache.put("msg_lane", "third message", true, any(), any()) }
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

    @Test
    fun `a lane at or below a floor saved under a padded spelling keeps the warning`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val lane_vault = MemoryLaneReplayVault(
            mutableMapOf("\u0085$sender_email" to LaneReplayRecord(LANE_SENT_AT, emptyList())),
        )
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
    fun `a stored vault floor under a padded spelling keeps the warning`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val lane_vault = stored_lane_vault {
            JSONObject().put(
                "lane_replay",
                JSONObject().put("\u0085$sender_email", JSONObject().put("f", LANE_SENT_AT).put("e", JSONArray())),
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
        verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any(), any(), any()) }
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
        verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any(), any(), any()) }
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
        verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `an envelope that names our address twice by case is never upgraded from the escrow`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unauthenticated("msg_lane") } returns true
        val escrow = escrow_returning("third message")

        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow)
        val result = decryptor.upgrade_from_escrow(with_case_twin(body), listOf(recipient_email), sender_email, "msg_lane")

        assertNull(result)
        coVerify(exactly = 0) { escrow.fetch_bound(any(), any(), any()) }
        coVerify(exactly = 0) { plaintext_cache.put(any(), any(), any(), any(), any()) }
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
        lane_sender: String = RatchetCrypto.b64_encode(fixture.sender_identity_raw),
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
                lane_sender,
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
    fun `chained decrypt never records the handshake version from the envelope`() = runTest {
        val fixture = build_fixture()

        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val receiver_state = receiver_state_from(fixture)
        assertEquals("first message", DoubleRatchet.decrypt(receiver_state, recipient_data_for(fixture, enc0)))

        val enc1 = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc1).copy(x3dh_v = 4))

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
        coVerify(exactly = 0) { identity_pins.record_x3dh_version(any(), any()) }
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
    fun `an unbound opening after an account-bound one shows the sender as unconfirmed`() = runTest {
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val identity_pins = pin_store(continuity = SenderIdentityContinuity.KNOWN)
        every { identity_pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)
        session_key_store.put_user_email(recipient_email)

        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_downgrade", AFTER_FLOOR)

        assertEquals("hello kchaos", result)
        coVerify(exactly = 1) { plaintext_cache.put("msg_downgrade", "hello kchaos", any(), true, any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_downgrade", "hello kchaos", any(), false, any()) }
        coVerify(exactly = 0) { identity_pins.record(any(), any(), any(), any()) }
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_downgrade") }
    }

    private suspend fun unbound_opening_cache(
        floor_at: Long?,
        primary: String?,
        sent_at: Long?,
        escrow: MessageEscrow = escrow_returning(null),
        entry: String = recipient_email,
        address_derived: Boolean = false,
        pins: RatchetIdentityPinStore? = null,
    ): RatchetPlaintextCache {
        val keys = FixtureKeys()
        val account = account_keys_of(keys)
        val address_keys = if (address_derived) {
            AddressIdentity.derive_key_set(
                AddressKeySource(account.identity_jwk, account.identity_public_b64, account.spk_jwk, account.spk_public_b64),
                entry,
            )!!
        } else {
            null
        }
        val fixture = build_fixture(
            address = entry,
            x3dh_version = X3dh.VERSION_KEY_BOUND,
            keys = keys,
            address_keys = address_keys,
        )
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
            address = entry,
        )
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val identity_pins = pins ?: pin_store(continuity = SenderIdentityContinuity.KNOWN).also { mocked ->
            every { mocked.account_bound_floor_at(sender_email, recipient_email) } returns floor_at
        }
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, account)
        primary?.let { session_key_store.put_user_email(it) }
        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            escrow = escrow,
            primary_known = primary != null,
        )
        assertEquals(
            "hello kchaos",
            decryptor.try_decrypt(body, listOf(recipient_email, entry).distinct(), sender_email, "msg_unbound", sent_at),
        )
        return plaintext_cache
    }

    @Test
    fun `an unbound opening sent before the account-bound floor is not marked`() = runTest {
        val plaintext_cache = unbound_opening_cache(FLOOR_AT, recipient_email, FLOOR_AT - 60_000L)

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `an unbound opening without a server time is unconfirmed once a floor exists`() = runTest {
        val plaintext_cache = unbound_opening_cache(FLOOR_AT, recipient_email, null)

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_unbound", "hello kchaos", any(), true, any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_unbound", "hello kchaos", any(), false, any()) }
    }

    @Test
    fun `an unbound opening at exactly the floor time is not marked`() = runTest {
        val plaintext_cache = unbound_opening_cache(FLOOR_AT, recipient_email, FLOOR_AT)

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_unbound", "hello kchaos", any(), false, any()) }
    }

    @Test
    fun `an unbound opening one microsecond after the floor is marked`() = runTest {
        val plaintext_cache = unbound_opening_cache(FLOOR_AT, recipient_email, FLOOR_AT + 1L)

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_unbound") }
    }

    @Test
    fun `a floor recorded under another primary address leaves the opening unmarked`() = runTest {
        val plaintext_cache = unbound_opening_cache(FLOOR_AT, "someone.else@aster.cx", AFTER_FLOOR)

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `a floor set before a primary address change still marks a later unbound opening`() = runTest {
        val identity_pins = real_pin_store()
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)

        val plaintext_cache = unbound_opening_cache(null, "renamed@aster.cx", AFTER_FLOOR, pins = identity_pins)

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_unbound") }
        coVerify(exactly = 0) { plaintext_cache.put("msg_unbound", "hello kchaos", any(), false, any()) }
    }

    @Test
    fun `a floor set before a primary address change keeps an untimed unbound opening unconfirmed`() = runTest {
        val identity_pins = real_pin_store()
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)

        val plaintext_cache = unbound_opening_cache(null, "renamed@aster.cx", null, pins = identity_pins)

        coVerify(exactly = 1) { plaintext_cache.put("msg_unbound", "hello kchaos", any(), true, any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_unbound", "hello kchaos", any(), false, any()) }
    }

    @Test
    fun `an opening with the account keys under an alias entry is marked after the floor`() = runTest {
        val plaintext_cache = unbound_opening_cache(FLOOR_AT, recipient_email, AFTER_FLOOR, entry = alias_email)

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_unbound") }
    }

    @Test
    fun `an opening with address keys is not marked after the floor`() = runTest {
        val plaintext_cache = unbound_opening_cache(
            FLOOR_AT,
            recipient_email,
            AFTER_FLOOR,
            entry = alias_email,
            address_derived = true,
        )

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `an opening with the primary address keys is marked after the floor`() = runTest {
        val plaintext_cache = unbound_opening_cache(
            FLOOR_AT,
            recipient_email,
            AFTER_FLOOR,
            address_derived = true,
        )

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_unbound") }
    }

    @Test
    fun `an opening with the primary address keys before the floor is not marked`() = runTest {
        val plaintext_cache = unbound_opening_cache(
            FLOOR_AT,
            recipient_email,
            FLOOR_AT - 60_000L,
            address_derived = true,
        )

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `an opening with address keys is not marked when no primary address is known`() = runTest {
        val plaintext_cache = unbound_opening_cache(
            FLOOR_AT,
            null,
            AFTER_FLOOR,
            entry = alias_email,
            address_derived = true,
        )

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `an unbound opening is unconfirmed when no primary address is known`() = runTest {
        val plaintext_cache = unbound_opening_cache(FLOOR_AT, null, AFTER_FLOOR)

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_unbound", "hello kchaos", any(), true, any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_unbound", "hello kchaos", any(), false, any()) }
    }

    @Test
    fun `an unbound opening after the account-bound floor is marked`() = runTest {
        val plaintext_cache = unbound_opening_cache(FLOOR_AT, recipient_email, AFTER_FLOOR)

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_unbound") }
        coVerify(exactly = 1) { plaintext_cache.put("msg_unbound", "hello kchaos", any(), true, any()) }
    }

    @Test
    fun `a marked opening uploads its escrow copy with the mark`() = runTest {
        val marked_escrow = escrow_returning(null)
        unbound_opening_cache(FLOOR_AT, recipient_email, AFTER_FLOOR, marked_escrow)
        val plain_escrow = escrow_returning(null)
        unbound_opening_cache(FLOOR_AT, recipient_email, FLOOR_AT - 60_000L, plain_escrow)

        verify(exactly = 1) {
            marked_escrow.upload_bound_in_background(any(), "hello kchaos", sender_email, any(), true, any(), true)
        }
        verify(exactly = 1) {
            plain_escrow.upload_bound_in_background(any(), "hello kchaos", sender_email, any(), any(), any(), false)
        }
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
        received_at_us: Long? = null,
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

        assertEquals(
            "first contact",
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first_contact", received_at_us),
        )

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
        assertEquals(
            true to SenderIdentityContinuity.KNOWN,
            first_contact_outcome(RETIRED_AT - 60_000_000L) { sender_identity -> retired_directory(sender_identity) },
        )
    }

    @Test
    fun `a first contact from a history key at the end of its grace window is remembered`() = runTest {
        assertEquals(
            true to SenderIdentityContinuity.KNOWN,
            first_contact_outcome(RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US) { sender_identity ->
                retired_directory(sender_identity)
            },
        )
    }

    @Test
    fun `a first contact from a retired key after it was replaced is unconfirmed and not remembered`() = runTest {
        assertEquals(
            true to SenderIdentityContinuity.NEW,
            first_contact_outcome(RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US + 1L) { sender_identity ->
                retired_directory(sender_identity)
            },
        )
    }

    @Test
    fun `a first contact from a history key without a receive time or retirement time is not remembered`() = runTest {
        assertEquals(
            true to SenderIdentityContinuity.NEW,
            first_contact_outcome(null) { sender_identity -> retired_directory(sender_identity) },
        )
        assertEquals(
            true to SenderIdentityContinuity.NEW,
            first_contact_outcome(RETIRED_AT - 60_000_000L) { sender_identity ->
                retired_directory(sender_identity, retired_last_published = null)
            },
        )
    }

    private fun retired_directory(
        sender_identity: String,
        retired_last_published: String? = rfc3339(RETIRED_AT - 3_600_000_000L),
    ): RatchetApi {
        val current_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        return directory_publishing(current_identity).also { api ->
            coEvery { api.fetch_identity_history(any(), any()) } returns listOf(
                RatchetIdentityHistoryEntry(current_identity, rfc3339(RETIRED_AT), rfc3339(RETIRED_AT + 86_400_000_000L)),
                RatchetIdentityHistoryEntry(sender_identity, rfc3339(RETIRED_AT - 86_400_000_000L), retired_last_published),
            )
        }
    }

    private fun rfc3339(epoch_us: Long): String =
        java.time.Instant.ofEpochSecond(epoch_us / 1_000_000L, (epoch_us % 1_000_000L) * 1_000L)
            .atOffset(java.time.ZoneOffset.UTC)
            .toString()

    private suspend fun remembered_sender_outcome(
        received_at_us: Long?,
        directory_for: ((String) -> RatchetApi)? = null,
    ): Pair<Boolean, Boolean> {
        val fixture = build_fixture()
        val sender_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "from a remembered key")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, sender_identity)
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(),
            identity_pins,
            plaintext_cache,
            escrow_returning(null),
            ratchet_api = directory_for?.invoke(sender_identity) ?: retired_directory(sender_identity),
        )

        assertEquals(
            "from a remembered key",
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_remembered", received_at_us),
        )
        val unconfirmed = slot<Boolean>()
        coVerify(exactly = 1) {
            plaintext_cache.put("msg_remembered", "from a remembered key", false, capture(unconfirmed), any())
        }
        val pinned = identity_pins.pinned_fingerprint(fixture.conversation_id) != null
        return unconfirmed.captured to pinned
    }

    @Test
    fun `a remembered key opening before it was replaced stays verified`() = runTest {
        assertEquals(false to true, remembered_sender_outcome(RETIRED_AT - 60_000_000L))
        assertEquals(false to true, remembered_sender_outcome(RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US))
    }

    @Test
    fun `a remembered key opening after it was replaced still opens but is unconfirmed and not pinned`() = runTest {
        assertEquals(true to false, remembered_sender_outcome(RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US + 1L))
    }

    @Test
    fun `a remembered key opening with no receive time is unconfirmed once the key is replaced`() = runTest {
        assertEquals(true to false, remembered_sender_outcome(null))
    }

    @Test
    fun `a remembered key opening the directory publishes as current stays verified`() = runTest {
        assertEquals(false to true, remembered_sender_outcome(null) { sender_identity -> directory_publishing(sender_identity) })
    }

    @Test
    fun `a remembered key opening the directory cannot be reached for still opens but is unconfirmed`() = runTest {
        assertEquals(
            true to false,
            remembered_sender_outcome(RETIRED_AT - 60_000_000L) {
                mockk<RatchetApi>(relaxed = true).also { api ->
                    coEvery { api.fetch_own_ratchet_identity(any(), any()) } throws java.io.IOException("offline")
                    coEvery { api.fetch_identity_history(any(), any()) } throws java.io.IOException("offline")
                }
            },
        )
    }

    @Test
    fun `a remembered key opening the directory does not list still opens but is unconfirmed`() = runTest {
        val other_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

        assertEquals(
            true to false,
            remembered_sender_outcome(RETIRED_AT - 60_000_000L) {
                directory_publishing(other_identity).also { api ->
                    coEvery { api.fetch_identity_history(any(), any()) } returns listOf(
                        RatchetIdentityHistoryEntry(other_identity, rfc3339(RETIRED_AT), rfc3339(RETIRED_AT)),
                    )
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
        verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any(), any(), any()) }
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

    private fun unbound_opening(fixture: Fixture, text: String): RatchetRecipientData {
        val sealed = DoubleRatchet.encrypt(fixture.sender_state, text)
        return recipient_data_for(fixture, sealed).copy(
            header = sealed.header.copy(v = null),
            ciphertext = RatchetCrypto.b64_encode(
                RatchetCrypto.aes_gcm_encrypt(text.toByteArray(), sealed.message_key, sealed.nonce),
            ),
        )
    }

    private fun other_form(point_b64: String): String {
        val raw = RatchetCrypto.b64_decode(point_b64)
        val prime = java.math.BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        val y = prime.subtract(java.math.BigInteger(1, raw.copyOfRange(33, 65))).toByteArray().takeLast(32).toByteArray()
        return RatchetCrypto.b64_encode(raw.copyOfRange(0, 33) + ByteArray(32 - y.size) + y)
    }

    private fun other_forms_of(recipient: RatchetRecipientData): List<RatchetRecipientData> {
        val ephemeral = other_form(recipient.ephemeral_key!!)
        val header = recipient.header.copy(dh_public = other_form(recipient.header.dh_public))
        return listOf(
            recipient.copy(ephemeral_key = ephemeral),
            recipient.copy(header = header),
            recipient.copy(ephemeral_key = ephemeral, header = header),
        )
    }

    @Test
    fun `a session start message in another point form under another message id is refused`() = runTest {
        val fixture = build_fixture()
        val recipient = unbound_opening(fixture, "hello kchaos")
        val saved = mutableListOf<RatchetState>()
        val decryptor = chain_decryptor(fixture, stateful_store(saved), real_pin_store(), mockk(relaxed = true), escrow_returning(null))
        val body = envelope_json(fixture.sender_identity_raw, recipient)
        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first"))

        val results = other_forms_of(recipient).mapIndexed { index, copy ->
            decryptor.try_decrypt(
                envelope_json(fixture.sender_identity_raw, copy),
                listOf(recipient_email),
                sender_email,
                "msg_copy_$index",
            )
        }

        assertEquals(List(3) { RATCHET_UNDECRYPTABLE_SENTINEL }, results)
        assertEquals(1, saved.size)
        assertEquals("hello kchaos", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first"))
    }

    @Test
    fun `a session start message on the current chain in another point form keeps the session`() = runTest {
        val fixture = build_fixture()
        val recipient = unbound_opening(fixture, "hello kchaos")
        val saved = mutableListOf<RatchetState>()
        val first = chain_decryptor(fixture, stateful_store(saved), real_pin_store(), mockk(relaxed = true), escrow_returning(null))
        assertEquals(
            "hello kchaos",
            first.try_decrypt(
                envelope_json(fixture.sender_identity_raw, recipient),
                listOf(recipient_email),
                sender_email,
                "msg_first",
            ),
        )

        for ((index, copy) in (listOf(recipient) + other_forms_of(recipient)).withIndex()) {
            val decryptor = chain_decryptor(
                fixture,
                stateful_store(saved),
                real_pin_store(),
                mockk(relaxed = true),
                escrow_returning(null),
            )
            decryptor.try_decrypt(
                envelope_json(fixture.sender_identity_raw, copy),
                listOf(recipient_email),
                sender_email,
                "msg_copy_$index",
            )
            assertEquals("copy $index", 1, saved.size)
        }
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

    private suspend fun open_after_sessions_are_erased(from_server: Boolean) {
        val fixture = build_fixture()
        val opening = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")),
        )
        val next = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "second message")),
        )
        val before = mutableListOf<RatchetState>()
        chain_decryptor(fixture, stateful_store(before), real_pin_store(), mockk(relaxed = true), escrow_returning(null))
            .try_decrypt(opening, listOf(recipient_email), sender_email, "msg_first")
        val records = pin_values.toMap()
        assertTrue(records.isNotEmpty())

        val after = mutableListOf<RatchetState>()
        val pins = real_pin_store()
        val cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } answers {
            if (from_server) deep_copy(before.last()) else null
        }
        coEvery { syncer.sync(any(), any()) } returns true
        val session_key_store = SessionKeyStore(null).also { seed_session_key_store(it, fixture.receiver_keys) }
        val decryptor = new_decryptor(
            stateful_store(after),
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            cache,
            pins,
            escrow_returning(null),
        )

        assertEquals("hello kchaos", decryptor.try_decrypt(opening, listOf(recipient_email), sender_email, "msg_first"))
        assertEquals("second message", decryptor.try_decrypt(next, listOf(recipient_email), sender_email, "msg_next"))
        assertEquals(emptyList<IdentityChange>(), pins.unacknowledged_changes.value)
        coVerify(exactly = 1) { cache.put("msg_next", "second message", any(), false, any()) }
        verify(exactly = 0) { cache.mark_downgraded(any()) }
        assertEquals(
            RATCHET_UNDECRYPTABLE_SENTINEL,
            decryptor.try_decrypt(opening, listOf(recipient_email), sender_email, "msg_copy"),
        )
    }

    @Test
    fun `kept contact records open mail without a warning once the server returns the session`() = runTest {
        open_after_sessions_are_erased(from_server = true)
    }

    @Test
    fun `kept contact records open mail without a warning when no session comes back`() = runTest {
        open_after_sessions_are_erased(from_server = false)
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
    fun `a session without a bound sender key opens a message without confirming it`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "chained message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val saved = mutableListOf(receiver_state_from(fixture))
        assertNull(saved.single().remote_identity_key)
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, RatchetCrypto.b64_encode(fixture.sender_identity_raw))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, plaintext_cache, escrow_returning(null))

        assertEquals("chained message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_legacy"))

        assertNull(saved.last().remote_identity_key)
        coVerify(exactly = 1) { plaintext_cache.put("msg_legacy", "chained message", false, true, any()) }
    }

    @Test
    fun `a session with a bound sender key confirms its known sender`() = runTest {
        val fixture = build_fixture()
        val identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "chained message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val saved = mutableListOf(receiver_state_from(fixture).apply { remote_identity_key = identity })
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, identity)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, plaintext_cache, escrow_returning(null))

        assertEquals("chained message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_bound"))

        assertEquals(identity, saved.last().remote_identity_key)
        coVerify(exactly = 1) { plaintext_cache.put("msg_bound", "chained message", false, false, any()) }
    }

    @Test
    fun `a session the user started confirms replies from its known recipient`() = runTest {
        val fixture = build_fixture()
        val identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "reply message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val saved = mutableListOf(
            receiver_state_from(fixture).apply {
                bootstrap = BootstrapData(ephemeral_key = "ephemeral", recipient_identity_key = identity)
            },
        )
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, identity)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, plaintext_cache, escrow_returning(null))

        assertEquals("reply message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_started"))

        coVerify(exactly = 1) { plaintext_cache.put("msg_started", "reply message", false, false, any()) }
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
        every { plaintext_cache.opening_key("msg_cached") } returns opener_of(bound_identity)
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, plaintext_cache, escrow_returning(null))

        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_cached")

        verify(exactly = 1) { plaintext_cache.confirm_sender("msg_cached") }
    }

    @Test
    fun `a cached message whose envelope names our address twice by case never settles`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "cached message")
        val body = with_case_twin(
            envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null)),
        )
        val bound_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val saved = mutableListOf(receiver_state_from(fixture).apply { remote_identity_key = bound_identity })
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, bound_identity)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unconfirmed("msg_cached") } returns true
        every { plaintext_cache.is_sender_unauthenticated("msg_cached") } returns false
        every { plaintext_cache.opening_key("msg_cached") } returns opener_of(bound_identity)
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, plaintext_cache, escrow_returning(null))

        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_cached")
        decryptor.settle_cached_sender(body, listOf(recipient_email.uppercase()), sender_email, "msg_cached")

        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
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
        sender: String = sender_email,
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
        return decryptor.try_decrypt(body, listOf(recipient_email), sender, "message-1")
    }

    private suspend fun dated_key_outcome(
        required: Boolean,
        first_published_us: Long?,
        committed: Boolean = false,
        received_at_us: Long? = null,
        history_unavailable: Boolean = false,
    ): Pair<String, List<Boolean>> {
        DoubleRatchet.require_key_commitment = required
        val fixture = build_fixture()
        val sender_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "from a dated key")
        val data = recipient_data_for(fixture, enc0)
        val recipient = if (committed) data.copy(kc = RatchetKeyCommitment.encode(enc0.message_key)) else data
        val body = envelope_json(fixture.sender_identity_raw, recipient)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, sender_identity)
        val ratchet_api = directory_publishing(sender_identity)
        val history = listOfNotNull(
            first_published_us?.let { RatchetIdentityHistoryEntry(sender_identity, rfc3339(it), rfc3339(it)) },
        )
        if (history_unavailable) {
            coEvery { ratchet_api.fetch_identity_history(any(), any()) } throws java.io.IOException("offline")
        } else {
            coEvery { ratchet_api.fetch_identity_history(any(), any()) } returns history
        }
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(),
            identity_pins,
            plaintext_cache,
            escrow_returning(null),
            ratchet_api = ratchet_api,
        )

        val unconfirmed = mutableListOf<Boolean>()
        coEvery {
            plaintext_cache.put("msg_dated", "from a dated key", any(), capture(unconfirmed), any())
        } returns Unit

        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_dated", received_at_us)
        return result to unconfirmed
    }

    @Test
    fun `the key commitment date changes nothing while the switch is off`() = runTest {
        assertEquals(
            "from a dated key" to listOf(false),
            dated_key_outcome(required = false, first_published_us = RatchetKeyCommitment.required_from_us),
        )
    }

    @Test
    fun `without a server time the switch leaves an uncommitted message from a key dated from the cutoff sealed`() = runTest {
        assertEquals(
            RATCHET_UNDECRYPTABLE_SENTINEL to emptyList<Boolean>(),
            dated_key_outcome(required = true, first_published_us = RatchetKeyCommitment.required_from_us),
        )
    }

    @Test
    fun `without a server time the switch shows an older uncommitted message as unconfirmed`() = runTest {
        assertEquals(
            "from a dated key" to listOf(true),
            dated_key_outcome(required = true, first_published_us = RatchetKeyCommitment.required_from_us - 1L),
        )
    }

    @Test
    fun `the switch opens a committed message from a key dated after the cutoff`() = runTest {
        assertEquals(
            "from a dated key" to listOf(false),
            dated_key_outcome(
                required = true,
                first_published_us = RatchetKeyCommitment.required_from_us,
                committed = true,
            ),
        )
    }

    private val dated_keys = listOf(
        RatchetKeyCommitment.required_from_us - 1L to false,
        RatchetKeyCommitment.required_from_us to false,
        null to false,
        null to true,
    )

    @Test
    fun `the switch leaves an uncommitted message received from the cutoff sealed`() = runTest {
        for ((first_published, unavailable) in dated_keys) {
            assertEquals(
                RATCHET_UNDECRYPTABLE_SENTINEL to emptyList<Boolean>(),
                dated_key_outcome(
                    required = true,
                    first_published_us = first_published,
                    received_at_us = RatchetKeyCommitment.required_from_us,
                    history_unavailable = unavailable,
                ),
            )
        }
    }

    @Test
    fun `the switch shows an uncommitted message received before the cutoff as unconfirmed`() = runTest {
        for ((first_published, unavailable) in dated_keys) {
            assertEquals(
                "from a dated key" to listOf(true),
                dated_key_outcome(
                    required = true,
                    first_published_us = first_published,
                    received_at_us = RatchetKeyCommitment.required_from_us - 1L,
                    history_unavailable = unavailable,
                ),
            )
        }
    }

    @Test
    fun `the key commitment date changes nothing for a received message while the switch is off`() = runTest {
        assertEquals(
            "from a dated key" to listOf(false),
            dated_key_outcome(
                required = false,
                first_published_us = RatchetKeyCommitment.required_from_us - 1L,
                received_at_us = RatchetKeyCommitment.required_from_us,
            ),
        )
    }

    @Test
    fun `the switch opens a committed message received from the cutoff`() = runTest {
        assertEquals(
            "from a dated key" to listOf(false),
            dated_key_outcome(
                required = true,
                first_published_us = RatchetKeyCommitment.required_from_us - 1L,
                committed = true,
                received_at_us = RatchetKeyCommitment.required_from_us,
            ),
        )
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
    fun `a changed identity from a tagged sender is vouched for under the untagged username`() = runTest {
        val session = established_session()
        val rotated = fixture_for_receiver(session.receiver)
        val rotated_b64 = RatchetCrypto.b64_encode(rotated.sender_identity_raw)
        val owner = owner_key()
        val ratchet_api = sender_publishing(rotated_b64, rotated_b64, binding_signed_by(owner, rotated_b64))
        val keys_api = serving_owner_key(owner)

        receive_bootstrap(
            session,
            rotated,
            "rotated",
            SenderIdentityContinuity.CHANGED,
            ratchet_api,
            identity_pins = bound_pins(owner.fingerprint, binding_verified = true),
            keys_api = keys_api,
            sender = "Hello+News@astermail.org",
        )

        assertEquals(rotated_b64, session.saved.last().remote_identity_key)
        coVerify { keys_api.get_recipient_public_key("hello", any()) }
        coVerify(exactly = 0) { keys_api.get_recipient_public_key("hello+news", any()) }
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle("hello+news", any()) }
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

    private val own_owner by lazy { owner_key() }

    private fun holding_owner_key(owner: OwnerKey): SessionKeyStore {
        val session_key_store = mockk<SessionKeyStore>(relaxed = true)
        every { session_key_store.get_identity_key() } returns owner.armored_secret
        every { session_key_store.get_previous_keys() } returns null
        return session_key_store
    }

    private fun bound_recipient(owner: OwnerKey): RatchetRecipientData = RatchetRecipientData(
        header = MessageHeader(dh_public = "dh", previous_chain_length = 0, message_number = 0),
        ciphertext = "c",
        nonce = "n",
        x3dh_v = HandshakeV5.VERSION,
        ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
    )

    @Test
    fun `a bound first message without a verified binding ends as unverified without an escrow lookup`() = runTest {
        val fixture = build_fixture()
        val owner = owner_key()
        val other = owner_key()
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns other.fingerprint
        val escrow = escrow_returning(null)
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        val enc = DoubleRatchet.encrypt(fixture.sender_state, "bound")
        val recipient = recipient_data_for(fixture, enc).copy(
            x3dh_v = HandshakeV5.VERSION,
            ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
        )
        val decryptor = new_decryptor(
            stateful_store(),
            session_key_store,
            mockk(relaxed = true),
            syncer,
            mockk(relaxed = true),
            identity_pins = pins,
            escrow = escrow,
            keys_api = serving_owner_key(owner),
        )

        val result = decryptor.try_decrypt(
            envelope_json(fixture.sender_identity_raw, recipient),
            listOf(recipient_email),
            sender_email,
            "message-1",
        )

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { escrow.fetch_bound(any(), any(), any()) }
        coVerify(exactly = 0) { pins.flag_owner_key_change(any(), any(), any()) }
    }

    @Test
    fun `an unbound opening from a sender seen account-bound in another conversation is unconfirmed`() = runTest {
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val identity_pins = pin_store(continuity = SenderIdentityContinuity.KNOWN)
        every { identity_pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)
        session_key_store.put_user_email(recipient_email)
        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_downgrade", AFTER_FLOOR)

        assertEquals("hello kchaos", result)
        coVerify(exactly = 1) { plaintext_cache.put("msg_downgrade", "hello kchaos", any(), true, any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_downgrade", "hello kchaos", any(), false, any()) }
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_downgrade") }
    }

    @Test
    fun `an unbound opening is unconfirmed when the sender history cannot be read`() = runTest {
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val identity_pins = pin_store(continuity = SenderIdentityContinuity.KNOWN)
        every { identity_pins.account_bound_floor_at(any(), any()) } returns null
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, fixture.receiver_keys)
        session_key_store.put_user_email(recipient_email)
        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
        )
        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_downgrade", AFTER_FLOOR)

        assertEquals("hello kchaos", result)
        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_downgrade", "hello kchaos", any(), true, any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_downgrade", "hello kchaos", any(), false, any()) }
    }

    @Test
    fun `an account-bound floor keeps the earliest server time across sender aliases`() = runTest {
        val identity_pins = real_pin_store()

        identity_pins.record_account_bound_opening("he.llo+news@astermail.org", recipient_email, "tag-a", FLOOR_AT + 10_000L)
        identity_pins.record_account_bound_opening("Hello@astermail.org", recipient_email, "tag-b", FLOOR_AT)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-c", FLOOR_AT + 99_000L)

        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at(sender_email, recipient_email))
        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at(sender_email, "other@aster.cx"))
        assertEquals(0L, identity_pins.account_bound_floor_at("someone@astermail.org", recipient_email))
    }

    @Test
    fun `a floor read under a new primary address keeps the earliest floor of any address`() = runTest {
        val identity_pins = real_pin_store()
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
        identity_pins.record_account_bound_opening(sender_email, "renamed@aster.cx", "tag-b", AFTER_FLOOR)
        identity_pins.record_account_bound_opening("someone@astermail.org", "renamed@aster.cx", "tag-c", FLOOR_AT - 1L)

        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at(sender_email, "renamed@aster.cx"))
        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at(sender_email, "third@aster.cx"))
        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at("He.llo@astermail.org", "third@aster.cx"))
        assertEquals(0L, identity_pins.account_bound_floor_at("nobody@astermail.org", "renamed@aster.cx"))
    }

    @Test
    fun `a long queue of unbound openings keeps the newest and untimed ones for the floor`() = runTest {
        val identity_pins = real_pin_store()
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_untimed", null)
        for (index in 300 downTo 1) {
            identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_$index", FLOOR_AT + index)
        }

        val remarked = identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
            .map { it.message_id }

        assertEquals(256, remarked.size)
        assertTrue(remarked.containsAll(listOf("msg_untimed", "msg_300", "msg_46")))
        assertFalse(remarked.contains("msg_45"))
    }

    @Test
    fun `one account-bound opening sets the floor`() = runTest {
        val identity_pins = real_pin_store()

        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)

        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at(sender_email, recipient_email))
    }

    @Test
    fun `an account-bound opening without a server time records no floor`() = runTest {
        val identity_pins = real_pin_store()

        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", null)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-b", null)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-c", 0L)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "", FLOOR_AT)

        assertEquals(0L, identity_pins.account_bound_floor_at(sender_email, recipient_email))
    }

    @Test
    fun `recording a floor hands back the unbound openings dated after it`() = runTest {
        val identity_pins = real_pin_store()
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_after", AFTER_FLOOR)
        identity_pins.note_account_unbound_opening("he.llo+news@astermail.org", recipient_email, "msg_before", FLOOR_AT - 60_000L)
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_untimed", null)
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_at_floor", FLOOR_AT)
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_just_after", FLOOR_AT + 1L)
        identity_pins.note_account_unbound_opening(sender_email, "other@aster.cx", "msg_other_address", AFTER_FLOOR)

        val remarked = identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
        val unsettled = identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-b", FLOOR_AT)
        identity_pins.forget_account_unbound_openings(sender_email, remarked.map { it.message_id })
        val settled = identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-c", FLOOR_AT)

        assertEquals(
            listOf(
                RatchetIdentityPinStore.AccountUnboundOpening("msg_after", AFTER_FLOOR),
                RatchetIdentityPinStore.AccountUnboundOpening("msg_untimed", null),
                RatchetIdentityPinStore.AccountUnboundOpening("msg_just_after", FLOOR_AT + 1L),
                RatchetIdentityPinStore.AccountUnboundOpening("msg_other_address", AFTER_FLOOR),
            ),
            remarked,
        )
        assertEquals(remarked, unsettled)
        assertEquals(emptyList<RatchetIdentityPinStore.AccountUnboundOpening>(), settled)
    }

    @Test
    fun `a corrupt stored floor reads as unknown until a new floor replaces it`() = runTest {
        val identity_pins = real_pin_store()
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
        val floor_keys = pin_values.keys.filter { it.contains("x3dhpair_") }
        assertEquals(1, floor_keys.size)

        pin_values[floor_keys.single()] = "not a time"
        val corrupt = identity_pins.account_bound_floor_at(sender_email, recipient_email)
        pin_values[floor_keys.single()] = "-5"
        val negative = identity_pins.account_bound_floor_at(sender_email, recipient_email)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-b", AFTER_FLOOR)

        assertEquals(null, corrupt)
        assertEquals(null, negative)
        assertEquals(AFTER_FLOOR, identity_pins.account_bound_floor_at(sender_email, recipient_email))
    }

    @Test
    fun `forgetting unbound openings clears them under every address and leaves the rest`() = runTest {
        val identity_pins = real_pin_store()
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_a", AFTER_FLOOR)
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_b", AFTER_FLOOR + 1L)
        identity_pins.note_account_unbound_opening(sender_email, "other@aster.cx", "msg_a", AFTER_FLOOR)
        identity_pins.note_account_unbound_opening("someone@astermail.org", recipient_email, "msg_a", AFTER_FLOOR)

        identity_pins.forget_account_unbound_openings(sender_email, listOf("msg_a", "msg_missing"))
        identity_pins.forget_account_unbound_openings(sender_email, emptyList())

        assertEquals(
            listOf(RatchetIdentityPinStore.AccountUnboundOpening("msg_b", AFTER_FLOOR + 1L)),
            identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT),
        )
        assertEquals(
            listOf(RatchetIdentityPinStore.AccountUnboundOpening("msg_b", AFTER_FLOOR + 1L)),
            identity_pins.record_account_bound_opening(sender_email, "other@aster.cx", "tag-a", FLOOR_AT),
        )
        assertEquals(
            listOf(RatchetIdentityPinStore.AccountUnboundOpening("msg_a", AFTER_FLOOR)),
            identity_pins.record_account_bound_opening("someone@astermail.org", recipient_email, "tag-a", FLOOR_AT),
        )
    }

    @Test
    fun `a chained message in an unbound session from a sender seen account-bound is unconfirmed`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val enc1 = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val first_body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val second_body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc1).copy(ephemeral_key = null),
        )
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val identity_pins = real_pin_store()
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(),
            identity_pins,
            plaintext_cache,
            escrow_returning(null),
            primary_store(fixture),
        )

        assertEquals(
            "first message",
            decryptor.try_decrypt(first_body, listOf(recipient_email), sender_email, "msg_first"),
        )
        identity_pins.record_account_bound_opening("he.llo+news@astermail.org", recipient_email, "tag-a", FLOOR_AT)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-b", FLOOR_AT)
        assertEquals(
            "second message",
            decryptor.try_decrypt(second_body, listOf(recipient_email), sender_email, "msg_second", AFTER_FLOOR),
        )

        coVerify(exactly = 1) { plaintext_cache.put("msg_second", "second message", false, true, any()) }
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_second") }
    }

    private fun primary_store(fixture: Fixture): SessionKeyStore = SessionKeyStore(null).also {
        seed_session_key_store(it, fixture.receiver_keys)
        it.put_user_email(recipient_email)
    }

    @Test
    fun `a chained message in a session with no recorded binding is not marked`() = runTest {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "stored session message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val bound_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val saved = mutableListOf(receiver_state_from(fixture).apply { remote_identity_key = bound_identity })
        val identity_pins = real_pin_store()
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-b", FLOOR_AT)
        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at(sender_email, recipient_email))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(saved),
            identity_pins,
            plaintext_cache,
            escrow_returning(null),
            primary_store(fixture),
        )

        assertEquals(
            "stored session message",
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_stored", AFTER_FLOOR),
        )

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `a recovery copy from a sender seen account-bound is unconfirmed`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val pins = pin_store(continuity = SenderIdentityContinuity.KNOWN)
        every { pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), pins, primary = recipient_email)

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane", AFTER_FLOOR))

        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", any(), true, any()) }
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_lane") }
    }

    @Test
    fun `a recovery copy sent before the account-bound floor is not marked`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val pins = pin_store(continuity = SenderIdentityContinuity.KNOWN)
        every { pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning(null),
            pins,
            primary = recipient_email,
        )

        assertEquals(
            "third message",
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane", FLOOR_AT - 1L),
        )

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `a recovery copy claiming an account-bound opening never raises the sender floor`() = runTest {
        val fixture = build_fixture()
        val owner = owner_key()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT, reshape = bound_to(owner))
        val pins = pin_store(continuity = SenderIdentityContinuity.KNOWN)
        every { pins.owner_key_pin(any()) } returns owner.fingerprint
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning(null),
            pins,
            keys_api = serving_owner_key(owner),
        )

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"))

        coVerify(exactly = 0) { pins.record_account_bound_opening(any(), any(), any(), any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", false, false, any()) }
        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `a recovery copy with a forged account-bound header from a sender seen account-bound is unconfirmed`() = runTest {
        val fixture = build_fixture()
        val owner = owner_key()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT, reshape = bound_to(owner))
        val pins = pin_store(continuity = SenderIdentityContinuity.KNOWN)
        every { pins.owner_key_pin(any()) } returns owner.fingerprint
        every { pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning(null),
            pins,
            keys_api = serving_owner_key(owner),
            primary = recipient_email,
        )

        assertEquals("third message", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane", AFTER_FLOOR))

        coVerify(exactly = 0) { pins.record_account_bound_opening(any(), any(), any(), any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "third message", any(), true, any()) }
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_lane") }
    }

    @Test
    fun `a marked escrow copy keeps the account-bound mark`() = runTest {
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = new_decryptor(
            mockk(relaxed = true),
            holding_owner_key(own_owner),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = pin_store(),
            escrow = escrow_returning("escrowed copy", flagged = true),
        )
        val recipient = RatchetRecipientData(
            header = MessageHeader(dh_public = "dh", previous_chain_length = 0, message_number = 0),
            ciphertext = "c",
            nonce = "n",
        )

        val result = decryptor.try_decrypt(
            envelope_json(ByteArray(65) { 4 }, recipient),
            listOf(recipient_email),
            sender_email,
            "msg_escrow",
        )

        assertEquals("escrowed copy", result)
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_escrow") }
        coVerify(exactly = 1) { plaintext_cache.put("msg_escrow", "escrowed copy", any(), true, any()) }
    }

    @Test
    fun `a marked escrow copy keeps the mark when it upgrades a message`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unauthenticated("msg_lane") } returns true
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning("escrowed copy", flagged = true),
        )

        val result = decryptor.upgrade_from_escrow(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals("escrowed copy", result)
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_lane") }
        coVerify(exactly = 1) { plaintext_cache.put("msg_lane", "escrowed copy", false, true, any()) }
    }

    @Test
    fun `a mark carried through escrow keeps another device from confirming the sender`() = runTest {
        val fixture = build_fixture()
        val bound_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val saved = mutableListOf(receiver_state_from(fixture).apply { remote_identity_key = bound_identity })
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, bound_identity)
        val marked = mutableSetOf<String>()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.mark_downgraded(any()) } answers {
            marked.add(firstArg())
            Unit
        }
        every { plaintext_cache.is_downgraded(any()) } answers { firstArg<String?>() in marked }
        every { plaintext_cache.is_sender_unconfirmed("msg_escrow") } returns true
        every { plaintext_cache.is_sender_unauthenticated("msg_escrow") } returns false
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(saved),
            identity_pins,
            plaintext_cache,
            escrow_returning("escrowed copy", flagged = true),
        )
        val recipient = RatchetRecipientData(
            header = MessageHeader(dh_public = "dh", previous_chain_length = 0, message_number = 0),
            ciphertext = "c",
            nonce = "n",
        )
        val body = envelope_json(fixture.sender_identity_raw, recipient)

        assertEquals(
            "escrowed copy",
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_escrow"),
        )
        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_escrow")

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_escrow") }
        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
    }

    @Test
    fun `an escrow copy claiming an account-bound opening never raises the sender floor`() = runTest {
        val owner = owner_key()
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns owner.fingerprint
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = new_decryptor(
            mockk(relaxed = true),
            holding_owner_key(own_owner),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = pins,
            escrow = escrow_returning("escrowed copy"),
            keys_api = serving_owner_key(owner),
        )

        val result = decryptor.try_decrypt(
            envelope_json(ByteArray(65) { 4 }, bound_recipient(owner)),
            listOf(recipient_email),
            sender_email,
            "msg_escrow",
        )

        assertEquals("escrowed copy", result)
        coVerify(exactly = 0) { pins.record_account_bound_opening(any(), any(), any(), any()) }
    }

    @Test
    fun `a cached downgraded message never settles as confirmed`() = runTest {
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
        every { plaintext_cache.is_downgraded("msg_cached") } returns true
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, plaintext_cache, escrow_returning(null))

        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_cached")

        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
    }

    @Test
    fun `an account-bound opening meets the minimum handshake version`() = runTest {
        require_minimum_handshake()
        open_account_bound_once()
    }

    @Test
    fun `an account-bound opening checks the sender owner key once and binds the session to it`() = runTest {
        open_account_bound_once()
    }

    private suspend fun open_account_bound_once() {
        val owner = owner_key()
        val binding = HandshakeV5.Binding(
            initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
            responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
        )
        val fixture = build_fixture(x3dh_version = HandshakeV5.VERSION, account_binding = binding)
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns owner.fingerprint
        val session_key_store = primary_store(fixture)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), recipient_email) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        val saved = mutableListOf<RatchetState>()
        val enc = DoubleRatchet.encrypt(fixture.sender_state, "bound")
        val recipient = recipient_data_for(fixture, enc).copy(
            x3dh_v = HandshakeV5.VERSION,
            ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
        )
        val decryptor = new_decryptor(
            stateful_store(saved),
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            identity_pins = pins,
            keys_api = keys_api,
        )

        val result = decryptor.try_decrypt(
            envelope_json(fixture.sender_identity_raw, recipient),
            listOf(recipient_email),
            sender_email,
            "msg_bound",
            AFTER_FLOOR,
        )

        assertEquals("bound", result)
        verify(exactly = 1) { pins.owner_key_pin(sender_email) }
        val stored = saved.last()
        assertEquals(fixture.sender_state.session_binding, stored.session_binding)
        assertFalse(stored.account_unbound)
        coVerify(exactly = 1) {
            pins.record_account_bound_opening(
                sender_email,
                recipient_email,
                recipient.ephemeral_key!!,
                AFTER_FLOOR,
            )
        }
    }

    private suspend fun open_escrowed_bound(decryptor: RatchetDecryptor, owner: OwnerKey): String? =
        decryptor.try_decrypt(
            envelope_json(ByteArray(65) { 4 }, bound_recipient(owner)),
            listOf(recipient_email),
            sender_email,
            "msg_escrow",
        )

    private fun conversation_store(): RatchetStateStore {
        val by_conversation = mutableMapOf<String, RatchetState>()
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } answers { by_conversation[firstArg<String>()]?.let { deep_copy(it) } }
        coEvery { state_store.save(any()) } answers {
            val state = firstArg<RatchetState>()
            by_conversation[state.conversation_id] = deep_copy(state)
        }
        return state_store
    }

    private fun escrow_decryptor(
        pins: RatchetIdentityPinStore,
        keys_api: KeysApi,
        plaintext_cache: RatchetPlaintextCache,
    ): RatchetDecryptor = new_decryptor(
        mockk(relaxed = true),
        holding_owner_key(own_owner),
        mockk(relaxed = true),
        mockk(relaxed = true),
        mockk(relaxed = true),
        plaintext_cache = plaintext_cache,
        identity_pins = pins,
        escrow = escrow_returning("escrowed copy"),
        keys_api = keys_api,
    )

    @Test
    fun `an account-bound message is refused when the saved owner key cannot be read`() = runTest {
        val owner = owner_key()
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } throws IllegalStateException("saved contact key unavailable")
        val keys_api = serving_owner_key(owner)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val result = open_escrowed_bound(escrow_decryptor(pins, keys_api, plaintext_cache), owner)

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { keys_api.get_recipient_public_key(any(), sender_email) }
        coVerify(exactly = 0) { plaintext_cache.put(any(), "escrowed copy", any(), any(), any()) }
    }

    @Test
    fun `an account-bound message with a conflicted saved owner key is refused even when the published key matches`() = runTest {
        val owner = owner_key()
        val other = owner_key()
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns "${other.fingerprint}|${owner.fingerprint}"
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val result = open_escrowed_bound(
            escrow_decryptor(pins, serving_owner_key(owner), plaintext_cache),
            owner,
        )

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { plaintext_cache.put(any(), "escrowed copy", any(), any(), any()) }
    }

    @Test
    fun `an account-bound message refetches a published owner key that changed since it was cached`() = runTest {
        val old_owner = owner_key()
        val new_owner = owner_key()
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns null
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returnsMany listOf(
            PublicKeyResponse(username = "hello", public_key = old_owner.armored_public),
            PublicKeyResponse(username = "hello", public_key = new_owner.armored_public),
        )
        coEvery { keys_api.get_recipient_public_key(any(), recipient_email) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = escrow_decryptor(pins, keys_api, plaintext_cache)

        assertEquals("escrowed copy", open_escrowed_bound(decryptor, old_owner))
        assertEquals("escrowed copy", open_escrowed_bound(decryptor, new_owner))
        coVerify(exactly = 2) { keys_api.get_recipient_public_key(any(), sender_email) }
    }

    @Test
    fun `an account-bound opening takes its own owner key from the local vault`() = runTest {
        val owner = owner_key()
        val served_for_me = owner_key()
        val binding = HandshakeV5.Binding(
            initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
            responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
        )
        val fixture = build_fixture(x3dh_version = HandshakeV5.VERSION, account_binding = binding)
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns owner.fingerprint
        val session_key_store = primary_store(fixture)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), recipient_email) } returns
            PublicKeyResponse(username = "me", public_key = served_for_me.armored_public)
        val saved = mutableListOf<RatchetState>()
        val enc = DoubleRatchet.encrypt(fixture.sender_state, "bound")
        val recipient = recipient_data_for(fixture, enc).copy(
            x3dh_v = HandshakeV5.VERSION,
            ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
        )
        val decryptor = new_decryptor(
            stateful_store(saved),
            session_key_store,
            mockk(relaxed = true),
            syncer,
            mockk(relaxed = true),
            identity_pins = pins,
            keys_api = keys_api,
        )

        val result = decryptor.try_decrypt(
            envelope_json(fixture.sender_identity_raw, recipient),
            listOf(recipient_email),
            sender_email,
            "msg_bound",
            AFTER_FLOOR,
        )

        assertEquals("bound", result)
        assertEquals(fixture.sender_state.session_binding, saved.last().session_binding)
    }

    @Test
    fun `an account-bound opening with the primary address keys records the floor`() = runTest {
        val keys = FixtureKeys()
        val owner = owner_key()
        val binding = HandshakeV5.Binding(
            initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
            responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
        )
        val account = account_keys_of(keys)
        val primary_keys = AddressIdentity.derive_key_set(
            AddressKeySource(account.identity_jwk, account.identity_public_b64, account.spk_jwk, account.spk_public_b64),
            recipient_email,
        )!!
        val bound = build_fixture(
            x3dh_version = HandshakeV5.VERSION,
            account_binding = binding,
            keys = keys,
            address_keys = primary_keys,
        )
        val identity_pins = real_pin_store()
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, account)
        session_key_store.put_user_email(recipient_email)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = new_decryptor(
            conversation_store(),
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(bound.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            keys_api = keys_api,
        )
        val enc = DoubleRatchet.encrypt(bound.sender_state, "bound")

        val result = decryptor.try_decrypt(
            envelope_json(
                bound.sender_identity_raw,
                recipient_data_for(bound, enc).copy(
                    x3dh_v = HandshakeV5.VERSION,
                    ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
                ),
            ),
            listOf(recipient_email),
            sender_email,
            "msg_bound",
            FLOOR_AT,
        )

        assertEquals("bound", result)
        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at(sender_email, recipient_email))
        verify(exactly = 0) { plaintext_cache.mark_downgraded("msg_bound") }
    }

    private suspend fun retired_bound_opening_floor(
        received_at_us: Long,
        existing_floor: Long?,
        remembered: Boolean = false,
    ): Pair<Long?, Boolean> {
        val keys = FixtureKeys()
        val owner = owner_key()
        val binding = HandshakeV5.Binding(
            initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
            responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
        )
        val account = account_keys_of(keys)
        val primary_keys = AddressIdentity.derive_key_set(
            AddressKeySource(account.identity_jwk, account.identity_public_b64, account.spk_jwk, account.spk_public_b64),
            recipient_email,
        )!!
        val bound = build_fixture(
            x3dh_version = HandshakeV5.VERSION,
            account_binding = binding,
            keys = keys,
            address_keys = primary_keys,
        )
        val identity_pins = real_pin_store()
        existing_floor?.let { identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-earlier", it) }
        if (remembered) identity_pins.remember_sender_identity(sender_email, RatchetCrypto.b64_encode(bound.sender_identity_raw))
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, account)
        session_key_store.put_user_email(recipient_email)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = new_decryptor(
            conversation_store(),
            session_key_store,
            retired_directory(RatchetCrypto.b64_encode(bound.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            keys_api = keys_api,
        )
        val enc = DoubleRatchet.encrypt(bound.sender_state, "bound")

        val result = decryptor.try_decrypt(
            envelope_json(
                bound.sender_identity_raw,
                recipient_data_for(bound, enc).copy(
                    x3dh_v = HandshakeV5.VERSION,
                    ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
                ),
            ),
            listOf(recipient_email),
            sender_email,
            "msg_bound",
            received_at_us,
        )

        assertEquals("bound", result)
        val unconfirmed = slot<Boolean>()
        coVerify(exactly = 1) { plaintext_cache.put("msg_bound", "bound", any(), capture(unconfirmed), any()) }
        return identity_pins.account_bound_floor_at(sender_email, recipient_email) to unconfirmed.captured
    }

    private enum class BoundSenderKey { UNLISTED, UNAVAILABLE, CURRENT }

    private suspend fun untrusted_bound_opening(
        directory: BoundSenderKey,
        remembered: String?,
        existing_floor: Long?,
        noted_under: String = recipient_email,
    ): Triple<Long?, Boolean, Boolean> {
        val keys = FixtureKeys()
        val owner = owner_key()
        val binding = HandshakeV5.Binding(
            initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
            responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
        )
        val account = account_keys_of(keys)
        val primary_keys = AddressIdentity.derive_key_set(
            AddressKeySource(account.identity_jwk, account.identity_public_b64, account.spk_jwk, account.spk_public_b64),
            recipient_email,
        )!!
        val bound = build_fixture(
            x3dh_version = HandshakeV5.VERSION,
            account_binding = binding,
            keys = keys,
            address_keys = primary_keys,
        )
        val sender_identity = RatchetCrypto.b64_encode(bound.sender_identity_raw)
        val other_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        val identity_pins = real_pin_store()
        existing_floor?.let { identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-earlier", it) }
        identity_pins.note_account_unbound_opening(sender_email, noted_under, "msg_noted", FLOOR_AT + 1_800_000_000L)
        when (remembered) {
            "same" -> identity_pins.remember_sender_identity(sender_email, sender_identity)
            "other" -> identity_pins.remember_sender_identity(sender_email, other_identity)
        }
        val ratchet_api = when (directory) {
            BoundSenderKey.CURRENT -> directory_publishing(sender_identity)
            BoundSenderKey.UNLISTED -> directory_publishing(other_identity).also { api ->
                coEvery { api.fetch_identity_history(any(), any()) } returns listOf(
                    RatchetIdentityHistoryEntry(other_identity, rfc3339(FLOOR_AT - 86_400_000_000L), rfc3339(FLOOR_AT)),
                )
            }
            BoundSenderKey.UNAVAILABLE -> directory_publishing(other_identity).also { api ->
                coEvery { api.fetch_identity_history(any(), any()) } throws java.io.IOException("offline")
            }
        }
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, account)
        session_key_store.put_user_email(recipient_email)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        val plaintext_cache = flag_tracking_cache()
        var remarks = 0
        every { plaintext_cache.mark_downgraded("msg_noted") } answers { remarks += 1 }
        val decryptor = new_decryptor(
            conversation_store(),
            session_key_store,
            ratchet_api,
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            keys_api = keys_api,
        )
        val enc = DoubleRatchet.encrypt(bound.sender_state, "bound")
        val body = envelope_json(
            bound.sender_identity_raw,
            recipient_data_for(bound, enc).copy(
                x3dh_v = HandshakeV5.VERSION,
                ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
            ),
        )

        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_bound", FLOOR_AT)

        assertEquals("bound", result)
        val unconfirmed = slot<Boolean>()
        coVerify(exactly = 1) { plaintext_cache.put("msg_bound", "bound", any(), capture(unconfirmed), any()) }
        verify(exactly = 0) { plaintext_cache.mark_floor_pending("msg_noted") }
        assertTrue(remarks <= 1)
        val trusted = directory == BoundSenderKey.CURRENT && remembered == null
        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_bound", FLOOR_AT)
        verify(exactly = if (trusted) 1 else 0) { plaintext_cache.confirm_sender("msg_bound") }
        assertEquals(!trusted, plaintext_cache.is_sender_unconfirmed("msg_bound"))
        return Triple(identity_pins.account_bound_floor_at(sender_email, recipient_email), unconfirmed.captured, remarks == 1)
    }

    private fun flag_tracking_cache(): RatchetPlaintextCache {
        val cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val unconfirmed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val held = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        every { cache.mark_sender_held(any()) } answers {
            held.add(firstArg<String>())
            unconfirmed.add(firstArg<String>())
        }
        every { cache.is_sender_held(any()) } answers { held.contains(firstArg<String?>().orEmpty()) }
        every { cache.is_sender_unconfirmed(any()) } answers { unconfirmed.contains(firstArg<String?>().orEmpty()) }
        coEvery { cache.put(any(), any(), any(), any(), any()) } answers {
            if (arg<Boolean>(3)) unconfirmed.add(firstArg<String>())
        }
        every { cache.confirm_sender(any()) } answers { unconfirmed.remove(firstArg<String>()) }
        val openers = java.util.concurrent.ConcurrentHashMap<String, String>()
        coEvery { cache.record_opening_key(any(), any(), any()) } answers {
            val fingerprint = thirdArg<String?>()
            if (fingerprint == null) openers.remove(firstArg<String>()) else openers[firstArg()] = fingerprint
            Unit
        }
        every { cache.opening_key(any()) } answers { openers[firstArg<String?>().orEmpty()] }
        return cache
    }

    @Test
    fun `a trusted account-bound opening remarks mail queued under an earlier primary address`() = runTest {
        assertEquals(
            Triple(FLOOR_AT, true, true),
            untrusted_bound_opening(BoundSenderKey.CURRENT, null, null, noted_under = "old-primary@aster.cx"),
        )
    }

    private suspend fun remembered_sender_settle(
        received_at_us: Long?,
        directory_for: (String) -> RatchetApi,
    ): Boolean {
        val fixture = build_fixture()
        val sender_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "from a remembered key")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val plaintext_cache = flag_tracking_cache()
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, sender_identity)
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(),
            identity_pins,
            plaintext_cache,
            escrow_returning(null),
            ratchet_api = directory_for(sender_identity),
        )

        assertEquals(
            "from a remembered key",
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_remembered", received_at_us),
        )
        assertTrue(plaintext_cache.is_sender_unconfirmed("msg_remembered"))
        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_remembered", received_at_us)
        verify(exactly = 0) { plaintext_cache.confirm_sender("msg_remembered") }
        return plaintext_cache.is_sender_unconfirmed("msg_remembered")
    }

    @Test
    fun `a cached opening from a retired key stays unconfirmed when it settles`() = runTest {
        assertTrue(
            remembered_sender_settle(RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US + 1L) { retired_directory(it) },
        )
        assertTrue(remembered_sender_settle(null) { retired_directory(it) })
    }

    @Test
    fun `a cached opening the directory could not confirm stays unconfirmed when it settles`() = runTest {
        assertTrue(
            remembered_sender_settle(null) {
                directory_publishing(RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)).also { api ->
                    coEvery { api.fetch_identity_history(any(), any()) } throws java.io.IOException("offline")
                }
            },
        )
    }

    @Test
    fun `a cached opening from a changed key that kept the session stays unconfirmed when it settles`() = runTest {
        val session = established_session()
        val intruder = fixture_for_receiver(session.receiver)
        val identity_pins = pin_store(continuity = SenderIdentityContinuity.CHANGED)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        val plaintext_cache = flag_tracking_cache()
        val enc = DoubleRatchet.encrypt(intruder.sender_state, "kept")
        val body = envelope_json(intruder.sender_identity_raw, recipient_data_for(intruder, enc))
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, session.receiver)
        val decryptor = new_decryptor(
            stateful_store(session.saved),
            session_key_store,
            directory_publishing(session.established_identity_b64),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
        )

        assertEquals("kept", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_kept"))
        assertEquals(session.established_identity_b64, session.saved.last().remote_identity_key)
        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_kept")

        verify(exactly = 1) { plaintext_cache.mark_sender_held("msg_kept") }
        verify(exactly = 0) { plaintext_cache.confirm_sender("msg_kept") }
        assertTrue(plaintext_cache.is_sender_unconfirmed("msg_kept"))
    }

    @Test
    fun `openings queued before a floor was committed are marked on the next start`() = runTest {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_queued", AFTER_FLOOR)
        identity_pins.note_account_unbound_opening(sender_email, "old-primary@aster.cx", "msg_untimed", null)
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_early", FLOOR_AT - 1L)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val enc1 = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val first_body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val second_body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, enc1).copy(ephemeral_key = null),
        )
        val saved = mutableListOf<RatchetState>()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = chain_decryptor(fixture, stateful_store(saved), identity_pins, plaintext_cache, escrow_returning(null))

        decryptor.try_decrypt(first_body, listOf(recipient_email), sender_email, "msg_new_0", AFTER_FLOOR)
        decryptor.try_decrypt(second_body, listOf(recipient_email), sender_email, "msg_new_1", AFTER_FLOOR)

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_queued") }
        verify(exactly = 1) { plaintext_cache.mark_floor_pending("msg_untimed") }
        verify(exactly = 0) { plaintext_cache.mark_downgraded("msg_untimed") }
        verify(exactly = 0) { plaintext_cache.mark_downgraded("msg_early") }
        verify(exactly = 0) { plaintext_cache.mark_floor_pending("msg_early") }
        assertEquals(
            emptyList<RatchetIdentityPinStore.AccountUnboundOpening>(),
            identity_pins.account_unbound_openings_past_floor(),
        )

        val restarted_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val restarted = chain_decryptor(fixture, stateful_store(saved), identity_pins, restarted_cache, escrow_returning(null))
        restarted.try_decrypt(second_body, listOf(recipient_email), sender_email, "msg_new_1", AFTER_FLOOR)

        verify(exactly = 0) { restarted_cache.mark_downgraded("msg_queued") }
        verify(exactly = 0) { restarted_cache.mark_floor_pending("msg_untimed") }
    }

    @Test
    fun `an envelope whose own entry fails the sender check is refused before any session is read`() = runTest {
        val fixture = build_fixture()
        val (owner, pins) = refused_bound_pins()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "forged")
        val body = envelope_json(fixture.sender_identity_raw, bound_to(owner)(recipient_data_for(fixture, enc0)))
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning("planted copy")
        val decryptor = chain_decryptor(fixture, state_store, pins, plaintext_cache, escrow)

        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_forged")

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { state_store.load(any()) }
        coVerify(exactly = 0) { plaintext_cache.put(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `another recipient's account-bound entry never refuses mail whose own entry opens`() = runTest {
        val fixture = build_fixture()
        val (owner, pins) = refused_bound_pins()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "for everyone")
        val other_entry = bound_to(owner)(recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "for them")))
        val body = json.encodeToString(
            RatchetEnvelope(
                type = "double_ratchet_v2",
                sender_identity_key = RatchetCrypto.b64_encode(fixture.sender_identity_raw),
                recipients = mapOf(
                    "other@aster.cx" to other_entry,
                    recipient_email to recipient_data_for(fixture, enc0),
                ),
            ),
        )
        val decryptor = chain_decryptor(fixture, stateful_store(), pins, mockk(relaxed = true), escrow_returning(null))

        assertEquals("for everyone", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_group"))
    }


    @Test
    fun `an account-bound opening from an unlisted new key never sets the floor`() = runTest {
        assertEquals(Triple(0L, true, false), untrusted_bound_opening(BoundSenderKey.UNLISTED, null, null))
    }

    @Test
    fun `an account-bound opening from an unlisted remembered key never sets the floor`() = runTest {
        assertEquals(Triple(0L, true, false), untrusted_bound_opening(BoundSenderKey.UNLISTED, "same", null))
    }

    @Test
    fun `an account-bound opening while the key history is unavailable never sets the floor`() = runTest {
        assertEquals(Triple(0L, true, false), untrusted_bound_opening(BoundSenderKey.UNAVAILABLE, null, null))
        assertEquals(Triple(0L, true, false), untrusted_bound_opening(BoundSenderKey.UNAVAILABLE, "same", null))
    }

    @Test
    fun `an account-bound opening from a changed key never sets the floor`() = runTest {
        assertEquals(Triple(0L, true, false), untrusted_bound_opening(BoundSenderKey.CURRENT, "other", null))
    }

    @Test
    fun `an untrusted account-bound opening never lowers the floor or remarks earlier mail`() = runTest {
        val later_floor = FLOOR_AT + 3_600_000_000L

        assertEquals(Triple(later_floor, true, false), untrusted_bound_opening(BoundSenderKey.UNLISTED, null, later_floor))
        assertEquals(Triple(later_floor, true, false), untrusted_bound_opening(BoundSenderKey.UNLISTED, "same", later_floor))
        assertEquals(Triple(later_floor, true, false), untrusted_bound_opening(BoundSenderKey.UNAVAILABLE, null, later_floor))
        assertEquals(Triple(later_floor, true, false), untrusted_bound_opening(BoundSenderKey.CURRENT, "other", later_floor))
    }

    @Test
    fun `a directory-confirmed account-bound opening lowers the floor and remarks later mail`() = runTest {
        val later_floor = FLOOR_AT + 3_600_000_000L

        assertEquals(Triple(FLOOR_AT, true, true), untrusted_bound_opening(BoundSenderKey.CURRENT, null, later_floor))
    }

    @Test
    fun `an account-bound opening from a key replaced before it arrived never sets the floor`() = runTest {
        val after_retirement = RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US + 1L

        assertEquals(0L to true, retired_bound_opening_floor(after_retirement, existing_floor = null))
    }

    @Test
    fun `an account-bound opening from a key replaced before it arrived never lowers the floor`() = runTest {
        val after_retirement = RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US + 1L
        val later_floor = after_retirement + 3_600_000_000L

        assertEquals(later_floor to true, retired_bound_opening_floor(after_retirement, existing_floor = later_floor))
    }

    @Test
    fun `an account-bound opening from a history key read before it was replaced still sets the floor`() = runTest {
        val in_window = RETIRED_AT - 7_200_000_000L

        assertEquals(in_window to true, retired_bound_opening_floor(in_window, existing_floor = null))
    }

    @Test
    fun `an account-bound opening from a remembered history key inside its window is verified`() = runTest {
        val in_window = RETIRED_AT - 7_200_000_000L

        assertEquals(in_window to false, retired_bound_opening_floor(in_window, existing_floor = null, remembered = true))
    }

    @Test
    fun `an account-bound opening from a remembered key after it was replaced is unconfirmed and sets no floor`() = runTest {
        val after_retirement = RETIRED_AT + SenderKeyRetirement.RETIREMENT_GRACE_US + 1L

        assertEquals(0L to true, retired_bound_opening_floor(after_retirement, existing_floor = null, remembered = true))
    }

    @Test
    fun `an unbound opening read before the first account-bound one is marked when its floor is recorded`() = runTest {
        val keys = FixtureKeys()
        val owner = owner_key()
        val binding = HandshakeV5.Binding(
            initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
            responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
        )
        val unbound = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val bound = build_fixture(
            address = alias_email,
            x3dh_version = HandshakeV5.VERSION,
            account_binding = binding,
            keys = keys,
        )
        val identity_pins = real_pin_store()
        val session_key_store = primary_store(unbound)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = new_decryptor(
            conversation_store(),
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(unbound.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            keys_api = keys_api,
        )
        val unbound_enc = DoubleRatchet.encrypt(unbound.sender_state, "before the floor")
        val bound_enc = DoubleRatchet.encrypt(bound.sender_state, "bound")

        val first = decryptor.try_decrypt(
            envelope_json(
                unbound.sender_identity_raw,
                recipient_data_for(unbound, unbound_enc).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
            ),
            listOf(recipient_email, alias_email),
            sender_email,
            "msg_early",
            AFTER_FLOOR,
        )
        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
        val second = decryptor.try_decrypt(
            envelope_json(
                bound.sender_identity_raw,
                recipient_data_for(bound, bound_enc).copy(
                    x3dh_v = HandshakeV5.VERSION,
                    ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
                ),
                address = alias_email,
            ),
            listOf(recipient_email, alias_email),
            sender_email,
            "msg_bound",
            FLOOR_AT,
        )

        assertEquals("before the floor", first)
        assertEquals("bound", second)
        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at(sender_email, recipient_email))
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_early") }
        verify(exactly = 0) { plaintext_cache.mark_downgraded("msg_bound") }
    }

    @Test
    fun `an unbound opening whose mark fails stays queued for the next account-bound opening`() = runTest {
        val keys = FixtureKeys()
        val owner = owner_key()
        val binding = HandshakeV5.Binding(
            initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
            responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
        )
        val unbound = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val bound = build_fixture(
            address = alias_email,
            x3dh_version = HandshakeV5.VERSION,
            account_binding = binding,
            keys = keys,
        )
        val identity_pins = real_pin_store()
        val session_key_store = primary_store(unbound)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.mark_downgraded("msg_early") } throws IllegalStateException("storage unavailable")
        val decryptor = new_decryptor(
            conversation_store(),
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(unbound.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            keys_api = keys_api,
        )
        val unbound_enc = DoubleRatchet.encrypt(unbound.sender_state, "before the floor")
        val bound_enc = DoubleRatchet.encrypt(bound.sender_state, "bound")

        val first = decryptor.try_decrypt(
            envelope_json(
                unbound.sender_identity_raw,
                recipient_data_for(unbound, unbound_enc).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
            ),
            listOf(recipient_email, alias_email),
            sender_email,
            "msg_early",
            AFTER_FLOOR,
        )
        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
        val second = decryptor.try_decrypt(
            envelope_json(
                bound.sender_identity_raw,
                recipient_data_for(bound, bound_enc).copy(
                    x3dh_v = HandshakeV5.VERSION,
                    ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
                ),
                address = alias_email,
            ),
            listOf(recipient_email, alias_email),
            sender_email,
            "msg_bound",
            FLOOR_AT,
        )

        assertEquals("before the floor", first)
        assertEquals("bound", second)
        assertEquals(FLOOR_AT, identity_pins.account_bound_floor_at(sender_email, recipient_email))
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_early") }
        assertEquals(
            listOf("msg_early" to AFTER_FLOOR),
            identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-next", FLOOR_AT)
                .map { it.message_id to it.received_at_us },
        )
    }

    private fun refused_bound_pins(): Pair<OwnerKey, RatchetIdentityPinStore> {
        val owner = owner_key()
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns owner_key().fingerprint
        return owner to pins
    }

    private fun bound_to(owner: OwnerKey): (RatchetRecipientData) -> RatchetRecipientData = {
        it.copy(
            x3dh_v = HandshakeV5.VERSION,
            ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
        )
    }

    @Test
    fun `a refused account-bound message with a recovery copy stays sealed`() = runTest {
        val fixture = build_fixture()
        val (owner, pins) = refused_bound_pins()
        val (body, stale_state) = lane_only_body(fixture, reshape = bound_to(owner))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning(null), pins)

        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { plaintext_cache.put(any(), "third message", any(), any(), any()) }
    }

    @Test
    fun `a refused account-bound message with an escrow entry stays sealed`() = runTest {
        val fixture = build_fixture()
        val (owner, pins) = refused_bound_pins()
        val (body, stale_state) = lane_only_body(fixture, reshape = bound_to(owner))
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val escrow = escrow_returning("planted copy")
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow, pins)

        val result = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane")

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { plaintext_cache.put(any(), "planted copy", any(), any(), any()) }
    }

    @Test
    fun `a device without ratchet keys keeps a refused account-bound escrow entry sealed`() = runTest {
        val (owner, pins) = refused_bound_pins()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = new_decryptor(
            mockk(relaxed = true),
            holding_owner_key(own_owner),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = pins,
            escrow = escrow_returning("planted copy"),
            keys_api = serving_owner_key(owner),
        )

        val result = decryptor.try_decrypt(
            envelope_json(ByteArray(65) { 4 }, bound_recipient(owner)),
            listOf(recipient_email),
            sender_email,
            "msg_escrow",
        )

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { plaintext_cache.put(any(), "planted copy", any(), any(), any()) }
    }

    @Test
    fun `a device without ratchet keys opens an account-bound escrow entry when the sender check passes`() = runTest {
        val owner = owner_key()
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns owner.fingerprint
        val decryptor = new_decryptor(
            mockk(relaxed = true),
            holding_owner_key(own_owner),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            identity_pins = pins,
            escrow = escrow_returning("escrowed copy"),
            keys_api = serving_owner_key(owner),
        )

        val result = decryptor.try_decrypt(
            envelope_json(ByteArray(65) { 4 }, bound_recipient(owner)),
            listOf(recipient_email),
            sender_email,
            "msg_escrow",
        )

        assertEquals("escrowed copy", result)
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

    private suspend fun settled_cache(
        received_at_us: Long?,
        pending: Boolean = true,
        held: Boolean = false,
        opened_by: String? = null,
        opener_recorded: Boolean = true,
    ): RatchetPlaintextCache {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "cached message")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0).copy(ephemeral_key = null))
        val bound_identity = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        val saved = mutableListOf(receiver_state_from(fixture).apply { remote_identity_key = bound_identity })
        val identity_pins = real_pin_store()
        identity_pins.remember_sender_identity(sender_email, bound_identity)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unconfirmed("msg_cached") } returns true
        every { plaintext_cache.is_sender_unauthenticated("msg_cached") } returns false
        every { plaintext_cache.is_floor_pending("msg_cached") } returns pending
        every { plaintext_cache.is_sender_held("msg_cached") } returns held
        every { plaintext_cache.opening_key("msg_cached") } returns
            if (opener_recorded) opener_of(opened_by ?: bound_identity) else null
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(saved),
            identity_pins,
            plaintext_cache,
            escrow_returning(null),
            primary_store(fixture),
        )

        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_cached", received_at_us)
        return plaintext_cache
    }

    @Test
    fun `a cached message settles when nothing holds its sender`() = runTest {
        val plaintext_cache = settled_cache(null, pending = false)

        verify(exactly = 1) { plaintext_cache.confirm_sender("msg_cached") }
    }

    @Test
    fun `a cached message with an unknown floor verdict stays unconfirmed on settle`() = runTest {
        val plaintext_cache = settled_cache(null)

        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
        verify(exactly = 0) { plaintext_cache.release_floor_pending(any()) }
        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `a pending cached message settles once its time is at the floor`() = runTest {
        val plaintext_cache = settled_cache(FLOOR_AT)

        verify(exactly = 1) { plaintext_cache.release_floor_pending("msg_cached") }
        verify(exactly = 1) { plaintext_cache.confirm_sender("msg_cached") }
        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
    }

    @Test
    fun `a pending cached message sent after the floor is marked on settle`() = runTest {
        val plaintext_cache = settled_cache(AFTER_FLOOR)

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_cached") }
        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
        verify(exactly = 0) { plaintext_cache.release_floor_pending(any()) }
    }

    @Test
    fun `a cached message opened by a different session key never settles as confirmed`() = runTest {
        val other_identity = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        val plaintext_cache = settled_cache(null, pending = false, opened_by = other_identity)

        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
    }

    @Test
    fun `a cached message with no recorded opening key never settles as confirmed`() = runTest {
        val plaintext_cache = settled_cache(null, pending = false, opener_recorded = false)

        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
    }

    @Test
    fun `a held cached message never settles as confirmed`() = runTest {
        val plaintext_cache = settled_cache(FLOOR_AT - 60_000L, pending = false, held = true)

        verify(exactly = 0) { plaintext_cache.confirm_sender(any()) }
    }

    private suspend fun escrow_floor_cache(
        received_at_us: Long?,
        unconfirmed_sender: Boolean = false,
    ): RatchetPlaintextCache {
        val pins = pin_store()
        every { pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val session_key_store = holding_owner_key(own_owner)
        every { session_key_store.get_user_email() } returns recipient_email
        val decryptor = new_decryptor(
            mockk(relaxed = true),
            session_key_store,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = pins,
            escrow = escrow_returning("escrowed copy", unconfirmed_sender = unconfirmed_sender),
        )
        val recipient = RatchetRecipientData(
            header = MessageHeader(dh_public = "dh", previous_chain_length = 0, message_number = 0),
            ciphertext = "c",
            nonce = "n",
        )

        assertEquals(
            "escrowed copy",
            decryptor.try_decrypt(
                envelope_json(ByteArray(65) { 4 }, recipient),
                listOf(recipient_email),
                sender_email,
                "msg_escrow",
                received_at_us,
            ),
        )
        return plaintext_cache
    }

    private val relabel_owner by lazy { owner_key() }

    private suspend fun relabeled_escrow_cache(
        recipient: RatchetRecipientData,
        entry: String = recipient_email,
        account_bound: Boolean = false,
        pins: RatchetIdentityPinStore = pin_store(),
    ): RatchetPlaintextCache {
        every { pins.owner_key_pin(any()) } returns relabel_owner.fingerprint
        every { pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val session_key_store = holding_owner_key(own_owner)
        every { session_key_store.get_user_email() } returns recipient_email
        val decryptor = new_decryptor(
            mockk(relaxed = true),
            session_key_store,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = pins,
            escrow = escrow_returning("escrowed copy", account_bound = account_bound),
            keys_api = serving_owner_key(relabel_owner),
        )

        assertEquals(
            "escrowed copy",
            decryptor.try_decrypt(
                envelope_json(ByteArray(65) { 4 }, recipient, entry),
                listOf(entry, recipient_email).distinct(),
                sender_email,
                "msg_escrow",
                AFTER_FLOOR,
            ),
        )
        return plaintext_cache
    }

    private fun relabel_variants(): List<Pair<RatchetRecipientData, String>> {
        val plain = RatchetRecipientData(
            header = MessageHeader(dh_public = "dh", previous_chain_length = 0, message_number = 0),
            ciphertext = "c",
            nonce = "n",
        )
        val bound = bound_recipient(relabel_owner)
        return listOf(
            bound to recipient_email,
            plain.copy(x3dh_v = HandshakeV5.VERSION, ifp = bound.ifp) to alias_email,
            plain.copy(ephemeral_key = RatchetCrypto.b64_encode(ByteArray(65) { 4 })) to recipient_email,
            plain to recipient_email,
            plain to alias_email,
        )
    }

    @Test
    fun `a relabeled escrow copy without the bound bit is marked past the floor`() = runTest {
        for ((recipient, entry) in relabel_variants()) {
            val plaintext_cache = relabeled_escrow_cache(recipient, entry)

            verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_escrow") }
            coVerify(exactly = 0) { plaintext_cache.put("msg_escrow", "escrowed copy", any(), false, any()) }
        }
    }

    @Test
    fun `an escrow copy with the bound bit stays verified past the floor whatever its labels say`() = runTest {
        for ((recipient, entry) in relabel_variants()) {
            val plaintext_cache = relabeled_escrow_cache(recipient, entry, account_bound = true)

            verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
            verify(exactly = 0) { plaintext_cache.mark_floor_pending(any()) }
            coVerify(exactly = 1) { plaintext_cache.put("msg_escrow", "escrowed copy", any(), false, any()) }
        }
    }

    @Test
    fun `an escrow copy with the bound bit never raises the sender floor`() = runTest {
        for ((recipient, entry) in relabel_variants()) {
            val pins = pin_store()
            relabeled_escrow_cache(recipient, entry, account_bound = true, pins = pins)

            coVerify(exactly = 0) { pins.record_account_bound_opening(any(), any(), any(), any()) }
        }
    }

    @Test
    fun `a legacy escrow copy is judged against the floor`() = runTest {
        val pins = pin_store()
        every { pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val session_key_store = holding_owner_key(own_owner)
        every { session_key_store.get_user_email() } returns recipient_email
        val decryptor = new_decryptor(
            mockk(relaxed = true),
            session_key_store,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = pins,
            escrow = escrow_returning("escrowed copy", verified = false, account_bound = true),
        )
        val recipient = RatchetRecipientData(
            header = MessageHeader(dh_public = "dh", previous_chain_length = 0, message_number = 0),
            ciphertext = "c",
            nonce = "n",
        )

        decryptor.try_decrypt(
            envelope_json(ByteArray(65) { 4 }, recipient),
            listOf(recipient_email),
            sender_email,
            "msg_escrow",
            AFTER_FLOOR,
        )

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_escrow") }
    }

    private val test_session_binding by lazy { RatchetCrypto.b64_encode(ByteArray(32) { 9 }) }

    private suspend fun bound_session_uploads(
        session_binding: String?,
        continuity: SenderIdentityContinuity = SenderIdentityContinuity.KNOWN,
        address: String = recipient_email,
    ): MessageEscrow {
        val fixture = build_fixture(address = address)
        fixture.sender_state.session_binding = session_binding
        val receiver = receiver_state_from(fixture).also {
            it.session_binding = session_binding
            it.remote_identity_key = RatchetCrypto.b64_encode(fixture.sender_identity_raw)
        }
        val saved = mutableListOf(receiver)
        val escrow = escrow_returning(null)
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(saved),
            pin_store(continuity = continuity),
            mockk(relaxed = true),
            escrow,
        )
        for (index in 1..3) {
            val enc = DoubleRatchet.encrypt(fixture.sender_state, "follow-up $index")
            val body = envelope_json(
                fixture.sender_identity_raw,
                recipient_data_for(fixture, enc).copy(ephemeral_key = null),
                address,
            )
            assertEquals(
                "follow-up $index",
                decryptor.try_decrypt(
                    body,
                    listOf(address, recipient_email).distinct(),
                    sender_email,
                    "msg_$index",
                    AFTER_FLOOR,
                ),
            )
        }
        return escrow
    }

    @Test
    fun `follow-up messages in a bound session carry the bound bit`() = runTest {
        val escrow = bound_session_uploads(test_session_binding)

        for (index in 1..3) {
            verify(exactly = 1) {
                escrow.upload_bound_in_background(any(), "follow-up $index", sender_email, any(), false, any(), false, true)
            }
        }
    }

    @Test
    fun `follow-up messages in an alias bound session carry the bound bit`() = runTest {
        val escrow = bound_session_uploads(test_session_binding, address = alias_email)

        for (index in 1..3) {
            verify(exactly = 1) {
                escrow.upload_bound_in_background(any(), "follow-up $index", sender_email, any(), false, any(), false, true)
            }
        }
    }

    @Test
    fun `follow-up messages in an unbound session never carry the bound bit`() = runTest {
        val escrow = bound_session_uploads(null)

        for (index in 1..3) {
            verify(exactly = 1) {
                escrow.upload_bound_in_background(any(), "follow-up $index", sender_email, any(), false, any(), false, false)
            }
        }
        verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any(), any(), true) }
    }

    @Test
    fun `an unconfirmed opening in a bound session never carries the bound bit`() = runTest {
        for (continuity in listOf(SenderIdentityContinuity.NEW, SenderIdentityContinuity.CHANGED)) {
            val escrow = bound_session_uploads(test_session_binding, continuity)

            verify(exactly = 0) { escrow.upload_bound_in_background(any(), any(), any(), any(), any(), any(), any(), true) }
        }
    }

    @Test
    fun `a first message without a session binding never carries the bound bit`() = runTest {
        for (version in listOf(X3dh.VERSION_LEGACY, X3dh.VERSION_KEY_BOUND)) {
            val fixture = build_fixture(x3dh_version = version)
            val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
            val body = envelope_json(
                fixture.sender_identity_raw,
                recipient_data_for(fixture, enc0).copy(x3dh_v = version),
            )
            val escrow = escrow_returning(null)
            val decryptor = chain_decryptor(
                fixture,
                stateful_store(),
                pin_store(continuity = SenderIdentityContinuity.KNOWN),
                mockk(relaxed = true),
                escrow,
            )

            assertEquals(
                "hello kchaos",
                decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first", AFTER_FLOOR),
            )

            verify(exactly = 1) {
                escrow.upload_bound_in_background(any(), "hello kchaos", sender_email, any(), any(), any(), any(), false)
            }
        }
    }

    @Test
    fun `an escrow copy opened after the local account-bound floor is marked`() = runTest {
        val plaintext_cache = escrow_floor_cache(AFTER_FLOOR)

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_escrow") }
        coVerify(exactly = 1) { plaintext_cache.put("msg_escrow", "escrowed copy", any(), true, any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_escrow", "escrowed copy", any(), false, any()) }
    }

    @Test
    fun `an escrow copy without a server time waits for a floor check`() = runTest {
        val plaintext_cache = escrow_floor_cache(null)

        verify(exactly = 1) { plaintext_cache.mark_floor_pending("msg_escrow") }
        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
        coVerify(exactly = 0) { plaintext_cache.put("msg_escrow", "escrowed copy", any(), false, any()) }
    }

    @Test
    fun `an escrow copy sent before the floor is not marked`() = runTest {
        val plaintext_cache = escrow_floor_cache(FLOOR_AT - 60_000L)

        verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
        verify(exactly = 0) { plaintext_cache.mark_floor_pending(any()) }
        verify(exactly = 0) { plaintext_cache.mark_sender_held(any()) }
        coVerify(exactly = 1) { plaintext_cache.put("msg_escrow", "escrowed copy", any(), false, any()) }
    }

    @Test
    fun `an escrow copy uploaded as unconfirmed holds the sender unconfirmed`() = runTest {
        val plaintext_cache = escrow_floor_cache(FLOOR_AT - 60_000L, unconfirmed_sender = true)

        verify(exactly = 1) { plaintext_cache.mark_sender_held("msg_escrow") }
        coVerify(exactly = 0) { plaintext_cache.put("msg_escrow", "escrowed copy", any(), false, any()) }
    }

    @Test
    fun `an escrow upgrade after the account-bound floor is marked`() = runTest {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unauthenticated("msg_lane") } returns true
        val pins = pin_store()
        every { pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        val decryptor = lane_decryptor(fixture, stale_state, plaintext_cache, escrow_returning("escrowed copy"), pins, primary = recipient_email)

        val result = decryptor.upgrade_from_escrow(body, listOf(recipient_email), sender_email, "msg_lane", AFTER_FLOOR)

        assertEquals("escrowed copy", result)
        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_lane") }
        coVerify(exactly = 0) { plaintext_cache.put("msg_lane", "escrowed copy", any(), false, any()) }
    }

    @Test
    fun `an unbound opening without a server time waits for a floor check`() = runTest {
        val plaintext_cache = unbound_opening_cache(FLOOR_AT, recipient_email, null)

        verify(exactly = 1) { plaintext_cache.mark_floor_pending("msg_unbound") }
    }

    @Test
    fun `a floor lookup for a sender with no usable address is unknown`() = runTest {
        val identity_pins = real_pin_store()

        assertNull(identity_pins.account_bound_floor_at("", recipient_email))
        assertNull(identity_pins.account_bound_floor_at("   ", recipient_email))
        assertNull(identity_pins.account_bound_floor_at(sender_email, ""))
    }

    private fun two_entry_body(
        sender_identity_raw: ByteArray,
        first: Pair<String, RatchetRecipientData>,
        second: Pair<String, RatchetRecipientData>,
    ): String = json.encodeToString(
        RatchetEnvelope(
            type = "double_ratchet_v2",
            sender_identity_key = RatchetCrypto.b64_encode(sender_identity_raw),
            recipients = linkedMapOf(first, second),
        ),
    )

    private suspend fun mixed_entry_result(
        identity_pins: RatchetIdentityPinStore,
        first_entry: (RatchetRecipientData) -> RatchetRecipientData,
        keys_api: KeysApi = mockk(relaxed = true),
        plaintext_cache: RatchetPlaintextCache = mockk(relaxed = true),
    ): String {
        val keys = FixtureKeys()
        val fixture = build_fixture(address = alias_email, x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val good = recipient_data_for(fixture, enc0).copy(x3dh_v = X3dh.VERSION_KEY_BOUND)
        val body = two_entry_body(
            fixture.sender_identity_raw,
            "other@aster.cx" to first_entry(good),
            alias_email to good,
        )
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns null
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, account_keys_of(keys))
        session_key_store.put_user_email(recipient_email)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val decryptor = new_decryptor(
            state_store,
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            keys_api = keys_api,
        )
        return decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_mixed")
    }

    @Test
    fun `a refused account-bound entry stops every other entry from opening`() = runTest {
        val (owner, pins) = refused_bound_pins()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val result = mixed_entry_result(pins, bound_to(owner), plaintext_cache = plaintext_cache)

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { plaintext_cache.put(any(), "hello kchaos", any(), any(), any()) }
    }

    @Test
    fun `a mixed message with no refused entry still opens`() = runTest {
        val result = mixed_entry_result(pin_store(), { it.copy(ciphertext = "AAAA") })

        assertEquals("hello kchaos", result)
    }

    private suspend fun keyless_two_entry_result(
        identity_pins: RatchetIdentityPinStore,
        owner: OwnerKey,
        plaintext_cache: RatchetPlaintextCache,
        escrowed: String,
    ): String {
        val decryptor = new_decryptor(
            mockk(relaxed = true),
            holding_owner_key(own_owner),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            escrow = escrow_returning(escrowed),
            keys_api = serving_owner_key(owner),
        )
        val legacy = RatchetRecipientData(
            header = MessageHeader(dh_public = "dh2", previous_chain_length = 0, message_number = 0),
            ciphertext = "c",
            nonce = "n",
        )
        return decryptor.try_decrypt(
            two_entry_body(ByteArray(65) { 4 }, recipient_email to bound_recipient(owner), alias_email to legacy),
            listOf(recipient_email),
            sender_email,
            "msg_escrow",
        )
    }

    @Test
    fun `a refused account-bound entry keeps every escrow copy of the message sealed`() = runTest {
        val (owner, pins) = refused_bound_pins()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val result = keyless_two_entry_result(pins, owner, plaintext_cache, "planted copy")

        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, result)
        coVerify(exactly = 0) { plaintext_cache.put(any(), "planted copy", any(), any(), any()) }
    }

    @Test
    fun `a mixed message opens from escrow when its account-bound entry passes the sender check`() = runTest {
        val owner = owner_key()
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns owner.fingerprint

        val result = keyless_two_entry_result(pins, owner, mockk(relaxed = true), "escrowed copy")

        assertEquals("escrowed copy", result)
    }

    @Test
    fun `an untimed opening remarked by a new floor waits for a floor check`() = runTest {
        val keys = FixtureKeys()
        val owner = owner_key()
        val binding = HandshakeV5.Binding(
            initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
            responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
        )
        val unbound = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND, keys = keys)
        val bound = build_fixture(
            address = alias_email,
            x3dh_version = HandshakeV5.VERSION,
            account_binding = binding,
            keys = keys,
        )
        val identity_pins = real_pin_store()
        val session_key_store = primary_store(unbound)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        coEvery { syncer.sync(any(), any()) } returns true
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = new_decryptor(
            conversation_store(),
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(unbound.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = identity_pins,
            keys_api = keys_api,
        )
        val unbound_enc = DoubleRatchet.encrypt(unbound.sender_state, "before the floor")
        val bound_enc = DoubleRatchet.encrypt(bound.sender_state, "bound")

        val first = decryptor.try_decrypt(
            envelope_json(
                unbound.sender_identity_raw,
                recipient_data_for(unbound, unbound_enc).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
            ),
            listOf(recipient_email, alias_email),
            sender_email,
            "msg_early",
            null,
        )
        val second = decryptor.try_decrypt(
            envelope_json(
                bound.sender_identity_raw,
                recipient_data_for(bound, bound_enc).copy(
                    x3dh_v = HandshakeV5.VERSION,
                    ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
                ),
                address = alias_email,
            ),
            listOf(recipient_email, alias_email),
            sender_email,
            "msg_bound",
            FLOOR_AT,
        )

        assertEquals("before the floor", first)
        assertEquals("bound", second)
        verify(exactly = 1) { plaintext_cache.mark_floor_pending("msg_early") }
        verify(exactly = 0) { plaintext_cache.mark_downgraded("msg_early") }
    }

    private suspend fun forged_new_key_then_confirmed_bootstrap(history_unavailable: Boolean): RatchetPlaintextCache {
        val first_keys = FixtureKeys()
        val forged = build_fixture(keys = first_keys)
        val genuine = build_fixture(
            keys = FixtureKeys(receiver_identity = first_keys.receiver_identity, receiver_spk = first_keys.receiver_spk),
        )
        val unrelated = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        var published = unrelated
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } answers {
            OwnRatchetIdentityLookup.Found(RatchetIdentityResponse(kem_identity_key = published, signed_prekey = "spk"))
        }
        if (history_unavailable) {
            coEvery { ratchet_api.fetch_identity_history(any(), any()) } throws java.io.IOException("offline")
        } else {
            coEvery { ratchet_api.fetch_identity_history(any(), any()) } returns listOf(
                RatchetIdentityHistoryEntry(unrelated, rfc3339(FLOOR_AT), rfc3339(AFTER_FLOOR)),
            )
        }
        val saved = mutableListOf<RatchetState>()
        val plaintext_cache = flag_tracking_cache()
        val identity_pins = real_pin_store()
        val decryptor = chain_decryptor(
            forged,
            stateful_store(saved),
            identity_pins,
            plaintext_cache,
            escrow_returning(null),
            ratchet_api = ratchet_api,
        )
        val forged_body = envelope_json(
            forged.sender_identity_raw,
            recipient_data_for(forged, DoubleRatchet.encrypt(forged.sender_state, "forged")),
        )

        assertEquals("forged", decryptor.try_decrypt(forged_body, listOf(recipient_email), sender_email, "msg_forged"))
        assertTrue(plaintext_cache.is_sender_unconfirmed("msg_forged"))

        published = RatchetCrypto.b64_encode(genuine.sender_identity_raw)
        val genuine_body = envelope_json(
            genuine.sender_identity_raw,
            recipient_data_for(genuine, DoubleRatchet.encrypt(genuine.sender_state, "genuine")),
        )
        assertEquals("genuine", decryptor.try_decrypt(genuine_body, listOf(recipient_email), sender_email, "msg_genuine"))
        assertEquals(published, saved.last().remote_identity_key)

        decryptor.settle_cached_sender(forged_body, listOf(recipient_email), sender_email, "msg_forged")
        return plaintext_cache
    }

    @Test
    fun `a new sender key the directory does not list stays unconfirmed after the real key bootstraps`() = runTest {
        val plaintext_cache = forged_new_key_then_confirmed_bootstrap(history_unavailable = false)

        verify(exactly = 1) { plaintext_cache.mark_sender_held("msg_forged") }
        verify(exactly = 0) { plaintext_cache.confirm_sender("msg_forged") }
        assertTrue(plaintext_cache.is_sender_unconfirmed("msg_forged"))
    }

    @Test
    fun `a new sender key opened while the directory was unreachable stays unconfirmed after the real key bootstraps`() =
        runTest {
            val plaintext_cache = forged_new_key_then_confirmed_bootstrap(history_unavailable = true)

            verify(exactly = 1) { plaintext_cache.mark_sender_held("msg_forged") }
            verify(exactly = 0) { plaintext_cache.confirm_sender("msg_forged") }
            assertTrue(plaintext_cache.is_sender_unconfirmed("msg_forged"))
        }

    @Test
    fun `a new sender key the directory publishes is not held`() = runTest {
        val fixture = build_fixture()
        val plaintext_cache = flag_tracking_cache()
        val decryptor = chain_decryptor(fixture, stateful_store(), real_pin_store(), plaintext_cache, escrow_returning(null))
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "published")),
        )

        assertEquals("published", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_published"))
        verify(exactly = 0) { plaintext_cache.mark_sender_held(any()) }
    }

    private suspend fun chained_bound_opening(keep_ephemeral: Boolean): String {
        val owner = owner_key()
        val binding = HandshakeV5.Binding(
            initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
            responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
        )
        val fixture = build_fixture(x3dh_version = HandshakeV5.VERSION, account_binding = binding)
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns owner.fingerprint
        val session_key_store = primary_store(fixture)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), recipient_email) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        val ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!)
        val first = recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "bound"))
            .copy(x3dh_v = HandshakeV5.VERSION, ifp = ifp)
        val chained = recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "chained"))
            .copy(x3dh_v = HandshakeV5.VERSION, ifp = ifp)
            .let { if (keep_ephemeral) it else it.copy(ephemeral_key = null) }
        val decryptor = new_decryptor(
            stateful_store(),
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            mockk(relaxed = true),
            identity_pins = pins,
            keys_api = keys_api,
        )

        assertEquals(
            "bound",
            decryptor.try_decrypt(envelope_json(fixture.sender_identity_raw, first), listOf(recipient_email), sender_email, "msg_0"),
        )
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")
        every { pins.owner_key_pin(any()) } returns null
        return decryptor.try_decrypt(
            envelope_json(fixture.sender_identity_raw, chained),
            listOf(recipient_email),
            sender_email,
            "msg_1",
        )
    }

    @Test
    fun `a chained account-bound message opens while the owner key lookup fails`() = runTest {
        assertEquals("chained", chained_bound_opening(keep_ephemeral = true))
        assertEquals("chained", chained_bound_opening(keep_ephemeral = false))
    }

    @Test
    fun `an account-bound first message is still refused when the owner key lookup fails`() = runTest {
        val fixture = build_fixture()
        val owner = owner_key()
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns null
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")
        val escrow = escrow_returning("escrowed copy")
        val decryptor = new_decryptor(
            stateful_store(),
            primary_store(fixture),
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            mockk(relaxed = true),
            mockk(relaxed = true),
            identity_pins = pins,
            escrow = escrow,
            keys_api = keys_api,
        )
        val recipient = bound_recipient(owner).copy(ephemeral_key = RatchetCrypto.b64_encode(fixture.sender_ephemeral_raw))

        assertEquals(
            RATCHET_UNDECRYPTABLE_SENTINEL,
            decryptor.try_decrypt(envelope_json(fixture.sender_identity_raw, recipient), listOf(recipient_email), sender_email, "msg_b"),
        )
        coVerify(exactly = 0) { escrow.fetch_bound(any(), any(), any()) }
    }

    private suspend fun alias_escrow_cache(received_at_us: Long?, account_bound: Boolean = false): RatchetPlaintextCache {
        val alias = "alias@aster.cx"
        val pins = pin_store()
        every { pins.account_bound_floor_at(sender_email, recipient_email) } returns FLOOR_AT
        every { pins.account_bound_floor_at(sender_email, alias) } returns FLOOR_AT
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val session_key_store = holding_owner_key(own_owner)
        every { session_key_store.get_user_email() } returns recipient_email
        val decryptor = new_decryptor(
            mockk(relaxed = true),
            session_key_store,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            plaintext_cache = plaintext_cache,
            identity_pins = pins,
            escrow = escrow_returning("escrowed copy", account_bound = account_bound),
        )
        val recipient = RatchetRecipientData(
            header = MessageHeader(dh_public = "dh", previous_chain_length = 0, message_number = 0),
            ciphertext = "c",
            nonce = "n",
        )

        assertEquals(
            "escrowed copy",
            decryptor.try_decrypt(
                envelope_json(ByteArray(65) { 4 }, recipient, alias),
                listOf(alias, recipient_email),
                sender_email,
                "msg_alias",
                received_at_us,
            ),
        )
        return plaintext_cache
    }

    @Test
    fun `an alias escrow copy without the bound bit is judged against the primary floor`() = runTest {
        val plaintext_cache = alias_escrow_cache(AFTER_FLOOR)

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_alias") }
        coVerify(exactly = 0) { plaintext_cache.put("msg_alias", "escrowed copy", any(), false, any()) }
    }

    @Test
    fun `an alias escrow copy with the bound bit stays verified after the floor`() = runTest {
        for (received_at_us in listOf(AFTER_FLOOR, null)) {
            val plaintext_cache = alias_escrow_cache(received_at_us, account_bound = true)

            verify(exactly = 0) { plaintext_cache.mark_downgraded(any()) }
            verify(exactly = 0) { plaintext_cache.mark_floor_pending(any()) }
            coVerify(exactly = 1) { plaintext_cache.put("msg_alias", "escrowed copy", any(), false, any()) }
        }
    }

    @Test
    fun `the opening queue drops its oldest entry at the cap and returns it`() = runTest {
        val identity_pins = real_pin_store()
        repeat(256) { index ->
            assertEquals(
                emptyList<RatchetIdentityPinStore.AccountUnboundOpening>(),
                identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_$index", FLOOR_AT + index).evicted,
            )
        }

        val evicted = identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_256", FLOOR_AT + 256).evicted

        assertEquals(listOf(RatchetIdentityPinStore.AccountUnboundOpening("msg_0", FLOOR_AT)), evicted)
        assertEquals(
            emptyList<RatchetIdentityPinStore.AccountUnboundOpening>(),
            identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_256", FLOOR_AT + 256).evicted,
        )
    }

    @Test
    fun `the opening queue drops the quietest sender once it tracks too many senders`() = runTest {
        val identity_pins = real_pin_store()
        identity_pins.note_account_unbound_opening("quiet@aster.cx", recipient_email, "msg_quiet", FLOOR_AT)
        repeat(511) { index ->
            identity_pins.note_account_unbound_opening("s$index@aster.cx", recipient_email, "msg_s$index", AFTER_FLOOR + index)
        }

        val displaced = identity_pins.note_account_unbound_opening("new@aster.cx", recipient_email, "msg_new", AFTER_FLOOR).evicted

        assertEquals(listOf(RatchetIdentityPinStore.AccountUnboundOpening("msg_quiet", FLOOR_AT)), displaced)
        identity_pins.record_account_bound_opening("quiet@aster.cx", recipient_email, "tag-q", FLOOR_AT - 1L)
        assertEquals(
            emptyList<RatchetIdentityPinStore.AccountUnboundOpening>(),
            identity_pins.account_unbound_openings_past_floor(),
        )
    }

    @Test
    fun `an opening dropped from the full queue is held and never settles`() = runTest {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        repeat(256) { index ->
            identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_old_$index", FLOOR_AT - 1_000L + index)
        }
        val plaintext_cache = flag_tracking_cache()
        val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow_returning(null))
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "newest")),
        )

        assertEquals("newest", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_newest", AFTER_FLOOR))

        verify(exactly = 1) { plaintext_cache.mark_sender_held("msg_old_0") }
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_old_0", FLOOR_AT - 1_000L)
        verify(exactly = 0) { plaintext_cache.confirm_sender("msg_old_0") }
        assertTrue(plaintext_cache.is_sender_unconfirmed("msg_old_0"))
    }

    @Test
    fun `an evicted opening has its escrow copy rewritten as unconfirmed`() = runTest {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_old", FLOOR_AT - 2_000L, "msg_old:dh:0")
        repeat(255) { index ->
            identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_mid_$index", FLOOR_AT - 1_000L + index)
        }
        val plaintext_cache = flag_tracking_cache()
        coEvery { plaintext_cache.get_bound("msg_old") } returns ("old body" to PlaintextBinding(sender_email, "conv-old"))
        val escrow = escrow_returning(null)
        val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow)
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "newest")),
        )

        assertEquals("newest", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_newest", AFTER_FLOOR))

        verify(exactly = 1) { plaintext_cache.mark_sender_held("msg_old") }
        verify(exactly = 1) {
            escrow.upload_bound_in_background("msg_old:dh:0", "old body", sender_email, "conv-old", true, any(), any())
        }
        verify(exactly = 0) { plaintext_cache.mark_sender_held("msg_newest") }
    }

    @Test
    fun `an opening that falls off the full queue itself is held and escrowed as unconfirmed`() = runTest {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        repeat(256) { index ->
            identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_new_$index", AFTER_FLOOR + 1_000L + index)
        }
        val plaintext_cache = flag_tracking_cache()
        val escrow = escrow_returning(null)
        val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow)
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "late")),
        )

        assertEquals("late", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_late", AFTER_FLOOR))

        verify(exactly = 1) { plaintext_cache.mark_sender_held("msg_late") }
        assertTrue(plaintext_cache.is_sender_held("msg_late"))
        verify(exactly = 1) {
            escrow.upload_bound_in_background(any(), "late", sender_email, any(), true, any(), any())
        }
        assertEquals(
            emptyList<String>(),
            identity_pins.account_unbound_openings_past_floor().map { it.message_id }.filter { it == "msg_late" },
        )
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_late", AFTER_FLOOR)
        verify(exactly = 0) { plaintext_cache.confirm_sender("msg_late") }
    }

    @Test
    fun `a chained legacy opening from a sender with no account-bound history is not queued`() = runTest {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow_returning(null))
        val first = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "first")),
        )
        val second = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "second")).copy(ephemeral_key = null),
        )

        decryptor.try_decrypt(first, listOf(recipient_email), sender_email, "msg_first", AFTER_FLOOR)
        decryptor.try_decrypt(second, listOf(recipient_email), sender_email, "msg_second", AFTER_FLOOR)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)

        assertEquals(
            listOf("msg_first"),
            identity_pins.account_unbound_openings_past_floor().map { it.message_id },
        )
    }

    @Test
    fun `settling a cached message runs the queued opening sweep`() = runTest {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_queued", AFTER_FLOOR)
        identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow_returning(null))
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "cached")),
        )

        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_other")
        decryptor.settle_cached_sender(body, listOf(recipient_email), sender_email, "msg_other")

        verify(exactly = 1) { plaintext_cache.mark_downgraded("msg_queued") }
    }

    @Test
    fun `an opening checked before a floor lands is refused when it is queued past the floor`() = runTest {
        val identity_pins = real_pin_store()
        assertEquals(0L, identity_pins.account_bound_floor_at(sender_email, recipient_email))
        identity_pins.record_account_bound_opening(sender_email, "other@aster.cx", "tag-a", FLOOR_AT)

        val late = identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_late", AFTER_FLOOR)
        val untimed = identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_untimed", null)
        val early = identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_early", FLOOR_AT - 1L)
        val unqueued = identity_pins.note_account_unbound_opening(
            sender_email,
            recipient_email,
            "msg_unqueued",
            AFTER_FLOOR,
            queue = false,
        )

        assertEquals(RatchetIdentityPinStore.UnboundNote(after_floor = true), late)
        assertEquals(RatchetIdentityPinStore.UnboundNote(floor_pending = true), untimed)
        assertEquals(RatchetIdentityPinStore.UnboundNote(), early)
        assertEquals(RatchetIdentityPinStore.UnboundNote(after_floor = true), unqueued)
        assertEquals(
            listOf("msg_early"),
            identity_pins.record_account_bound_opening(sender_email, recipient_email, "tag-b", FLOOR_AT - 10L)
                .map { it.message_id },
        )
    }

    @Test
    fun `a floor recorded between the floor check and the queue marks the opening`() = runTest {
        for ((message_id, received_at_us) in listOf("msg_late" to AFTER_FLOOR, "msg_untimed" to null)) {
            pin_values.clear()
            val fixture = build_fixture()
            val identity_pins = spyk(real_pin_store())
            coEvery {
                identity_pins.note_account_unbound_opening(any(), any(), any(), any(), any(), any())
            } coAnswers {
                identity_pins.record_account_bound_opening(sender_email, "other@aster.cx", "tag-a", FLOOR_AT)
                callOriginal()
            }
            val plaintext_cache = flag_tracking_cache()
            val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow_returning(null))
            val body = envelope_json(
                fixture.sender_identity_raw,
                recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "raced")),
            )

            assertEquals("raced", decryptor.try_decrypt(body, listOf(recipient_email), sender_email, message_id, received_at_us))

            coVerify(exactly = 1) { identity_pins.note_account_unbound_opening(any(), any(), message_id, any(), any(), any()) }
            if (received_at_us == null) {
                verify(exactly = 1) { plaintext_cache.mark_floor_pending(message_id) }
                verify(exactly = 0) { plaintext_cache.mark_downgraded(message_id) }
            } else {
                verify(exactly = 1) { plaintext_cache.mark_downgraded(message_id) }
            }
            assertFalse(identity_pins.account_unbound_openings_past_floor().any { it.message_id == message_id })
        }
    }

    @Test
    fun `a cold start rebuilds the opening index so the caps and floor marking still hold`() = runTest {
        val warm = real_pin_store()
        warm.note_account_unbound_opening("quiet@aster.cx", recipient_email, "msg_quiet", FLOOR_AT)
        repeat(510) { index ->
            warm.note_account_unbound_opening("s$index@aster.cx", recipient_email, "msg_s$index", AFTER_FLOOR + index)
        }
        repeat(256) { index ->
            warm.note_account_unbound_opening(sender_email, recipient_email, "msg_$index", FLOOR_AT + index)
        }

        val cold = real_pin_store()
        val displaced = cold.note_account_unbound_opening("new@aster.cx", recipient_email, "msg_new", AFTER_FLOOR)
        val evicted = cold.note_account_unbound_opening(sender_email, recipient_email, "msg_256", FLOOR_AT + 256)
        val remarked = cold.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT + 100)
            .map { it.message_id }

        assertEquals(listOf(RatchetIdentityPinStore.AccountUnboundOpening("msg_quiet", FLOOR_AT)), displaced.evicted)
        assertEquals(listOf(RatchetIdentityPinStore.AccountUnboundOpening("msg_0", FLOOR_AT)), evicted.evicted)
        assertEquals(156, remarked.size)
        assertTrue(remarked.containsAll(listOf("msg_101", "msg_256")))
        assertFalse(remarked.contains("msg_100"))
        assertEquals(
            remarked.toSet(),
            real_pin_store().account_unbound_openings_past_floor().map { it.message_id }.toSet(),
        )
    }

    @Test
    fun `an opening is held when the opening index cannot be read`() = runTest {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        val plaintext_cache = flag_tracking_cache()
        val decryptor = chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow_returning(null))
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "unindexed")),
        )
        pin_index_unreadable = true

        try {
            assertEquals(
                "unindexed",
                decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_unindexed", AFTER_FLOOR),
            )

            verify(exactly = 1) { plaintext_cache.mark_sender_held("msg_unindexed") }
            assertTrue(plaintext_cache.is_sender_unconfirmed("msg_unindexed"))
            assertTrue(runCatching { identity_pins.account_unbound_openings_past_floor() }.isFailure)
        } finally {
            pin_index_unreadable = false
        }
        assertEquals(
            emptyList<RatchetIdentityPinStore.AccountUnboundOpening>(),
            identity_pins.account_unbound_openings_past_floor(),
        )
    }

    @Test
    fun `recording a floor while the index cannot be read still returns the openings under that address`() = runTest {
        real_pin_store().note_account_unbound_opening(sender_email, recipient_email, "msg_queued", AFTER_FLOOR)
        pin_index_unreadable = true
        try {
            val cold = real_pin_store()

            val remarked = cold.record_account_bound_opening(sender_email, recipient_email, "tag-a", FLOOR_AT)
            val noted = cold.note_account_unbound_opening(sender_email, recipient_email, "msg_next", FLOOR_AT - 1L)
            val unqueued = cold.note_account_unbound_opening(
                sender_email,
                recipient_email,
                "msg_next",
                FLOOR_AT - 1L,
                queue = false,
            )

            assertEquals(listOf("msg_queued"), remarked.map { it.message_id })
            assertEquals(listOf(RatchetIdentityPinStore.AccountUnboundOpening("msg_next", FLOOR_AT - 1L)), noted.evicted)
            assertEquals(RatchetIdentityPinStore.UnboundNote(floor_pending = true), unqueued)
        } finally {
            pin_index_unreadable = false
        }
    }

    private fun first_published_directory(sender_identity: String): RatchetApi =
        directory_publishing(sender_identity).also { api ->
            coEvery { api.fetch_identity_history(any(), any()) } returns listOf(
                RatchetIdentityHistoryEntry(sender_identity, rfc3339(RETIRED_AT), rfc3339(RETIRED_AT + 86_400_000_000L)),
            )
        }

    @Test
    fun `the current key does not confirm mail received before its first publication`() = runTest {
        val grace = SenderKeyRetirement.RETIREMENT_GRACE_US
        assertEquals(true to false, remembered_sender_outcome(RETIRED_AT - grace - 1L) { first_published_directory(it) })
        assertEquals(false to true, remembered_sender_outcome(RETIRED_AT - grace) { first_published_directory(it) })
        assertEquals(false to true, remembered_sender_outcome(RETIRED_AT) { first_published_directory(it) })
    }

    @Test
    fun `the current key stays confirmed when its history is missing or does not list it`() = runTest {
        val unlisted: (String) -> RatchetApi = { identity ->
            directory_publishing(identity).also { api ->
                coEvery { api.fetch_identity_history(any(), any()) } returns listOf(
                    RatchetIdentityHistoryEntry("b3RoZXI=", rfc3339(RETIRED_AT), rfc3339(RETIRED_AT)),
                )
            }
        }
        val offline: (String) -> RatchetApi = { identity ->
            directory_publishing(identity).also { api ->
                coEvery { api.fetch_identity_history(any(), any()) } throws java.io.IOException("offline")
            }
        }
        assertEquals(false to true, remembered_sender_outcome(FLOOR_AT, unlisted))
        assertEquals(false to true, remembered_sender_outcome(FLOOR_AT, offline))
    }

    private fun lookup_decryptor(
        ratchet_api: RatchetApi,
        keys_api: KeysApi,
        identity_pins: RatchetIdentityPinStore = bound_pins(null, binding_verified = true),
    ): RatchetDecryptor = new_decryptor(
        mockk(relaxed = true),
        SessionKeyStore(null),
        ratchet_api,
        mockk(relaxed = true),
        mockk(relaxed = true),
        identity_pins = identity_pins,
        keys_api = keys_api,
    )

    private fun fresh_identity_b64(): String = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

    @Test
    fun `a sender padded with lookup whitespace is held to the saved owner key`() = runTest {
        val identity_b64 = fresh_identity_b64()
        val saved_owner = owner_key()
        val swapped_owner = owner_key()
        val identity_pins = real_pin_store()
        identity_pins.pin_owner_key_if_absent("bob@astermail.org", saved_owner.fingerprint)
        val decryptor = lookup_decryptor(
            sender_publishing(identity_b64, identity_b64, binding_signed_by(swapped_owner, identity_b64)),
            serving_owner_key(swapped_owner),
            identity_pins,
        )

        for (sender in listOf("bob@astermail.org", "\u0085bob@astermail.org", "bob@astermail.org\u2028")) {
            val vouched = call_private_suspend(decryptor, "sender_binding_vouches_for", "conv", sender, identity_b64)
            assertEquals(sender, false, vouched)
        }
        assertEquals(saved_owner.fingerprint, identity_pins.owner_key_pin("\u0085bob@astermail.org"))
    }

    @Test
    fun `a binding from a sender with no lookup username is not vouched for`() = runTest {
        val identity_b64 = fresh_identity_b64()
        val owner = owner_key()
        val ratchet_api = sender_publishing(identity_b64, identity_b64, binding_signed_by(owner, identity_b64))
        val keys_api = serving_owner_key(owner)
        val decryptor = lookup_decryptor(ratchet_api, keys_api)

        val vouched = call_private_suspend(decryptor, "sender_binding_vouches_for", "conv", "+tag@astermail.org", identity_b64)

        assertEquals(false, vouched)
        coVerify(exactly = 0) { keys_api.get_recipient_public_key(any(), any()) }
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), any()) }
        val control = call_private_suspend(decryptor, "sender_binding_vouches_for", "conv", "hello+tag@astermail.org", identity_b64)
        assertEquals(true, control)
    }

    @Test
    fun `the key standing of a sender with no lookup username is unavailable`() = runTest {
        val identity_b64 = fresh_identity_b64()
        val ratchet_api = directory_publishing(identity_b64)
        val decryptor = lookup_decryptor(ratchet_api, mockk(relaxed = true))

        val standing = call_private_suspend(decryptor, "sender_key_standing", "+tag@astermail.org", identity_b64, null)

        assertEquals(SenderKeyStanding.UNAVAILABLE, standing)
        coVerify(exactly = 0) { ratchet_api.fetch_own_ratchet_identity(any(), any()) }
        val control = call_private_suspend(decryptor, "sender_key_standing", "hello+tag@astermail.org", identity_b64, null)
        assertEquals(SenderKeyStanding.CURRENT, control)
    }

    @Test
    fun `no published owner key is read for a sender with no lookup username`() = runTest {
        val keys_api = serving_owner_key(owner_key())
        val decryptor = lookup_decryptor(mockk(relaxed = true), keys_api)

        val fingerprint = call_private_suspend(decryptor, "published_owner_fingerprint", "+tag@astermail.org", false)

        assertNull(fingerprint)
        coVerify(exactly = 0) { keys_api.get_recipient_public_key(any(), any()) }
        val control = call_private_suspend(decryptor, "published_owner_fingerprint", "hello+tag@astermail.org", false)
        assertTrue(control is ByteArray)
    }

    @Test
    fun `key standing checks for many messages from one sender share one directory lookup`() = runTest {
        val identity_b64 = fresh_identity_b64()
        val ratchet_api = directory_publishing(identity_b64)
        val decryptor = lookup_decryptor(ratchet_api, mockk(relaxed = true))

        repeat(25) {
            val standing = call_private_suspend(decryptor, "sender_key_standing", "bob@astermail.org", identity_b64, AFTER_FLOOR)
            assertEquals(SenderKeyStanding.CURRENT, standing)
        }

        coVerify(exactly = 1) { ratchet_api.fetch_own_ratchet_identity(any(), any()) }
        coVerify(exactly = 1) { ratchet_api.fetch_identity_history(any(), any()) }
    }

    @Test
    fun `concurrent key standing checks for one sender share one directory request`() = runTest {
        val identity_b64 = fresh_identity_b64()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } coAnswers {
            gate.await()
            OwnRatchetIdentityLookup.Found(RatchetIdentityResponse(kem_identity_key = identity_b64, signed_prekey = "spk"))
        }
        val decryptor = lookup_decryptor(ratchet_api, mockk(relaxed = true))

        val checks = List(10) {
            async { call_private_suspend(decryptor, "sender_key_standing", "bob@astermail.org", identity_b64, AFTER_FLOOR) }
        }
        runCurrent()
        gate.complete(Unit)

        assertEquals(List(10) { SenderKeyStanding.CURRENT }, checks.awaitAll())
        coVerify(exactly = 1) { ratchet_api.fetch_own_ratchet_identity(any(), any()) }
        coVerify(exactly = 1) { ratchet_api.fetch_identity_history(any(), any()) }
    }

    private suspend fun open_two_texts_at_one_position(binding: RecoveryLaneBinding): OpeningMarks {
        val fixture = build_fixture()
        val (_, live_state, stale_state) = lane_body_with_live_state(fixture)
        val sent = DoubleRatchet.encrypt(fixture.sender_state, "fourth message")
        val resealed = sent.copy(
            ciphertext = RatchetCrypto.aes_gcm_encrypt(
                "fourth message again".toByteArray(Charsets.UTF_8),
                sent.message_key,
                sent.nonce,
                DoubleRatchet.serialize_header_for_ad(sent.header),
            ),
        )
        val marks = OpeningMarks()
        val store = known_sender_store(fixture)
        val vault = MemoryLaneReplayVault()
        val live = lane_decryptor(fixture, live_state, tracking_cache(marks), escrow_returning(null), store, vault)
        val stale = lane_decryptor(fixture, stale_state, tracking_cache(marks), escrow_returning(null), store, vault)
        val first = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, sent))
        val second = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, resealed).copy(recovery = lane_for(fixture, resealed, binding)),
        )

        assertEquals("fourth message", live.try_decrypt(first, listOf(recipient_email), sender_email, "msg_first"))
        assertEquals("fourth message again", stale.try_decrypt(second, listOf(recipient_email), sender_email, "msg_second"))
        assertEquals(false, marks.unauthenticated["msg_first"])
        return marks
    }

    @Test
    fun `a second text at a delivered position reads as a repeat`() = runTest {
        val fixture = build_fixture()
        val (_, live_state, _) = lane_body_with_live_state(fixture)
        val sent = DoubleRatchet.encrypt(fixture.sender_state, "fourth message")
        val resealed = sent.copy(
            ciphertext = RatchetCrypto.aes_gcm_encrypt(
                "fourth message again".toByteArray(Charsets.UTF_8),
                sent.message_key,
                sent.nonce,
                DoubleRatchet.serialize_header_for_ad(sent.header),
            ),
        )
        val marks = OpeningMarks()
        val store = known_sender_store(fixture)
        val first = lane_decryptor(fixture, deep_copy(live_state), tracking_cache(marks), escrow_returning(null), store)
        val second = lane_decryptor(fixture, deep_copy(live_state), tracking_cache(marks), escrow_returning(null), store)
        val first_body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, sent))
        val second_body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, resealed))

        assertEquals("fourth message", first.try_decrypt(first_body, listOf(recipient_email), sender_email, "msg_first"))
        assertEquals("fourth message again", second.try_decrypt(second_body, listOf(recipient_email), sender_email, "msg_second"))

        assertEquals(false, marks.unauthenticated["msg_first"])
        assertEquals(true, marks.unauthenticated["msg_second"])
    }

    @Test
    fun `a signed lane at a delivered position reads as a repeat`() = runTest {
        val marks = open_two_texts_at_one_position(RecoveryLaneBinding.TRANSCRIPT)

        assertEquals(true, marks.unauthenticated["msg_second"])
    }

    @Test
    fun `only a signed lane names a position`() = runTest {
        listOf(RecoveryLaneBinding.TRANSCRIPT, RecoveryLaneBinding.LEGACY).forEach { binding ->
            val fixture = build_fixture()
            val (_, _, stale_state) = lane_body_with_live_state(fixture)
            val sent = DoubleRatchet.encrypt(fixture.sender_state, "fourth message")
            val body = envelope_json(
                fixture.sender_identity_raw,
                recipient_data_for(fixture, sent).copy(recovery = lane_for(fixture, sent, binding)),
            )
            val identity_pins = spyk(known_sender_store(fixture))
            val positions = mutableListOf<String?>()
            val recorded = mutableListOf<Boolean>()
            val key_claims = mutableListOf<Boolean>()
            coEvery {
                identity_pins.judge_delivery(any(), any(), any(), any(), capture(recorded), captureNullable(positions), capture(key_claims))
            } returns DeliveryVerdict.FIRST

            assertEquals(
                "fourth message",
                chain_lane_decryptor(fixture, stale_state, identity_pins)
                    .try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane"),
            )

            val expected = DeliveryLog.position(
                RatchetCrypto.b64_encode(fixture.sender_identity_raw),
                sent.header.dh_public,
                sent.header.message_number,
                RatchetCrypto.b64_encode(sent.nonce),
            )
            assertNotNull(expected)
            assertEquals(listOf(binding == RecoveryLaneBinding.TRANSCRIPT), recorded.distinct())
            assertEquals(listOf(false), key_claims.distinct())
            assertEquals(listOf(expected.takeIf { binding == RecoveryLaneBinding.TRANSCRIPT }), positions.distinct())
        }
    }

    @Test
    fun `an opening in another point form is never trusted under a second message id`() = runTest {
        val fixture = build_fixture()
        val recipient = unbound_opening(fixture, "hello kchaos")
        other_forms_of(recipient).forEachIndexed { index, copy ->
            val marks = OpeningMarks()
            val pins = known_sender_store(fixture)
            val first = chain_decryptor(fixture, stateful_store(), pins, tracking_cache(marks), escrow_returning(null))
            val second = chain_decryptor(fixture, stateful_store(), pins, tracking_cache(marks), escrow_returning(null))
            val body = envelope_json(fixture.sender_identity_raw, recipient)
            val copied = envelope_json(fixture.sender_identity_raw, copy)

            assertEquals("hello kchaos", first.try_decrypt(body, listOf(recipient_email), sender_email, "msg_first"))
            val text = second.try_decrypt(copied, listOf(recipient_email), sender_email, "msg_second")

            assertTrue(
                "copy $index",
                text == RATCHET_UNDECRYPTABLE_SENTINEL || marks.unauthenticated["msg_second"] == true,
            )
        }
    }

    private fun require_minimum_handshake() {
        MinimumHandshakeSwitch.enforced_override = true
        MinimumHandshakeSwitch.since_ms_override = FLOOR_AT / 1_000L
    }

    private fun opening_of_version(version: Int?): Pair<Fixture, String> {
        val fixture = build_fixture(x3dh_version = version ?: X3dh.VERSION_LEGACY)
        val sealed = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        return fixture to envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, sealed).copy(x3dh_v = version),
        )
    }

    private suspend fun open_with_store(
        fixture: Fixture,
        body: String,
        saved: MutableList<RatchetState>,
        received_at_us: Long?,
        pins: RatchetIdentityPinStore = pin_store(),
        escrow: MessageEscrow = escrow_returning(null),
        cache: RatchetPlaintextCache = mockk(relaxed = true),
    ): String = chain_decryptor(fixture, stateful_store(saved), pins, cache, escrow)
        .try_decrypt(body, listOf(recipient_email), sender_email, "msg_minimum", received_at_us)

    @Test
    fun `earlier handshake versions open while the minimum is off`() = runTest {
        for (version in listOf(null, X3dh.VERSION_KEY_BOUND)) {
            val (fixture, body) = opening_of_version(version)
            assertEquals("hello kchaos", open_with_store(fixture, body, mutableListOf(), AFTER_FLOOR))
        }
    }

    @Test
    fun `an opening below the minimum handshake version stays closed and saves nothing`() = runTest {
        require_minimum_handshake()
        for (version in listOf(null, X3dh.VERSION_KEY_BOUND, X3dh.VERSION_ONE_TIME_BOUND)) {
            val fixture = build_fixture()
            val sealed = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
            val body = envelope_json(
                fixture.sender_identity_raw,
                recipient_data_for(fixture, sealed).copy(x3dh_v = version, recovery = lane_for(fixture, sealed)),
            )
            val saved = mutableListOf<RatchetState>()
            val pins = pin_store()
            val cache = mockk<RatchetPlaintextCache>(relaxed = true)

            assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, open_with_store(fixture, body, saved, AFTER_FLOOR, pins, cache = cache))
            assertTrue(saved.isEmpty())
            coVerify(exactly = 0) { pins.claim_bootstrap(any(), any(), any(), any(), any()) }
            coVerify(exactly = 0) { cache.put(any(), any(), any(), any(), any()) }
        }
    }

    @Test
    fun `a closed opening leaves the current session as it was`() = runTest {
        val (first_fixture, first_body) = opening_of_version(X3dh.VERSION_KEY_BOUND)
        val saved = mutableListOf<RatchetState>()
        assertEquals("hello kchaos", open_with_store(first_fixture, first_body, saved, FLOOR_AT - 1_000_000L))
        val before = saved.toList()
        assertTrue(before.isNotEmpty())

        require_minimum_handshake()
        val (fixture, body) = opening_of_version(X3dh.VERSION_KEY_BOUND)
        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, open_with_store(fixture, body, saved, AFTER_FLOOR))
        assertEquals(before, saved)

        val next = DoubleRatchet.encrypt(first_fixture.sender_state, "second message")
        val next_body = envelope_json(
            first_fixture.sender_identity_raw,
            recipient_data_for(first_fixture, next).copy(x3dh_v = X3dh.VERSION_KEY_BOUND),
        )
        assertEquals("second message", open_with_store(first_fixture, next_body, saved, AFTER_FLOOR))
    }

    @Test
    fun `mail received before the minimum or without a received time still opens`() = runTest {
        require_minimum_handshake()
        for (received_at_us in listOf(FLOOR_AT - 1_000_000L, null)) {
            val (fixture, body) = opening_of_version(X3dh.VERSION_KEY_BOUND)
            assertEquals("hello kchaos", open_with_store(fixture, body, mutableListOf(), received_at_us))
        }
    }

    @Test
    fun `a saved copy still opens below the minimum handshake version`() = runTest {
        require_minimum_handshake()
        val (fixture, body) = opening_of_version(X3dh.VERSION_KEY_BOUND)
        val saved = mutableListOf<RatchetState>()
        val result = open_with_store(fixture, body, saved, AFTER_FLOOR, escrow = escrow_returning("saved copy"))
        assertEquals("saved copy", result)
        assertTrue(saved.isEmpty())
    }

    private fun binding_of(owner: OwnerKey): HandshakeV5.Binding = HandshakeV5.Binding(
        initiator_fingerprint = HandshakeV5.fingerprint_bytes(owner.fingerprint)!!,
        responder_fingerprint = HandshakeV5.fingerprint_bytes(own_owner.fingerprint)!!,
    )

    private fun labelled_account_bound(
        fixture: Fixture,
        sealed: DoubleRatchet.EncryptResult,
        owner: OwnerKey,
    ): RatchetRecipientData = recipient_data_for(fixture, sealed).copy(
        x3dh_v = HandshakeV5.VERSION,
        ifp = HandshakeV5.fingerprint_to_hex(HandshakeV5.fingerprint_bytes(owner.fingerprint)!!),
        recovery = lane_for(fixture, sealed),
    )

    private fun without_prekey(keys: ReceiverKeys): ReceiverKeys {
        val replacement = build_fixture().receiver_keys
        return keys.copy(spk_jwk = replacement.spk_jwk, spk_public_b64 = replacement.spk_public_b64)
    }

    private suspend fun open_account_bound(
        fixture: Fixture,
        recipient: RatchetRecipientData,
        owner: OwnerKey,
        received_at_us: Long,
        receiver_keys: ReceiverKeys = fixture.receiver_keys,
        cache: RatchetPlaintextCache = mockk(relaxed = true),
    ): String {
        val pins = pin_store()
        every { pins.owner_key_pin(any()) } returns owner.fingerprint
        val session_key_store = SessionKeyStore(null)
        seed_session_key_store(session_key_store, receiver_keys)
        session_key_store.put_user_email(recipient_email)
        session_key_store.put_identity_key(own_owner.armored_secret)
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.fetch_from_server(any()) } returns null
        val auth_repo = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repo.try_refresh_vault_keys() } returns false
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), sender_email) } returns
            PublicKeyResponse(username = "hello", public_key = owner.armored_public)
        coEvery { keys_api.get_recipient_public_key(any(), recipient_email) } returns
            PublicKeyResponse(username = "me", public_key = own_owner.armored_public)
        return new_decryptor(
            stateful_store(),
            session_key_store,
            directory_publishing(RatchetCrypto.b64_encode(fixture.sender_identity_raw)),
            syncer,
            auth_repo,
            cache,
            identity_pins = pins,
            keys_api = keys_api,
        ).try_decrypt(
            envelope_json(fixture.sender_identity_raw, recipient),
            listOf(recipient_email),
            sender_email,
            "msg_minimum",
            received_at_us,
        )
    }

    private suspend fun open_relabelled(
        received_at_us: Long,
        cache: RatchetPlaintextCache = mockk(relaxed = true),
    ): String {
        val owner = owner_key()
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND)
        val sealed = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        return open_account_bound(fixture, labelled_account_bound(fixture, sealed, owner), owner, received_at_us, cache = cache)
    }

    @Test
    fun `an earlier opening labelled with the minimum version stays closed`() = runTest {
        require_minimum_handshake()
        val cache = mockk<RatchetPlaintextCache>(relaxed = true)
        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, open_relabelled(AFTER_FLOOR, cache))
        coVerify(exactly = 0) { cache.put(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `an earlier opening labelled with the minimum version is unchanged while the minimum is off`() = runTest {
        assertEquals("hello kchaos", open_relabelled(AFTER_FLOOR))
    }

    @Test
    fun `an earlier opening labelled with the minimum version still opens when received before it`() = runTest {
        require_minimum_handshake()
        assertEquals("hello kchaos", open_relabelled(FLOOR_AT - 1_000_000L))
    }

    @Test
    fun `an account-bound opening still opens from its recovery copy`() = runTest {
        require_minimum_handshake()
        val owner = owner_key()
        val fixture = build_fixture(x3dh_version = HandshakeV5.VERSION, account_binding = binding_of(owner))
        val sealed = DoubleRatchet.encrypt(fixture.sender_state, "bound")
        val result = open_account_bound(
            fixture,
            labelled_account_bound(fixture, sealed, owner),
            owner,
            AFTER_FLOOR,
            receiver_keys = without_prekey(fixture.receiver_keys),
        )
        assertEquals("bound", result)
    }

    @Test
    fun `an earlier version received before the minimum still opens from its recovery copy`() = runTest {
        require_minimum_handshake()
        val fixture = build_fixture(x3dh_version = X3dh.VERSION_KEY_BOUND)
        val sealed = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, sealed).copy(
                x3dh_v = X3dh.VERSION_KEY_BOUND,
                recovery = lane_for(fixture, sealed),
            ),
        )
        val lost = SessionKeyStore(null).also { seed_session_key_store(it, without_prekey(fixture.receiver_keys)) }
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(),
            pin_store(),
            mockk(relaxed = true),
            escrow_returning(null),
            session_key_store = lost,
        )
        assertEquals(
            "hello kchaos",
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_minimum", FLOOR_AT - 1_000_000L),
        )
    }

    @Test
    fun `a continuing message without its session still opens from its recovery copy`() = runTest {
        require_minimum_handshake()
        val fixture = build_fixture()
        DoubleRatchet.encrypt(fixture.sender_state, "first message")
        val sealed = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, sealed).copy(ephemeral_key = null, recovery = lane_for(fixture, sealed)),
        )
        assertEquals("second message", open_with_store(fixture, body, mutableListOf(), AFTER_FLOOR))
    }

    private suspend fun assert_altered_message_is_reported() {
        val (fixture, first_body) = opening_of_version(X3dh.VERSION_KEY_BOUND)
        val saved = mutableListOf<RatchetState>()
        assertEquals("hello kchaos", open_with_store(fixture, first_body, saved, FLOOR_AT - 1_000_000L))
        val before = saved.toList()

        val sealed = DoubleRatchet.encrypt(fixture.sender_state, "second message")
        val altered = sealed.ciphertext.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, sealed).copy(
                x3dh_v = X3dh.VERSION_KEY_BOUND,
                ciphertext = RatchetCrypto.b64_encode(altered),
            ),
        )
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(saved),
            pin_store(),
            mockk(relaxed = true),
            escrow_returning(null),
        )

        assertEquals(
            RATCHET_UNDECRYPTABLE_SENTINEL,
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_altered", AFTER_FLOOR),
        )
        assertTrue(decryptor.take_authentication_failure("msg_altered"))
        assertEquals(before, saved)
    }

    @Test
    fun `an altered message in a current session is reported while the minimum applies`() = runTest {
        require_minimum_handshake()
        assert_altered_message_is_reported()
    }

    @Test
    fun `an altered message in a current session is reported while the minimum is off`() = runTest {
        assert_altered_message_is_reported()
    }

    private fun store_with_previous_keys(fixture: Fixture): SessionKeyStore = SessionKeyStore(null).also { store ->
        seed_session_key_store(store, fixture.receiver_keys)
        store.put_ratchet_previous_keys(
            JSONArray().put(
                JSONObject()
                    .put("ratchet_identity_key", fixture.receiver_keys.identity_jwk)
                    .put("ratchet_signed_prekey", fixture.receiver_keys.spk_jwk)
                    .put("ratchet_signed_prekey_public", fixture.receiver_keys.spk_public_b64),
            ).toString(),
        )
    }

    private suspend fun open_under_two_key_sets(
        saved: MutableList<RatchetState>,
        escrow: MessageEscrow,
        second_opening: (String) -> String,
    ): Pair<String?, Int> {
        val fixture = build_fixture()
        val enc0 = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
        val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, enc0))
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(saved),
            real_pin_store(),
            mockk(relaxed = true),
            escrow,
            store_with_previous_keys(fixture),
        )
        var openings = 0
        mockkObject(DoubleRatchet)
        try {
            every { DoubleRatchet.decrypt(any(), any()) } answers {
                val text = callOriginal()
                openings += 1
                if (openings == 2) second_opening(text) else text
            }
            val opened = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_key_sets")
            return opened to openings
        } finally {
            unmockkObject(DoubleRatchet)
        }
    }

    @Test
    fun `a message opens with the second copy when the first private key does not work`() = runTest {
        for (field in listOf("ratchet_identity_key", "ratchet_signed_prekey")) {
            val fixture = build_fixture()
            val unrelated = build_fixture().receiver_keys
            val good = JSONObject()
                .put("ratchet_identity_key", fixture.receiver_keys.identity_jwk)
                .put("ratchet_identity_public", fixture.receiver_keys.identity_public_b64)
                .put("ratchet_signed_prekey", fixture.receiver_keys.spk_jwk)
                .put("ratchet_signed_prekey_public", fixture.receiver_keys.spk_public_b64)
            val other = JSONObject(good.toString())
                .put(field, if (field == "ratchet_identity_key") unrelated.identity_jwk else unrelated.spk_jwk)
            val store = SessionKeyStore(null).also {
                seed_session_key_store(it, unrelated)
                it.put_ratchet_previous_keys(JSONArray().put(other).put(good).toString())
            }
            val sealed = DoubleRatchet.encrypt(fixture.sender_state, "hello kchaos")
            val body = envelope_json(fixture.sender_identity_raw, recipient_data_for(fixture, sealed))
            val decryptor = chain_decryptor(
                fixture,
                stateful_store(mutableListOf()),
                real_pin_store(),
                mockk(relaxed = true),
                escrow_returning(null),
                store,
            )

            assertEquals(
                field,
                "hello kchaos",
                decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_copies_$field"),
            )
        }
    }

    @Test
    fun `a message is handled the same way across two key sets`() = runTest {
        val saved = mutableListOf<RatchetState>()
        val escrow = escrow_returning(null)

        val (text, openings) = open_under_two_key_sets(saved, escrow) { "other text" }

        assertEquals(2, openings)
        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, text)
        assertTrue(saved.isEmpty())
        coVerify(exactly = 0) { escrow.fetch_bound(any(), any(), any()) }
    }

    @Test
    fun `a message that opens to the same text under two key sets is shown`() = runTest {
        val saved = mutableListOf<RatchetState>()

        val (text, openings) = open_under_two_key_sets(saved, escrow_returning(null)) { it }

        assertEquals(2, openings)
        assertEquals("hello kchaos", text)
        assertTrue(saved.isNotEmpty())
    }

    @Test
    fun `a message that opens under only one of two key sets is shown`() = runTest {
        val saved = mutableListOf<RatchetState>()

        val (text, _) = open_under_two_key_sets(saved, escrow_returning(null)) { error("does not open") }

        assertEquals("hello kchaos", text)
        assertTrue(saved.isNotEmpty())
    }

    private suspend fun open_lane_twice(
        plaintext_cache: RatchetPlaintextCache,
        second_key: (String) -> String,
    ): Pair<String?, Int> {
        val fixture = build_fixture()
        val (body, stale_state) = lane_only_body(fixture, RecoveryLaneBinding.TRANSCRIPT)
        val decryptor = lane_decryptor(
            fixture,
            stale_state,
            plaintext_cache,
            escrow_returning(null),
            known_sender_store(fixture),
        )
        var first_key: String? = null
        var openings = 0
        mockkObject(RecoveryLane)
        try {
            every { RecoveryLane.open(any(), any(), any(), any(), any(), any()) } answers {
                val key = callOriginal()
                val earlier = first_key
                if (earlier != null && openings == 1) {
                    openings += 1
                    second_key(earlier)
                } else {
                    if (key != null && earlier == null) {
                        first_key = key
                        openings += 1
                    }
                    key
                }
            }
            val opened = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_lane_keys")
            return opened to openings
        } finally {
            unmockkObject(RecoveryLane)
        }
    }

    @Test
    fun `a recovery lane is handled the same way with two message keys`() = runTest {
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)

        val (text, openings) = open_lane_twice(plaintext_cache) { RatchetCrypto.b64_encode(ByteArray(32) { 7 }) }

        assertEquals(2, openings)
        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, text)
        coVerify(exactly = 0) { plaintext_cache.put("msg_lane_keys", "third message", any(), any(), any()) }
    }

    @Test
    fun `a recovery lane that opens to the same message key twice is shown`() = runTest {
        val (text, openings) = open_lane_twice(mockk(relaxed = true)) { it }

        assertEquals(2, openings)
        assertEquals("third message", text)
    }

    private class SavedCopyRun(val text: String, val saved: Set<String>)

    private suspend fun saved_copies(user_id: String?, switch_to: String?): SavedCopyRun {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_old", FLOOR_AT - 2_000L, "msg_old:dh:0")
        repeat(255) { index ->
            identity_pins.note_account_unbound_opening(sender_email, recipient_email, "msg_mid_$index", FLOOR_AT - 1_000L + index)
        }
        val plaintext_cache = flag_tracking_cache()
        coEvery { plaintext_cache.get_bound("msg_old") } returns ("old body" to PlaintextBinding(sender_email, "conv-old"))
        val session_key_store = SessionKeyStore(null).also { seed_session_key_store(it, fixture.receiver_keys) }
        user_id?.let { session_key_store.put_user_id(it) }
        val decrypted = java.util.concurrent.CountDownLatch(1)
        val both_saved = java.util.concurrent.CountDownLatch(2)
        val saved = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val escrow_store = mockk<RatchetStateStore>(relaxed = true)
        every { escrow_store.write_master_key() } answers {
            decrypted.await(30, java.util.concurrent.TimeUnit.SECONDS)
            ByteArray(32) { 5 }
        }
        val escrow_api = mockk<RatchetApi>(relaxed = true)
        coEvery { escrow_api.upload_plaintext_escrow_durable(any()) } answers {
            val row = firstArg<org.astermail.android.api.ratchet.PlaintextEscrowEntry>().message_id
            listOf("msg_old", "msg_newest").firstOrNull { row.contains(it) }?.let { if (saved.add(it)) both_saved.countDown() }
            org.astermail.android.api.ratchet.EscrowUpload.Stored(true)
        }
        val decryptor = chain_decryptor(
            fixture,
            stateful_store(),
            identity_pins,
            plaintext_cache,
            MessageEscrow(escrow_store, escrow_api),
            session_key_store,
        )
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "newest")),
        )
        val text = decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_newest", AFTER_FLOOR)
        switch_to?.let { session_key_store.put_user_id(it) }
        decrypted.countDown()
        both_saved.await(if (switch_to == null) 30_000L else 1_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
        return SavedCopyRun(text, saved.toSet())
    }

    @Test
    fun `an account switch before the upload runs saves neither the new copy nor the evicted one`() = runTest {
        val run = saved_copies(user_id = "user-a", switch_to = "user-b")

        assertEquals("newest", run.text)
        assertEquals(emptySet<String>(), run.saved)
    }

    @Test
    fun `the same account still saves the new copy and the evicted one`() = runTest {
        val run = saved_copies(user_id = "user-a", switch_to = null)

        assertEquals("newest", run.text)
        assertEquals(setOf("msg_old", "msg_newest"), run.saved)
    }

    @Test
    fun `a session without an account id still saves both copies`() = runTest {
        assertEquals(setOf("msg_old", "msg_newest"), saved_copies(user_id = null, switch_to = null).saved)
    }

    @Test
    fun `an account switch during a decrypt keeps the text out of the local cache`() = runTest {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        val session_key_store = SessionKeyStore(null).also { seed_session_key_store(it, fixture.receiver_keys) }
        session_key_store.put_user_id("user-a")
        val cache_store = mockk<RatchetStateStore>(relaxed = true)
        every { cache_store.state_encryption_key_candidates() } answers { listOf(ByteArray(32) { 3 }) }
        every { cache_store.derive_state_encryption_key() } answers {
            session_key_store.put_user_id("user-b")
            ByteArray(32) { 3 }
        }
        val plaintext_cache = RatchetPlaintextCache(mockk(relaxed = true), cache_store)
        val decryptor =
            chain_decryptor(fixture, stateful_store(), identity_pins, plaintext_cache, escrow_returning(null), session_key_store)
        val body = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "newest")),
        )

        assertEquals(
            RATCHET_UNDECRYPTABLE_SENTINEL,
            decryptor.try_decrypt(body, listOf(recipient_email), sender_email, "msg_newest", AFTER_FLOOR),
        )

        verify(atLeast = 1) { cache_store.derive_state_encryption_key() }
        assertNull(plaintext_cache.get("msg_newest"))
    }

    private fun session_values_of(values: Map<String, String?>, user_id: String): Map<String, String?> =
        values.filterKeys { it.startsWith("account:${user_id.length}:$user_id:") }

    private fun session_prefs(values: MutableMap<String, String?>, on_state_read: () -> Unit): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.remove(any()) } answers {
            values.remove(firstArg<String>())
            editor
        }
        every { editor.commit() } returns true
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers {
            val name = firstArg<String>()
            val stored = values[name] ?: secondArg<String?>()
            if (name.contains("ratchet_state_")) on_state_read()
            stored
        }
        return prefs
    }

    @Test
    fun `an account switch during a decrypt leaves both accounts unchanged and the message opens later`() = runTest {
        val fixture = build_fixture()
        val identity_pins = real_pin_store()
        val session_key_store = SessionKeyStore(null).also { seed_session_key_store(it, fixture.receiver_keys) }
        session_key_store.put_user_id("user-a")
        val values = mutableMapOf<String, String?>()
        var switch_to: String? = null
        every { SecurePrefs.open(any(), any()) } returns session_prefs(values) {
            switch_to?.let { session_key_store.put_user_id(it) }
        }
        val decryptor = chain_decryptor(
            fixture,
            RatchetStateStore(mockk(relaxed = true), session_key_store),
            identity_pins,
            flag_tracking_cache(),
            escrow_returning(null),
            session_key_store,
        )
        val first = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "first")),
        )
        val second = envelope_json(
            fixture.sender_identity_raw,
            recipient_data_for(fixture, DoubleRatchet.encrypt(fixture.sender_state, "second")).copy(ephemeral_key = null),
        )

        assertEquals("first", decryptor.try_decrypt(first, listOf(recipient_email), sender_email, "msg_first"))
        val saved = session_values_of(values, "user-a")
        assertNotNull(saved["account:6:user-a:ratchet_state_${fixture.conversation_id}"])

        switch_to = "user-b"
        val during_switch =
            decryptor.try_decrypt(second, listOf(recipient_email), sender_email, "msg_second")

        assertEquals("user-b", session_key_store.get_user_id())
        assertEquals(emptyMap<String, String?>(), session_values_of(values, "user-b"))
        assertEquals(saved, session_values_of(values, "user-a"))
        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, during_switch)

        switch_to = null
        session_key_store.put_user_id("user-a")

        assertEquals("second", decryptor.try_decrypt(second, listOf(recipient_email), sender_email, "msg_second"))
        assertTrue(saved != session_values_of(values, "user-a"))
    }
}
