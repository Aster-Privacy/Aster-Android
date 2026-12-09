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

package org.astermail.android.mail

import org.astermail.android.api.mail.MailThread
import org.astermail.android.api.mail.ThreadMessageItem
import org.astermail.android.api.mail.ThreadWithMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadPagingTest {

    private fun stamp(n: Int): String = java.time.Instant.ofEpochSecond(1_700_000_000L + n * 60L).toString()

    private fun row(n: Int) = ThreadMessageDecrypted(
        id = "m_$n",
        sender_name = "",
        sender_email = "",
        to_label = "",
        timestamp = stamp(n),
        body_text = "",
        body_html = null,
        is_encrypted = false,
        is_read = true,
        raw_item = ThreadMessageItem(id = "m_$n", message_ts = stamp(n)),
    )

    private fun page(range: IntRange, total: Int, has_more: Boolean, cursor: String?) = ThreadWithMessages(
        thread = MailThread(thread_token = "t", message_count = total, created_at = stamp(1), latest_ts = stamp(total)),
        messages = range.map { ThreadMessageItem(id = "m_$it", message_ts = stamp(it)) },
        has_more = has_more,
        next_cursor = cursor,
    )

    @Test
    fun `page limit is fifty and honors the low network cap`() {
        assertEquals(50, thread_page_limit(null))
        assertEquals(4, thread_page_limit(4))
        assertEquals(50, thread_page_limit(500))
    }

    @Test
    fun `newest page is not mistaken for an oldest first page`() {
        assertFalse(is_oldest_first_page(page(9317..9366, 9366, true, "c")))
        assertTrue(is_oldest_first_page(page(1..50, 9366, true, "c")))
        assertFalse(is_oldest_first_page(page(1..50, 9366, false, null)))
    }

    @Test
    fun `older rows are prepended in order without duplicates`() {
        val current = (51..100).map { row(it) }
        val fresh = (1..51).map { row(it) } + row(50)

        val merged = merge_paged_messages(current, fresh, loads_newer = false)

        assertEquals((1..100).map { "m_$it" }, merged.map { it.id })
    }

    @Test
    fun `newer rows are appended for an oldest first backend`() {
        val merged = merge_paged_messages((1..50).map { row(it) }, (50..60).map { row(it) }, loads_newer = true)

        assertEquals((1..60).map { "m_$it" }, merged.map { it.id })
    }

    @Test
    fun `merge with nothing new returns the same list`() {
        val current = (1..3).map { row(it) }

        assertSame(current, merge_paged_messages(current, listOf(row(2)), loads_newer = false))
    }

    @Test
    fun `revalidate keeps rows that came from older pages`() {
        val current = (1..100).map { row(it) }
        val revalidated = (51..101).map { row(it) }

        val kept = keep_paged_rows(current, revalidated, (1..50).map { "m_$it" }.toSet(), loads_newer = false)

        assertEquals((1..101).map { "m_$it" }, kept.map { it.id })
        assertSame(revalidated, keep_paged_rows(current, revalidated, emptySet(), loads_newer = false))
    }

    @Test
    fun `revalidate keeps the row that slid out of the newest page after paging`() {
        val current = (1..100).map { row(it) }
        val revalidated = (52..101).map { row(it) }

        val kept = keep_paged_rows(current, revalidated, (1..50).map { "m_$it" }.toSet(), loads_newer = false)

        assertEquals((1..101).map { "m_$it" }, kept.map { it.id })
    }

    @Test
    fun `page state hands out each cursor once`() {
        val state = ThreadPageState.from_first_page(page(51..100, 100, true, "c1"))

        assertEquals("c1", state.claim())
        assertNull(state.claim())
        state.advance(page(1..50, 100, true, "c1"), added = 50)
        assertFalse(state.has_more)
        assertNull(state.claim())
    }

    @Test
    fun `page state stops when a page adds nothing`() {
        val state = ThreadPageState.from_first_page(page(51..100, 100, true, "c1"))

        state.claim()
        state.advance(page(51..100, 100, true, "c2"), added = 0)

        assertFalse(state.has_more)
        assertNull(state.claim())
    }

    @Test
    fun `released cursor can be claimed again after a failure`() {
        val state = ThreadPageState.from_first_page(page(51..100, 100, true, "c1"))

        val claimed = state.claim()!!
        state.release(claimed)

        assertEquals("c1", state.claim())
    }
}
