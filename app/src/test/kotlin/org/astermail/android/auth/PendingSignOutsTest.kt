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

package org.astermail.android.auth

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import java.util.concurrent.TimeUnit
import org.astermail.android.storage.SecurePrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PendingSignOutsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private var now = 1_000_000L

    @Before
    fun set_up() {
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } answers {
            context.getSharedPreferences(secondArg<String>(), 0)
        }
    }

    @After
    fun tear_down() = unmockkAll()

    private fun store() = PendingSignOutStore(context) { now }

    @Test
    fun a_held_session_stays_until_it_is_removed() {
        store().hold(SignOutTokens("access", "refresh", "csrf", "one"))
        store().hold(SignOutTokens("other", null, null, "two"))

        val held = store().all().associateBy { it.id }
        assertEquals("access", held.getValue("one").access)
        assertEquals("refresh", held.getValue("one").refresh)
        assertEquals("csrf", held.getValue("one").csrf)
        assertEquals(null, held.getValue("two").refresh)

        store().remove("one")
        assertEquals(listOf("two"), store().all().map { it.id })
    }

    @Test
    fun renewed_tokens_replace_only_a_session_that_is_still_held() {
        store().hold(SignOutTokens("access", "refresh", "csrf", "one"))
        store().update(SignOutTokens("access-2", "refresh-2", "csrf-2", "one"))
        store().update(SignOutTokens("late", "late", "late", "gone"))

        val held = store().all().single()
        assertEquals("one", held.id)
        assertEquals("access-2", held.access)
        assertEquals("refresh-2", held.refresh)
        assertEquals("csrf-2", held.csrf)
    }

    @Test
    fun a_session_is_dropped_after_thirty_days_even_when_its_tokens_were_renewed() {
        store().hold(SignOutTokens("access", "refresh", "csrf", "one"))
        now += TimeUnit.DAYS.toMillis(29)
        store().update(SignOutTokens("access-2", "refresh-2", "csrf-2", "one"))
        assertEquals(1, store().all().size)
        now += TimeUnit.DAYS.toMillis(2)
        assertTrue(store().all().isEmpty())
    }

    @Test
    fun a_session_held_under_a_later_clock_is_kept_and_still_dropped_after_thirty_days() {
        val start = now
        now += TimeUnit.DAYS.toMillis(400)
        store().hold(SignOutTokens("access", "refresh", "csrf", "one"))
        now = start
        assertEquals(listOf("one"), store().all().map { it.id })
        now += TimeUnit.DAYS.toMillis(29)
        assertEquals(listOf("one"), store().all().map { it.id })
        now += TimeUnit.DAYS.toMillis(2)
        assertTrue(store().all().isEmpty())
    }

    @Test
    fun renewed_tokens_do_not_carry_a_later_clock_forward() {
        val start = now
        now += TimeUnit.DAYS.toMillis(400)
        store().hold(SignOutTokens("access", "refresh", "csrf", "one"))
        now = start
        store().update(SignOutTokens("access-2", "refresh-2", "csrf-2", "one"))
        now += TimeUnit.DAYS.toMillis(31)
        assertTrue(store().all().isEmpty())
    }

    @Test
    fun a_small_clock_change_keeps_a_new_session() {
        store().hold(SignOutTokens("access", "refresh", "csrf", "one"))
        now -= TimeUnit.MINUTES.toMillis(5)
        assertEquals("access", store().all().single().access)
    }

    @Test
    fun each_held_session_has_its_own_work_and_never_replaces_another() {
        val manager = mockk<WorkManager>(relaxed = true)
        val names = mutableListOf<String>()
        val policies = mutableListOf<ExistingWorkPolicy>()
        every { manager.enqueueUniqueWork(capture(names), capture(policies), any<OneTimeWorkRequest>()) } returns
            mockk(relaxed = true)

        PendingSignOutWorker.enqueue(manager, "one")
        PendingSignOutWorker.enqueue(manager, "two")
        PendingSignOutWorker.enqueue(manager, "one")

        assertEquals(names[0], names[2])
        assertEquals(2, names.toSet().size)
        assertEquals(setOf(ExistingWorkPolicy.KEEP), policies.toSet())
        verify(exactly = 0) { manager.cancelUniqueWork(any()) }
    }
}
