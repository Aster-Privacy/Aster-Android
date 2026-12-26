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

import android.app.Application
import androidx.room.Room
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.astermail.android.R
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.search.AsterDatabase
import org.astermail.android.storage.search.DecryptedMailEntity
import org.astermail.android.storage.search.FolderRowEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlaceholderRowRefreshTest {

    private val placeholder_subject = "Encrypted message"
    private val placeholder_body = "This message is PGP-encrypted."
    private val owner = "user-a"

    private lateinit var db: AsterDatabase

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AsterDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
        unmockkAll()
    }

    private fun row(
        id: String,
        subject: String,
        sender_email: String = "",
        sender_name: String = "",
        preview: String = "",
        is_pgp_placeholder: Boolean = false,
    ) = InboxItem(
        id = id,
        thread_token = "thread_$id",
        thread_message_count = 1,
        sender_name = sender_name,
        sender_email = sender_email,
        subject = subject,
        preview = preview,
        timestamp = "2026-12-18T09:00:00Z",
        is_read = false,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = id, item_type = "received"),
        is_pgp_placeholder = is_pgp_placeholder,
    )

    private fun placeholder(id: String = "m1") =
        row(id, placeholder_subject, preview = placeholder_body, is_pgp_placeholder = true)

    private fun good(id: String = "m1") =
        row(id, "Quarterly numbers", "alice@example.com", "Alice", "See attached")

    private fun legacy_index_row(id: String, subject: String) = DecryptedMailEntity(
        id = id,
        thread_token = "thread_$id",
        thread_message_count = 1,
        sender_name = "",
        sender_email = "",
        subject = subject,
        preview = placeholder_body,
        timestamp = "2026-12-18T09:00:00Z",
        is_read = false,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = "",
        indexed_at = 1L,
        item_type = "received",
    )

    private fun manager() = SearchIndexManager(
        { db },
        mockk<MailApi>(relaxed = true),
        mockk<MailRepository>(relaxed = true),
        mockk<android.content.Context>(relaxed = true),
    )

    @Test
    fun a_placeholder_row_is_never_indexed() {
        assertTrue(is_index_poisoned(placeholder()))
        assertFalse(is_index_poisoned(good()))
    }

    @Test
    fun a_placeholder_row_is_cached_without_its_placeholder_content() {
        val rows = folder_cache_rows("inbox", listOf(placeholder("m1"), good("m2")), 1L)

        assertEquals(listOf("m1", "m2"), rows.map { it.id })
        assertEquals("", rows.first().subject)
        assertEquals("", rows.first().sender_email)
        assertEquals("", rows.first().preview)
    }

    @Test
    fun a_fetch_without_content_keeps_the_placeholder_row() {
        val bare = placeholder().copy(is_pgp_placeholder = false, is_envelope_missing = true, subject = "", sender_email = "")

        val carried = folder_cache_carry_decrypted(listOf(bare), listOf(placeholder())).single()

        assertTrue(carried.is_pgp_placeholder)
        assertEquals(placeholder().subject, carried.subject)
    }

    @Test
    fun a_placeholder_never_replaces_content_already_shown() {
        val carried = folder_cache_carry_decrypted(listOf(placeholder()), listOf(good())).single()

        assertEquals("Quarterly numbers", carried.subject)
        assertEquals("alice@example.com", carried.sender_email)
        assertFalse(carried.is_pgp_placeholder)
    }

    @Test
    fun an_unopened_row_does_not_borrow_placeholder_text() {
        val unopened = row("m1", "Decryption failed").copy(is_undecryptable = true)

        assertEquals("Decryption failed", carry_decrypted_content(unopened, placeholder()).subject)
    }

    @Test
    fun opening_a_message_repairs_its_placeholder_row() {
        val adopted = adopt_opened_row(listOf(placeholder()), good()).single()

        assertEquals("Quarterly numbers", adopted.subject)
        assertFalse(adopted.is_pgp_placeholder)
    }

    @Test
    fun a_list_holding_a_placeholder_row_asks_for_envelopes_again() {
        assertNull(list_refresh_include_envelope(listOf(good("m2"), placeholder("m1"))))
        assertEquals(false, list_refresh_include_envelope(listOf(good("m2"))))
    }

    @Test
    fun stored_placeholder_rows_are_dropped_from_the_search_index() = runBlocking {
        val dao = db.decrypted_mail_dao()
        dao.insert_all(
            listOf(
                legacy_index_row("m1", placeholder_subject),
                legacy_index_row("m2", "Verschlüsselte Nachricht"),
                legacy_index_row("m3", placeholder_subject).copy(sender_email = "bob@example.com"),
            ),
        )
        val manager = manager()

        assertEquals(listOf("m3"), manager.get_warm_items(10).map { it.id })
        assertEquals(listOf("m3"), manager.get_cached_items().map { it.id })
        assertEquals(listOf("m3"), dao.get_all_ids())
    }

    private fun folder_store(): FolderCacheStore =
        FolderCacheStore({ db }, RuntimeEnvironment.getApplication())

    @Test
    fun a_stored_placeholder_row_shows_real_content_once_the_keys_work() = runBlocking {
        val store = folder_store()
        store.save("inbox", listOf(good("seed")), 1L, owner)
        val stored = folder_cache_rows("inbox", listOf(good("m1")), 1L).single()
            .copy(sender_name = "", sender_email = "", subject = placeholder_subject, preview = placeholder_body)
        db.folder_row_dao().replace_folder("inbox", listOf<FolderRowEntity>(stored), listOf("seed"))

        val shown = folder_store().rows("inbox", owner)

        assertTrue(shown.isEmpty())

        val passphrase = "correct horse".toCharArray()
        val key = PgpKeyGenerator.generate("Me", "me@example.com", passphrase)
        val armored = PgpEncryptor.encrypt_to_keys(
            "From: Alice <alice@example.com>\r\nSubject: Quarterly numbers\r\n" +
                "Content-Type: text/plain\r\n\r\nSee attached",
            listOf(key.armored_public_key),
        )!!
        val keys = pending_test_key_store()
        every { keys.keys_settled() } returns true
        every { keys.get_user_id() } returns owner
        every { keys.get_previous_keys() } returns emptyList()
        every { keys.get_identity_key() } returns key.armored_private_key
        every { keys.get_passphrase() } answers { "correct horse".toByteArray() }
        val mail_api = mockk<MailApi>(relaxed = true)
        coEvery { mail_api.get_message("m1") } returns MailItem(
            id = "m1",
            item_type = "received",
            encrypted_envelope = java.util.Base64.getEncoder().encodeToString(armored.toByteArray()),
            envelope_nonce = null,
            created_at = "2026-12-18T09:00:00Z",
        )

        val fetched = build_repository(keys, mail_api).fetch_single_message("m1").getOrThrow()
        store.save("inbox", listOf(fetched), 2L, owner)
        val healed = folder_store().rows("inbox", owner).single()

        assertFalse(fetched.is_pgp_placeholder)
        assertTrue(healed.preview.contains("See attached"))
    }

    @Test
    fun every_shipped_placeholder_subject_is_recognised() {
        val pattern = Regex("<string name=\"pgp_encrypted_subject\">(.*?)</string>")
        val shipped = java.io.File("src/main/res").listFiles().orEmpty()
            .map { java.io.File(it, "strings.xml") }
            .filter { it.isFile }
            .flatMap { file -> pattern.findAll(file.readText()).map { it.groupValues[1] }.toList() }

        assertTrue(shipped.size >= 16)
        assertEquals(emptyList<String>(), shipped.filterNot { it in legacy_placeholder_subjects })
    }
}
