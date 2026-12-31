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

package org.astermail.android.notifications

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.EntryPointAccessors
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.astermail.android.mail.MailRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class notification_single_entry_test {

    private val longs = mutableMapOf<String, Long>()
    private val context = mockk<Context>(relaxed = true)
    private val now = System.currentTimeMillis()

    @Before
    fun set_up() {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.getString(any(), any()) } answers { secondArg() }
        every { prefs.getStringSet(any(), any()) } answers { secondArg() }
        every { prefs.getInt(any(), any()) } answers { secondArg() }
        every { prefs.getBoolean(any(), any()) } answers { secondArg() }
        every { prefs.getLong(any(), any()) } answers { longs[firstArg()] ?: secondArg() }
        every { context.getSharedPreferences(any(), any()) } returns prefs
        every { context.applicationContext } returns context
        val entry = mockk<MailPollingWorker.MailRepositoryEntryPoint>()
        every { entry.app_lock_store().hides_notification_content() } returns false
        every { entry.mail_repository() } returns mockk<MailRepository>()
        mockkStatic(EntryPointAccessors::class)
        every {
            EntryPointAccessors.fromApplication(any(), MailPollingWorker.MailRepositoryEntryPoint::class.java)
        } returns entry
        mockkObject(MailPollingWorker.Companion)
        every { MailPollingWorker.show_generic(any(), any(), any()) } returns false
    }

    @After
    fun tear_down() = unmockkAll()

    private fun last_message(at_ms: Long) {
        longs[MailPollingWorker.KEY_LAST_MESSAGE_NOTIFY_MS] = at_ms
    }

    @Test
    fun a_failed_check_adds_nothing_when_the_mail_was_already_announced() = runTest {
        last_message(now - 150_000L)
        val handled = MailPollingWorker.Notifier(context).notify_for_new_mail(1, trigger_ms = now - 151_000L)
        assertFalse(handled)
        verify(exactly = 0) { MailPollingWorker.show_generic(any(), any(), any()) }
    }

    @Test
    fun a_failed_check_still_alerts_for_mail_nobody_announced() = runTest {
        last_message(now - 3_600_000L)
        MailPollingWorker.Notifier(context).notify_for_new_mail(1, trigger_ms = now - 151_000L)
        verify(exactly = 1) { MailPollingWorker.show_generic(any(), any(), any()) }
    }

    @Test
    fun an_alert_covers_the_push_it_answers_and_no_later_one() {
        assertTrue(MailPollingWorker.is_trigger_covered(last_message_ms = now, trigger_ms = now - 200_000L))
        assertTrue(MailPollingWorker.is_trigger_covered(last_message_ms = now - 5_000L, trigger_ms = now))
        assertFalse(MailPollingWorker.is_trigger_covered(last_message_ms = now - 90_000L, trigger_ms = now))
        assertFalse(MailPollingWorker.is_trigger_covered(last_message_ms = 0L, trigger_ms = now))
    }

    @Test
    fun a_leftover_alert_is_answered_only_by_mail_from_the_same_moment() {
        assertTrue(MailPollingWorker.is_generic_answered(now, listOf(now - 120_000L)))
        assertFalse(MailPollingWorker.is_generic_answered(now, listOf(now - 3_600_000L)))
        assertFalse(MailPollingWorker.is_generic_answered(now, listOf(now + 1_000L)))
        assertFalse(MailPollingWorker.is_generic_answered(now, emptyList()))
        assertFalse(MailPollingWorker.is_generic_answered(0L, listOf(now)))
        assertEquals(10L * 60L * 1000L, MailPollingWorker.GENERIC_ALERT_COVER_MS)
    }
}
