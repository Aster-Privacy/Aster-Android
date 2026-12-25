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
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.astermail.android.api.mail.MailItem
import org.astermail.android.mail.InboxItem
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
class ReactionFolderStateTest {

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
    }

    private lateinit var context: Context
    private lateinit var manager: NotificationManager

    private val account = "account-a"
    private val item_id = "fd4c753b-0de6-4fa4-aeec-23f1a0434ae2"
    private val thread_key = MailPollingWorker.reaction_claim_key("thread-a", item_id)

    @Before
    fun set_up() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager = application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancelAll()
        context = stub_context(application)
        mockkObject(MailPollingWorker.Companion)
        every { MailPollingWorker.current_account_tag(any()) } returns account
    }

    @After
    fun tear_down() {
        unmockkObject(MailPollingWorker.Companion)
    }

    private fun reacted_item(folder_token: String?) = InboxItem(
        id = item_id,
        thread_token = "thread-a",
        thread_message_count = 1,
        sender_name = "Alice",
        sender_email = "alice@example.com",
        subject = "Subject",
        preview = "Preview",
        timestamp = "2026-11-26T10:00:00Z",
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = listOfNotNull(folder_token),
        has_unseen_reaction = true,
        raw_item = MailItem(id = item_id, folder_token = folder_token),
    )

    private fun check(folder_token: String?) =
        MailPollingWorker.Notifier(context).notify_for_unseen_reactions(listOf(reacted_item(folder_token)))

    private fun is_shown(): Boolean {
        val id = MailPollingWorker.reaction_notification_id(item_id)
        return manager.activeNotifications.any { it.id == id }
    }

    @Test
    fun a_reaction_in_a_folder_is_shown_once_the_folder_list_is_known() {
        check("folder-a")
        assertFalse(is_shown())
        assertFalse(MailPollingWorker.was_item_notified(context, thread_key))

        MailPollingWorker.set_protected_folder_tokens(context, account, emptyList())
        check("folder-a")
        assertTrue(is_shown())
    }

    @Test
    fun a_reaction_in_a_protected_folder_stays_quiet_once_the_folder_list_is_known() {
        check("folder-a")
        MailPollingWorker.set_protected_folder_tokens(context, account, listOf("folder-a"))
        check("folder-a")

        assertFalse(is_shown())
        assertTrue(MailPollingWorker.was_item_notified(context, thread_key))
    }

    @Test
    fun a_reaction_outside_folders_is_shown_before_the_folder_list_is_known() {
        check(null)

        assertTrue(is_shown())
    }
}
