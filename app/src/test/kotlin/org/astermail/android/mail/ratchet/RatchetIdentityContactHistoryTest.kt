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
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.AddressKeySource
import org.astermail.android.crypto.ratchet.RatchetCrypto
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
    private val first_conversation = "conv-first"
    private val second_conversation = "conv-second"
    private val peer_alias = "peer.side@aster.cx"
    private val own_address = "owner@astermail.org"

    private lateinit var ratchet_api: RatchetApi
    private lateinit var session_key_store: SessionKeyStore
    private lateinit var store: RatchetIdentityPinStore
    private lateinit var decryptor: RatchetDecryptor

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
        every { prefs.getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg<String?>() }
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
            listOf(String::class.java, String::class.java, String::class.java),
            listOf(conversation_id, peer_alias, key),
        ) as Boolean

    private suspend fun inbound_continuity(conversation_id: String, key: String): SenderIdentityContinuity =
        call_private(
            "sender_continuity",
            listOf(String::class.java, String::class.java, String::class.java, Boolean::class.javaPrimitiveType!!, String::class.java),
            listOf(conversation_id, peer_alias, key, false, own_address),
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
        store = RatchetIdentityPinStore(mockk(relaxed = true), SessionKeyStore(null))
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, store)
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
    fun `a contact moved by the account bundle refuses a further move until acknowledged`() = runTest {
        val account = new_source()
        val moved = new_source()
        val next = new_source()
        store.pin_if_absent(first_conversation, peer_alias, account.identity_public)
        serve_account(account)
        val by_account = entry_for(moved, emptyList())
        serve(by_account)
        assertTrue(rotation_accepted(first_conversation, by_account.kem_identity_key))
        assertEquals(fp(by_account.kem_identity_key), store.pinned_fingerprint(first_conversation))

        val onward = entry_for(next, listOf(moved))
        serve(onward)
        assertFalse(rotation_accepted(first_conversation, onward.kem_identity_key))
        assertEquals(fp(by_account.kem_identity_key), store.pinned_fingerprint(first_conversation))

        store.acknowledge_sender(peer_alias)
        assertTrue(rotation_accepted(first_conversation, onward.kem_identity_key))
        assertEquals(fp(onward.kem_identity_key), store.pinned_fingerprint(first_conversation))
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
    fun `a sighting of a replaced key raises no notice that could restore it`() = runTest {
        val first = new_source()
        val second = new_source()
        rotate_in_first_conversation(first, second)
        store.acknowledge_sender(peer_alias)
        assertTrue(store.unacknowledged_changes.value.isEmpty())

        store.flag_sender_rotation(first_conversation, peer_alias, alias_key(first), 2L)
        store.flag_identity_change(first_conversation, peer_alias, alias_key(first), 3L)
        store.flag_sender_rotation(second_conversation, peer_alias, alias_key(first), 4L)

        assertTrue(store.unacknowledged_changes.value.isEmpty())
        store.acknowledge_sender(peer_alias)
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
}
