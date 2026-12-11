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
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.astermail.android.MainActivity
import org.astermail.android.guard.guard_launch_route
import org.junit.After
import org.junit.Assert.assertEquals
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
class MailLaunchRouteTest {

    @Suppress("DEPRECATION")
    private class stub_resources(base: Resources) :
        Resources(base.assets, base.displayMetrics, base.configuration) {
        override fun getText(id: Int): CharSequence = "label"
        override fun getResourceEntryName(id: Int): String = "aster_new_mail"
    }

    private class stub_context(base: Context) : ContextWrapper(base) {
        private val stubbed = stub_resources(base.resources)
        override fun getResources(): Resources = stubbed
        override fun getApplicationContext(): Context = this
        override fun createConfigurationContext(configuration: android.content.res.Configuration): Context = this
    }

    private lateinit var context: Context
    private lateinit var manager: NotificationManager
    private val item_id = "fd4c753b-0de6-4fa4-aeec-23f1a0434ae2"
    private val first = "account_first"
    private val second = "account_second"
    private val stored = listOf(first, second)
    private val signed_in = { _: String -> true }

    @Before
    fun set_up() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager = application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancelAll()
        context = stub_context(application)
        mockkObject(MailPollingWorker.Companion)
        every { MailPollingWorker.current_account_tag(any()) } returns MailPollingWorker.account_tag(second)
    }

    @After
    fun tear_down() {
        unmockkObject(MailPollingWorker.Companion)
    }

    private fun posted_intent(): Intent =
        shadowOf(
            manager.activeNotifications.map { it.notification }
                .single { it.contentIntent != null && it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
                .contentIntent,
        )
            .savedIntent

    private fun assert_carries_account(intent: Intent) {
        assertEquals(item_id, intent.getStringExtra(MainActivity.EXTRA_OPEN_EMAIL_ID))
        assertEquals(
            MailPollingWorker.account_tag(second),
            intent.getStringExtra(MailPollingWorker.EXTRA_NOTIFIED_ACCOUNT),
        )
    }

    private fun post_message() = MailPollingWorker.show_message(
        context = context,
        sender = "Alice",
        subject = "Lunch",
        preview = "",
        message_id = MailPollingWorker.message_notification_id(item_id.hashCode()),
        item_id = item_id,
        silent = true,
    )

    @Test
    fun new_mail_tap_carries_the_notified_account() {
        post_message()
        assert_carries_account(posted_intent())
    }

    @Test
    fun failed_action_tap_carries_the_notified_account() {
        MailPollingWorker.show_action_failed(context, item_id, MailNotificationActionWorker.ACTION_ARCHIVE)
        assert_carries_account(posted_intent())
    }

    @Test
    fun actions_carry_the_notified_account() {
        post_message()
        val actions = manager.activeNotifications.map { it.notification }
            .single { it.contentIntent != null && it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .actions
        assertTrue(actions.isNotEmpty())
        actions.forEach {
            assertEquals(
                MailPollingWorker.account_tag(second),
                shadowOf(it.actionIntent).savedIntent.getStringExtra(MailPollingWorker.EXTRA_NOTIFIED_ACCOUNT),
            )
        }
    }

    @Test
    fun an_action_only_runs_in_the_notified_account() {
        val first_tag = MailPollingWorker.account_tag(first)
        val second_tag = MailPollingWorker.account_tag(second)
        assertTrue(MailNotificationActionWorker.runs_in_account(first_tag, first_tag))
        assertFalse(MailNotificationActionWorker.runs_in_account(first_tag, second_tag))
        assertTrue(MailNotificationActionWorker.runs_in_account("", second_tag))
    }

    @Test
    fun an_action_left_from_another_account_opens_that_account() {
        val first_tag = MailPollingWorker.account_tag(first)
        MailPollingWorker.show_action_failed(
            context,
            item_id,
            MailNotificationActionWorker.ACTION_ARCHIVE,
            first_tag,
        )
        assertEquals(first_tag, posted_intent().getStringExtra(MailPollingWorker.EXTRA_NOTIFIED_ACCOUNT))
    }

    @Test
    fun an_unknown_account_is_left_out() {
        every { MailPollingWorker.current_account_tag(any()) } returns ""
        post_message()
        assertFalse(posted_intent().hasExtra(MailPollingWorker.EXTRA_NOTIFIED_ACCOUNT))
    }

    @Test
    fun a_tap_for_another_account_switches_to_it() {
        assertEquals(
            mail_launch_target(guard_launch_route.switch, second),
            mail_launch_target_for(MailPollingWorker.account_tag(second), first, stored, signed_in),
        )
    }

    @Test
    fun a_tap_for_the_current_account_opens_in_place() {
        assertEquals(
            mail_launch_target(guard_launch_route.current, first),
            mail_launch_target_for(MailPollingWorker.account_tag(first), first, stored, signed_in),
        )
    }

    @Test
    fun a_tap_without_an_account_opens_in_the_current_one() {
        assertEquals(guard_launch_route.current, mail_launch_target_for(null, first, stored, signed_in).route)
        assertEquals(guard_launch_route.current, mail_launch_target_for("", first, stored, signed_in).route)
    }

    @Test
    fun a_tap_for_a_signed_out_account_opens_nothing() {
        val tag = MailPollingWorker.account_tag(second)
        assertEquals(guard_launch_route.ignore, mail_launch_target_for(tag, first, listOf(first), signed_in).route)
        assertEquals(guard_launch_route.ignore, mail_launch_target_for(tag, first, stored) { it == first }.route)
    }
}
