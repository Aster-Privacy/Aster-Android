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
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.astermail.android.api.ApiError
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.astermail.android.api.ratchet.PqPrekeyInfo
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.PgpKeyPairResult
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.AddressKeySource
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetEncryptorRecipientLookupTest {

    private val sender_email = "hello@astermail.org"
    private val primary_email = "kchaos@aster.cx"
    private val tagged_email = "kchaos+news@aster.cx"
    private val passphrase = "recipient-lookup-fixture"

    private lateinit var state_store: RatchetStateStore
    private lateinit var session_key_store: SessionKeyStore
    private lateinit var ratchet_api: RatchetApi
    private lateinit var keys_api: KeysApi
    private lateinit var identity_pins: RatchetIdentityPinStore

    private lateinit var recipient_identity_b64: String
    private lateinit var recipient_spk_b64: String
    private lateinit var recipient_pgp: PgpKeyPairResult
    private lateinit var sender_pgp: PgpKeyPairResult
    private val signing_public_key_b64 = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
    private val envelope_json = Json { ignoreUnknownKeys = true }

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
                var padded = value
                val mod = padded.length % 4
                if (mod != 0) padded += "=".repeat(4 - mod)
                java.util.Base64.getUrlDecoder().decode(padded)
            } else {
                java.util.Base64.getDecoder().decode(value)
            }
        }

        val sender_identity_kp = RatchetCrypto.generate_p256_keypair()
        recipient_identity_b64 = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        recipient_spk_b64 = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        recipient_pgp = PgpKeyGenerator.generate("Recipient", primary_email, passphrase.toCharArray())
        sender_pgp = PgpKeyGenerator.generate("Sender", sender_email, passphrase.toCharArray())

        state_store = mockk(relaxed = true)
        session_key_store = mockk(relaxed = true)
        ratchet_api = mockk(relaxed = true)
        keys_api = mockk(relaxed = true)
        identity_pins = mockk(relaxed = true)

        coEvery { state_store.load(any()) } returns null
        every { session_key_store.get_ratchet_identity_public_b64() } returns
            RatchetCrypto.b64_encode(sender_identity_kp.public_raw)
        every { session_key_store.get_ratchet_identity_jwk() } returns to_private_jwk(sender_identity_kp)
        every { session_key_store.get_identity_key() } returns sender_pgp.armored_private_key
        every { session_key_store.get_previous_keys() } returns emptyList()
        every { identity_pins.is_prekey_binding_verified(any()) } returns false
        every { identity_pins.owner_key_pin(any()) } returns null
        every { identity_pins.is_address_rooted(any()) } returns false
        every { identity_pins.highest_advertised_x3dh_version(any(), any()) } returns 0
        every { identity_pins.is_pq_signature_seen(any(), any()) } returns false
        every { identity_pins.evaluate(any(), any(), any()) } returns IdentityPinOutcome.UNCHANGED
        coEvery { identity_pins.pin_owner_key_if_absent(any(), any()) } returns true
        coEvery { identity_pins.accept_bundle_keys(any(), any(), any(), any(), any()) } returns true

        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws ApiError.NotFoundError
        coEvery { keys_api.get_recipient_public_key("kchaos", primary_email) } returns
            PublicKeyResponse("kchaos", recipient_pgp.armored_public_key)
        coEvery { keys_api.get_recipient_public_key("hello", sender_email) } returns
            PublicKeyResponse("hello", sender_pgp.armored_public_key)
        serve(account_bound_bundle())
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

    private fun signed(text: String): String {
        val armored = PrekeyBindingSigner.sign_cleartext(
            armored_secret_key = recipient_pgp.armored_private_key,
            passphrase = passphrase.toCharArray(),
            text = text,
        )
        return java.util.Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8))
    }

    private fun account_bound_bundle(pq: String? = null): PrekeyBundleResponse = PrekeyBundleResponse(
        user_id = "u_1",
        kem_identity_key = recipient_identity_b64,
        signed_prekey = recipient_spk_b64,
        signed_prekey_signature = signed(PrekeyBindingSigner.canonical_binding(recipient_identity_b64, recipient_spk_b64)),
        pq_kem_public_key = pq,
        signing_public_key = signing_public_key_b64,
        x3dh_max_version = HandshakeV5.VERSION,
        account_signature = signed(
            PrekeyBindingSigner.canonical_binding_v3(
                kem_identity_key_b64 = recipient_identity_b64,
                signed_prekey_b64 = recipient_spk_b64,
                pq_identity_key_b64 = pq,
                signing_public_key_b64 = signing_public_key_b64,
                x3dh_max_version = HandshakeV5.VERSION,
            ),
        ),
    )

    private fun legacy_bundle(): PrekeyBundleResponse = PrekeyBundleResponse(
        user_id = "u_1",
        kem_identity_key = recipient_identity_b64,
        signed_prekey = recipient_spk_b64,
        signed_prekey_signature = signed(PrekeyBindingSigner.canonical_binding(recipient_identity_b64, recipient_spk_b64)),
    )

    private fun serve(bundle: PrekeyBundleResponse, username: String = "kchaos", email: String = primary_email) {
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns null
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns null
        coEvery { ratchet_api.fetch_prekey_bundle(username, email) } returns bundle
    }

    private fun new_encryptor(): RatchetEncryptor = RatchetEncryptor(
        state_store,
        session_key_store,
        ratchet_api,
        mockk<RatchetStateSyncer>(relaxed = true),
        ConversationLocks(),
        keys_api,
        identity_pins,
        AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins),
        mockk<RatchetSenderKeyHeal>(relaxed = true),
    ).also { it.require_verified_prekey_bundle = true }

    private suspend fun send(recipient: String, encryptor: RatchetEncryptor = new_encryptor()): Result<String?> = runCatching {
        kotlinx.coroutines.withContext(PostQuantumConsent(mapOf(recipient to recipient_identity_b64))) {
            encryptor.encrypt_envelope(sender_email, listOf(recipient), "hello", allow_non_post_quantum = true)
        }
    }

    private fun recipient_data(sealed: String?, recipient: String): RatchetRecipientData {
        assertNotNull(sealed)
        val envelope = envelope_json.decodeFromString<RatchetEnvelope>(sealed!!)
        assertEquals(setOf(recipient), envelope.recipients.keys)
        return envelope.recipients.getValue(recipient)
    }

    private fun downgraded_to(remembered: Int) {
        every { identity_pins.is_address_rooted(any()) } returns true
        every { identity_pins.pinned_fingerprint(any()) } returns "pinned"
        every { identity_pins.fingerprint_of(any()) } returns "pinned"
        every { identity_pins.highest_advertised_x3dh_version(any(), any()) } returns remembered
    }

    @Test
    fun `lookup address strips the tag and matches the canonical key lookup form`() {
        assertEquals("kchaos@aster.cx", recipient_lookup_address("Kchaos+News@Aster.cx"))
        assertEquals("x@d.org", recipient_lookup_address("x+y+z@d.org"))
        assertEquals("kchaos@a+b.cx", recipient_lookup_address("kchaos@a+b.cx"))
        assertEquals("no-at+sign", recipient_lookup_address("no-at+sign"))
        assertEquals("amy@astermail.org", recipient_lookup_address("Amy+News@Astermail.ORG"))
        assertEquals("amy@astermail.org", recipient_lookup_address("  amy+news@astermail.org 	"))
        assertEquals("amy@astermail.org", recipient_lookup_address(" Amy@Astermail.org "))
        assertEquals("amy@astermail.org", recipient_lookup_address("Amy@Astermail.org"))
        assertEquals("kchaos@aster.cx", recipient_lookup_address("Kchaos@Aster.cx"))
        assertEquals("\"a@b\"@aster.cx", recipient_lookup_address("\"a@b\"+tag@aster.cx"))
        assertEquals("x@y@aster.cx", recipient_lookup_address("x@y+tag@aster.cx"))
        assertEquals("+tag@aster.cx", recipient_lookup_address("+tag@aster.cx"))
        assertEquals(recipient_lookup_address("Amy+News@Astermail.org"), recipient_lookup_address("amy@astermail.org"))
    }

    @Test
    fun `lookup username skips an address without a local part`() {
        assertEquals("amy", recipient_lookup_username(recipient_lookup_address("Amy+News@Astermail.org")))
        assertEquals("", recipient_lookup_username(recipient_lookup_address("+tag@aster.cx")))
        assertEquals("", recipient_lookup_username(recipient_lookup_address("@aster.cx")))
    }

    @Test
    fun `downgraded bundle is refused only once version five was remembered`() {
        assertFalse(downgraded_bundle_refused(0))
        assertFalse(downgraded_bundle_refused(X3dh.VERSION_ONE_TIME_BOUND))
        assertTrue(downgraded_bundle_refused(HandshakeV5.VERSION))
        assertTrue(downgraded_bundle_refused(HandshakeV5.VERSION + 1))
    }

    @Test
    fun `tagged recipient resolves to the primary keys and sends version five`() = runTest {
        serve(account_bound_bundle(RatchetCrypto.b64_encode(RatchetCrypto.ml_kem_768_generate_keypair().public_key)))
        val data = recipient_data(send(tagged_email).getOrThrow(), tagged_email)

        assertEquals(HandshakeV5.VERSION, data.x3dh_v)
        assertNotNull(data.ifp)
        coVerify(exactly = 0) { keys_api.get_recipient_public_key("kchaos+news", any()) }
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), tagged_email) }
        coVerify(exactly = 0) { ratchet_api.fetch_address_prekey_bundle(any(), tagged_email) }
        coVerify { ratchet_api.fetch_address_prekey_bundle("kchaos", primary_email) }
        coVerify { ratchet_api.fetch_prekey_bundle("kchaos", primary_email) }
        coVerify { keys_api.get_recipient_public_key("kchaos", primary_email) }
        val tagged_conversation = X3dh.derive_conversation_id(sender_email, tagged_email)
        coVerify {
            identity_pins.record_advertised_x3dh_version(tagged_email, tagged_conversation, HandshakeV5.VERSION)
        }
        coVerify(exactly = 0) { identity_pins.record_advertised_x3dh_version(primary_email, any(), any()) }
    }

    @Test
    fun `tagged and primary recipients take the same lookup path`() = runTest {
        val primary = recipient_data(send(primary_email).getOrThrow(), primary_email)
        val tagged = recipient_data(send(tagged_email).getOrThrow(), tagged_email)

        assertEquals(primary.x3dh_v, tagged.x3dh_v)
        assertEquals(primary.ifp, tagged.ifp)
        coVerify(exactly = 2) { ratchet_api.fetch_address_prekey_bundle("kchaos", primary_email) }
        coVerify(exactly = 2) { ratchet_api.fetch_prekey_bundle("kchaos", primary_email) }
    }

    @Test
    fun `tagged recipient coverage checks the primary bundle`() = runTest {
        new_encryptor().check_post_quantum_coverage(sender_email, listOf(tagged_email))

        coVerify { ratchet_api.fetch_prekey_bundle("kchaos", primary_email) }
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), tagged_email) }
        coVerify(exactly = 0) { ratchet_api.fetch_address_prekey_bundle(any(), tagged_email) }
    }

    @Test
    fun `mixed case lookups use the canonical address`() = runTest {
        val mixed = "Kchaos@Aster.cx"
        serve(account_bound_bundle())

        val data = recipient_data(send(mixed).getOrThrow(), mixed.lowercase())

        assertEquals(HandshakeV5.VERSION, data.x3dh_v)
        coVerify { ratchet_api.fetch_address_prekey_bundle("kchaos", primary_email) }
        coVerify { ratchet_api.fetch_prekey_bundle("kchaos", primary_email) }
        coVerify { keys_api.get_recipient_public_key("kchaos", primary_email) }
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), mixed) }
        coVerify(exactly = 0) { keys_api.get_recipient_public_key(any(), mixed) }
    }

    @Test
    fun `a held key change asks for review when the directory cannot be reached`() = runTest {
        every { identity_pins.has_held_send_change(any()) } returns true
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } throws java.io.IOException("offline")
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } throws java.io.IOException("offline")

        assertTrue(send(primary_email).exceptionOrNull() is RecipientKeyUntrustedException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `a held key change asks for review when the directory has no entry`() = runTest {
        every { identity_pins.has_held_send_change(any()) } returns true
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns null
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns null

        assertTrue(send(primary_email).exceptionOrNull() is RecipientKeyUntrustedException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `downgraded alias bundle is refused once version five was sent`() = runTest {
        downgraded_to(HandshakeV5.VERSION)

        val thrown = send(primary_email).exceptionOrNull()

        assertTrue(thrown is RecipientKeyUntrustedException)
        assertFalse(thrown is UnverifiedPrekeyBundleException)
        coVerify(exactly = 0) { identity_pins.flag_identity_change(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { identity_pins.record_advertised_x3dh_version(any(), any(), any()) }
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `downgraded tagged bundle is refused once version five was sent`() = runTest {
        downgraded_to(HandshakeV5.VERSION)

        assertTrue(send(tagged_email).exceptionOrNull() is RecipientKeyUntrustedException)
    }

    @Test
    fun `downgraded alias bundle cannot go below a remembered version four`() = runTest {
        downgraded_to(X3dh.VERSION_ONE_TIME_BOUND)

        assertTrue(send(primary_email).exceptionOrNull() is HandshakeFloorRefusedException)
        coVerify(exactly = 0) { state_store.save(any()) }
    }

    @Test
    fun `plain recipient with account trust sends version five`() = runTest {
        val data = recipient_data(send(primary_email).getOrThrow(), primary_email)

        assertEquals(HandshakeV5.VERSION, data.x3dh_v)
        assertNotNull(data.ifp)
    }

    @Test
    fun `legacy bundle without a version five offer is unchanged`() = runTest {
        serve(legacy_bundle())

        val data = recipient_data(send(primary_email).getOrThrow(), primary_email)

        assertTrue((data.x3dh_v ?: 0) < HandshakeV5.VERSION)
        assertNull(data.ifp)
    }

    @Test
    fun `a recipient without a local part fails without querying a tag as the username`() = runTest {
        val thrown = send("+news@aster.cx").exceptionOrNull()

        assertTrue(thrown is RatchetEncryptionException)
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle("+news", any()) }
        coVerify(exactly = 0) { ratchet_api.fetch_address_prekey_bundle("+news", any()) }
        coVerify(exactly = 0) { keys_api.get_recipient_public_key("+news", any()) }
    }

    @Test
    fun `coverage reports a recipient without a local part as missing without querying the tag`() = runTest {
        val coverage = new_encryptor().check_post_quantum_coverage(sender_email, listOf("+news@aster.cx"))

        assertEquals(listOf("+news@aster.cx"), coverage.missing)
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle("+news", any()) }
        coVerify(exactly = 0) { ratchet_api.fetch_address_prekey_bundle("+news", any()) }
    }

    private fun address_source(): AddressKeySource {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        return AddressKeySource(
            identity_jwk = to_private_jwk(identity),
            identity_public = RatchetCrypto.b64_encode(identity.public_raw),
            signed_prekey_jwk = to_private_jwk(spk),
            signed_prekey_public = RatchetCrypto.b64_encode(spk.public_raw),
        )
    }

    @Test
    fun `a tagged custom domain recipient reads its owner pin under the address the sender pinned`() = runTest {
        AddressIdentity.clear_cache()
        val custom = "x@custom.example"
        val tagged_custom = "x+news@custom.example"
        val entry = checkNotNull(AddressIdentity.sign_entry(address_source(), emptyList(), custom))
        serve(account_bound_bundle(), username = "x", email = custom)
        coEvery { ratchet_api.fetch_address_prekey_bundle("x", custom) } returns PrekeyBundleResponse(
            user_id = "u_1",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            pq_kem_public_key = entry.pq_kem_public_key,
            address_scoped = true,
        )
        every { identity_pins.pinned_fingerprint(any()) } returns null
        every { identity_pins.owner_key_pin(any()) } answers {
            if (firstArg<String>() == tagged_custom) "pinned-owner" else null
        }

        new_encryptor().check_post_quantum_coverage(sender_email, listOf(tagged_custom))

        verify { identity_pins.owner_key_pin(tagged_custom) }
        verify(exactly = 0) { identity_pins.owner_key_pin(custom) }
        coVerify { ratchet_api.fetch_prekey_bundle("x", custom) }
        AddressIdentity.clear_cache()
    }

    @Test
    fun `recipient without any bundle is unchanged`() = runTest {
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns null

        val thrown = send("someone@example.com").exceptionOrNull()

        assertTrue(thrown is RatchetEncryptionException)
        assertFalse(thrown is RecipientKeyUntrustedException)
        coVerify { ratchet_api.fetch_prekey_bundle("someone", "someone@example.com") }
    }

    private fun one_time_pq_bundle(): PrekeyBundleResponse {
        val pq_identity = RatchetCrypto.b64_encode(RatchetCrypto.ml_kem_768_generate_keypair().public_key)
        val one_time = RatchetCrypto.b64_encode(RatchetCrypto.ml_kem_768_generate_keypair().public_key)
        val signing_key = checkNotNull(
            HandshakeV5.derive_bundle_signing_key(to_private_jwk(RatchetCrypto.generate_p256_keypair())),
        )
        return account_bound_bundle(pq_identity).copy(
            signed_prekey_signature = signed(
                PrekeyBindingSigner.canonical_binding_v2(recipient_identity_b64, recipient_spk_b64, pq_identity),
            ),
            signing_public_key = signing_key.identity_public,
            account_signature = signed(
                PrekeyBindingSigner.canonical_binding_v3(
                    kem_identity_key_b64 = recipient_identity_b64,
                    signed_prekey_b64 = recipient_spk_b64,
                    pq_identity_key_b64 = pq_identity,
                    signing_public_key_b64 = signing_key.identity_public,
                    x3dh_max_version = HandshakeV5.VERSION,
                ),
            ),
            pq_prekey = PqPrekeyInfo(
                key_id = 7,
                public_key = one_time,
                signature = HandshakeV5.sign_one_time_prekey(signing_key, HandshakeV5.KIND_PQ, 7, one_time),
            ),
        )
    }

    private suspend fun open_one_time_pq_session(): Pair<RatchetRecipientData, RatchetState> {
        val saved = mutableListOf<RatchetState>()
        coEvery { state_store.save(capture(saved)) } returns Unit
        serve(one_time_pq_bundle())
        val first = recipient_data(send(primary_email).getOrThrow(), primary_email)
        assertEquals(HandshakeV5.VERSION, first.x3dh_v)
        assertEquals(7, first.pq_key_id)
        val conversation_id = X3dh.derive_conversation_id(sender_email, primary_email)
        return first to saved.last { it.conversation_id == conversation_id }
    }

    @Test
    fun `a session opened with a signed one-time post-quantum key is reused by the next send`() = runTest {
        val (first, session) = open_one_time_pq_session()
        coEvery { state_store.load(session.conversation_id) } returns session

        val second = recipient_data(send(primary_email).getOrThrow(), primary_email)

        assertEquals(first.ephemeral_key, second.ephemeral_key)
        assertEquals(first.header.message_number + 1, second.header.message_number)
    }

    @Test
    fun `a one-time post-quantum session saved without a signed record is replaced`() = runTest {
        val (first, session) = open_one_time_pq_session()
        session.bootstrap = session.bootstrap!!.copy(recipient_pq_signed = null)
        coEvery { state_store.load(session.conversation_id) } returns session

        val second = recipient_data(send(primary_email).getOrThrow(), primary_email)

        assertNotEquals(first.ephemeral_key, second.ephemeral_key)
    }
    private suspend fun open_session(encryptor: RatchetEncryptor = new_encryptor()): RatchetRecipientData {
        val saved = mutableListOf<RatchetState>()
        coEvery { state_store.save(capture(saved)) } returns Unit
        val first = recipient_data(send(primary_email, encryptor).getOrThrow(), primary_email)
        val conversation_id = X3dh.derive_conversation_id(sender_email, primary_email)
        val session = saved.last { it.conversation_id == conversation_id }
        coEvery { state_store.load(conversation_id) } returns session
        return first
    }

    private fun owner_fingerprint(owner: PgpKeyPairResult): String =
        checkNotNull(PrekeyBindingVerifier.owner_fingerprint(owner.armored_public_key))

    private fun other_owner(): PgpKeyPairResult =
        PgpKeyGenerator.generate("Recipient", primary_email, passphrase.toCharArray())

    private fun serve_owner(owner: PgpKeyPairResult) {
        coEvery { keys_api.get_recipient_public_key("kchaos", primary_email) } returns
            PublicKeyResponse("kchaos", owner.armored_public_key)
    }

    @Test
    fun `a session is reused when no owner key is saved`() = runTest {
        val first = open_session()

        val second = recipient_data(send(primary_email).getOrThrow(), primary_email)

        assertEquals(first.ephemeral_key, second.ephemeral_key)
    }

    @Test
    fun `a session is reused when the saved owner key is still served`() = runTest {
        val first = open_session()
        every { identity_pins.owner_key_pin(any()) } returns owner_fingerprint(recipient_pgp)

        val second = recipient_data(send(primary_email).getOrThrow(), primary_email)

        assertEquals(first.ephemeral_key, second.ephemeral_key)
        coVerify(exactly = 0) { identity_pins.flag_owner_key_change(any(), any(), any()) }
    }

    @Test
    fun `a session is not reused when the served owner key differs from the saved one`() = runTest {
        open_session()
        every { identity_pins.owner_key_pin(any()) } returns owner_fingerprint(recipient_pgp)
        val changed = other_owner()
        serve_owner(changed)

        val thrown = send(primary_email).exceptionOrNull()

        assertTrue(thrown is RecipientKeyUntrustedException)
        coVerify { identity_pins.flag_owner_key_change(primary_email, owner_fingerprint(changed), any()) }
    }

    @Test
    fun `a session is not reused when the saved owner keys conflict`() = runTest {
        open_session()
        every { identity_pins.owner_key_pin(any()) } returns
            "${owner_fingerprint(recipient_pgp)}|${owner_fingerprint(other_owner())}"

        val thrown = send(primary_email).exceptionOrNull()

        assertTrue(thrown is RecipientKeyUntrustedException)
        coVerify { identity_pins.flag_owner_key_change(primary_email, owner_fingerprint(recipient_pgp), any()) }
    }

    @Test
    fun `a session is not reused when the saved owner key cannot be read`() = runTest {
        open_session()
        every { identity_pins.owner_key_pin(any()) } throws IllegalStateException("saved contact key unavailable")

        assertTrue(send(primary_email).exceptionOrNull() is RecipientLookupUnavailableException)
    }

    @Test
    fun `an unreadable owner key stops a session send while the key directory is offline`() = runTest {
        open_session()
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } throws ApiError.ServerError(503)
        every { identity_pins.owner_key_pin(any()) } throws IllegalStateException("saved contact key unavailable")

        assertTrue(send(primary_email).exceptionOrNull() is RecipientLookupUnavailableException)
    }

    @Test
    fun `a session is reused after the new owner key was accepted during the same run`() = runTest {
        val encryptor = new_encryptor()
        val first = open_session(encryptor)
        val accepted = other_owner()
        serve_owner(accepted)
        every { identity_pins.owner_key_pin(any()) } returns owner_fingerprint(accepted)

        val second = recipient_data(send(primary_email, encryptor).getOrThrow(), primary_email)

        assertEquals(first.ephemeral_key, second.ephemeral_key)
    }
}
