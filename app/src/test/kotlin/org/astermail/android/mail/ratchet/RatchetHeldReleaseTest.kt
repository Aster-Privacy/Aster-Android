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
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.astermail.android.storage.SecurePrefs
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

class RatchetHeldReleaseTest {

    private val stored = linkedMapOf<String, String>()
    private val sender = "peer@aster.cx"
    private val conversation = "conv-held"
    private val other_conversation = "conv-elsewhere"
    private lateinit var cache: RatchetPlaintextCache
    private lateinit var identity_pins: RatchetIdentityPinStore
    private lateinit var decryptor: RatchetDecryptor

    private fun fake_prefs(): SharedPreferences {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.getString(any(), any()) } answers { stored[firstArg()] ?: secondArg() }
        every { prefs.all } answers { stored.toMap() }
        every { prefs.edit() } answers {
            val editor = mockk<SharedPreferences.Editor>(relaxed = true)
            val puts = linkedMapOf<String, String>()
            val removes = mutableListOf<String>()
            var cleared = false
            every { editor.putString(any(), any()) } answers {
                puts[firstArg()] = secondArg()
                editor
            }
            every { editor.remove(any()) } answers {
                removes.add(firstArg())
                editor
            }
            every { editor.clear() } answers {
                cleared = true
                editor
            }
            every { editor.commit() } answers {
                if (cleared) stored.clear()
                removes.forEach { stored.remove(it) }
                stored.putAll(puts)
                true
            }
            editor
        }
        return prefs
    }

    @Before
    fun set_up() {
        stored.clear()
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns fake_prefs()
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        every { state_store.derive_state_encryption_key() } answers { ByteArray(32) { 3 } }
        every { state_store.state_encryption_key_candidates() } answers { listOf(ByteArray(32) { 3 }) }
        cache = RatchetPlaintextCache(mockk(relaxed = true), state_store)
        identity_pins = mockk(relaxed = true)
        every { identity_pins.fingerprint_of(any()) } answers { "fp-" + firstArg<String>() }
        every { identity_pins.pinned_fingerprint(conversation) } returns "fp-new-key"
        every { identity_pins.pinned_fingerprint(other_conversation) } returns "fp-new-key"
        decryptor = RatchetDecryptor(
            state_store = state_store,
            session_key_store = mockk(relaxed = true),
            ratchet_api = mockk(relaxed = true),
            syncer = mockk(relaxed = true),
            conversation_locks = ConversationLocks(),
            auth_repository = dagger.Lazy { mockk(relaxed = true) },
            identity_pins = identity_pins,
            plaintext_cache = cache,
            escrow = mockk(relaxed = true),
            address_directory = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            lane_replay_vault = mockk(relaxed = true),
            lane_key_store = mockk(relaxed = true),
        )
    }

    @After
    fun tear_down() {
        unmockkObject(SecurePrefs)
        unmockkStatic(android.util.Base64::class)
    }

    private suspend fun invoke_private(name: String, args: List<Any?>): Any? {
        val method = RatchetDecryptor::class.java.declaredMethods.first {
            it.name == name && it.parameterCount == args.size + 1
        }
        method.isAccessible = true
        return suspendCoroutineUninterceptedOrReturn<Any?> { cont ->
            method.invoke(decryptor, *(args + cont).toTypedArray())
        }
    }

    private suspend fun cache_held(message_id: String, conversation_id: String, opening_key: String, key_held: Boolean) {
        invoke_private(
            "cache_plaintext",
            listOf(
                message_id,
                "body of $message_id",
                false,
                true,
                PlaintextBinding(sender, conversation_id),
                false,
                false,
                true,
                opening_key,
                key_held,
            ),
        )
    }

    private suspend fun release(changes: List<IdentityChange>) {
        invoke_private("release_acknowledged", listOf(changes))
    }

    private fun accepted(conversation_id: String, current: String): IdentityChange =
        IdentityChange(conversation_id, sender, "fp-old-key", current, 1L)

    @Test
    fun `mail held for an accepted key change is released and other held mail stays held`() = runTest {
        cache_held("changed", conversation, "new-key", key_held = true)
        cache_held("stranger", conversation, "stranger-key", key_held = true)
        cache_held("capped", conversation, "new-key", key_held = false)
        cache_held("elsewhere", other_conversation, "new-key", key_held = true)
        listOf("changed", "stranger", "capped", "elsewhere").forEach {
            assertTrue(cache.is_sender_held(it))
            assertTrue(cache.is_sender_unconfirmed(it))
        }

        release(listOf(accepted(conversation, "fp-new-key")))

        assertFalse(cache.is_sender_held("changed"))
        assertFalse(cache.is_sender_unconfirmed("changed"))
        listOf("stranger", "capped", "elsewhere").forEach {
            assertTrue(cache.is_sender_held(it))
            assertTrue(cache.is_sender_unconfirmed(it))
        }
    }

    @Test
    fun `held mail stays held when the accepted key is no longer the pinned key`() = runTest {
        cache_held("changed", conversation, "new-key", key_held = true)
        every { identity_pins.pinned_fingerprint(conversation) } returns "fp-later-key"

        release(listOf(accepted(conversation, "fp-new-key")))

        assertTrue(cache.is_sender_held("changed"))
        assertTrue(cache.is_sender_unconfirmed("changed"))
        every { identity_pins.pinned_fingerprint(conversation) } returns "fp-new-key"
        release(listOf(accepted(conversation, "fp-new-key")))
        assertFalse(cache.is_sender_held("changed"))
    }
}
