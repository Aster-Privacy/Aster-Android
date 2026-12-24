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
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetSessionArchiveTest {

    private val conversation = "conversation-token-abc"
    private val first_identity = "aWRlbnRpdHktYQ=="
    private val second_identity = "aWRlbnRpdHktYg=="
    private val third_identity = "aWRlbnRpdHktYw=="
    private val values = mutableMapOf<String, String?>()
    private lateinit var store: RatchetStateStore

    @Before
    fun set_up() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            val flags = secondArg<Int>()
            if (flags and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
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
        every { prefs.getString(any(), any()) } answers { values[firstArg()] ?: secondArg<String?>() }
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns prefs
        store = RatchetStateStore(mockk(relaxed = true), SessionKeyStore(null).also { it.put_user_id("user-1") })
    }

    @After
    fun tear_down() {
        unmockkObject(SecurePrefs)
        unmockkStatic(android.util.Base64::class)
    }

    private fun skipped(dh_public: String, message_number: Int) =
        SkippedMessageKey(
            dh_public = dh_public,
            message_number = message_number,
            message_key = "key-$dh_public-$message_number",
            timestamp = message_number.toLong(),
        )

    private fun session(
        name: String,
        identity: String?,
        epoch: Int = 0,
        created_at: Long = 1_000L,
        skipped_message_keys: List<SkippedMessageKey> = emptyList(),
        consumed_message_keys: List<ConsumedMessageKey> = emptyList(),
    ) = RatchetState(
        conversation_id = conversation,
        dh_keypair = RatchetDhKeyPair(public_key = "$name-local", secret_key = "$name-secret"),
        dh_remote_public = "$name-remote",
        root_key = "$name-root",
        chain_key_send = "$name-send",
        chain_key_recv = "$name-recv",
        epoch = epoch,
        skipped_message_keys = skipped_message_keys.toMutableList(),
        version = 2,
        created_at = created_at,
        updated_at = created_at,
        remote_identity_key = identity,
        consumed_message_keys = consumed_message_keys.toMutableList(),
    )

    private fun ids(state: RatchetState): List<String> =
        state.skipped_message_keys.map { "${it.dh_public}:${it.message_number}" }

    @Test
    fun a_replaced_session_is_kept_with_its_own_sender_and_keys() = runTest {
        val first = session("first", first_identity, skipped_message_keys = listOf(skipped("first-remote", 1)))
        val second = session("second", second_identity, created_at = 2_000L)
        store.save(first)

        store.save_replacing(first, second)

        val active = checkNotNull(store.load(conversation))
        assertEquals(second_identity, active.remote_identity_key)
        assertTrue(ids(active).isEmpty())
        val archived = store.load_archived(conversation).single()
        assertEquals(first_identity, archived.remote_identity_key)
        assertEquals(listOf("first-remote:1"), ids(archived))
    }

    @Test
    fun saving_the_same_session_archives_nothing() = runTest {
        val first = session("first", first_identity)
        store.save_replacing(first, first.copy(recv_message_number = 1))

        assertTrue(store.load_archived(conversation).isEmpty())
        assertEquals(1, checkNotNull(store.load(conversation)).recv_message_number)
    }

    @Test
    fun a_session_that_becomes_active_again_leaves_the_archive() = runTest {
        val first = session("first", first_identity)
        val second = session("second", second_identity, created_at = 2_000L)
        store.save_replacing(first, second)

        store.save_replacing(second, first)

        assertEquals(listOf(second_identity), store.load_archived(conversation).map { it.remote_identity_key })
    }

    @Test
    fun an_archived_copy_with_a_higher_epoch_is_kept() = runTest {
        store.archive(session("later", first_identity, epoch = 5))
        store.archive(session("earlier", first_identity, epoch = 3))
        store.archive(session("earlier", first_identity, epoch = 3), keep_progress = true)

        val archived = store.load_archived(conversation).single()
        assertEquals(5, archived.epoch)
        assertEquals("later-root", archived.root_key)
    }

    @Test
    fun a_used_key_does_not_return_to_an_archived_session() = runTest {
        val before = session(
            "first",
            first_identity,
            skipped_message_keys = listOf(skipped("first-old", 1), skipped("first-old", 2)),
        )
        val after = session(
            "first",
            first_identity,
            skipped_message_keys = listOf(skipped("first-old", 2)),
            consumed_message_keys = listOf(ConsumedMessageKey("first-old", 1)),
        )
        store.archive(after)

        store.archive(before, keep_progress = true)

        assertEquals(listOf("first-old:2"), ids(store.load_archived(conversation).single()))
    }

    @Test
    fun only_the_two_latest_replaced_sessions_are_kept() = runTest {
        store.archive(session("first", first_identity))
        store.archive(session("second", second_identity, created_at = 2_000L))
        store.archive(session("third", third_identity, created_at = 3_000L))

        assertEquals(
            listOf(third_identity, second_identity),
            store.load_archived(conversation).map { it.remote_identity_key },
        )
    }

    @Test
    fun deleting_a_conversation_removes_its_archived_sessions() = runTest {
        val first = session("first", first_identity)
        store.save_replacing(first, session("second", second_identity, created_at = 2_000L))

        store.delete(conversation)

        assertNull(store.load(conversation))
        assertTrue(store.load_archived(conversation).isEmpty())
    }
}
