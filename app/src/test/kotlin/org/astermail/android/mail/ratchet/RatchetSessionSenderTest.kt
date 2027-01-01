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

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetSessionSenderTest {

    private val conversation = "conversation-token-abc"
    private val first_identity = "aWRlbnRpdHktYQ=="
    private val second_identity = "aWRlbnRpdHktYg=="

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
    }

    @After
    fun tear_down() {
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
    fun a_kept_server_session_keeps_its_own_sender_and_keys() {
        val local = session("first", first_identity, skipped_message_keys = listOf(skipped("first-remote", 1)))
            .copy(session_binding = "first-binding")
        val server = session(
            "second",
            second_identity,
            epoch = 1,
            created_at = 2_000L,
            skipped_message_keys = listOf(skipped("second-remote", 2)),
        )

        val merged = RatchetStateMerge.merge(local, server)

        assertEquals("second-root", merged.root_key)
        assertEquals(second_identity, merged.remote_identity_key)
        assertNull(merged.session_binding)
        assertEquals(listOf("second-remote:2"), ids(merged))
    }

    @Test
    fun a_kept_local_session_does_not_take_keys_of_another_sender() {
        val local = session(
            "first",
            first_identity,
            epoch = 1,
            skipped_message_keys = listOf(skipped("first-remote", 1)),
        )
        val server = session("second", second_identity, skipped_message_keys = listOf(skipped("second-remote", 2)))
            .copy(session_binding = "second-binding")

        val merged = RatchetStateMerge.merge(local, server)

        assertEquals("first-root", merged.root_key)
        assertEquals(first_identity, merged.remote_identity_key)
        assertNull(merged.session_binding)
        assertEquals(listOf("first-remote:1"), ids(merged))
    }

    @Test
    fun an_unknown_sender_stays_unknown_after_a_merge() {
        val known = session("first", first_identity, skipped_message_keys = listOf(skipped("first-remote", 1)))
        val unknown = session("second", null, epoch = 1, created_at = 2_000L)

        val server_kept = RatchetStateMerge.merge(known, unknown)
        val local_kept = RatchetStateMerge.merge(unknown, known)

        assertNull(server_kept.remote_identity_key)
        assertTrue(ids(server_kept).isEmpty())
        assertNull(local_kept.remote_identity_key)
        assertTrue(ids(local_kept).isEmpty())
    }

    @Test
    fun a_kept_server_session_only_brings_keys_this_device_has_not_used() {
        val local = session(
            "first",
            first_identity,
            consumed_message_keys = listOf(ConsumedMessageKey("second-remote", 1)),
        )
        val server = session(
            "second",
            second_identity,
            epoch = 1,
            created_at = 2_000L,
            skipped_message_keys = listOf(skipped("second-remote", 1), skipped("second-remote", 2)),
        )

        val merged = RatchetStateMerge.merge(local, server)

        assertEquals(second_identity, merged.remote_identity_key)
        assertEquals(listOf("second-remote:2"), ids(merged))
    }

    @Test
    fun a_merge_hands_back_the_session_it_leaves_behind() {
        val older = session("first", first_identity, consumed_message_keys = listOf(ConsumedMessageKey("second-old", 1)))
        val newer = session(
            "second",
            second_identity,
            epoch = 1,
            created_at = 2_000L,
            skipped_message_keys = listOf(skipped("second-old", 1), skipped("second-old", 2)),
        )

        assertSame(older, RatchetStateMerge.session_left_by_merge(older, newer))

        val kept = older.copy(epoch = 2, created_at = 3_000L)
        val left = checkNotNull(RatchetStateMerge.session_left_by_merge(kept, newer))
        assertEquals(second_identity, left.remote_identity_key)
        assertEquals(listOf("second-old:2"), ids(left))
    }

    @Test
    fun a_merge_leaves_nothing_behind_for_the_same_sender() {
        val local = session("first", first_identity)

        assertNull(RatchetStateMerge.session_left_by_merge(local, local.copy(send_message_number = 3)))
        assertNull(RatchetStateMerge.session_left_by_merge(local, session("second", first_identity, epoch = 1)))
    }

    @Test
    fun a_newer_session_beats_an_older_one_with_more_steps() {
        val older = session("first", first_identity, epoch = 5)
        val newer = session("second", first_identity, epoch = 1, created_at = 2_000L)

        assertEquals("second-root", RatchetStateMerge.merge(newer, older).root_key)
        assertEquals("second-root", RatchetStateMerge.merge(older, newer).root_key)
        assertEquals("second-root", RatchetStateMerge.merge(older, newer, remote_versioned = false).root_key)

        val left = checkNotNull(RatchetStateMerge.session_left_by_merge(newer, older))
        assertEquals("first-root", left.root_key)
    }

    @Test
    fun a_shared_session_binding_or_a_missing_creation_time_keeps_the_step_order() {
        val first = session("first", first_identity, epoch = 1, created_at = 2_000L)
            .copy(session_binding = "binding")
        val second = session("second", first_identity, epoch = 5).copy(session_binding = "binding")
        val undated = session("third", first_identity, epoch = 1, created_at = 0L)

        assertEquals("second-root", RatchetStateMerge.merge(first, second).root_key)
        assertEquals("second-root", RatchetStateMerge.merge(undated, second).root_key)

        val newer = session("fourth", first_identity, epoch = 1, created_at = 2_000L)
        val used = session("fifth", first_identity, epoch = 5).copy(updated_at = 3_000L)

        assertEquals("fifth-root", RatchetStateMerge.merge(newer, used).root_key)

        val ahead = session("sixth", first_identity, epoch = 1, created_at = 9_999_999_999_999L)

        assertEquals("second-root", RatchetStateMerge.merge(ahead, second).root_key)
    }

    @Test
    fun sessions_of_the_same_sender_still_share_their_keys() {
        val local = session("first", first_identity, skipped_message_keys = listOf(skipped("first-remote", 1)))
        val server = session(
            "second",
            first_identity,
            epoch = 1,
            created_at = 2_000L,
            skipped_message_keys = listOf(skipped("second-remote", 2)),
        )

        val merged = RatchetStateMerge.merge(local, server)

        assertEquals("second-root", merged.root_key)
        assertEquals(first_identity, merged.remote_identity_key)
        assertEquals(listOf("first-remote:1", "second-remote:2"), ids(merged))
    }

    @Test
    fun copies_of_the_same_session_still_fill_in_what_the_other_knows() {
        val local = session("first", null, skipped_message_keys = listOf(skipped("first-old", 1)))
        val server = session("first", first_identity, skipped_message_keys = listOf(skipped("first-old", 2)))
            .copy(session_binding = "first-binding")

        val merged = RatchetStateMerge.merge(local, server)

        assertEquals(first_identity, merged.remote_identity_key)
        assertEquals("first-binding", merged.session_binding)
        assertEquals(listOf("first-old:1", "first-old:2"), ids(merged))
    }

    @Test
    fun a_session_sender_is_matched_by_identity_and_then_by_creation_time() {
        val known = session("first", first_identity)

        assertTrue(RatchetStateMerge.shares_session_sender(known, session("second", first_identity, created_at = 2_000L)))
        assertFalse(RatchetStateMerge.shares_session_sender(known, session("second", second_identity)))
        assertTrue(RatchetStateMerge.shares_session_sender(known, session("second", null)))
        assertFalse(RatchetStateMerge.shares_session_sender(known, session("second", null, created_at = 2_000L)))
        assertFalse(
            RatchetStateMerge.shares_session_sender(
                session("first", null, created_at = 0L),
                session("second", null, created_at = 0L),
            ),
        )
    }

    @Test
    fun an_archived_session_becomes_active_only_when_it_started_later() {
        val active = session("first", first_identity, created_at = 2_000L)

        assertFalse(
            RatchetStateMerge.archived_session_supersedes(session("second", second_identity, created_at = 1_000L), active),
        )
        assertFalse(
            RatchetStateMerge.archived_session_supersedes(session("second", second_identity, created_at = 2_000L), active),
        )
        assertTrue(
            RatchetStateMerge.archived_session_supersedes(session("second", second_identity, created_at = 2_001L), active),
        )
        assertTrue(RatchetStateMerge.archived_session_supersedes(active, null))
    }
}
