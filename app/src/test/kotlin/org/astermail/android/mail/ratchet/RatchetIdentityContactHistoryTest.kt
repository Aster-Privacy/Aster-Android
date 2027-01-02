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
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.AddressKeySource
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.mail.safety.SafetyNumberHold
import org.astermail.android.mail.safety.SafetyNumberRecord
import org.astermail.android.mail.safety.SafetyNumberRepository
import org.astermail.android.mail.safety.SafetyNumberState
import org.astermail.android.settings.own_addresses_to_remember
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

class RatchetIdentityContactHistoryTest {

    private val values = mutableMapOf<String, Any?>()
    private val write_log = mutableListOf<Pair<String, Set<String>>>()
    private var failing_commits = false
    private var failing_reads = false
    private var unreadable_key_suffix: String? = null
    private val first_conversation = "conv-first"
    private val second_conversation = "conv-second"
    private val peer_alias = "peer.side@aster.cx"
    private val own_address = "owner@astermail.org"

    private lateinit var ratchet_api: RatchetApi
    private lateinit var session_key_store: SessionKeyStore
    private lateinit var store: RatchetIdentityPinStore
    private lateinit var decryptor: RatchetDecryptor
    private lateinit var owner_keys: AddressOwnerKeys
    private val owner_passphrase = "owner-sibling-fixture"
    private val owner_pair by lazy {
        PgpKeyGenerator.generate("Peer", peer_alias, owner_passphrase.toCharArray())
    }

    private fun new_editor(): SharedPreferences.Editor {
        val staged = mutableListOf<(MutableMap<String, Any?>) -> Unit>()
        val touched = mutableSetOf<String>()
        val editor = mockk<SharedPreferences.Editor>()
        fun stage(key: String, op: (MutableMap<String, Any?>) -> Unit): SharedPreferences.Editor {
            touched += key
            staged += op
            return editor
        }
        every { editor.putString(any(), any()) } answers {
            val key = firstArg<String>()
            val value = secondArg<String?>()
            stage(key) { it[key] = value }
        }
        every { editor.putBoolean(any(), any()) } answers {
            val key = firstArg<String>()
            val value = secondArg<Boolean>()
            stage(key) { it[key] = value }
        }
        every { editor.putInt(any(), any()) } answers {
            val key = firstArg<String>()
            val value = secondArg<Int>()
            stage(key) { it[key] = value }
        }
        every { editor.putLong(any(), any()) } answers {
            val key = firstArg<String>()
            val value = secondArg<Long>()
            stage(key) { it[key] = value }
        }
        every { editor.remove(any()) } answers {
            val key = firstArg<String>()
            stage(key) { it.remove(key) }
        }
        every { editor.clear() } answers { staged += { it.clear() }; editor }
        every { editor.commit() } answers {
            write_log += "commit" to touched.toSet()
            if (failing_commits) {
                false
            } else {
                staged.forEach { it(values) }
                true
            }
        }
        every { editor.apply() } answers {
            write_log += "apply" to touched.toSet()
            staged.forEach { it(values) }
        }
        return editor
    }

    private fun fake_prefs(): SharedPreferences {
        val prefs = mockk<SharedPreferences>()
        every { prefs.edit() } answers { new_editor() }
        every { prefs.getString(any(), any()) } answers {
            val key = firstArg<String>()
            if (unreadable_key_suffix?.let { key.endsWith(it) } == true) {
                throw IllegalStateException("storage unavailable")
            }
            values[key] as? String ?: secondArg<String?>()
        }
        every { prefs.getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg<Boolean>() }
        every { prefs.getInt(any(), any()) } answers { values[firstArg()] as? Int ?: secondArg<Int>() }
        every { prefs.getLong(any(), any()) } answers { values[firstArg()] as? Long ?: secondArg<Long>() }
        every { prefs.contains(any()) } answers { values.containsKey(firstArg<String>()) }
        every { prefs.all } answers {
            if (failing_reads) throw IllegalStateException("storage unavailable")
            values.toMap()
        }
        return prefs
    }

    private fun to_private_jwk(kp: RatchetCrypto.EcKeyPair): String {
        val d = RatchetCrypto.private_to_raw_d(kp.private_key)
        val x = kp.public_raw.copyOfRange(1, 33)
        val y = kp.public_raw.copyOfRange(33, 65)
        return "{\"kty\":\"EC\",\"crv\":\"P-256\",\"x\":\"${RatchetCrypto.b64url_encode(x)}\",\"y\":\"${RatchetCrypto.b64url_encode(y)}\",\"d\":\"${RatchetCrypto.b64url_encode(d)}\"}"
    }

    private fun new_source(): AddressKeySource {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        return AddressKeySource(
            identity_jwk = to_private_jwk(identity),
            identity_public = RatchetCrypto.b64_encode(identity.public_raw),
            signed_prekey_jwk = to_private_jwk(spk),
            signed_prekey_public = RatchetCrypto.b64_encode(spk.public_raw),
        )
    }

    private fun alias_key(source: AddressKeySource): String =
        checkNotNull(AddressIdentity.derive_sender_identity(source.identity_jwk, peer_alias)).identity_public

    private fun fp(key: String): String = checkNotNull(store.fingerprint_of(key))

    private fun entry_for(source: AddressKeySource, endorsers: List<AddressKeySource>): PrekeyBundleResponse {
        val entry = checkNotNull(AddressIdentity.sign_entry(source, endorsers.map { it.identity_jwk }, peer_alias))
        return PrekeyBundleResponse(
            user_id = "u_peer",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            pq_kem_public_key = entry.pq_kem_public_key,
            address_scoped = true,
        )
    }

    private fun serve(entry: PrekeyBundleResponse) {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns entry
    }

    private fun serve_account(source: AddressKeySource) {
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns PrekeyBundleResponse(
            user_id = "u_peer",
            kem_identity_key = source.identity_public,
            signed_prekey = source.signed_prekey_public,
            signed_prekey_signature = "",
            address_scoped = null,
        )
    }

    private suspend fun call_private(name: String, types: List<Class<*>>, args: List<Any?>): Any? {
        val method = RatchetDecryptor::class.java.getDeclaredMethod(
            name,
            *(types + Continuation::class.java).toTypedArray(),
        )
        method.isAccessible = true
        return suspendCoroutineUninterceptedOrReturn<Any?> { cont ->
            method.invoke(decryptor, *(args + cont).toTypedArray())
        }
    }

    private suspend fun rotation_accepted(conversation_id: String, key: String): Boolean =
        call_private(
            "is_endorsed_address_rotation",
            listOf(String::class.java, String::class.java, String::class.java, Boolean::class.javaPrimitiveType!!),
            listOf(conversation_id, peer_alias, key, true),
        ) as Boolean

    private suspend fun inbound_continuity(conversation_id: String, key: String): SenderIdentityContinuity =
        call_private(
            "sender_continuity",
            listOf(
                String::class.java,
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType!!,
                String::class.java,
                Boolean::class.javaPrimitiveType!!,
            ),
            listOf(conversation_id, peer_alias, key, false, own_address, true),
        ) as SenderIdentityContinuity

    private suspend fun bootstrap_replaces_session(
        conversation_id: String,
        established: String?,
        key: String,
        continuity: SenderIdentityContinuity,
    ): Boolean =
        call_private(
            "bootstrap_may_replace_session",
            listOf(
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                SenderIdentityContinuity::class.java,
                Boolean::class.javaPrimitiveType!!,
            ),
            listOf(conversation_id, peer_alias, established, key, continuity, false),
        ) as Boolean

    private suspend fun rotate_in_first_conversation(first: AddressKeySource, second: AddressKeySource) {
        store.pin_if_absent(first_conversation, peer_alias, alias_key(first))
        val rotation = entry_for(second, listOf(first))
        serve(rotation)
        assertTrue(rotation_accepted(first_conversation, rotation.kem_identity_key))
        assertEquals(fp(alias_key(second)), store.pinned_fingerprint(first_conversation))
    }

    private fun serve_owner_key() {
        coEvery { owner_keys.account_public_key(any(), any()) } returns owner_pair.armored_public_key
    }

    private suspend fun trust_owner() {
        serve_owner_key()
        val owner_fp = checkNotNull(PrekeyBindingVerifier.owner_fingerprint(owner_pair.armored_public_key))
        assertTrue(store.pin_owner_key_if_absent(peer_alias, owner_fp))
    }

