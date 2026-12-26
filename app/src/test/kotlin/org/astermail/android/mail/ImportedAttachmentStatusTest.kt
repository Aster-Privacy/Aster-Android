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

import android.content.Context
import android.content.SharedPreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ApiError
import org.astermail.android.api.mail.AttachmentMetaItem
import org.astermail.android.api.mail.ImportedPasswordMetaPage
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ImportedAttachmentStatusTest {
    private val pass = "synthetic pass".toByteArray()
    private val row_key = ByteArray(32) { (it + 1).toByte() }
    private val row_nonce = ByteArray(12) { (it + 40).toByte() }
    private val details = """{"filename":"plan.pdf","content_type":"application/pdf"}"""
    private lateinit var mail_api: MailApi
    private lateinit var session_key_store: SessionKeyStore
    private lateinit var resealer: SentMailResealer

    @Before
    fun setup() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getMimeDecoder().decode(firstArg<String>())
        }
        every { android.util.Base64.encodeToString(any(), any()) } answers { b64(firstArg()) }
        InboundAttachmentKeyStore.clear()
        mail_api = mockk(relaxed = true)
        session_key_store = mockk(relaxed = true)
        every { session_key_store.get_data_kek() } returns null
        every { session_key_store.get_decrypt_keks() } returns emptyList()
        every { session_key_store.get_passphrase() } answers { pass.copyOf() }
        every { session_key_store.get_identity_key() } returns "synthetic identity"
        every { session_key_store.get_user_id() } returns "account-1"
        every { session_key_store.mail_legacy_retired() } returns false
        val repo = MailRepository(
            mail_api = mail_api,
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            session_key_store = session_key_store,
            scheduled_api = mockk(relaxed = true),
            ratchet_decryptor = mockk(relaxed = true),
            ratchet_encryptor = mockk(relaxed = true),
            ratchet_plaintext_cache = mockk(relaxed = true),
            system_folder_bootstrap = mockk(relaxed = true),
            pending_send_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = mockk(relaxed = true),
            auth_repository = dagger.Lazy { mockk<AuthRepository>(relaxed = true) },
        )
        resealer = SentMailResealer(mail_api, null, RepositoryImportedAttachmentAccess { repo })
    }

    @After
    fun teardown() {
        InboundAttachmentKeyStore.clear()
        unmockkAll()
    }

    private fun b64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    private fun seal(plaintext: String, key: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, row_nonce))
        return b64(cipher.doFinal(plaintext.toByteArray()))
    }

    private fun row(id: String, sealed: String = seal(details, row_key), nonce: ByteArray = row_nonce, seq: Int = 0) =
        AttachmentMetaItem(id, "mail-$id", sealed, b64(nonce), 10, seq)

    private fun rows(vararg items: AttachmentMetaItem) {
        coEvery { mail_api.list_imported_password_meta(any(), any()) } returns
            ImportedPasswordMetaPage(attachments = items.toList())
    }

    private fun envelope(key: ByteArray?, seq: Int = 0): String {
        val keys = key?.let { """{"seq":$seq,"key":"${b64(it)}"}""" }.orEmpty()
        return """{"subject":"s","body_text":"b","from":{"name":"","email":"a@example.com"},"attachment_keys":[$keys]}"""
    }

    private fun message(json: String) {
        coEvery { mail_api.get_message(any()) } answers {
            MailItem(
                id = firstArg(),
                encrypted_envelope = SentMailResealCrypto.seal(json.toByteArray(), pass),
                envelope_nonce = SentMailResealCrypto.sentinel_nonce_b64(),
            )
        }
    }

    @Test
    fun a_row_whose_message_carries_its_key_is_not_locked() = runTest {
        rows(row("a"))
        message(envelope(row_key))

        assertEquals(false, resealer.imported_attachments_locked(pass))
        assertNull(InboundAttachmentKeyStore.entry("mail-a", 0))
    }

    @Test
    fun a_row_the_attachment_reader_opens_is_not_locked() = runTest {
        val plain = """{"filename":"plan.pdf","content_type":"application/pdf","session_key":""}"""
        rows(row("a", b64(plain.toByteArray()), ByteArray(12)))
        message(envelope(null))

        assertEquals(false, resealer.imported_attachments_locked(pass))
        assertEquals(0, resealer.reseal_imported_only("old".toByteArray(), pass).locked_attachments)
    }

    @Test
    fun a_row_with_no_usable_key_is_still_locked() = runTest {
        rows(row("a"))

        message(envelope(null))
        assertEquals(true, resealer.imported_attachments_locked(pass))
        message(envelope(row_key, seq = 1))
        assertEquals(true, resealer.imported_attachments_locked(pass))
        coEvery { mail_api.get_message(any()) } throws ApiError.NotFoundError
        assertEquals(true, resealer.imported_attachments_locked(pass))
    }

    @Test
    fun an_unsealed_message_only_counts_when_its_key_opens_the_row() = runTest {
        rows(row("a"))
        fun unsealed(key: ByteArray) = coEvery { mail_api.get_message(any()) } returns
            MailItem(id = "mail-a", encrypted_envelope = b64(envelope(key).toByteArray()), envelope_nonce = "")

        unsealed(ByteArray(32) { 5 })
        assertEquals(true, resealer.imported_attachments_locked(pass))
        unsealed(row_key)
        assertEquals(false, resealer.imported_attachments_locked(pass))
    }

    @Test
    fun a_message_key_that_does_not_open_the_row_leaves_it_locked() = runTest {
        rows(row("a"))
        message(envelope(ByteArray(32) { 5 }))

        assertEquals(true, resealer.imported_attachments_locked(pass))
        assertEquals(1, resealer.reseal_imported_only("older pass".toByteArray(), pass).locked_attachments)
    }

    @Test
    fun a_remembered_key_only_counts_when_it_opens_the_row() = runTest {
        rows(row("a"))
        message(envelope(null))
        fun remember(key: ByteArray) = InboundAttachmentKeyStore.register_sealed_manifest(
            "mail-a",
            org.json.JSONArray("""[{"seq":0,"key":"${b64(key)}"}]"""),
        )

        remember(ByteArray(32) { 5 })
        assertEquals(true, resealer.imported_attachments_locked(pass))
        remember(row_key)
        assertEquals(false, resealer.imported_attachments_locked(pass))
    }

    @Test
    fun a_message_that_cannot_be_fetched_leaves_the_status_unknown() = runTest {
        rows(row("a"))
        coEvery { mail_api.get_message(any()) } throws ApiError.NetworkError

        assertNull(resealer.imported_attachments_locked(pass))
    }

    @Test
    fun an_unknown_row_does_not_hide_a_locked_one() = runTest {
        rows(row("a"), row("b"))
        message(envelope(null))
        coEvery { mail_api.get_message("mail-a") } throws ApiError.NetworkError

        assertEquals(true, resealer.imported_attachments_locked(pass))
    }

    @Test
    fun message_checks_stop_at_the_limit() = runTest {
        rows(*Array(25) { row("r$it") })
        message(envelope(row_key))

        assertNull(resealer.imported_attachments_locked(pass))
        coVerify(exactly = 20) { mail_api.get_message(any()) }
    }

    @Test
    fun a_locked_row_after_the_message_limit_is_not_reported_as_clear() = runTest {
        val probe = ImportedAttachmentLockProbe(resealer, session_key_store)
        rows(*Array(21) { row("r$it") })
        message(envelope(row_key))
        coEvery { mail_api.get_message("mail-r20") } throws ApiError.NotFoundError

        assertNull(probe.locked("account-1"))
        rows(row("r20"))
        assertEquals(true, probe.locked("account-1"))
    }

    @Test
    fun another_page_after_the_message_limit_leaves_the_status_unknown() = runTest {
        message(envelope(row_key))
        val page = ImportedPasswordMetaPage(attachments = List(20) { row("r$it") }, next_cursor = "r19")

        coEvery { mail_api.list_imported_password_meta(any(), any()) } returns page
        assertNull(resealer.imported_attachments_locked(pass))
        coEvery { mail_api.list_imported_password_meta(any(), any()) } returns page.copy(next_cursor = null)
        assertEquals(false, resealer.imported_attachments_locked(pass))
    }

    @Test
    fun an_answer_taken_while_the_account_changed_is_dropped() = runTest {
        val probe = ImportedAttachmentLockProbe(resealer, session_key_store)
        rows(row("a"))
        var user_id = "account-1"
        var identity = "synthetic identity"
        every { session_key_store.get_user_id() } answers { user_id }
        every { session_key_store.get_identity_key() } answers { identity }

        coEvery { mail_api.get_message(any()) } answers {
            user_id = "account-2"
            throw ApiError.NotFoundError
        }
        assertNull(probe.locked("account-1"))
        assertNull(probe.locked("account-1"))
        user_id = "account-1"
        coEvery { mail_api.get_message(any()) } answers {
            identity = "other identity"
            throw ApiError.NotFoundError
        }
        assertNull(probe.locked("account-1"))
        message(envelope(row_key))
        assertEquals(false, probe.locked("account-1"))
    }

    @Test
    fun missing_account_keys_leave_the_status_unknown_and_are_not_remembered() = runTest {
        val probe = ImportedAttachmentLockProbe(resealer, session_key_store)
        rows(row("a"))
        message(envelope(null))

        every { session_key_store.get_identity_key() } returns null
        assertNull(probe.locked("account-1"))
        every { session_key_store.get_identity_key() } returns "synthetic identity"
        every { session_key_store.get_passphrase() } returns null
        assertNull(probe.locked("account-1"))
        every { session_key_store.get_passphrase() } answers { pass.copyOf() }
        coEvery { mail_api.get_message(any()) } throws ApiError.NetworkError
        assertNull(probe.locked("account-1"))
        message(envelope(null))
        assertEquals(true, probe.locked("account-1"))
    }

    @Test
    fun reseal_separates_rows_with_a_message_key_from_locked_ones() = runTest {
        rows(row("a"))
        val old = "older pass".toByteArray()

        message(envelope(row_key))
        assertEquals(0, resealer.reseal_imported_only(old, pass).locked_attachments)
        message(envelope(null))
        assertEquals(1, resealer.reseal_imported_only(old, pass).locked_attachments)
        coEvery { mail_api.get_message(any()) } throws ApiError.NetworkError
        val offline = resealer.reseal_imported_only(old, pass)
        assertEquals(0, offline.locked_attachments)
        assertEquals(1, offline.failed)
    }

    @Test
    fun a_stored_count_from_an_older_version_shows_until_it_is_taken_again() {
        val values = mutableMapOf<String, Int>("aster_locked_sent_mail_account-1" to 4)
        val store = LockedSentMailStore(int_prefs_context(values))

        assertEquals(4, store.read("account-1"))
        assertTrue(store.needs_recount("account-1"))
        store.write("account-1", 2)
        assertEquals(2, store.read("account-1"))
        assertFalse(store.needs_recount("account-1"))
        store.write("account-1", 0)
        assertEquals(0, store.read("account-1"))
        assertTrue(values.isEmpty())
    }
}

internal fun int_prefs_context(values: MutableMap<String, Int>): Context {
    val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    every { editor.putInt(any(), any()) } answers {
        values[firstArg()] = secondArg()
        editor
    }
    every { editor.remove(any()) } answers {
        values.remove(firstArg<String>())
        editor
    }
    val prefs = mockk<SharedPreferences>()
    every { prefs.edit() } returns editor
    every { prefs.contains(any()) } answers { values.containsKey(firstArg<String>()) }
    every { prefs.getInt(any(), any()) } answers { values[firstArg<String>()] ?: secondArg() }
    val context = mockk<Context>()
    every { context.applicationContext } returns context
    every { context.getSharedPreferences(any(), any()) } returns prefs
    return context
}
