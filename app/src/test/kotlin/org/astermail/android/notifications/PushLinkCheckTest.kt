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

package org.astermail.android.notifications

import android.content.Context
import android.content.SharedPreferences
import androidx.work.ListenableWorker.Result
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.mail.MailApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushLinkCheckTest {

    @After
    fun tear_down() {
        unmockkAll()
    }

    @Test
    fun `a signed in link on the current network is kept`() {
        assertTrue(link_usable(true, 7L, 7L, 25_000L))
    }

    @Test
    fun `a link opened on another network is replaced`() {
        assertFalse(link_usable(true, 7L, 8L, 1_000L))
    }

    @Test
    fun `a link that went silent is replaced`() {
        assertFalse(link_usable(true, 7L, 7L, LINK_SILENCE_LIMIT_MS))
    }

    @Test
    fun `a link that never signed in is replaced`() {
        assertFalse(link_usable(false, 7L, 7L, 0L))
    }

    @Test
    fun `an unknown network does not drop a live link`() {
        assertTrue(link_usable(true, null, 7L, 0L))
        assertTrue(link_usable(true, 7L, null, 0L))
    }

    @Test
    fun `only the network that carried the link closes it`() {
        assertTrue(lost_open_link(7L, 7L))
        assertFalse(lost_open_link(7L, 8L))
        assertTrue(lost_open_link(null, 8L))
    }

    @Test
    fun `short reconnect waits keep the phone awake and long ones do not`() {
        assertEquals(25_000L, reconnect_awake_ms(5_000L))
        assertNull(reconnect_awake_ms(RECONNECT_AWAKE_LIMIT_MS + 1L))
    }

    private fun prefs_with(unread: Int): SharedPreferences {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.contains(any()) } returns true
        every { prefs.getInt(any(), any()) } returns unread
        every { prefs.getBoolean(any(), any()) } answers { secondArg() }
        return prefs
    }

    private fun check(cached_unread: Int, unread: Int): MailPollingWorker.Notifier {
        val context = mockk<Context>(relaxed = true)
        val prefs = prefs_with(cached_unread)
        every { context.getSharedPreferences(any(), any()) } returns prefs
        mockkObject(MailPollingWorker.Companion)
        every { MailPollingWorker.is_quiet_hours_now(any()) } returns false
        every { MailPollingWorker.schedule_next(any()) } returns Unit
        val api = mockk<MailApi>()
        coEvery { api.get_stats() } returns mockk(relaxed = true) {
            every { this@mockk.unread } returns unread
            every { notifiable } returns unread
        }
        val notifier = mockk<MailPollingWorker.Notifier>()
        coEvery { notifier.notify_for_new_mail(any(), any(), any(), any()) } returns true
        val result = runBlocking { MailPollingWorker.poll_and_notify(context, prefs, api, notifier) }
        assertEquals(Result.success(), result)
        return notifier
    }

    @Test
    fun `mail that arrived while disconnected is announced`() {
        val notifier = check(cached_unread = 3, unread = 5)
        coVerify(exactly = 1) { notifier.notify_for_new_mail(2, any(), 2, any()) }
    }

    @Test
    fun `reconnecting with nothing new stays quiet`() {
        val notifier = check(cached_unread = 5, unread = 5)
        coVerify(exactly = 0) { notifier.notify_for_new_mail(any(), any(), any(), any()) }
    }

    @Test
    fun a_late_end_of_an_older_session_does_not_end_the_newer_one() {
        assertTrue(has_newer_session(ended = "old", saved = "new"))
        assertFalse(has_newer_session(ended = "old", saved = "old"))
        assertFalse(has_newer_session(ended = "old", saved = null))
        assertFalse(has_newer_session(ended = null, saved = ""))
    }
}
