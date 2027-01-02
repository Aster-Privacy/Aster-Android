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

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import dagger.hilt.android.EntryPointAccessors
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.astermail.android.contacts.sync.ContactSyncEntryPoint
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionSnapshotStore
import org.astermail.android.storage.StoredAccount
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MultiAccountBackgroundSyncTest {

    @Suppress("DEPRECATION")
    private class stub_resources(base: Resources) :
        Resources(base.assets, base.displayMetrics, base.configuration) {
        override fun getText(id: Int): CharSequence = "label"
        override fun getQuantityText(id: Int, quantity: Int): CharSequence = "label"
    }

    private class stub_context(base: Context) : ContextWrapper(base) {
        private val stubbed = stub_resources(base.resources)
        override fun getResources(): Resources = stubbed
        override fun getApplicationContext(): Context = this
    }

    private val active_id = "account-active"
    private val other_id = "account-other"
    private lateinit var application: Application
    private lateinit var push_prefs: SharedPreferences
    private lateinit var work_manager: WorkManager

    private fun reset_prefs_cache() {
        UnifiedPushState::class.java.getDeclaredField("secure_prefs").apply {
            isAccessible = true
            set(null, null)
        }
    }

    @Before
    fun set_up() {
        application = ApplicationProvider.getApplicationContext()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        (application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancelAll()
        application.getSharedPreferences("mail_polling_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        reset_prefs_cache()
        push_prefs = application.getSharedPreferences("test_push_prefs", Context.MODE_PRIVATE)
        push_prefs.edit().clear().commit()
        val token_prefs = application.getSharedPreferences("test_token_prefs", Context.MODE_PRIVATE)
        token_prefs.edit().clear().putString("access_token", "access").putString("refresh_token", "refresh").commit()
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } answers {
            if (secondArg<String>() == "aster_tokens_v1") token_prefs else push_prefs
        }
        val account_store = mockk<AccountStore>(relaxed = true)
        every { account_store.get_all() } returns listOf(
            StoredAccount(id = active_id, email = "active@example.test", added_at = 1L),
            StoredAccount(id = other_id, email = "other@example.test", added_at = 2L),
        )
        every { account_store.get_current_id() } returns active_id
        val snapshots = mockk<SessionSnapshotStore>(relaxed = true)
        every { snapshots.has(any()) } returns true
        val entry = mockk<ContactSyncEntryPoint>(relaxed = true)
        every { entry.account_store() } returns account_store
        every { entry.session_snapshot_store() } returns snapshots
        mockkStatic(EntryPointAccessors::class)
        every { EntryPointAccessors.fromApplication(any(), ContactSyncEntryPoint::class.java) } returns entry
        work_manager = mockk(relaxed = true)
        mockkObject(WorkManager.Companion)
        every { WorkManager.Companion.getInstance(any<Context>()) } returns work_manager
    }

    @After
    fun tear_down() {
        unmockkAll()
        reset_prefs_cache()
    }

    private fun register(account_id: String) {
        val instance = push_instance_for(account_id)
        push_prefs.edit()
            .putString(push_pref_key(instance, "endpoint_url"), "https://push.example.test/$account_id")
            .putString(push_pref_key(instance, "registered_endpoint_url"), "https://push.example.test/$account_id")
            .commit()
    }

    @Test
    fun registered_active_account_does_not_chain_polls_for_an_unregistered_other_account() {
        register(active_id)

        MailPollingWorker.schedule_next(application)

        verify(exactly = 0) { work_manager.enqueueUniqueWork(any<String>(), any(), any<androidx.work.OneTimeWorkRequest>()) }
    }

    @Test
    fun unregistered_active_account_still_chains_polls() {
        register(other_id)

        MailPollingWorker.schedule_next(application)

        verify(exactly = 1) { work_manager.enqueueUniqueWork(any<String>(), any(), any<androidx.work.OneTimeWorkRequest>()) }
    }

    @Test
    fun unregistered_other_account_is_checked_and_notified_when_its_count_rises() = runBlocking {
        register(active_id)
        mockkObject(UnifiedPushState)
        every { UnifiedPushState.account_label(any(), any()) } returns "other@example.test"
        var count = 0
        val notify_context = stub_context(application)
        val manager = application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification_id = MailPollingWorker.account_generic_notification_id(other_id)

        MailPollingWorker.check_other_accounts(notify_context, now_ms = 1_000_000L) { if (it == other_id) count else null }
        assertFalse(manager.activeNotifications.any { it.id == notification_id })

        count = 1
        MailPollingWorker.check_other_accounts(
            notify_context,
            now_ms = 1_000_000L + MailPollingWorker.OTHER_ACCOUNTS_CHECK_INTERVAL_MS,
        ) { if (it == other_id) count else null }

        assertTrue(manager.activeNotifications.any { it.id == notification_id })
    }

    private fun shown_count(): Int? {
        val manager = application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification_id = MailPollingWorker.account_generic_notification_id(other_id)
        return manager.activeNotifications.firstOrNull { it.id == notification_id }
            ?.notification?.extras?.getInt(MailPollingWorker.EXTRA_ACCOUNT_MAIL_COUNT)
    }

    private fun label_accounts() {
        mockkObject(UnifiedPushState)
        every { UnifiedPushState.account_label(any(), any()) } returns "other@example.test"
    }

    @Test
    fun a_wake_for_one_account_is_checked_at_once_and_counts_every_message() = runBlocking {
        register(active_id)
        label_accounts()
        val notify_context = stub_context(application)
        val only = setOf(other_id)

        MailPollingWorker.check_other_accounts(notify_context, now_ms = 1_000_000L) { 0 }
        MailPollingWorker.check_other_accounts(notify_context, now_ms = 1_000_100L, only = only) { 1 }
        assertTrue(shown_count() == 1)
        MailPollingWorker.check_other_accounts(notify_context, now_ms = 1_000_200L, only = only) { 1 }
        assertTrue(shown_count() == 1)
        MailPollingWorker.check_other_accounts(notify_context, now_ms = 1_000_300L, only = only) { 2 }
        assertTrue(shown_count() == 2)
    }

    @Test
    fun two_checks_at_the_same_time_announce_a_message_once() = runBlocking {
        register(active_id)
        label_accounts()
        val notify_context = stub_context(application)
        MailPollingWorker.check_other_accounts(notify_context, now_ms = 1_000_000L) { 0 }

        kotlinx.coroutines.coroutineScope {
            repeat(2) {
                launch {
                    MailPollingWorker.check_other_accounts(notify_context, 1_000_100L, setOf(other_id)) {
                        kotlinx.coroutines.delay(50)
                        1
                    }
                }
            }
        }

        assertTrue(shown_count() == 1)
    }

    @Test
    fun a_check_that_takes_too_long_ends_without_cancelling_the_caller() = kotlinx.coroutines.test.runTest {
        register(active_id)
        MailPollingWorker.check_other_accounts(application, 1_000_000L, setOf(other_id)) {
            kotlinx.coroutines.delay(600_000L)
            1
        }
        assertTrue(testScheduler.currentTime < 60_000L)
    }

    @Test
    fun a_wake_is_ignored_when_notifications_are_off() = runBlocking {
        register(active_id)
        application.getSharedPreferences("mail_polling_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("push_notifications_enabled", false).commit()
        var calls = 0

        MailPollingWorker.check_other_accounts(application, only = setOf(other_id)) { calls++; 1 }

        assertTrue(calls == 0)
    }

    @Test
    fun other_account_check_waits_for_the_periodic_interval() = runBlocking {
        register(active_id)
        var calls = 0

        MailPollingWorker.check_other_accounts(application, now_ms = 1_000_000L) { calls++; 0 }
        MailPollingWorker.check_other_accounts(application, now_ms = 1_000_000L + 60_000L) { calls++; 0 }

        assertTrue(calls == 1)
    }

    @Test
    fun other_account_check_runs_again_when_periodic_runs_are_ten_minutes_apart() = runBlocking {
        register(active_id)
        var calls = 0

        MailPollingWorker.check_other_accounts(application, now_ms = 1_000_000L) { calls++; 0 }
        MailPollingWorker.check_other_accounts(application, now_ms = 1_000_000L + 10L * 60_000L) { calls++; 0 }

        assertTrue(calls == 2)
    }

    @Test
    fun cancelled_other_account_check_does_not_skip_the_next_window() = runBlocking {
        register(active_id)
        var calls = 0

        runCatching {
            MailPollingWorker.check_other_accounts(application, now_ms = 1_000_000L) {
                calls++
                throw kotlinx.coroutines.CancellationException("stopped")
            }
        }
        MailPollingWorker.check_other_accounts(application, now_ms = 1_000_000L + 60_000L) { calls++; 0 }

        assertTrue(calls == 2)
    }

    @Test
    fun registered_other_account_is_not_polled() = runBlocking {
        register(active_id)
        register(other_id)
        var calls = 0

        MailPollingWorker.check_other_accounts(application, now_ms = 1_000_000L) { calls++; 0 }

        assertTrue(calls == 0)
    }
}
