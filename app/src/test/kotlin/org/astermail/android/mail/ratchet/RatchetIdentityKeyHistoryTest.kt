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
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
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

class RatchetIdentityKeyHistoryTest {

    private val values = mutableMapOf<String, Any?>()
    private val conversation_id = "conv-peer"
    private val peer = "peer@astermail.org"

    private fun fake_prefs(): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.putBoolean(any(), any()) } answers {
            values[firstArg()] = secondArg<Boolean>()
            editor
        }
        every { editor.putInt(any(), any()) } answers {
            values[firstArg()] = secondArg<Int>()
            editor
        }
        every { editor.putLong(any(), any()) } answers {
            values[firstArg()] = secondArg<Long>()
            editor
        }
        every { editor.remove(any()) } answers {
            values.remove(firstArg<String>())
            editor
        }
        every { editor.clear() } answers {
            values.clear()
            editor
        }
        every { editor.commit() } returns true
        every { editor.apply() } returns Unit
        val prefs = mockk<SharedPreferences>()
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers {
            values[firstArg()] as? String ?: secondArg<String?>()
        }
        every { prefs.getBoolean(any(), any()) } answers {
            values[firstArg()] as? Boolean ?: secondArg<Boolean>()
        }
        every { prefs.getInt(any(), any()) } answers {
            values[firstArg()] as? Int ?: secondArg<Int>()
        }
        every { prefs.getLong(any(), any()) } answers {
            values[firstArg()] as? Long ?: secondArg<Long>()
        }
        every { prefs.contains(any()) } answers { values.containsKey(firstArg<String>()) }
        every { prefs.all } answers { values.toMap() }
        return prefs
    }

    private fun open_store(): RatchetIdentityPinStore =
        RatchetIdentityPinStore(mockk(relaxed = true), SessionKeyStore(null))

    private fun new_key(): String = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

    @Before
    fun setup() {
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns fake_prefs()
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
    }

    @After
    fun teardown() {
        unmockkObject(SecurePrefs)
        unmockkStatic(Base64::class)
    }

    @Test
    fun `a pin moved by an earlier build keeps its replaced key from returning`() = runTest {
        val first = new_key()
        val second = new_key()
        val store = open_store()
        val first_fp = checkNotNull(store.fingerprint_of(first))
        val second_fp = checkNotNull(store.fingerprint_of(second))
        values["pin_$conversation_id"] = second_fp
        values["pending_identity_changes"] = JSONArray()
            .put(
                JSONObject()
                    .put("c", conversation_id)
                    .put("s", peer)
                    .put("p", first_fp)
                    .put("n", second_fp)
                    .put("t", 1L),
            )
            .toString()
        val reopened = open_store()

        assertEquals(listOf(first_fp), reopened.retired_fingerprints(conversation_id))
        assertTrue(reopened.has_identity_history(conversation_id))
        assertFalse(reopened.adopt_endorsed_identity(conversation_id, peer, first, 2L))
        assertEquals(second_fp, reopened.pinned_fingerprint(conversation_id))
    }

    @Test
    fun `acknowledging a change keeps the replaced key retired`() = runTest {
        val first = new_key()
        val second = new_key()
        val store = open_store()
        store.pin_if_absent(conversation_id, peer, first)
        assertTrue(store.adopt_endorsed_identity(conversation_id, peer, second, 1L))

        store.acknowledge_sender(peer)

        assertTrue(store.unacknowledged_changes.value.isEmpty())
        assertEquals(listOf(store.fingerprint_of(first)), store.retired_fingerprints(conversation_id))
        assertFalse(store.adopt_endorsed_identity(conversation_id, peer, first, 2L))
        assertEquals(store.fingerprint_of(second), store.pinned_fingerprint(conversation_id))
        assertTrue(open_store().retired_fingerprints(conversation_id).contains(store.fingerprint_of(first)))
    }

    @Test
    fun `a key the user confirms for a new conversation counts as history`() = runTest {
        val earlier = new_key()
        val confirmed = new_key()
        val store = open_store()
        store.remember_sender_identity(peer, earlier)
        assertNull(store.pinned_fingerprint(conversation_id))
        store.flag_sender_rotation(conversation_id, peer, confirmed, 1L)

        store.acknowledge_sender(peer)

        assertEquals(store.fingerprint_of(confirmed), store.pinned_fingerprint(conversation_id))
        assertTrue(store.has_identity_history(conversation_id))
        assertEquals(true, values["confirmed_$conversation_id"])
        assertFalse(store.adopt_endorsed_identity(conversation_id, peer, earlier, 2L))
    }

    @Test
    fun `an honest rotation moves the pin and retires the old key`() = runTest {
        val first = new_key()
        val second = new_key()
        val store = open_store()
        store.pin_if_absent(conversation_id, peer, first)
        val first_fp = store.fingerprint_of(first)

        assertTrue(store.retired_fingerprints(conversation_id).isEmpty())
        assertFalse(store.has_identity_history(conversation_id))
        val basis = RatchetIdentityPinRules.entry_endorsement_basis(
            pinned_fingerprint = store.pinned_fingerprint(conversation_id),
            remembered_fingerprints = store.remembered_sender_fingerprints(peer),
            retired_fingerprints = store.retired_fingerprints(conversation_id),
            has_history = store.has_identity_history(conversation_id),
            candidate_fingerprint = store.fingerprint_of(second),
        )
        assertNotNull(basis)
        assertEquals(listOf(first_fp), basis!!.endorsers)

        assertTrue(store.adopt_endorsed_identity(conversation_id, peer, second, 1L))
        assertEquals(store.fingerprint_of(second), store.pinned_fingerprint(conversation_id))
        assertEquals(listOf(first_fp), store.retired_fingerprints(conversation_id))
    }

    @Test
    fun `two rotations while offline move the pin to the newest key`() = runTest {
        val first = new_key()
        val second = new_key()
        val third = new_key()
        val store = open_store()
        store.pin_if_absent(conversation_id, peer, first)

        assertTrue(store.adopt_endorsed_identity(conversation_id, peer, third, 1L))

        assertEquals(store.fingerprint_of(third), store.pinned_fingerprint(conversation_id))
        assertEquals(listOf(store.fingerprint_of(first)), store.retired_fingerprints(conversation_id))
        val basis = RatchetIdentityPinRules.entry_endorsement_basis(
            pinned_fingerprint = store.pinned_fingerprint(conversation_id),
            remembered_fingerprints = store.remembered_sender_fingerprints(peer),
            retired_fingerprints = store.retired_fingerprints(conversation_id),
            has_history = store.has_identity_history(conversation_id),
            candidate_fingerprint = store.fingerprint_of(second),
        )
        assertEquals(listOf(store.fingerprint_of(third)), basis?.endorsers)
        assertEquals(emptyList<String>(), basis?.account_fingerprints)
    }

    @Test
    fun `replacing the own pin retires the earlier key and refuses it again`() = runTest {
        val first = new_key()
        val second = new_key()
        val store = open_store()
        store.pin_if_absent(conversation_id, peer, first)

        store.replace_pin(conversation_id, second, peer)

        assertEquals(listOf(store.fingerprint_of(first)), store.retired_fingerprints(conversation_id))
        assertTrue(runCatching { store.replace_pin(conversation_id, first, peer) }.isFailure)
        assertEquals(store.fingerprint_of(second), store.pinned_fingerprint(conversation_id))
        assertEquals(listOf(store.fingerprint_of(first)), store.retired_fingerprints(conversation_id, peer))
    }
}
