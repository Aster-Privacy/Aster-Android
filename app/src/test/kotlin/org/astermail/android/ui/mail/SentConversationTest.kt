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

package org.astermail.android.ui.mail

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SentConversationTest {
    private val me = conversation_sender("Adam Reed", "adam@example.com", is_own = true)
    private val jesper = conversation_sender("Jesper Holm", "jesper@example.org", is_own = false)

    private fun target(count: Int) = listOf(sent_conversation_target("t1", count))

    @Test
    fun a_replied_conversation_names_both_sides() {
        assertEquals("me, Jesper", sent_conversation_title(listOf(me, jesper, me), "me"))
    }

    @Test
    fun a_conversation_with_only_own_messages_keeps_the_recipient_title() {
        assertNull(sent_conversation_title(listOf(me, me), "me"))
    }

    @Test
    fun a_long_conversation_is_shortened() {
        val mia = conversation_sender("Mia", "mia@example.org", is_own = false)
        val noor = conversation_sender("Noor", "noor@example.org", is_own = false)

        assertEquals("me .. Mia, Noor", sent_conversation_title(listOf(me, jesper, mia, noor), "me"))
    }

    @Test
    fun a_stale_cache_is_refreshed_with_the_reply() = runBlocking {
        val store = sent_conversation_store()

        store.resolve(
            targets = target(2),
            cached = { conversation_snapshot(1, listOf(me)) },
            fetched = { conversation_snapshot(2, listOf(me, jesper)) },
        )

        assertEquals(listOf(me, jesper), store.entries.value["t1"])
    }

    @Test
    fun a_complete_cache_needs_no_fetch() = runBlocking {
        val store = sent_conversation_store()
        var fetches = 0

        store.resolve(
            targets = target(2),
            cached = { conversation_snapshot(2, listOf(me, jesper)) },
            fetched = { fetches++; null },
        )

        assertEquals(0, fetches)
        assertEquals(listOf(me, jesper), store.entries.value["t1"])
    }

    @Test
    fun a_failed_fetch_is_retried() = runBlocking {
        val store = sent_conversation_store()
        store.resolve(target(2), cached = { null }, fetched = { null })

        store.resolve(target(2), cached = { null }, fetched = { conversation_snapshot(2, listOf(me, jesper)) })

        assertEquals(listOf(me, jesper), store.entries.value["t1"])
    }
}
