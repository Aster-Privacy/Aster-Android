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
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.astermail.android.api.network.TransientFailureSignal
import org.astermail.android.api.ratchet.AddressBundleUpload
import org.astermail.android.api.ratchet.EcOneTimePrekeyInfo
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.PqPrekeyInfo
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetIdentityResponse
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.AddressKeySource
import org.astermail.android.crypto.ratchet.RatchetCrypto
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
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChangedIdentitySessionTest {

    private val me = "reader@astermail.org"
    private val replier = "replier@astermail.org"
    private val onetime_key_id = 77
    private val local_states = mutableMapOf<String, RatchetState>()
    private val server_states = mutableMapOf<String, RatchetState>()
    private val archived_states = mutableMapOf<String, List<RatchetState>>()
    private val opening_keys = mutableMapOf<String, String?>()
    private val pin_values = mutableMapOf<String, Any?>()
    private val pq_secrets = mutableMapOf<Int, ByteArray>()
    private val ec_secrets = mutableMapOf<Int, ByteArray>()
    private val second_key_id = 78
    private val sender_states = mutableMapOf<String, RatchetState>()
    private val sender_pin_values = mutableMapOf<String, Any?>()
    private var address_entry_served = false
    private var use_records_unreadable = false
    private lateinit var pins: RatchetIdentityPinStore
    private lateinit var sender_keys: SessionKeyStore
    private lateinit var keys_api: KeysApi
    private lateinit var sender_pins: RatchetIdentityPinStore
    private lateinit var sender_source: AddressKeySource
    private lateinit var owner_fingerprint: String
    private lateinit var bundle: PrekeyBundleResponse

    private lateinit var session_key_store: SessionKeyStore
    private lateinit var ratchet_api: RatchetApi
    private lateinit var encryptor: RatchetEncryptor
    private lateinit var decryptor: RatchetDecryptor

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
            val s = firstArg<String>()
            if (secondArg<Int>() and Base64.URL_SAFE != 0) {
                var padded = s
                val mod = padded.length % 4
                if (mod != 0) padded += "=".repeat(4 - mod)
                java.util.Base64.getUrlDecoder().decode(padded)
            } else {
                java.util.Base64.getDecoder().decode(s)
            }
        }
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns fake_prefs()
        build()
    }

    @After
    fun teardown() {
        AddressIdentity.clear_cache()
        unmockkObject(SecurePrefs)
        unmockkStatic(Base64::class)
    }

    private fun build() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        session_key_store = spyk(SessionKeyStore(null))
        every { session_key_store.get_pq_secret(any()) } answers { pq_secrets[firstArg()]?.copyOf() }
        every { session_key_store.put_pq_secret(any(), any()) } answers {
            pq_secrets[firstArg()] = secondArg<ByteArray>().copyOf()
        }
        every { session_key_store.remove_pq_secret(any()) } answers { pq_secrets.remove(firstArg<Int>()) }
        every { session_key_store.ec_one_time_storage_available() } returns true
        every { session_key_store.get_ec_one_time_secret(any()) } answers { ec_secrets[firstArg()]?.copyOf() }
        every { session_key_store.put_ec_one_time_secret(any(), any()) } answers {
            ec_secrets[firstArg()] = secondArg<ByteArray>().copyOf()
            true
        }
        every { session_key_store.remove_ec_one_time_secret(any()) } answers { ec_secrets.remove(firstArg<Int>()) }
        session_key_store.put_ratchet_keys(
            to_private_jwk(identity),
            RatchetCrypto.b64_encode(identity.public_raw),
            to_private_jwk(spk),
            RatchetCrypto.b64_encode(spk.public_raw),
        )
        val pq_identity = RatchetCrypto.ml_kem_768_generate_keypair()
        session_key_store.put_ratchet_pq_identity(
            RatchetCrypto.b64_encode(pq_identity.secret_key),
            RatchetCrypto.b64_encode(pq_identity.public_key),
        )
        val onetime = RatchetCrypto.ml_kem_768_generate_keypair()
        pq_secrets[onetime_key_id] = onetime.secret_key.copyOf()

        val ik_b64 = RatchetCrypto.b64_encode(identity.public_raw)
        val spk_b64 = RatchetCrypto.b64_encode(spk.public_raw)
        val pgp = generate_pgp_key()
        owner_fingerprint = checkNotNull(
            PrekeyBindingVerifier.owner_fingerprint(armor { pgp.publicKey.encode(it) }),
        )
        val signature = java.util.Base64.getEncoder().encodeToString(
            PrekeyBindingSigner.sign_cleartext(
                armored_secret_key = armor { pgp.encode(it) },
                passphrase = pgp_passphrase.toCharArray(),
                text = PrekeyBindingSigner.canonical_binding(ik_b64, spk_b64),
            ).toByteArray(Charsets.UTF_8),
        )
        keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "reader", public_key = armor { pgp.publicKey.encode(it) })
        bundle = PrekeyBundleResponse(
            user_id = "u_reader",
            kem_identity_key = ik_b64,
            signed_prekey = spk_b64,
            signed_prekey_signature = signature,
            pq_prekey = PqPrekeyInfo(onetime_key_id, RatchetCrypto.b64_encode(onetime.public_key)),
            pq_kem_public_key = RatchetCrypto.b64_encode(pq_identity.public_key),
            x3dh_max_version = null,
        )
        ratchet_api = mockk(relaxed = true)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } answers {
            if (names_replier(firstArg(), secondArg())) replier_account() else bundle
        }
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } answers {
            when {
                !names_replier(firstArg(), secondArg()) -> bundle
                address_entry_served -> replier_entry()
                else -> replier_account()
            }
        }
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Unsupported
        coEvery { ratchet_api.fetch_pq_secret(any()) } returns null

        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } answers { local_states[firstArg()]?.let { copy(it) } }
        coEvery { state_store.save(any()) } coAnswers {
            val s = firstArg<RatchetState>()
            local_states[s.conversation_id] = copy(s)
        }
        coEvery { state_store.load_archived(any()) } answers {
            archived_states[firstArg()].orEmpty().map { copy(it) }
        }
        coEvery { state_store.archive(any(), any()) } answers { archive_session(firstArg()) }
        coEvery { state_store.forget_archived(any()) } answers {
            val s = firstArg<RatchetState>()
            archived_states[s.conversation_id] = other_archived_sessions(s)
        }
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.sync(any(), any()) } answers {
            server_states[firstArg()] = copy(secondArg())
            true
        }
        coEvery { syncer.fetch_from_server(any()) } answers { server_states[firstArg()]?.let { copy(it) } }

        pins = RatchetIdentityPinStore(mockk(relaxed = true), session_key_store)
        val locks = ConversationLocks()
        val address_directory = AddressIdentityDirectory(session_key_store, ratchet_api, pins)

        val sender_identity = RatchetCrypto.generate_p256_keypair()
        val sender_spk = RatchetCrypto.generate_p256_keypair()
        sender_source = AddressKeySource(
            identity_jwk = to_private_jwk(sender_identity),
            identity_public = RatchetCrypto.b64_encode(sender_identity.public_raw),
            signed_prekey_jwk = to_private_jwk(sender_spk),
            signed_prekey_public = RatchetCrypto.b64_encode(sender_spk.public_raw),
        )
        sender_keys = SessionKeyStore(null)
        sender_keys.put_ratchet_keys(
            to_private_jwk(sender_identity),
            RatchetCrypto.b64_encode(sender_identity.public_raw),
            to_private_jwk(sender_spk),
            RatchetCrypto.b64_encode(sender_spk.public_raw),
        )
        val sender_context = mockk<android.content.Context>(relaxed = true)
        every { SecurePrefs.open(sender_context, any()) } returns fake_prefs(sender_pin_values)
        sender_pins = RatchetIdentityPinStore(sender_context, sender_keys)
        val sender_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { sender_store.load(any()) } answers { sender_states[firstArg()]?.let { copy(it) } }
        coEvery { sender_store.save(any()) } answers {
            val s = firstArg<RatchetState>()
            sender_states[s.conversation_id] = copy(s)
        }
        val sender_syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { sender_syncer.sync(any(), any()) } returns true
        coEvery { sender_syncer.fetch_from_server(any()) } returns null
        encryptor = RatchetEncryptor(
            sender_store,
            sender_keys,
            ratchet_api,
            sender_syncer,
            ConversationLocks(),
            keys_api,
            sender_pins,
            AddressIdentityDirectory(sender_keys, ratchet_api, sender_pins),
            mockk<RatchetSenderKeyHeal>(relaxed = true),
        )
        val escrow = mockk<MessageEscrow>(relaxed = true)
        coEvery { escrow.fetch(any()) } returns null
        coEvery { escrow.fetch_bound(any(), any(), any()) } returns null
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        coEvery { plaintext_cache.record_opening_key(any(), any(), any()) } answers {
            opening_keys[firstArg()] = thirdArg<String?>()
        }
        decryptor = RatchetDecryptor(
            state_store,
            session_key_store,
            ratchet_api,
            syncer,
            locks,
            dagger.Lazy { mockk<AuthRepository>(relaxed = true) },
            pins,
            plaintext_cache,
            escrow,
            address_directory,
            keys_api,
            MemoryLaneReplayVault(),
        )
    }

    private fun other_archived_sessions(state: RatchetState): List<RatchetState> =
        archived_states[state.conversation_id].orEmpty().filterNot { RatchetStateMerge.same_session(it, state) }

    private fun archive_session(state: RatchetState) {
        archived_states[state.conversation_id] = listOf(copy(state)) + other_archived_sessions(state)
    }

    private fun sealed_for_me(envelope: String): JSONObject =
        JSONObject(envelope).getJSONObject("recipients").getJSONObject(me)

    private suspend fun open(envelope: String, id: String): String =
        decryptor.try_decrypt(envelope, listOf(me), replier, id)

    private val pgp_passphrase = "one-time-reply-fixture"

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
            "Fixture <reader@astermail.org>",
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

    private fun copy(state: RatchetState): RatchetState = state.copy(
        dh_keypair = state.dh_keypair.copy(),
        skipped_message_keys = state.skipped_message_keys.toMutableList(),
    )

    private fun to_private_jwk(kp: RatchetCrypto.EcKeyPair): String {
        val d = RatchetCrypto.private_to_raw_d(kp.private_key)
        val x = kp.public_raw.copyOfRange(1, 33)
        val y = kp.public_raw.copyOfRange(33, 65)
        return "{\"kty\":\"EC\",\"crv\":\"P-256\",\"x\":\"${RatchetCrypto.b64url_encode(x)}\",\"y\":\"${RatchetCrypto.b64url_encode(y)}\",\"d\":\"${RatchetCrypto.b64url_encode(d)}\"}"
    }

    private fun fake_prefs(values: MutableMap<String, Any?> = pin_values): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.putBoolean(any(), any()) } answers { values[firstArg()] = secondArg<Boolean>(); editor }
        every { editor.putInt(any(), any()) } answers { values[firstArg()] = secondArg<Int>(); editor }
        every { editor.putLong(any(), any()) } answers { values[firstArg()] = secondArg<Long>(); editor }
        every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
        every { editor.clear() } answers { values.clear(); editor }
        every { editor.commit() } returns true
        every { editor.apply() } returns Unit
        val prefs = mockk<SharedPreferences>()
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers {
            if (use_records_unreadable && firstArg<String>().contains("used_")) throw SecurityException("unreadable")
            values[firstArg()] as? String ?: secondArg<String?>()
        }
        every { prefs.getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg<Boolean>() }
        every { prefs.getInt(any(), any()) } answers { values[firstArg()] as? Int ?: secondArg<Int>() }
        every { prefs.getLong(any(), any()) } answers { values[firstArg()] as? Long ?: secondArg<Long>() }
        every { prefs.contains(any()) } answers { values.containsKey(firstArg<String>()) }
        every { prefs.all } answers { values.toMap() }
        return prefs
    }

    private fun replier_account() = PrekeyBundleResponse(
        user_id = "u_replier",
        kem_identity_key = sender_source.identity_public,
        signed_prekey = sender_source.signed_prekey_public,
        signed_prekey_signature = "",
    )

    private fun replier_entry(): PrekeyBundleResponse {
        val entry = checkNotNull(AddressIdentity.sign_entry(sender_source, emptyList(), replier))
        return PrekeyBundleResponse(
            user_id = "u_replier",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            pq_kem_public_key = entry.pq_kem_public_key,
            address_scoped = true,
        )
    }

    private fun names_replier(username: String, email: String): Boolean =
        listOf(username, email).any { it.startsWith("replier") }

    private suspend fun send(body: String, with_recovery: Boolean): String {
        val envelope = JSONObject(
            encryptor.encrypt_confirmed(replier, listOf(me), body, allow_non_post_quantum = true)!!,
        )
        if (!with_recovery) envelope.getJSONObject("recipients").getJSONObject(me).remove("recovery")
        return envelope.toString()
    }

    private fun move_sender_to_address_identity(): String {
        val derived = checkNotNull(AddressIdentity.derive_sender_identity(sender_source.identity_jwk, replier))
        sender_keys.put_ratchet_keys(
            derived.identity_jwk,
            derived.identity_public,
            sender_source.signed_prekey_jwk,
            sender_source.signed_prekey_public,
        )
        address_entry_served = true
        val next = RatchetCrypto.ml_kem_768_generate_keypair()
        pq_secrets[second_key_id] = next.secret_key.copyOf()
        bundle = bundle.copy(pq_prekey = PqPrekeyInfo(second_key_id, RatchetCrypto.b64_encode(next.public_key)))
        return derived.identity_public
    }

    private suspend fun assert_changed_identity_stays_readable() {
        val conversation_id = X3dh.derive_conversation_id(me, replier)
        assertEquals("m0", open(send("m0", with_recovery = true), "id-0"))
        pins.pin_if_absent(conversation_id, replier, sender_source.identity_public)
        assertEquals(pins.fingerprint_of(sender_source.identity_public), pins.pinned_fingerprint(conversation_id))
        assertTrue(pins.pin_owner_key_if_absent(replier, owner_fingerprint))

        val moved = move_sender_to_address_identity()
        val first = send("m1", with_recovery = true)
        val second = send("m2", with_recovery = true)
        val first_entry = sealed_for_me(first)
        val second_entry = sealed_for_me(second)
        assertEquals(moved, JSONObject(first).getString("sender_identity_key"))
        assertEquals(second_key_id, first_entry.getInt("pq_key_id"))
        assertEquals(first_entry.getString("ephemeral_key"), second_entry.getString("ephemeral_key"))
        assertEquals(0, first_entry.getJSONObject("header").getInt("message_number"))
        assertEquals(1, second_entry.getJSONObject("header").getInt("message_number"))

        assertEquals("m1", open(first, "id-1"))
        assertEquals("m2", open(second, "id-2"))
    }

    private suspend fun assert_send_waits_for_key_review() {
        val before = sender_states.values.single().send_message_number
        val outcome = runCatching { send("held", with_recovery = false) }
        assertTrue(outcome.exceptionOrNull() is RecipientKeyUntrustedException)
        assertEquals(before, sender_states.values.single().send_message_number)
    }

    private fun other_identity(): String =
        RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

    @Test
    fun `a marked owner key holds the stored session until it is reviewed`() = runTest {
        send("m0", with_recovery = false)
        val saved = checkNotNull(sender_pins.owner_key_pin(me))
        sender_pins.flag_owner_key_change(me, "0".repeat(saved.length), 1L)

        assert_send_waits_for_key_review()
        assert_send_waits_for_key_review()

        sender_pins.acknowledge_sender(me)
        send("m1", with_recovery = false)
        assertEquals(saved, sender_pins.owner_key_pin(me))
        assertTrue(sender_pins.unacknowledged_changes.value.isEmpty())
    }

    @Test
    fun `reviewing a reverted identity mark keeps the saved identity usable`() = runTest {
        send("m0", with_recovery = false)
        val conversation_id = X3dh.derive_conversation_id(replier, me)
        val saved = checkNotNull(sender_pins.pinned_fingerprint(conversation_id))
        sender_pins.flag_identity_change(conversation_id, me, other_identity(), 1L)

        assert_send_waits_for_key_review()

        assertTrue(sender_pins.acknowledge_sender(me).isEmpty())
        send("m1", with_recovery = false)
        send("m2", with_recovery = false)
        assertEquals(saved, sender_pins.pinned_fingerprint(conversation_id))
    }

    @Test
    fun `a later received notice does not release a held send`() = runTest {
        send("m0", with_recovery = false)
        val conversation_id = X3dh.derive_conversation_id(replier, me)
        sender_pins.flag_identity_change(conversation_id, me, other_identity(), 1L)
        sender_pins.flag_sender_rotation(conversation_id, me, other_identity(), 2L)

        assert_send_waits_for_key_review()
    }

    @Test
    fun `a received notice alone does not hold the send`() = runTest {
        send("m0", with_recovery = false)
        val conversation_id = X3dh.derive_conversation_id(replier, me)
        sender_pins.flag_sender_rotation(conversation_id, me, other_identity(), 1L)
        assertEquals(1, sender_pins.unacknowledged_changes.value.size)

        send("m1", with_recovery = false)
    }

    @Test
    fun `messages after a changed identity open with a recovery copy`() = runTest {
        assert_changed_identity_stays_readable()
    }

    private suspend fun open_first_message_after_move(): Pair<String, String> {
        val conversation_id = X3dh.derive_conversation_id(me, replier)
        assertEquals("m0", open(send("m0", with_recovery = false), "id-0"))
        pins.pin_if_absent(conversation_id, replier, sender_source.identity_public)
        assertTrue(pins.pin_owner_key_if_absent(replier, owner_fingerprint))
        val moved = move_sender_to_address_identity()
        val first = send("m1", with_recovery = true)
        assertEquals("m1", open(first, "id-1"))
        return moved to first
    }

    private fun move_sender_to_unrelated_identity(): String {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        sender_source = AddressKeySource(
            identity_jwk = to_private_jwk(identity),
            identity_public = RatchetCrypto.b64_encode(identity.public_raw),
            signed_prekey_jwk = to_private_jwk(spk),
            signed_prekey_public = RatchetCrypto.b64_encode(spk.public_raw),
        )
        return move_sender_to_address_identity()
    }

    @Test
    fun `an honest first move warns once and keeps the earlier key as the pin`() = runTest {
        val conversation_id = X3dh.derive_conversation_id(me, replier)
        val original = checkNotNull(pins.fingerprint_of(sender_source.identity_public))
        val (moved, _) = open_first_message_after_move()
        assertEquals("m2", open(send("m2", with_recovery = true), "id-2"))

        val change = pins.unacknowledged_changes.value.single()
        assertEquals(replier, change.sender_email)
        assertEquals(original, change.previous_fingerprint)
        assertEquals(pins.fingerprint_of(moved), change.current_fingerprint)
        assertEquals(original, pins.pinned_fingerprint(conversation_id))
        assertFalse(pins.remembered_sender_fingerprints(replier).contains(pins.fingerprint_of(moved)))
    }

    @Test
    fun `a self signed entry under an unrelated key stays a warning and never becomes a known key`() = runTest {
        val conversation_id = X3dh.derive_conversation_id(me, replier)
        val original = checkNotNull(pins.fingerprint_of(sender_source.identity_public))
        assertEquals("m0", open(send("m0", with_recovery = false), "id-0"))
        pins.pin_if_absent(conversation_id, replier, sender_source.identity_public)
        assertTrue(pins.pin_owner_key_if_absent(replier, owner_fingerprint))

        val served = move_sender_to_unrelated_identity()
        open(send("m1", with_recovery = false), "id-1")
        open(send("m2", with_recovery = false), "id-2")

        assertEquals(pins.fingerprint_of(served), pins.unacknowledged_changes.value.single().current_fingerprint)
        assertEquals(original, pins.pinned_fingerprint(conversation_id))
        assertFalse(pins.remembered_sender_fingerprints(replier).contains(pins.fingerprint_of(served)))
        assertEquals(
            SenderIdentityContinuity.CHANGED,
            pins.sender_continuity(conversation_id, replier, served),
        )
    }

    @Test
    fun `a key seen only as a change cannot vouch for the next key`() = runTest {
        val conversation_id = X3dh.derive_conversation_id(me, replier)
        val original = checkNotNull(pins.fingerprint_of(sender_source.identity_public))
        val (first_move, _) = open_first_message_after_move()

        val second_move = move_sender_to_unrelated_identity()
        open(send("m3", with_recovery = false), "id-3")

        assertEquals(original, pins.pinned_fingerprint(conversation_id))
        assertEquals(listOf(original), pins.remembered_sender_fingerprints(replier))
        assertEquals(
            SenderIdentityContinuity.CHANGED,
            pins.sender_continuity(conversation_id, replier, first_move),
        )
        assertEquals(
            SenderIdentityContinuity.CHANGED,
            pins.sender_continuity(conversation_id, replier, second_move),
        )
    }

    @Test
    fun `accepting a change clears the warning and the next messages raise none`() = runTest {
        val conversation_id = X3dh.derive_conversation_id(me, replier)
        val (moved, first) = open_first_message_after_move()
        assertEquals("m2", open(send("m2", with_recovery = true), "id-2"))
        assertEquals(1, pins.unacknowledged_changes.value.size)

        pins.acknowledge_sender(replier)
        assertTrue(pins.unacknowledged_changes.value.isEmpty())
        assertEquals(pins.fingerprint_of(moved), pins.pinned_fingerprint(conversation_id))

        assertEquals("m3", open(send("m3", with_recovery = true), "id-3"))
        assertEquals("m1", open(first, "id-1"))
        assertTrue(pins.unacknowledged_changes.value.isEmpty())
        assertEquals(
            SenderIdentityContinuity.KNOWN,
            pins.sender_continuity(conversation_id, replier, moved),
        )
    }

    private fun forget_session() {
        local_states.clear()
        server_states.clear()
        pq_secrets.clear()
    }

    @Test
    fun `the recovery copy alone opens a message from an unchanged sender`() = runTest {
        assertEquals("m0", open(send("m0", with_recovery = true), "id-0"))
        val next = send("m1", with_recovery = true)
        assertTrue(sealed_for_me(next).has("recovery"))
        forget_session()
        assertEquals("m1", open(next, "id-1"))
    }

    @Test
    fun `the recovery copy alone opens messages from a changed sender`() = runTest {
        assertEquals("m0", open(send("m0", with_recovery = true), "id-0"))
        assertTrue(pins.pin_owner_key_if_absent(replier, owner_fingerprint))
        move_sender_to_address_identity()
        val first = send("m1", with_recovery = true)
        val second = send("m2", with_recovery = true)
        forget_session()
        assertEquals("m1", open(first, "id-1"))
        assertEquals("m2", open(second, "id-2"))
    }

    @Test
    fun `an opening waits with its one-time pq key while the use record cannot be read`() = runTest {
        val first = send("m0", with_recovery = false)
        assertEquals(onetime_key_id, sealed_for_me(first).getInt("pq_key_id"))

        use_records_unreadable = true
        val pq_failure_epoch = TransientFailureSignal.epoch()
        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, open(first, "id-0"))
        assertNotEquals(pq_failure_epoch, TransientFailureSignal.epoch())
        assertNotNull(pq_secrets[onetime_key_id])

        use_records_unreadable = false
        assertEquals("m0", open(first, "id-0"))
        assertNull(pq_secrets[onetime_key_id])
    }

    @Test
    fun `an opening waits with its one-time ec key while the use record cannot be read`() = runTest {
        val ec_key_id = 91
        val ec_pair = RatchetCrypto.generate_p256_keypair()
        ec_secrets[ec_key_id] = RatchetCrypto.private_to_raw_d(ec_pair.private_key)
        bundle = bundle.copy(
            x3dh_max_version = X3dh.VERSION_ONE_TIME_BOUND,
            pq_prekey = null,
            ec_one_time_prekey = EcOneTimePrekeyInfo(ec_key_id, RatchetCrypto.b64_encode(ec_pair.public_raw)),
        )
        val first = send("m0", with_recovery = false)
        assertEquals(ec_key_id, sealed_for_me(first).getInt("opk_id"))

        use_records_unreadable = true
        val ec_failure_epoch = TransientFailureSignal.epoch()
        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, open(first, "id-0"))
        assertNotEquals(ec_failure_epoch, TransientFailureSignal.epoch())
        assertNotNull(ec_secrets[ec_key_id])

        use_records_unreadable = false
        assertEquals("m0", open(first, "id-0"))
        assertNull(ec_secrets[ec_key_id])
    }

    @Test
    fun `an unreadable use record stops asking for a retry after three refusals`() = runTest {
        val first = send("m0", with_recovery = false)
        use_records_unreadable = true
        repeat(3) {
            val retry_epoch = TransientFailureSignal.epoch()
            assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, open(first, "id-0"))
            assertNotEquals(retry_epoch, TransientFailureSignal.epoch())
        }
        val settled_epoch = TransientFailureSignal.epoch()
        assertEquals(RATCHET_UNDECRYPTABLE_SENTINEL, open(first, "id-0"))
        assertEquals(settled_epoch, TransientFailureSignal.epoch())
        assertNotNull(pq_secrets[onetime_key_id])

        use_records_unreadable = false
        assertEquals("m0", open(first, "id-0"))
        assertNull(pq_secrets[onetime_key_id])
    }

    @Test
    fun `a recovery copy opens a message while the use record cannot be read and the key is kept`() = runTest {
        val first = send("m0", with_recovery = true)
        use_records_unreadable = true
        assertEquals("m0", open(first, "id-0"))
        assertNotNull(pq_secrets[onetime_key_id])
    }

    private fun publish_sender_identity(identity: String) {
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } returns
            OwnRatchetIdentityLookup.Found(RatchetIdentityResponse(kem_identity_key = identity, signed_prekey = "spk"))
    }

    private fun recorded_key(identity: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private suspend fun open_around_a_delayed_message(conversation_id: String): String {
        val first = send("m0", with_recovery = false)
        val delayed = send("m1", with_recovery = false)
        val third = send("m2", with_recovery = false)
        assertEquals("m0", open(first, "id-0"))
        assertEquals("m2", open(third, "id-2"))
        pins.pin_if_absent(conversation_id, replier, sender_source.identity_public)
        return delayed
    }

    private suspend fun open_first_message_of_moved_sender(conversation_id: String): String {
        val moved = move_sender_to_address_identity()
        publish_sender_identity(moved)
        assertEquals("m3", open(send("m3", with_recovery = false), "id-3"))
        assertEquals(moved, local_states.getValue(conversation_id).remote_identity_key)
        return moved
    }

    @Test
    fun `a delayed message of a replaced session opens under its own sender`() = runTest {
        val conversation_id = X3dh.derive_conversation_id(me, replier)
        val original = sender_source.identity_public
        val delayed = open_around_a_delayed_message(conversation_id)
        val moved = open_first_message_of_moved_sender(conversation_id)
        assertTrue(local_states.getValue(conversation_id).skipped_message_keys.isEmpty())

        assertEquals("m1", open(delayed, "id-1"))

        assertEquals(recorded_key(moved), opening_keys["id-3"])
        assertEquals(recorded_key(original), opening_keys["id-1"])
        assertEquals(moved, local_states.getValue(conversation_id).remote_identity_key)
        assertEquals(original, archived_states.getValue(conversation_id).single().remote_identity_key)
        assertEquals("m4", open(send("m4", with_recovery = false), "id-4"))
        assertEquals(recorded_key(moved), opening_keys["id-4"])
    }

    @Test
    fun `delayed messages keep their own sender after a merge keeps the server session`() = runTest {
        val conversation_id = X3dh.derive_conversation_id(me, replier)
        val original = sender_source.identity_public
        val delayed = open_around_a_delayed_message(conversation_id)
        val earlier = copy(local_states.getValue(conversation_id))
        val moved = open_first_message_of_moved_sender(conversation_id)
        val later = copy(local_states.getValue(conversation_id))
        val server = earlier.copy(epoch = later.epoch + 1, created_at = later.created_at + 1)

        val merged = RatchetStateMerge.merge(later, server)
        archived_states.clear()
        archive_session(checkNotNull(RatchetStateMerge.session_left_by_merge(later, server)))
        local_states[conversation_id] = copy(merged)
        server_states[conversation_id] = copy(merged)

        assertEquals(original, merged.remote_identity_key)
        assertEquals("m1", open(delayed, "id-1"))
        assertEquals(recorded_key(original), opening_keys["id-1"])
        assertEquals("m4", open(send("m4", with_recovery = false), "id-4"))
        assertEquals(recorded_key(moved), opening_keys["id-4"])
    }

    @Test
    fun `the first message of a replaced session does not start it again`() = runTest {
        val conversation_id = X3dh.derive_conversation_id(me, replier)
        val original = sender_source.identity_public
        val first_secret = checkNotNull(pq_secrets[onetime_key_id]).copyOf()
        val first = send("m0", with_recovery = false)
        assertEquals("m0", open(first, "id-0"))
        assertEquals("m1", open(send("m1", with_recovery = false), "id-1"))
        pins.pin_if_absent(conversation_id, replier, original)
        val moved = open_first_message_of_moved_sender(conversation_id)

        publish_sender_identity(original)
        pq_secrets[onetime_key_id] = first_secret
        val received_records = listOf("boot_", "bootseen_", "pqused_", "ecused_", "deliverylog")
        pin_values.keys.removeAll { key -> received_records.any { key.contains(it) } }

        assertEquals("m0", open(first, "id-0-again"))
        assertEquals(moved, local_states.getValue(conversation_id).remote_identity_key)
    }

    private fun encryptor_with_own_store(values: MutableMap<String, Any?>, on_write: () -> Unit): RatchetEncryptor {
        val prefs = fake_prefs(values)
        val editor = prefs.edit()
        every { prefs.edit() } answers {
            on_write()
            editor
        }
        val context = mockk<android.content.Context>(relaxed = true)
        every { SecurePrefs.open(context, any()) } returns prefs
        val syncer = mockk<RatchetStateSyncer>(relaxed = true)
        coEvery { syncer.sync(any(), any()) } returns true
        coEvery { syncer.fetch_from_server(any()) } returns null
        return RatchetEncryptor(
            RatchetStateStore(context, sender_keys),
            sender_keys,
            ratchet_api,
            syncer,
            ConversationLocks(),
            keys_api,
            sender_pins,
            AddressIdentityDirectory(sender_keys, ratchet_api, sender_pins),
            mockk<RatchetSenderKeyHeal>(relaxed = true),
        )
    }

    private fun accounts_with_a_session(values: Map<String, Any?>): Set<String> =
        values.keys.filter { it.contains("ratchet_state_") }.map { it.split(':')[2] }.toSet()

    @Test
    fun `an account switch during a send keeps the session with the sending account and can be retried`() = runTest {
        val values = mutableMapOf<String, Any?>()
        sender_keys.put_user_id("user-a")
        var switch_to: String? = "user-b"
        val own_encryptor = encryptor_with_own_store(values) { switch_to?.let { sender_keys.put_user_id(it) } }

        val refused = try {
            own_encryptor.encrypt_confirmed(replier, listOf(me), "during", allow_non_post_quantum = true)
            false
        } catch (_: QueuedSendOwnerChangedException) {
            true
        }

        assertTrue(refused)
        assertEquals("user-b", sender_keys.get_user_id())
        assertEquals(setOf("user-a"), accounts_with_a_session(values))

        switch_to = null
        sender_keys.put_user_id("user-a")

        assertNotNull(own_encryptor.encrypt_confirmed(replier, listOf(me), "again", allow_non_post_quantum = true))
        assertEquals(setOf("user-a"), accounts_with_a_session(values))
    }

    @Test
    fun `a send without an account switch saves the session`() = runTest {
        val values = mutableMapOf<String, Any?>()
        sender_keys.put_user_id("user-a")
        val own_encryptor = encryptor_with_own_store(values) {}

        assertNotNull(own_encryptor.encrypt_confirmed(replier, listOf(me), "hello", allow_non_post_quantum = true))

        assertEquals(setOf("user-a"), accounts_with_a_session(values))
    }
}
