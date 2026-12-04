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
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationDetailRetentionTest {

    @Suppress("DEPRECATION")
    private class stub_resources(base: Resources) :
        Resources(base.assets, base.displayMetrics, base.configuration) {
        override fun getText(id: Int): CharSequence = if (id == R.string.notif_new_message) "New message" else "label"
    }

    private class stub_context(base: Context) : ContextWrapper(base) {
        private val stubbed = stub_resources(base.resources)
        override fun getResources(): Resources = stubbed
        override fun getApplicationContext(): Context = this
    }

    private lateinit var context: Context
    private lateinit var manager: NotificationManager

    private val item_id = "fd4c753b-0de6-4fa4-aeec-23f1a0434ae2"
    private val other_item_id = "84511aa3-8829-4793-bd3c-6206ef7493dd"
    private val message_id = MailPollingWorker.message_notification_id(item_id.hashCode())

    @Before
    fun set_up() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager = application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancelAll()
        context = stub_context(application)
    }

    private fun post(sender: String, subject: String, item: String = item_id) {
        MailPollingWorker.show_message(
            context = context,
            sender = sender,
            subject = subject,
            preview = "",
            message_id = message_id,
            item_id = item,
            silent = true,
        )
    }

    private fun shown(): Pair<String, String> {
        val extras = manager.activeNotifications.single { it.id == message_id }.notification.extras
        return extras.getCharSequence(Notification.EXTRA_TITLE).toString() to
            extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    }

    @Test
    fun a_later_pass_without_a_subject_keeps_the_delivered_sender_and_subject() {
        post("Alice", "Lunch on Friday")
        post("", "")

        assertEquals("Alice" to "Lunch on Friday", shown())
    }

    @Test
    fun a_later_pass_that_reads_the_subject_replaces_the_placeholder() {
        post("Alice", "")
        post("Alice", "Lunch on Friday")

        assertEquals("Alice" to "Lunch on Friday", shown())
    }

    @Test
    fun a_later_pass_with_a_new_subject_replaces_the_earlier_one() {
        post("Alice", "Lunch on Friday")
        post("Alice", "Lunch on Monday")

        assertEquals("Alice" to "Lunch on Monday", shown())
    }

    @Test
    fun a_different_message_is_not_held_back_by_an_earlier_one() {
        post("Alice", "Lunch on Friday")
        post("Bob", "", other_item_id)

        assertEquals("Bob" to "New message", shown())
    }
}