    private fun owner_signature_for(entry: PrekeyBundleResponse, form: String): String {
        val text = AddressIdentity.owner_binding_text(
            form,
            entry.kem_identity_key,
            entry.signed_prekey,
            entry.pq_kem_public_key,
        )
        val armored = PrekeyBindingSigner.sign_cleartext(
            owner_pair.armored_private_key,
            owner_passphrase.toCharArray(),
            text,
        )
        return java.util.Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8))
    }

    private fun address_entry(source: AddressKeySource, address: String): PrekeyBundleResponse {
        val entry = checkNotNull(AddressIdentity.sign_entry(source, emptyList(), address))
        return PrekeyBundleResponse(
            user_id = "u_peer",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            pq_kem_public_key = entry.pq_kem_public_key,
            address_scoped = true,
        )
    }

    private fun sibling_entry(account: AddressKeySource, address: String): PrekeyBundleResponse {
        val entry = address_entry(account, address)
        return entry.copy(owner_signature = owner_signature_for(entry, address))
    }

    private fun serve_at(address: String, entry: PrekeyBundleResponse) {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), address) } returns entry
    }

    private fun owner_fingerprint(): String =
        checkNotNull(PrekeyBindingVerifier.owner_fingerprint(owner_pair.armored_public_key))

    private fun safety_numbers(): SafetyNumberRepository {
        val keys_api = mockk<KeysApi>()
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "peer.side", public_key = owner_pair.armored_public_key, internal = true)
        return SafetyNumberRepository(store, keys_api, mockk(relaxed = true), session_key_store, ratchet_api)
    }

    private val own_conversation by lazy { X3dh.derive_conversation_id(own_address, peer_alias) }

    private fun load_own_addresses(vararg aliases: String) {
        store.remember_own_addresses("ALIAS", aliases.toList())
        store.remember_own_addresses("DOMAIN_ADDRESS", emptyList())
        store.remember_own_addresses("GHOST", emptyList())
    }

    private suspend fun verify(list_loaded: Boolean = true): SafetyNumberRepository {
        if (list_loaded) load_own_addresses()
        trust_owner()
        assertTrue(
            store.save_safety_number_record(peer_alias, SafetyNumberRecord("OWN", owner_fingerprint(), 1L)),
        )
        return safety_numbers()
    }

    private suspend fun verified_contact(): SafetyNumberRepository {
        val first = sibling_entry(new_source(), peer_alias)
        store.pin_if_absent(own_conversation, peer_alias, first.kem_identity_key)
        val numbers = verify()
        serve_at(peer_alias, first)
        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
        return numbers
    }

    private suspend fun accept_on_send(entry: PrekeyBundleResponse) {
        val method = RatchetEncryptor::class.java.getDeclaredMethod(
            "verify_identity_pin",
            String::class.java,
            String::class.java,
            PrekeyBundleResponse::class.java,
            Boolean::class.javaPrimitiveType,
            Continuation::class.java,
        )
        method.isAccessible = true
        val encryptor = send_encryptor()
        val rejected = runCatching {
            suspendCoroutineUninterceptedOrReturn<Any?> { cont ->
                method.invoke(encryptor, own_conversation, peer_alias, entry, false, cont)
            }
        }
        assertTrue(rejected.isFailure)
        assertTrue(store.acknowledge_sender(peer_alias).isNotEmpty())
        assertEquals(fp(entry.kem_identity_key), store.pinned_fingerprint(own_conversation))
    }

    private suspend fun accept_on_receive(entry: PrekeyBundleResponse) {
        call_private(
            "record_identity_pin",
            listOf(String::class.java, String::class.java, String::class.java),
            listOf(own_conversation, peer_alias, entry.kem_identity_key),
        )
        assertTrue(store.acknowledge_sender(peer_alias).isNotEmpty())
        assertEquals(fp(entry.kem_identity_key), store.pinned_fingerprint(own_conversation))
    }

    private suspend fun confirm(numbers: SafetyNumberRepository): SafetyNumberState? {
        return numbers.check_state(peer_alias)
    }

    private fun serve_unsigned(entry: PrekeyBundleResponse) {
        serve_at(peer_alias, entry)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns entry
    }

    private fun go_offline() {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } throws java.io.IOException("offline")
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } throws java.io.IOException("offline")
    }

    private suspend fun verified_primary(account: PrekeyBundleResponse): SafetyNumberRepository {
        store.pin_if_absent(own_conversation, peer_alias, account.kem_identity_key)
        val numbers = verify()
        serve_primary(account)
        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
        return numbers
    }

    private fun serve_primary(account: PrekeyBundleResponse) {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns account
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns account
    }

    @Test
    fun `a primary contact returns to verified after a blocked key change reverts`() = runTest {
        val numbers = verified_primary(owner_signed_account_bundle(new_source()))
        store.flag_identity_change(own_conversation, peer_alias, alias_key(new_source()), 3L)
        assertEquals(SafetyNumberState.CHANGED, numbers.read_state(peer_alias))

        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
        assertFalse(store.has_pending_change(peer_alias))
    }

    @Test
    fun `a blocked key change stays while the flagged key is still served`() = runTest {
        val numbers = verified_primary(owner_signed_account_bundle(new_source()))
        val replacement = owner_signed_account_bundle(new_source())
        store.flag_identity_change(own_conversation, peer_alias, replacement.kem_identity_key, 3L)
        serve_primary(replacement)

        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))
        assertTrue(store.has_pending_change(peer_alias))
    }

    @Test
    fun `a new owner signed key that is served returns to verified`() = runTest {
        val numbers = verified_primary(owner_signed_account_bundle(new_source()))
        val replacement = owner_signed_account_bundle(new_source())
        assertTrue(store.adopt_endorsed_identity(own_conversation, peer_alias, replacement.kem_identity_key, 3L))
        assertTrue(store.has_pending_change(peer_alias))
        serve_primary(replacement)

        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
        assertFalse(store.has_pending_change(peer_alias))
    }

    @Test
    fun `an alias with its own account key returns to verified`() = runTest {
        val numbers = verified_contact()
        serve_account_bundle(owner_signed_account_bundle(new_source()))
        store.flag_identity_change(own_conversation, peer_alias, alias_key(new_source()), 3L)

        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
        assertFalse(store.has_pending_change(peer_alias))
    }

    @Test
    fun `a trusted key without the known account signature needs a new comparison`() = runTest {
        val numbers = verified_primary(owner_signed_account_bundle(new_source()))
        val replacement = alias_key(new_source())
        store.flag_identity_change(own_conversation, peer_alias, replacement, 3L, signature_checked = true)

        assertTrue(store.unacknowledged_changes.value.single().unsigned)
        assertEquals(1, store.acknowledge_sender(peer_alias).size)
        assertTrue(store.is_trusted_identity(peer_alias, replacement))
        assertFalse(numbers.read_state(peer_alias) == SafetyNumberState.VERIFIED)
    }

    @Test
    fun `a key signed by the known account key carries no note`() = runTest {
        verified_primary(owner_signed_account_bundle(new_source()))
        val replacement = alias_key(new_source())
        store.record_identity_proof(peer_alias, replacement, store.owner_key_pin(peer_alias)!!)
        store.flag_identity_change(own_conversation, peer_alias, replacement, 3L, signature_checked = true)

        assertFalse(store.unacknowledged_changes.value.single().unsigned)
    }

    @Test
    fun `a reset that replaced both keys is noted and can be trusted`() = runTest {
        verified_primary(owner_signed_account_bundle(new_source()))
        val replacement = alias_key(new_source())
        store.record_identity_proof(peer_alias, replacement, "B".repeat(40))
        store.flag_identity_change(own_conversation, peer_alias, replacement, 3L, signature_checked = true)

        assertTrue(store.unacknowledged_changes.value.single().unsigned)
        store.acknowledge_sender(peer_alias)
        assertTrue(store.is_trusted_identity(peer_alias, replacement))
    }

    @Test
    fun `a replaced account key is noted`() = runTest {
        verified_primary(owner_signed_account_bundle(new_source()))
        store.check_sender_key(peer_alias, "B".repeat(40), 3L)

        assertTrue(store.unacknowledged_changes.value.single().unsigned)
    }

    @Test
    fun `a new key carries no note when no account key is saved`() = runTest {
        store.pin_if_absent(own_conversation, peer_alias, alias_key(new_source()))
        store.flag_identity_change(own_conversation, peer_alias, alias_key(new_source()), 3L, signature_checked = true)

        assertFalse(store.unacknowledged_changes.value.single().unsigned)
    }

    @Test
    fun `a key whose signature was not checked carries no note`() = runTest {
        verified_primary(owner_signed_account_bundle(new_source()))
        store.flag_identity_change(own_conversation, peer_alias, alias_key(new_source()), 3L)

        assertFalse(store.unacknowledged_changes.value.single().unsigned)
    }

    @Test
    fun `a blocked key change stays while a lookup fails`() = runTest {
        val numbers = verified_contact()
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns null
        store.flag_identity_change(own_conversation, peer_alias, alias_key(new_source()), 3L)

        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))
        assertTrue(store.has_pending_change(peer_alias))
    }

    private fun serve_account_bundle(account: PrekeyBundleResponse) {
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns account
    }

    @Test
    fun `an unproven pin moves to the signed sibling key`() = runTest {
        val first = address_entry(new_source(), peer_alias)
        val sibling = sibling_entry(new_source(), peer_alias)
        store.pin_if_absent(own_conversation, peer_alias, first.kem_identity_key)
        val numbers = verify()
        assertTrue(store.adopt_sibling_identity(peer_alias, sibling.kem_identity_key))
        serve_at(peer_alias, sibling)
        serve_account_bundle(owner_signed_account_bundle(new_source()))

        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
        assertEquals(fp(sibling.kem_identity_key), store.pinned_fingerprint(own_conversation))
    }

    @Test
    fun `accepting an unsigned replacement on send ends the verified state`() = runTest {
        val numbers = verified_contact()
        val unsigned = address_entry(new_source(), peer_alias)

        accept_on_send(unsigned)
        serve_unsigned(unsigned)

        assertNotEquals(SafetyNumberState.VERIFIED, numbers.read_state(peer_alias))
        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))
    }

    @Test
    fun `accepting an unsigned replacement on receive ends the verified state`() = runTest {
        val numbers = verified_contact()
        val unsigned = address_entry(new_source(), peer_alias)

        accept_on_receive(unsigned)
        serve_unsigned(unsigned)

        assertNotEquals(SafetyNumberState.VERIFIED, numbers.read_state(peer_alias))
        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))
    }

    @Test
    fun `accepting an unsigned key for a verified contact waits for a comparison`() = runTest {
        verified_contact()
        assertFalse(store.requires_comparison(peer_alias))

        accept_on_send(address_entry(new_source(), peer_alias))

        assertTrue(store.requires_comparison(peer_alias))
        assertFalse(store.requires_comparison(peer_alias, account_key_only = true))
        assertTrue(
            runCatching { send_encryptor().require_compared(peer_alias) }.exceptionOrNull()
                is RecipientComparisonRequiredException,
        )
    }

    @Test
    fun `accepting another account key for a verified contact waits for a comparison`() = runTest {
        verified_contact()
        store.check_sender_key(peer_alias, "B".repeat(40), 3L)
        assertTrue(store.acknowledge_sender(peer_alias).isNotEmpty())

        assertTrue(store.requires_comparison(peer_alias))
        assertTrue(store.requires_comparison(peer_alias, account_key_only = true))

        assertTrue(store.save_safety_number_record(peer_alias, SafetyNumberRecord("OWN", "B".repeat(40), 4L)))
        assertFalse(store.requires_comparison(peer_alias))
    }

    @Test
    fun `removing the comparison lets sends continue`() = runTest {
        verified_contact()
        accept_on_send(address_entry(new_source(), peer_alias))
        assertTrue(store.requires_comparison(peer_alias))

        assertTrue(store.delete_safety_number_record(peer_alias))
        assertFalse(store.requires_comparison(peer_alias))
    }

    @Test
    fun `an unsigned address key offers removal only`() = runTest {
        val numbers = verified_contact()
        val unsigned = address_entry(new_source(), peer_alias)
        accept_on_send(unsigned)
        serve_unsigned(unsigned)

        assertEquals(SafetyNumberHold.REMOVE, numbers.check_hold(peer_alias))
        assertTrue(numbers.clear(peer_alias))
        assertEquals(SafetyNumberHold.NONE, numbers.check_hold(peer_alias))
    }

    @Test
    fun `a key published again with a signature ends the wait`() = runTest {
        val numbers = verified_contact()
        val source = new_source()
        val unsigned = address_entry(source, peer_alias)
        accept_on_send(unsigned)
        assertTrue(store.requires_comparison(peer_alias))
        serve_at(peer_alias, unsigned.copy(owner_signature = owner_signature_for(unsigned, peer_alias)))

        assertEquals(SafetyNumberHold.NONE, numbers.check_hold(peer_alias))
    }

    @Test
    fun `a wait can end while lookups fail`() = runTest {
        val numbers = verified_contact()
        accept_on_send(address_entry(new_source(), peer_alias))
        go_offline()

        assertEquals(SafetyNumberHold.COMPARE, numbers.check_hold(peer_alias))
        assertTrue(numbers.is_held(peer_alias))
        assertTrue(numbers.clear(peer_alias))
        assertFalse(numbers.is_held(peer_alias))
    }

    @Test
    fun `an entry still signed by the earlier account key can be removed`() = runTest {
        val numbers = verified_contact()
        val entry = sibling_entry(new_source(), peer_alias)
        store.check_sender_key(peer_alias, "B".repeat(40), 3L)
        store.acknowledge_sender(peer_alias)
        serve_at(peer_alias, entry)

        assertTrue(numbers.is_held(peer_alias))
        assertTrue(numbers.clear(peer_alias))
        assertEquals(SafetyNumberHold.NONE, numbers.check_hold(peer_alias))
    }

    @Test
    fun `a signed key for a verified contact needs no comparison`() = runTest {
        verified_contact()
        val signed = sibling_entry(new_source(), peer_alias)
        accept_on_send(signed)
        store.record_identity_proof(peer_alias, signed.kem_identity_key, owner_fingerprint())

        assertFalse(store.requires_comparison(peer_alias))
    }

    @Test
    fun `a contact who was never compared sees no wait`() = runTest {
        store.pin_if_absent(own_conversation, peer_alias, alias_key(new_source()))
        accept_on_send(address_entry(new_source(), peer_alias))
        store.check_sender_key(peer_alias, "B".repeat(40), 3L)
        store.acknowledge_sender(peer_alias)

        assertFalse(store.requires_comparison(peer_alias))
    }

    @Test
    fun `a key accepted before the update sees no wait`() = runTest {
        accept_on_send_before_comparison()
        assertTrue(store.save_safety_number_record(peer_alias, SafetyNumberRecord("OWN", owner_fingerprint(), 1L)))

        assertFalse(store.requires_comparison(peer_alias))
    }

    private suspend fun accept_on_send_before_comparison() {
        store.pin_if_absent(own_conversation, peer_alias, alias_key(new_source()))
        trust_owner()
        accept_on_send(address_entry(new_source(), peer_alias))
    }

    @Test
    fun `a replacement key signed by the verified owner returns to verified`() = runTest {
        val numbers = verified_contact()
        val signed = sibling_entry(new_source(), peer_alias)

        accept_on_send(signed)
        serve_at(peer_alias, signed)

        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
    }

    @Test
    fun `a signed key after an unsigned one returns to verified`() = runTest {
        val numbers = verified_contact()
        val unsigned = address_entry(new_source(), peer_alias)
        accept_on_receive(unsigned)
        serve_unsigned(unsigned)
        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))

        val signed = sibling_entry(new_source(), peer_alias)
        accept_on_send(signed)
        serve_at(peer_alias, signed)

        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
    }

    @Test
    fun `an unsigned result is rechecked and not saved`() = runTest {
        val replacement = new_source()
        val unsigned = address_entry(replacement, peer_alias)
        val numbers = verified_contact()
        accept_on_send(unsigned)
        serve_unsigned(unsigned)
        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))
        assertNull(numbers.read_state(peer_alias))
        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))

        serve_at(peer_alias, unsigned.copy(owner_signature = owner_signature_for(unsigned, peer_alias)))

        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
    }

    @Test
    fun `a contact already holding an unsigned key is checked and marked changed`() = runTest {
        val unsigned = address_entry(new_source(), peer_alias)
        store.pin_if_absent(own_conversation, peer_alias, unsigned.kem_identity_key)
        val numbers = verify()
        serve_unsigned(unsigned)

        assertNull(numbers.read_state(peer_alias))
        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))
    }

    @Test
    fun `a signature over another key does not confirm the pinned key`() = runTest {
        val pinned = address_entry(new_source(), peer_alias)
        store.pin_if_absent(own_conversation, peer_alias, pinned.kem_identity_key)
        val numbers = verify()
        serve_at(peer_alias, sibling_entry(new_source(), peer_alias))
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns pinned

        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))
    }

    @Test
    fun `an unchecked key shows no state while offline`() = runTest {
        val numbers = verified_contact()
        val replacement = address_entry(new_source(), peer_alias)
        accept_on_send(replacement)
        go_offline()

        assertNull(confirm(numbers))
    }

    @Test
    fun `an unreadable pinned key shows no state`() = runTest {
        val numbers = verified_contact()

        unreadable_key_suffix = "pin_$own_conversation"

        assertNull(numbers.read_state(peer_alias))
    }

    @Test
    fun `an older identity without a signature record does not matter when no pin is found`() = runTest {
        val old = sibling_entry(new_source(), peer_alias)
        val current = sibling_entry(new_source(), peer_alias)
        store.remember_sender_identity(peer_alias, old.kem_identity_key)
        store.remember_sender_identity(peer_alias, current.kem_identity_key)
        val numbers = verify()
        serve_at(peer_alias, current)

        assertEquals(SafetyNumberState.VERIFIED, confirm(numbers))
    }

    @Test
    fun `an unsigned key in an alias conversation is not missed while the address list is missing`() = runTest {
        val alias = "second.me@astermail.org"
        val signed = sibling_entry(new_source(), peer_alias)
        val unsigned = address_entry(new_source(), peer_alias)
        store.pin_if_absent(own_conversation, peer_alias, signed.kem_identity_key)
        store.pin_if_absent(X3dh.derive_conversation_id(alias, peer_alias), peer_alias, unsigned.kem_identity_key)
        val numbers = verify(list_loaded = false)
        serve_at(peer_alias, signed)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns signed

        assertNull(confirm(numbers))

        load_own_addresses(alias)

        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))
    }

    @Test
    fun `a source with a row waiting for keys is not saved as loaded`() = runTest {
        val alias = "second.me@astermail.org"
        val signed = sibling_entry(new_source(), peer_alias)
        val unsigned = address_entry(new_source(), peer_alias)
        store.pin_if_absent(own_conversation, peer_alias, signed.kem_identity_key)
        store.pin_if_absent(X3dh.derive_conversation_id(alias, peer_alias), peer_alias, unsigned.kem_identity_key)
        val numbers = verify(list_loaded = false)
        serve_at(peer_alias, signed)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns signed
        store.remember_own_addresses("DOMAIN_ADDRESS", emptyList())
        store.remember_own_addresses("GHOST", emptyList())
        val pending_rows = listOf(alias to true)

        own_addresses_to_remember(pending_rows, true, { it.second }, { it.first })
            ?.let { store.remember_own_addresses("ALIAS", it) }

        assertNull(confirm(numbers))

        own_addresses_to_remember(listOf(alias to false), false, { it.second }, { it.first })
            ?.let { store.remember_own_addresses("ALIAS", it) }

        assertEquals(SafetyNumberState.CHANGED, confirm(numbers))
    }

    @Test
    fun `a row that can never be opened does not hold back the other addresses`() {
        val rows = listOf("second.me@astermail.org" to false, "" to true)

        assertEquals(
            listOf("second.me@astermail.org"),
            own_addresses_to_remember(rows, false, { it.second }, { it.first }),
        )
    }

    @Test
    fun `a contact with no pinned identity stays verified`() = runTest {
        val numbers = verify()

        assertEquals(SafetyNumberState.VERIFIED, numbers.read_state(peer_alias))
    }

    private fun send_encryptor(): RatchetEncryptor {
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "peer.side", public_key = owner_pair.armored_public_key)
        return RatchetEncryptor(
            state_store = mockk(relaxed = true),
            session_key_store = session_key_store,
            ratchet_api = ratchet_api,
            syncer = mockk(relaxed = true),
            conversation_locks = ConversationLocks(),
            keys_api = keys_api,
            identity_pins = store,
            address_directory = AddressIdentityDirectory(session_key_store, ratchet_api, store, owner_keys),
            sender_key_heal = mockk(relaxed = true),
        )
    }

    private fun owner_signed_account_bundle(account: AddressKeySource): PrekeyBundleResponse {
        val armored = PrekeyBindingSigner.sign_cleartext(
            owner_pair.armored_private_key,
            owner_passphrase.toCharArray(),
            PrekeyBindingSigner.canonical_binding(account.identity_public, account.signed_prekey_public),
        )
        return PrekeyBundleResponse(
            user_id = "u_peer",
            kem_identity_key = account.identity_public,
            signed_prekey = account.signed_prekey_public,
            signed_prekey_signature = java.util.Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8)),
            address_scoped = null,
        )
    }

    private suspend fun send_binding(encryptor: RatchetEncryptor, conversation_id: String, bundle: PrekeyBundleResponse) {
        val method = RatchetEncryptor::class.java.getDeclaredMethod(
            "checked_prekey_binding",
            String::class.java,
            String::class.java,
            PrekeyBundleResponse::class.java,
            Boolean::class.javaPrimitiveType,
            Continuation::class.java,
        )
        method.isAccessible = true
        suspendCoroutineUninterceptedOrReturn<Any?> { cont ->
            method.invoke(encryptor, conversation_id, peer_alias, bundle, true, cont)
        }
    }

    private suspend fun continuity_for(
        conversation_id: String,
        sender: String,
        key: String,
    ): SenderIdentityContinuity =
        call_private(
            "sender_continuity",
            listOf(
                String::class.java,
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType!!,
                String::class.java,
                Boolean::class.javaPrimitiveType!!,
            ),
            listOf(conversation_id, sender, key, false, own_address, true),
        ) as SenderIdentityContinuity

    @Before
    fun setup() {
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns fake_prefs()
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
        AddressIdentity.clear_cache()
        ratchet_api = mockk(relaxed = true)
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } throws IllegalStateException("no account bundle")
        session_key_store = mockk(relaxed = true)
        every { session_key_store.get_user_email() } returns own_address
        every { session_key_store.get_ratchet_previous_keys_json() } returns null
        store = RatchetIdentityPinStore(
            mockk(relaxed = true),
            SessionKeyStore(null).also { it.put_user_email(own_address) },
        )
        owner_keys = mockk()
        coEvery { owner_keys.account_public_key(any(), any()) } returns null
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, store, owner_keys)
        decryptor = RatchetDecryptor(
            state_store = mockk(relaxed = true),
            session_key_store = session_key_store,
            ratchet_api = ratchet_api,
            syncer = mockk(relaxed = true),
            conversation_locks = ConversationLocks(),
            auth_repository = dagger.Lazy { mockk(relaxed = true) },
            identity_pins = store,
            plaintext_cache = mockk(relaxed = true),
            escrow = mockk(relaxed = true),
            address_directory = directory,
            keys_api = mockk(relaxed = true),
            lane_replay_vault = mockk(relaxed = true),
            lane_key_store = RecoveryLaneKeyStore(ratchet_api),
        )
    }

    @After
    fun teardown() {
        AddressIdentity.clear_cache()
        unmockkObject(SecurePrefs)
        unmockkStatic(Base64::class)
    }

    @Test
    fun `a replaced key is not first contact in another conversation`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)

        assertNotEquals(
            IdentityPinOutcome.FIRST_CONTACT,
            store.evaluate(second_conversation, peer_alias, alias_key(first)),
        )
        store.pin_if_absent(second_conversation, peer_alias, alias_key(first))
        assertNotEquals(fp(alias_key(first)), store.pinned_fingerprint(second_conversation))
        assertEquals(
            IdentityPinOutcome.FIRST_CONTACT,
            store.evaluate(second_conversation, peer_alias, alias_key(second)),
        )
    }

    @Test
    fun `a replaced key is not known continuity for inbound mail in another conversation`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)

        assertNotEquals(
            SenderIdentityContinuity.KNOWN,
            store.sender_continuity(second_conversation, peer_alias, alias_key(first)),
        )
        assertEquals(
            SenderIdentityContinuity.KNOWN,
            store.sender_continuity(second_conversation, peer_alias, alias_key(second)),
        )
    }

    @Test
    fun `an old entry replayed for a replaced key is refused in another conversation`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)
        val replay = entry_for(first, listOf(second))
        serve(replay)

        assertFalse(rotation_accepted(second_conversation, replay.kem_identity_key))
        assertEquals(null, store.pinned_fingerprint(second_conversation))
    }

    @Test
    fun `a bootstrap from a replaced key in an unpinned conversation cannot replace the session`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)
        serve(entry_for(first, listOf(second)))

        val continuity = inbound_continuity(second_conversation, alias_key(first))

        assertNotEquals(SenderIdentityContinuity.KNOWN, continuity)
        assertFalse(bootstrap_replaces_session(second_conversation, alias_key(second), alias_key(first), continuity))
        assertEquals(null, store.pinned_fingerprint(second_conversation))
    }

    @Test
    fun `a bootstrap from a replaced key in a pinned conversation keeps the pin`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)
        store.pin_if_absent(second_conversation, peer_alias, alias_key(second))
        serve(entry_for(first, listOf(second)))

        val continuity = inbound_continuity(second_conversation, alias_key(first))

        assertNotEquals(SenderIdentityContinuity.KNOWN, continuity)
        assertFalse(bootstrap_replaces_session(second_conversation, alias_key(second), alias_key(first), continuity))
        assertEquals(fp(alias_key(second)), store.pinned_fingerprint(second_conversation))
    }

    @Test
    fun `the account bundle does not vouch in another conversation after a rotation`() = runTest {
        val account_first = new_source()
        val account_now = new_source()
        val unknown = new_source()
        store.pin_if_absent(first_conversation, peer_alias, account_first.identity_public)
        assertTrue(store.adopt_endorsed_identity(first_conversation, peer_alias, account_now.identity_public, 1L))
        val entry = entry_for(unknown, emptyList())
        serve(entry)
        serve_account(account_now)

        assertFalse(rotation_accepted(second_conversation, entry.kem_identity_key))
        assertEquals(null, store.pinned_fingerprint(second_conversation))
    }

    @Test
    fun `the account bundle never moves a pinned contact on its own`() = runTest {
        val account = new_source()
        val moved = new_source()
        val next = new_source()
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        serve_account(account)
        val by_account = entry_for(moved, emptyList())
        serve(by_account)
        assertFalse(rotation_accepted(first_conversation, by_account.kem_identity_key))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))

        val onward = entry_for(next, listOf(moved))
        serve(onward)
        assertFalse(rotation_accepted(first_conversation, onward.kem_identity_key))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
    }

    @Test
    fun `history saved per conversation by an earlier build reaches other conversations`() = runTest {
        val first = new_source()
        val second = new_source()
        store.remember_sender_identity(peer_alias, alias_key(first))
        store.remember_sender_identity(peer_alias, alias_key(second))
        store.pin_if_absent(first_conversation, peer_alias, alias_key(second))
        values["retired_$first_conversation"] = fp(alias_key(first))

        assertEquals(
            IdentityPinOutcome.UNCHANGED,
            store.evaluate(first_conversation, peer_alias, alias_key(second)),
        )

        assertNotEquals(
            IdentityPinOutcome.FIRST_CONTACT,
            store.evaluate(second_conversation, peer_alias, alias_key(first)),
        )
        assertNotEquals(
            SenderIdentityContinuity.KNOWN,
            store.sender_continuity(second_conversation, peer_alias, alias_key(first)),
        )
        assertEquals(listOf(fp(alias_key(first))), store.retired_fingerprints(first_conversation))
    }

    @Test
    fun `a confirmed flag saved per conversation stops the account vouch elsewhere`() = runTest {
        val account = new_source()
        val unknown = new_source()
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        values["confirmed_$first_conversation"] = true
        assertEquals(
            IdentityPinOutcome.UNCHANGED,
            store.evaluate(first_conversation, peer_alias, account.identity_public),
        )
        val entry = entry_for(unknown, emptyList())
        serve(entry)
        serve_account(account)

        assertFalse(rotation_accepted(second_conversation, entry.kem_identity_key))
    }

    @Test
    fun `acknowledging saves with commit and keeps the change when the save fails`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)
        assertEquals(1, store.unacknowledged_changes.value.size)

        failing_commits = true
        store.acknowledge_sender(peer_alias)
        assertEquals(1, store.unacknowledged_changes.value.size)
        assertTrue(values.containsKey("pending_identity_changes"))

        failing_commits = false
        write_log.clear()
        store.acknowledge_sender(peer_alias)
        assertTrue(store.unacknowledged_changes.value.isEmpty())
        val pending_writes = write_log.filter { "pending_identity_changes" in it.second }
        assertTrue(pending_writes.isNotEmpty())
        assertTrue(pending_writes.all { it.first == "commit" })
        assertTrue(pending_writes.all { write -> write.second.any { it.startsWith("retired_") || it.startsWith("idretired_") } })
        assertTrue(store.retired_fingerprints(first_conversation).contains(fp(alias_key(first))))
    }

    @Test
    fun `an honest rotation still moves every conversation with a notice`() = runTest {
        val first = new_source()
        val second = new_source()
        store.pin_if_absent(second_conversation, peer_alias, alias_key(first))
        rotate_in_first_conversation(first, second)
        assertEquals(fp(alias_key(first)), store.unacknowledged_changes.value.single().previous_fingerprint)

        val rotation = entry_for(second, listOf(first))
        serve(rotation)
        assertTrue(rotation_accepted(second_conversation, rotation.kem_identity_key))
        assertEquals(fp(alias_key(second)), store.pinned_fingerprint(second_conversation))
        assertEquals(
            setOf(first_conversation, second_conversation),
            store.unacknowledged_changes.value.map { it.conversation_id }.toSet(),
        )
        assertEquals(
            IdentityPinOutcome.FIRST_CONTACT,
            store.evaluate("conv-third", peer_alias, alias_key(second)),
        )
    }

    private fun reopen(): RatchetIdentityPinStore =
        RatchetIdentityPinStore(mockk(relaxed = true), SessionKeyStore(null))

    @Test
    fun `a new conversation does not let the account bundle replace the contact key`() = runTest {
        val account = new_source()
        val other = new_source()
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)
        val entry = entry_for(other, emptyList())
        serve(entry)
        serve_account(account)

        assertFalse(rotation_accepted(second_conversation, entry.kem_identity_key))
        assertNull(store.pinned_fingerprint(second_conversation))
        assertFalse(fp(entry.kem_identity_key) in store.remembered_sender_fingerprints(peer_alias))
        assertTrue(store.unacknowledged_changes.value.isEmpty())
    }

    @Test
    fun `repeated new conversations cannot walk the contact through new keys`() = runTest {
        val account = new_source()
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)
        serve_account(account)

        listOf("conv-third", "conv-fourth", "conv-fifth").forEach { conversation ->
            val entry = entry_for(new_source(), emptyList())
            serve(entry)
            assertFalse(rotation_accepted(conversation, entry.kem_identity_key))
            assertNull(store.pinned_fingerprint(conversation))
        }
        assertEquals(listOf(fp(account.identity_public)), store.remembered_sender_fingerprints(peer_alias))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
    }

    @Test
    fun `adopting a new key in an unpinned conversation is a move for the contact`() = runTest {
        val first = new_source()
        val second = new_source()
        val third = new_source()
        store.pin_if_absent(first_conversation, peer_alias, alias_key(first))
        store.remember_sender_identity(peer_alias, alias_key(first))

        assertTrue(store.adopt_endorsed_identity(second_conversation, peer_alias, alias_key(second), 1L))

        val change = store.unacknowledged_changes.value.single()
        assertEquals(second_conversation, change.conversation_id)
        assertEquals(fp(alias_key(first)), change.previous_fingerprint)
        assertEquals(fp(alias_key(second)), change.current_fingerprint)
        assertTrue(fp(alias_key(first)) in store.retired_fingerprints(first_conversation, peer_alias))
        assertFalse(fp(alias_key(first)) in store.remembered_sender_fingerprints(peer_alias))
        assertFalse(store.adopt_endorsed_identity("conv-third", peer_alias, alias_key(third), 2L))
        assertNull(store.pinned_fingerprint("conv-third"))
    }

    @Test
    fun `a held sighting of a replaced key raises a notice that cannot restore it`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)
        store.acknowledge_sender(peer_alias)
        assertTrue(store.unacknowledged_changes.value.isEmpty())

        store.flag_sender_rotation(first_conversation, peer_alias, alias_key(first), 2L)
        store.flag_identity_change(first_conversation, peer_alias, alias_key(first), 3L)
        store.flag_sender_rotation(second_conversation, peer_alias, alias_key(first), 4L)

        val notices = store.unacknowledged_changes.value
        assertTrue(notices.isNotEmpty())
        assertTrue(notices.all { it.current_fingerprint == fp(alias_key(first)) })
        assertTrue(notices.any { it.conversation_id == first_conversation })
        store.acknowledge_sender(peer_alias)
        assertTrue(store.unacknowledged_changes.value.isEmpty())
        assertEquals(fp(alias_key(second)), store.pinned_fingerprint(first_conversation))
        assertTrue(fp(alias_key(first)) in store.retired_fingerprints(first_conversation, peer_alias))
    }

    @Test
    fun `acknowledging a saved notice toward a replaced key keeps the current key`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)
        store.acknowledge_sender(peer_alias)
        values["pending_identity_changes"] =
            "[{\"c\":\"$first_conversation\",\"s\":\"$peer_alias\",\"p\":\"${fp(alias_key(second))}\",\"n\":\"${fp(alias_key(first))}\",\"t\":5}]"
        val reopened = reopen()
        assertEquals(1, reopened.unacknowledged_changes.value.size)

        reopened.acknowledge_sender(peer_alias)

        assertTrue(reopened.unacknowledged_changes.value.isEmpty())
        assertEquals(fp(alias_key(second)), reopened.pinned_fingerprint(first_conversation))
        assertTrue(fp(alias_key(first)) in reopened.retired_fingerprints(first_conversation, peer_alias))
    }

    @Test
    fun `a replaced key cannot be pinned again by a send or a first sighting`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)

        runCatching { store.replace_pin(first_conversation, alias_key(first)) }
        assertEquals(fp(alias_key(second)), store.pinned_fingerprint(first_conversation))

        assertEquals(
            IdentityPinOutcome.CHANGED,
            store.record(second_conversation, peer_alias, alias_key(first), 6L),
        )
        assertNull(store.pinned_fingerprint(second_conversation))
        assertTrue(store.unacknowledged_changes.value.none { it.current_fingerprint == fp(alias_key(first)) })
    }

    @Test
    fun `unreadable saved history is treated as a replaced key`() = runTest {
        val first = new_source()
        failing_reads = true

        assertEquals(
            IdentityPinOutcome.CHANGED,
            store.record(second_conversation, peer_alias, alias_key(first), 7L),
        )
        assertNull(store.pinned_fingerprint(second_conversation))
        val method = RatchetDecryptor::class.java.getDeclaredMethod(
            "is_history_retired",
            String::class.java,
            String::class.java,
            String::class.java,
        )
        method.isAccessible = true
        assertEquals(true, method.invoke(decryptor, second_conversation, peer_alias, alias_key(first)))
    }

    @Test
    fun `moving history saved by an earlier build drops the replaced key from memory`() = runTest {
        val first = new_source()
        val second = new_source()
        store.remember_sender_identity(peer_alias, alias_key(first))
        store.remember_sender_identity(peer_alias, alias_key(second))
        store.pin_if_absent(first_conversation, peer_alias, alias_key(second))
        values["retired_$first_conversation"] = fp(alias_key(first))

        store.evaluate(first_conversation, peer_alias, alias_key(second))

        assertEquals(listOf(fp(alias_key(second))), store.remembered_sender_fingerprints(peer_alias))
    }

    @Test
    fun `a failed save while moving earlier history is not trusted`() = runTest {
        val first = new_source()
        val second = new_source()
        store.remember_sender_identity(peer_alias, alias_key(first))
        store.remember_sender_identity(peer_alias, alias_key(second))
        store.pin_if_absent(first_conversation, peer_alias, alias_key(second))
        values["retired_$first_conversation"] = fp(alias_key(first))
        failing_commits = true

        assertEquals(
            IdentityPinOutcome.CHANGED,
            store.evaluate(first_conversation, peer_alias, alias_key(second)),
        )
        assertTrue(runCatching { store.is_retired_identity(first_conversation, peer_alias, alias_key(second)) }.isFailure)
    }

    @Test
    fun `a contact alternating between the account key and an owner signed alias key keeps both`() = runTest {
        val account = new_source()
        trust_owner()
        val alias_entry = sibling_entry(account, peer_alias)
        val alias_identity = alias_entry.kem_identity_key
        serve_at(peer_alias, alias_entry)
        serve_account(account)
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)

        assertEquals(SenderIdentityContinuity.KNOWN, continuity_for(first_conversation, peer_alias, alias_identity))
        assertEquals(IdentityPinOutcome.UNCHANGED, store.record(first_conversation, peer_alias, alias_identity, 1L))
        assertEquals(SenderIdentityContinuity.KNOWN, continuity_for(first_conversation, peer_alias, account.identity_public))
        assertEquals(IdentityPinOutcome.UNCHANGED, store.record(first_conversation, peer_alias, account.identity_public, 2L))
        assertEquals(SenderIdentityContinuity.KNOWN, continuity_for(first_conversation, peer_alias, alias_identity))
        assertEquals(IdentityPinOutcome.UNCHANGED, store.record(first_conversation, peer_alias, alias_identity, 3L))

        assertEquals(SenderIdentityContinuity.KNOWN, continuity_for(second_conversation, peer_alias, alias_identity))
        assertEquals(IdentityPinOutcome.FIRST_CONTACT, store.record(second_conversation, peer_alias, alias_identity, 4L))
        assertEquals(SenderIdentityContinuity.KNOWN, continuity_for(second_conversation, peer_alias, account.identity_public))
        assertEquals(IdentityPinOutcome.UNCHANGED, store.record(second_conversation, peer_alias, account.identity_public, 5L))

        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
        for (conversation in listOf(first_conversation, second_conversation)) {
            val retired = store.retired_fingerprints(conversation, peer_alias)
            assertFalse(fp(account.identity_public) in retired)
            assertFalse(fp(alias_identity) in retired)
        }
        assertTrue(store.unacknowledged_changes.value.isEmpty())
        assertEquals(IdentityPinOutcome.UNCHANGED, store.evaluate(first_conversation, peer_alias, alias_identity))
    }

    @Test
    fun `owner signed keys for each alias spelling live side by side`() = runTest {
        val account = new_source()
        trust_owner()
        serve_account(account)
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)
        val spellings = listOf("peer.side@aster.cx", "peerside@aster.cx", "peer.side+news@aster.cx")
        val keys = spellings.associateWith { form ->
            sibling_entry(account, form).also { serve_at(form, it) }.kem_identity_key
        }
        assertEquals(spellings.size, keys.values.distinct().size)

        for (form in spellings) {
            val conversation = "conv-$form"
            assertEquals(SenderIdentityContinuity.KNOWN, continuity_for(conversation, form, keys.getValue(form)))
            assertEquals(IdentityPinOutcome.FIRST_CONTACT, store.record(conversation, form, keys.getValue(form), 1L))
        }
        val every_key = keys.values + account.identity_public
        for (form in spellings) {
            val conversation = "conv-$form"
            for (key in every_key) {
                assertEquals(SenderIdentityContinuity.KNOWN, continuity_for(conversation, form, key))
                assertEquals(IdentityPinOutcome.UNCHANGED, store.record(conversation, form, key, 2L))
            }
            val retired = store.retired_fingerprints(conversation, form)
            assertTrue(every_key.none { fp(it) in retired })
            assertEquals(fp(keys.getValue(form)), store.pinned_fingerprint(conversation))
        }
        assertTrue(store.unacknowledged_changes.value.isEmpty())
    }

    @Test
    fun `an alias key is a sibling only with an owner signature over its exact address`() = runTest {
        val account = new_source()
        trust_owner()
        serve_account(account)
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        val signed = sibling_entry(account, peer_alias)

        val unsigned = address_entry(account, peer_alias)
        serve_at(peer_alias, unsigned)
        assertFalse(rotation_accepted(first_conversation, unsigned.kem_identity_key))

        val other_form = unsigned.copy(owner_signature = owner_signature_for(unsigned, "peerside@aster.cx"))
        serve_at(peer_alias, other_form)
        assertFalse(rotation_accepted(first_conversation, other_form.kem_identity_key))

        val stranger = address_entry(new_source(), peer_alias)
        val replayed = stranger.copy(owner_signature = signed.owner_signature)
        serve_at(peer_alias, replayed)
        assertFalse(rotation_accepted(first_conversation, replayed.kem_identity_key))

        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
        assertFalse(fp(account.identity_public) in store.retired_fingerprints(first_conversation, peer_alias))

        serve_at(peer_alias, signed)
        assertTrue(rotation_accepted(first_conversation, signed.kem_identity_key))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
        assertFalse(fp(account.identity_public) in store.retired_fingerprints(first_conversation, peer_alias))
        assertTrue(store.unacknowledged_changes.value.isEmpty())
    }

    @Test
    fun `a replayed account bundle does not vouch for a new key in a pinned conversation without history`() = runTest {
        val account = new_source()
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        serve_account(account)
        val chosen = address_entry(new_source(), peer_alias)
        serve_at(peer_alias, chosen)

        assertFalse(rotation_accepted(first_conversation, chosen.kem_identity_key))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
        assertNotEquals(SenderIdentityContinuity.KNOWN, inbound_continuity(first_conversation, chosen.kem_identity_key))
        assertTrue(store.unacknowledged_changes.value.isEmpty())
    }

    @Test
    fun `a new conversation is not pinned to a third key while a move awaits review`() = runTest {
        val first = new_source()
        val second = new_source()
        val third = new_source()
        rotate_in_first_conversation(first, second)
        assertTrue(store.unacknowledged_changes.value.isNotEmpty())

        store.pin_if_absent(second_conversation, peer_alias, alias_key(third))
        assertNull(store.pinned_fingerprint(second_conversation))

        store.pin_if_absent(second_conversation, peer_alias, alias_key(second))
        assertEquals(fp(alias_key(second)), store.pinned_fingerprint(second_conversation))
    }

    @Test
    fun `a send never pins an owner key first seen after the contact key so it vouches for no new key`() = runTest {
        val account = new_source()
        serve_account(account)
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)
        serve_owner_key()

        send_binding(send_encryptor(), first_conversation, owner_signed_account_bundle(account))
        assertNull(store.owner_key_pin(peer_alias))

        val minted = sibling_entry(new_source(), peer_alias)
        serve_at(peer_alias, minted)
        assertFalse(rotation_accepted(first_conversation, minted.kem_identity_key))
        assertNotEquals(SenderIdentityContinuity.KNOWN, continuity_for(first_conversation, peer_alias, minted.kem_identity_key))
        assertFalse(fp(minted.kem_identity_key) in store.sibling_fingerprints(peer_alias))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
    }

    @Test
    fun `an owner key pinned after the contact key vouches only once the safety number is confirmed`() = runTest {
        val account = new_source()
        serve_account(account)
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)
        trust_owner()

        val minted = sibling_entry(new_source(), peer_alias)
        serve_at(peer_alias, minted)
        assertFalse(rotation_accepted(first_conversation, minted.kem_identity_key))
        assertFalse(fp(minted.kem_identity_key) in store.sibling_fingerprints(peer_alias))

        assertTrue(store.save_safety_number_record(peer_alias, SafetyNumberRecord("own", owner_fingerprint(), 1L)))
        assertTrue(rotation_accepted(first_conversation, minted.kem_identity_key))
        assertTrue(fp(minted.kem_identity_key) in store.sibling_fingerprints(peer_alias))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
    }

    @Test
    fun `an owner signed key retired by inference comes back while a replaced key stays retired`() = runTest {
        val account = new_source()
        trust_owner()
        serve_account(account)
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)

        val replaced = sibling_entry(new_source(), peer_alias)
        store.pin_if_absent(second_conversation, peer_alias, replaced.kem_identity_key)
        assertEquals(fp(replaced.kem_identity_key), store.pinned_fingerprint(second_conversation))
        store.replace_pin(second_conversation, account.identity_public, peer_alias)

        val inferred = sibling_entry(account, peer_alias)
        values["retired_$first_conversation"] = fp(inferred.kem_identity_key)
        store.evaluate(first_conversation, peer_alias, account.identity_public)
        val retired = store.retired_fingerprints(first_conversation, peer_alias)
        assertTrue(fp(inferred.kem_identity_key) in retired)
        assertTrue(fp(replaced.kem_identity_key) in retired)

        serve_at(peer_alias, inferred)
        assertTrue(rotation_accepted(first_conversation, inferred.kem_identity_key))
        assertFalse(fp(inferred.kem_identity_key) in store.retired_fingerprints(first_conversation, peer_alias))

        serve_at(peer_alias, replaced)
        assertFalse(rotation_accepted(first_conversation, replaced.kem_identity_key))
        assertTrue(fp(replaced.kem_identity_key) in store.retired_fingerprints(first_conversation, peer_alias))
        assertFalse(fp(replaced.kem_identity_key) in store.sibling_fingerprints(peer_alias))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
    }

    @Test
    fun `no owner signed key is added while a key change awaits review`() = runTest {
        val account = new_source()
        trust_owner()
        serve_account(account)
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)
        store.flag_identity_change(first_conversation, peer_alias, new_source().identity_public, 1L)
        assertTrue(store.unacknowledged_changes.value.isNotEmpty())

        val alias = sibling_entry(account, peer_alias)
        serve_at(peer_alias, alias)
        assertFalse(rotation_accepted(first_conversation, alias.kem_identity_key))
        assertFalse(fp(alias.kem_identity_key) in store.sibling_fingerprints(peer_alias))
    }

    @Test
    fun `an owner signed key the contact rotated away from is not taken back on replay`() = runTest {
        val account = new_source()
        val old_alias = new_source()
        val next = new_source()
        trust_owner()
        serve_account(account)
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)

        val old_entry = sibling_entry(old_alias, peer_alias)
        assertEquals(alias_key(old_alias), old_entry.kem_identity_key)
        serve_at(peer_alias, old_entry)
        assertTrue(rotation_accepted(first_conversation, old_entry.kem_identity_key))
        assertTrue(fp(old_entry.kem_identity_key) in store.sibling_fingerprints(peer_alias))

        store.pin_if_absent(second_conversation, peer_alias, old_entry.kem_identity_key)
        val rotation = entry_for(next, listOf(old_alias))
        serve_at(peer_alias, rotation)
        assertTrue(rotation_accepted(second_conversation, rotation.kem_identity_key))
        assertTrue(store.unacknowledged_changes.value.isNotEmpty())
        store.acknowledge_sender(peer_alias)
        assertTrue(store.unacknowledged_changes.value.isEmpty())

        serve_at(peer_alias, old_entry)
        assertFalse(rotation_accepted(first_conversation, old_entry.kem_identity_key))
        assertFalse(fp(old_entry.kem_identity_key) in store.sibling_fingerprints(peer_alias))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
        assertEquals(fp(rotation.kem_identity_key), store.pinned_fingerprint(second_conversation))
    }

    @Test
    fun `a first send to a contact known only from received mail gives the owner key no say over new keys`() = runTest {
        val account = new_source()
        serve_account(account)
        store.remember_sender_identity(peer_alias, account.identity_public)
        serve_owner_key()

        send_binding(send_encryptor(), first_conversation, owner_signed_account_bundle(account))
        assertNull(store.owner_key_pin(peer_alias))
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)

        val minted = sibling_entry(new_source(), peer_alias)
        serve_at(peer_alias, minted)
        assertFalse(rotation_accepted(first_conversation, minted.kem_identity_key))
        assertFalse(fp(minted.kem_identity_key) in store.sibling_fingerprints(peer_alias))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
    }

    @Test
    fun `a key saved by an older version without history keeps a later owner key from vouching for new keys`() = runTest {
        val account = new_source()
        serve_account(account)
        values["pin_conv-older"] = fp(new_source().identity_public)
        serve_owner_key()

        send_binding(send_encryptor(), first_conversation, owner_signed_account_bundle(account))
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)

        val minted = sibling_entry(new_source(), peer_alias)
        serve_at(peer_alias, minted)
        assertFalse(rotation_accepted(first_conversation, minted.kem_identity_key))
        assertFalse(fp(minted.kem_identity_key) in store.sibling_fingerprints(peer_alias))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
    }

    @Test
    fun `accepting a changed owner key does not let it vouch for new keys`() = runTest {
        val account = new_source()
        serve_account(account)
        assertTrue(store.pin_owner_key_if_absent(peer_alias, "0123456789ABCDEF0123456789ABCDEF01234567"))
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        store.remember_sender_identity(peer_alias, account.identity_public)
        serve_owner_key()

        store.flag_owner_key_change(peer_alias, owner_fingerprint(), 1L)
        assertTrue(store.unacknowledged_changes.value.isNotEmpty())
        store.acknowledge_sender(peer_alias)
        assertTrue(store.unacknowledged_changes.value.isEmpty())
        assertEquals(owner_fingerprint(), store.owner_key_pin(peer_alias))

        val minted = sibling_entry(new_source(), peer_alias)
        serve_at(peer_alias, minted)
        assertFalse(rotation_accepted(first_conversation, minted.kem_identity_key))
        assertFalse(fp(minted.kem_identity_key) in store.sibling_fingerprints(peer_alias))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
    }

    private val self_alias = "me.alias@aster.cx"

    private fun self_conversation(): String = X3dh.derive_conversation_id(self_alias, self_alias)

    private fun own_alias_key(own: AddressKeySource): String =
        checkNotNull(AddressIdentity.derive_sender_identity(own.identity_jwk, self_alias)).identity_public

    private suspend fun load_own_addresses(own: AddressKeySource) {
        every { session_key_store.get_ratchet_identity_jwk() } returns own.identity_jwk
        AddressIdentityDirectory(session_key_store, ratchet_api, store, owner_keys)
            .publish_own_addresses("aliases", listOf(self_alias))
    }

    private suspend fun new_contact_sibling_accepted(): Boolean {
        val account = new_source()
        serve_account(account)
        serve_owner_key()
        send_binding(send_encryptor(), first_conversation, owner_signed_account_bundle(account))
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        val minted = sibling_entry(new_source(), peer_alias)
        serve_at(peer_alias, minted)
        val accepted = rotation_accepted(first_conversation, minted.kem_identity_key)
        assertEquals(accepted, fp(minted.kem_identity_key) in store.sibling_fingerprints(peer_alias))
        assertEquals(fp(account.identity_public), store.pinned_fingerprint(first_conversation))
        return accepted
    }

    @Test
    fun `sending to your own address leaves a new contact owner key able to vouch for new keys`() = runTest {
        val own_key = own_alias_key(new_source())
        store.replace_pin(self_conversation(), own_key, self_alias)

        assertTrue(fp(own_key) in store.remembered_sender_fingerprints(self_alias))
        assertTrue(new_contact_sibling_accepted())
    }

    @Test
    fun `an own address key saved without history is credited when your addresses load`() = runTest {
        val own = new_source()
        values["pin_${self_conversation()}"] = fp(own_alias_key(own))

        load_own_addresses(own)

        assertTrue(fp(own_alias_key(own)) in store.remembered_sender_fingerprints(self_alias))
        assertTrue(new_contact_sibling_accepted())
    }

    @Test
    fun `crediting your own addresses leaves an older contact key without history in force`() = runTest {
        val own = new_source()
        val older = fp(new_source().identity_public)
        values["pin_${self_conversation()}"] = fp(own_alias_key(own))
        values["pin_conv-older"] = older
        store.replace_pin(self_conversation(), own_alias_key(own), self_alias)

        load_own_addresses(own)

        assertTrue(fp(own_alias_key(own)) in store.remembered_sender_fingerprints(self_alias))
        assertFalse(older in store.remembered_sender_fingerprints(self_alias))
        assertFalse(new_contact_sibling_accepted())
    }

    @Test
    fun `a key served for your own address that you never derived is not credited`() = runTest {
        val own = new_source()
        val served = fp(new_source().identity_public)
        values["pin_${self_conversation()}"] = served

        load_own_addresses(own)
        assertTrue(store.remembered_sender_fingerprints(self_alias).isEmpty())

        store.replace_pin(self_conversation(), own_alias_key(own), self_alias)
        assertEquals(listOf(fp(own_alias_key(own))), store.remembered_sender_fingerprints(self_alias))
        assertTrue(new_contact_sibling_accepted())
    }

    @Test
    fun `an adopted key and its notice are saved in one step`() = runTest {
        val first = new_source()
        val second = new_source()
        store.pin_if_absent(first_conversation, peer_alias, alias_key(first))
        store.remember_sender_identity(peer_alias, alias_key(first))
        write_log.clear()

        assertTrue(store.adopt_endorsed_identity(second_conversation, peer_alias, alias_key(second), 1L))

        val pin_write = write_log.first { entry -> entry.second.any { it.endsWith("pin_$second_conversation") } }
        assertTrue(pin_write.second.any { it.endsWith("pending_identity_changes") })
        assertEquals(1, store.unacknowledged_changes.value.size)
    }

    @Test
    fun `an adoption that cannot be saved leaves neither key nor notice`() = runTest {
        val first = new_source()
        val second = new_source()
        store.pin_if_absent(first_conversation, peer_alias, alias_key(first))
        store.remember_sender_identity(peer_alias, alias_key(first))
        failing_commits = true

        assertFalse(store.adopt_endorsed_identity(second_conversation, peer_alias, alias_key(second), 1L))

        failing_commits = false
        assertTrue(store.unacknowledged_changes.value.isEmpty())
    }

    private suspend fun pin_for_notice(): Pair<AddressKeySource, AddressKeySource> {
        val first = new_source()
        store.pin_if_absent(first_conversation, peer_alias, alias_key(first))
        return first to new_source()
    }

    @Test
    fun `a received key change stays until you confirm it`() = runTest {
        val (_, second) = pin_for_notice()
        store.flag_sender_rotation(first_conversation, peer_alias, alias_key(second), 1L)

        store.drop_reverted_changes(peer_alias)

        assertTrue(store.has_pending_change(peer_alias))
        store.drop_reverted_changes(peer_alias, user_confirmed = true)
        assertFalse(store.has_pending_change(peer_alias))
    }

    @Test
    fun `a blocked send notice is dropped once the change is reverted`() = runTest {
        val (_, second) = pin_for_notice()
        store.flag_identity_change(first_conversation, peer_alias, alias_key(second), 1L)

        store.drop_reverted_changes(peer_alias)

        assertFalse(store.has_pending_change(peer_alias))
    }

    @Test
    fun `a later send notice does not release a received key change`() = runTest {
        val (_, second) = pin_for_notice()
        store.flag_sender_rotation(first_conversation, peer_alias, alias_key(second), 1L)
        store.flag_identity_change(first_conversation, peer_alias, alias_key(new_source()), 2L)

        store.drop_reverted_changes(peer_alias)

        assertTrue(store.has_pending_change(peer_alias))
    }

    @Test
    fun `an adopted key does not release an earlier received key change`() = runTest {
        val (_, second) = pin_for_notice()
        store.flag_sender_rotation(first_conversation, peer_alias, alias_key(second), 1L)
        assertTrue(store.adopt_endorsed_identity(first_conversation, peer_alias, alias_key(new_source()), 2L))

        store.drop_reverted_changes(peer_alias)

        assertTrue(store.has_pending_change(peer_alias))
    }

    @Test
    fun `the source of a notice is kept across a restart`() = runTest {
        val (_, second) = pin_for_notice()
        store.flag_identity_change(first_conversation, peer_alias, alias_key(second), 1L)

        val reopened = RatchetIdentityPinStore(mockk(relaxed = true), session_key_store)

        assertTrue(reopened.unacknowledged_changes.value.single().revertible)
    }
}
