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
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.astermail.android.ui.common.write_sensitive_to_clipboard
import org.astermail.android.security.AppLockNotificationPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CopyCodeNotificationTest {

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
    private val first = MailPollingWorker.account_tag("account_first")
    private val second = MailPollingWorker.account_tag("account_second")
    private val receiver = MailNotificationActionReceiver()

    @Before
    fun set_up() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager = application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancelAll()
        context = stub_context(application)
        mockkObject(MailPollingWorker.Companion)
        mockkObject(MailNotificationActionWorker.Companion)
        every { MailPollingWorker.current_account_tag(any()) } returns first
        every { MailNotificationActionWorker.enqueue(any(), any(), any(), any()) } returns Unit
        (application.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).clearPrimaryClip()
    }

    @After
    fun tear_down() {
        unmockkAll()
    }

    private fun copy_intent() = Intent(MailNotificationActionReceiver.ACTION_COPY_CODE).apply {
        putExtra(MailNotificationActionReceiver.EXTRA_CODE, "482913")
        putExtra(MailNotificationActionReceiver.EXTRA_ITEM_ID, item_id)
        putExtra(MailNotificationActionReceiver.EXTRA_NOTIFICATION_ID, 2001)
        putExtra(MailPollingWorker.EXTRA_NOTIFIED_ACCOUNT, first)
    }

    private fun copied(): String? =
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .primaryClip?.getItemAt(0)?.text?.toString()

    private fun verify_marked(times: Int) = verify(exactly = times) {
        MailNotificationActionWorker.enqueue(any(), item_id, MailNotificationActionWorker.ACTION_MARK_READ, first)
    }

    private fun verify_nothing_queued() = verify(exactly = 0) {
        MailNotificationActionWorker.enqueue(any(), any(), any(), any())
    }

    @Test
    fun the_posted_copy_action_carries_its_message_and_account() {
        mockkObject(AppLockNotificationPolicy)
        every { AppLockNotificationPolicy.offers_copy_code(any(), any()) } returns true
        MailPollingWorker.show_message(
            context = context,
            sender = "Service",
            subject = "Your verification code is 482913",
            preview = "",
            message_id = MailPollingWorker.message_notification_id(item_id.hashCode()),
            item_id = item_id,
            silent = true,
            sender_email = "no-reply@service.example",
        )
        val intents = manager.activeNotifications.map { it.notification }
            .single { it.contentIntent != null && it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .actions.map { shadowOf(it.actionIntent).savedIntent }
        val copy = intents.single { it.action == MailNotificationActionReceiver.ACTION_COPY_CODE }

        assertEquals("482913", copy.getStringExtra(MailNotificationActionReceiver.EXTRA_CODE))
        assertEquals(item_id, copy.getStringExtra(MailNotificationActionReceiver.EXTRA_ITEM_ID))
        assertEquals(first, copy.getStringExtra(MailPollingWorker.EXTRA_NOTIFIED_ACCOUNT))
        assertTrue(copy.getIntExtra(MailNotificationActionReceiver.EXTRA_NOTIFICATION_ID, 0) != 0)
    }

    @Test
    fun copying_marks_the_message_read_and_clears_the_notification() {
        receiver.handle_copy_code(context, copy_intent())

        assertEquals("482913", copied())
        verify_marked(1)
        verify(exactly = 1) { MailPollingWorker.cancel_notification_id(any(), 2001) }
    }

    @Test
    fun a_failed_copy_changes_no_mail() {
        mockkStatic("org.astermail.android.ui.common.Copy_feedbackKt")
        every { write_sensitive_to_clipboard(any(), any(), any()) } returns false

        receiver.handle_copy_code(context, copy_intent())

        verify_nothing_queued()
        verify(exactly = 0) { MailPollingWorker.cancel_notification_id(any(), any()) }
    }

    @Test
    fun another_active_account_still_copies_and_changes_no_mail() {
        every { MailPollingWorker.current_account_tag(any()) } returns second

        receiver.handle_copy_code(context, copy_intent())

        assertEquals("482913", copied())
        verify_nothing_queued()
    }

    @Test
    fun a_notification_from_an_older_version_only_copies() {
        val older = Intent(MailNotificationActionReceiver.ACTION_COPY_CODE)
            .putExtra(MailNotificationActionReceiver.EXTRA_CODE, "482913")

        receiver.handle_copy_code(context, older)

        assertEquals("482913", copied())
        verify_nothing_queued()
    }
}
