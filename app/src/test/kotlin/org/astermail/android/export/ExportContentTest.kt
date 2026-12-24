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

package org.astermail.android.export

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.util.zip.ZipFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.labels.LabelsApi
import org.astermail.android.api.labels.LabelsListResponse
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemsListResponse
import org.astermail.android.contacts.ContactExportPage
import org.astermail.android.contacts.ContactsRepository
import org.astermail.android.folders.folder_lock_store
import org.astermail.android.mail.DecryptedEnvelope
import org.astermail.android.mail.MailRepository
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ExportContentTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val export_context = object : ContextWrapper(context) {
        private val text_resources = object : Resources(
            context.assets,
            context.resources.displayMetrics,
            context.resources.configuration,
        ) {
            override fun getText(id: Int): CharSequence = "text"
        }

        override fun getResources(): Resources = text_resources
    }
    private val mail_api = mockk<MailApi>()
    private val contacts_repository = mockk<ContactsRepository>()
    private val mail_repository = mockk<MailRepository>()
    private val labels_api = mockk<LabelsApi>()

    private fun folder(protected: Boolean) = LabelItem(
        id = "export-folder",
        label_token = "export-token",
        is_password_protected = protected,
        password_set = protected,
    )

    @Before
    fun set_up() = clear_folders()

    @After
    fun tear_down() = clear_folders()

    private fun clear_folders() {
        folder_lock_store.set_folders(listOf(folder(protected = false)))
        folder_lock_store.reset()
    }

    private fun envelope(
        subject: String = "Hello",
        body: String = "Body",
        from_name: String = "Alice",
    ) = DecryptedEnvelope(
        subject = subject,
        body_text = body,
        body_html = null,
        from_name = from_name,
        from_email = "alice@astermail.org",
        to = listOf("Bob" to "bob@astermail.org"),
        cc = emptyList(),
        sent_at = "2026-12-22T10:00:00Z",
    )

    private fun export(
        format: String,
        mail: DecryptedEnvelope?,
        items: List<MailItem> = if (mail == null) emptyList() else listOf(MailItem(id = "m_1")),
        folders: List<LabelItem> = emptyList(),
    ): Map<String, String> = runBlocking {
        val response = mockk<MailItemsListResponse>(relaxed = true)
        every { response.items } returns items
        every { response.has_more } returns false
        every { response.next_cursor } returns null
        coEvery {
            mail_api.list_messages(limit = 50, item_type = "all", include_spam = true, include_trash = false)
        } returns response
        coEvery { mail_repository.decrypt_item_for_export(any()) } returns mail
        coEvery { labels_api.list_labels(any(), any()) } returns LabelsListResponse(labels = folders, total = folders.size.toLong())
        val vm = ExportViewModel(mail_api, contacts_repository, mail_repository, labels_api, export_context)
        vm.set_include_mail(mail != null)
        vm.set_include_contacts(mail == null)
        vm.set_format(format)
        vm.start_export()
        val state = withTimeout(10_000L) { vm.state.first { !it.is_running } }
        assertEquals(null, state.error)
        val file = state.export_file!!
        val entries = ZipFile(file).use { zip ->
            zip.entries().toList().associate { it.name to zip.getInputStream(it).readBytes().toString(Charsets.UTF_8) }
        }
        vm.reset()
        entries
    }

    private fun headers(message: String): List<String> = message.substringBefore("\n\n").lines()

    @Test
    fun a_subject_with_line_breaks_stays_on_one_line() {
        val mail = envelope(subject = "Hello\r\nBcc: other@astermail.org\r\n\r\ntext")
        val eml = export("eml", mail).entries.single { it.key.startsWith("eml/") }.value
        val mbox = export("mbox", mail).getValue("mailbox.mbox")

        for (message in listOf(eml, mbox)) {
            assertTrue(headers(message).contains("Subject: Hello Bcc: other@astermail.org text"))
            assertFalse(headers(message).any { it.startsWith("Bcc:") })
        }
    }

    @Test
    fun quotes_and_line_breaks_in_a_name_are_escaped() {
        val mail = envelope(from_name = "Al \"Ace\" \\ Smith\nX-Other: 1")
        val eml = export("eml", mail).entries.single { it.key.startsWith("eml/") }.value

        assertEquals(
            "From: \"Al \\\"Ace\\\" \\\\ Smith X-Other: 1\" <alice@astermail.org>",
            headers(eml).first(),
        )
    }

    @Test
    fun a_body_that_starts_like_a_separator_is_quoted_in_mbox() {
        val mbox = export("mbox", envelope(body = "From here on\nFrom there")).getValue("mailbox.mbox")

        assertEquals(1, mbox.lines().count { it.startsWith("From ") })
        assertTrue(mbox.contains("\n\n>From here on\n>From there"))
    }

    @Test
    fun contacts_are_written_with_their_details() {
        coEvery { contacts_repository.export_page(null) } returns
            ContactExportPage(listOf("""{"id":"c_1","first_name":"Alice"}"""), "next", true)
        coEvery { contacts_repository.export_page("next") } returns
            ContactExportPage(listOf("""{"id":"c_2","first_name":"Bob"}"""), null, false)

        val contacts = JSONArray(export("mbox", null).getValue("contacts.json"))

        assertEquals(2, contacts.length())
        assertEquals("Alice", contacts.getJSONObject(0).getString("first_name"))
        assertEquals("Bob", contacts.getJSONObject(1).getString("first_name"))
    }

    @Test
    fun messages_in_a_locked_folder_are_left_out() {
        val kept = MailItem(id = "m_1")
        val locked = MailItem(id = "m_2", folder_token = "export-token")

        for (format in listOf("eml", "mbox")) {
            val entries = export(format, envelope(), listOf(kept, locked), listOf(folder(protected = true)))
            val messages = if (format == "eml") {
                entries.keys.count { it.startsWith("eml/") }
            } else {
                entries.getValue("mailbox.mbox").lines().count { it.startsWith("From ") }
            }
            assertEquals(format, 1, messages)
        }
        coVerify(exactly = 0) { mail_repository.decrypt_item_for_export(locked) }
    }

    @Test
    fun messages_in_an_open_folder_are_exported() {
        val item = MailItem(id = "m_1", folder_token = "export-token")
        val entries = export("eml", envelope(), listOf(item), listOf(folder(protected = false)))

        assertEquals(1, entries.keys.count { it.startsWith("eml/") })
    }
}
