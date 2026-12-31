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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.util.Base64
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.AttachmentListResponse
import org.astermail.android.api.mail.AttachmentMetaItem
import org.astermail.android.api.mail.AttachmentResponse
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.ImportedPasswordMetaPage
import org.astermail.android.api.mail.MailItemsListResponse
import org.astermail.android.api.mail.UpdateAttachmentMetaRequest
import org.astermail.android.api.mail.UpdateMailItemEnvelopeRequest
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SentMailResealTest {
    private val old_pass = "old passphrase 123".toByteArray()
    private val new_pass = "new passphrase 456".toByteArray()

    @Test
    fun seal_and_open_round_trip_with_the_same_passphrase() {
        val sealed = SentMailResealCrypto.seal("{\"subject\":\"hi\"}".toByteArray(), old_pass)
        assertArrayEquals("{\"subject\":\"hi\"}".toByteArray(), SentMailResealCrypto.open(sealed, old_pass))
        assertNull(SentMailResealCrypto.open(sealed, new_pass))
    }

    @Test
    fun refuses_a_copy_whose_salt_is_a_login_salt() {
        val sealed = SentMailResealCrypto.seal("{\"subject\":\"hi\"}".toByteArray(), old_pass)
        val salt = Base64.getDecoder().decode(sealed).copyOfRange(0, 16)

        assertNull(SentMailResealCrypto.open(sealed, old_pass) { it.contentEquals(salt) })
        assertFalse(SentMailResealCrypto.opens_with(sealed, old_pass) { it.contentEquals(salt) })
        assertArrayEquals(
            "{\"subject\":\"hi\"}".toByteArray(),
            SentMailResealCrypto.open(sealed, old_pass) { false },
        )
    }

    @Test
    fun sentinel_nonce_is_the_single_one_byte() {
        assertTrue(SentMailResealCrypto.is_sentinel_nonce(SentMailResealCrypto.sentinel_nonce_b64()))
        assertFalse(SentMailResealCrypto.is_sentinel_nonce(Base64.getEncoder().encodeToString(ByteArray(12))))
        assertFalse(SentMailResealCrypto.is_sentinel_nonce(null))
        assertFalse(SentMailResealCrypto.is_sentinel_nonce("not base64!!"))
    }

    @Test
    fun rewrites_old_copies_and_counts_unreadable_and_failed_ones() = runTest {
        val other_pass = "someone else".toByteArray()
        val items = listOf(
            sent_item("a", SentMailResealCrypto.seal("a".toByteArray(), old_pass)),
            sent_item("b", SentMailResealCrypto.seal("b".toByteArray(), other_pass)),
            sent_item("c", SentMailResealCrypto.seal("c".toByteArray(), new_pass)),
            sent_item("d", SentMailResealCrypto.seal("d".toByteArray(), old_pass)),
            MailItem(
                id = "e",
                item_type = "sent",
                encrypted_envelope = "x",
                envelope_nonce = Base64.getEncoder().encodeToString(ByteArray(12)),
            ),
        )
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = items, has_more = false)
        val written = mutableMapOf<String, UpdateMailItemEnvelopeRequest>()
        coEvery { api.update_envelope("d", any()) } throws IllegalStateException("server rejected")
        coEvery { api.update_envelope("a", any()) } answers { written[firstArg()] = secondArg() }

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(checked = 5, rewritten = 1, unreadable = 1, failed = 1), summary)
        assertTrue(SentMailResealCrypto.is_sentinel_nonce(written.getValue("a").envelope_nonce))
        assertArrayEquals("a".toByteArray(), SentMailResealCrypto.open(written.getValue("a").encrypted_envelope, new_pass))
    }

    @Test
    fun loads_the_full_item_when_the_listing_left_out_its_envelope() = runTest {
        val api = mail_api()
        val listed = MailItem(
            id = "a",
            item_type = "sent",
            encrypted_envelope = "",
            envelope_nonce = SentMailResealCrypto.sentinel_nonce_b64(),
            payload_unavailable = true,
        )
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(listed), has_more = false)
        coEvery { api.get_message("a") } returns sent_item("a", SentMailResealCrypto.seal("a".toByteArray(), old_pass))
        val written = mutableMapOf<String, UpdateMailItemEnvelopeRequest>()
        coEvery { api.update_envelope("a", any()) } answers { written[firstArg()] = secondArg() }

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(checked = 1, rewritten = 1), summary)
        assertArrayEquals("a".toByteArray(), SentMailResealCrypto.open(written.getValue("a").encrypted_envelope, new_pass))
    }

    @Test
    fun counts_an_item_as_failed_when_its_envelope_cannot_be_loaded() = runTest {
        val api = mail_api()
        val listed = MailItem(
            id = "a",
            item_type = "sent",
            encrypted_envelope = "",
            envelope_nonce = SentMailResealCrypto.sentinel_nonce_b64(),
            payload_unavailable = true,
        )
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(listed), has_more = false)
        coEvery { api.get_message("a") } throws IllegalStateException("too large")

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(checked = 1, failed = 1), summary)
    }

    @Test
    fun reseals_sender_attachment_meta_with_the_envelope() = runTest {
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(
                items = listOf(sent_item("a", SentMailResealCrypto.seal("a".toByteArray(), old_pass)).copy(has_attachments = true)),
                has_more = false,
            )
        coEvery { api.update_envelope(any(), any()) } returns Unit
        coEvery { api.list_attachments("a") } returns AttachmentListResponse(
            attachments = listOf(
                AttachmentResponse(
                    id = "att-1",
                    mail_item_id = "a",
                    encrypted_data = "",
                    data_nonce = "",
                    size_bytes = 0,
                    encrypted_meta = SentMailResealCrypto.seal("{\"filename\":\"f.txt\"}".toByteArray(), old_pass),
                    meta_nonce = Base64.getEncoder().encodeToString(ByteArray(12)),
                ),
            ),
        )
        val meta = slot<UpdateAttachmentMetaRequest>()
        coEvery { api.update_attachment_meta("att-1", capture(meta)) } returns Unit

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(1, summary.rewritten)
        assertEquals(0, summary.failed)
        assertEquals(12, Base64.getDecoder().decode(meta.captured.meta_nonce).size)
        assertArrayEquals("{\"filename\":\"f.txt\"}".toByteArray(), SentMailResealCrypto.open(meta.captured.encrypted_meta, new_pass))
        coVerify(exactly = 1) { api.update_attachment_meta("att-1", any()) }
    }

    @Test
    fun recognizes_only_armored_pgp_messages() {
        val encoder = Base64.getEncoder()
        assertTrue(SentMailResealCrypto.is_pgp_armored_b64(encoder.encodeToString(PGP_META.toByteArray())))
        assertTrue(SentMailResealCrypto.is_pgp_armored_b64(encoder.encodeToString("\r\n $PGP_META".toByteArray())))
        assertFalse(SentMailResealCrypto.is_pgp_armored_b64(SentMailResealCrypto.seal("x".toByteArray(), old_pass)))
        assertFalse(SentMailResealCrypto.is_pgp_armored_b64(encoder.encodeToString("-----BEGIN PGP SIGNATURE-----".toByteArray())))
        assertFalse(SentMailResealCrypto.is_pgp_armored_b64(PGP_META))
        assertFalse(SentMailResealCrypto.is_pgp_armored_b64(""))
        assertFalse(SentMailResealCrypto.is_pgp_armored_b64(null))
    }

    @Test
    fun leaves_pgp_and_already_resealed_attachment_meta_alone() = runTest {
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(
                items = listOf(sent_item("a", SentMailResealCrypto.seal("a".toByteArray(), old_pass)).copy(has_attachments = true)),
                has_more = false,
            )
        coEvery { api.update_envelope(any(), any()) } returns Unit
        coEvery { api.list_attachments("a") } returns AttachmentListResponse(
            attachments = listOf(
                attachment("att-pgp", Base64.getEncoder().encodeToString(PGP_META.toByteArray())),
                attachment("att-new", SentMailResealCrypto.seal("{\"filename\":\"n.txt\"}".toByteArray(), new_pass)),
                attachment("att-old", SentMailResealCrypto.seal("{\"filename\":\"o.txt\"}".toByteArray(), old_pass)),
            ),
        )
        val meta = slot<UpdateAttachmentMetaRequest>()
        coEvery { api.update_attachment_meta("att-old", capture(meta)) } returns Unit

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(checked = 1, rewritten = 1), summary)
        assertArrayEquals("{\"filename\":\"o.txt\"}".toByteArray(), SentMailResealCrypto.open(meta.captured.encrypted_meta, new_pass))
        coVerify(exactly = 0) { api.update_attachment_meta("att-pgp", any()) }
        coVerify(exactly = 0) { api.update_attachment_meta("att-new", any()) }
    }

    @Test
    fun still_fails_on_attachment_meta_it_cannot_open() = runTest {
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(
                items = listOf(sent_item("a", SentMailResealCrypto.seal("a".toByteArray(), old_pass)).copy(has_attachments = true)),
                has_more = false,
            )
        coEvery { api.update_envelope(any(), any()) } returns Unit
        coEvery { api.list_attachments("a") } returns AttachmentListResponse(
            attachments = listOf(attachment("att-x", SentMailResealCrypto.seal("x".toByteArray(), "someone else".toByteArray()))),
        )

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(checked = 1, failed = 1), summary)
        coVerify(exactly = 0) { api.update_attachment_meta(any(), any()) }
    }

    @Test
    fun reseals_password_sealed_attachment_meta_on_a_converted_item() = runTest {
        val api = mail_api()
        val converted = MailItem(
            id = "a",
            item_type = "sent",
            encrypted_envelope = "pgp",
            envelope_nonce = "",
            has_attachments = true,
        )
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(converted), has_more = false)
        val legacy_nonce = Base64.getEncoder().encodeToString(ByteArray(12) { 7 })
        coEvery { api.list_attachments("a") } returns AttachmentListResponse(
            attachments = listOf(
                attachment("att-old", SentMailResealCrypto.seal("old".toByteArray(), old_pass)).copy(meta_nonce = legacy_nonce),
                attachment("att-account", "account-sealed"),
            ),
        )
        val meta = slot<UpdateAttachmentMetaRequest>()
        coEvery { api.update_attachment_meta("att-old", capture(meta)) } returns Unit

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(checked = 1, rewritten = 1), summary)
        assertEquals(legacy_nonce, meta.captured.meta_nonce)
        assertArrayEquals("old".toByteArray(), SentMailResealCrypto.open(meta.captured.encrypted_meta, new_pass))
        coVerify(exactly = 0) { api.update_envelope(any(), any()) }
        coVerify(exactly = 1) { api.update_attachment_meta(any(), any()) }
    }

    @Test
    fun skips_a_converted_item_without_attachments() = runTest {
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(
                items = listOf(MailItem(id = "a", item_type = "sent", encrypted_envelope = "pgp", envelope_nonce = "")),
                has_more = false,
            )

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(checked = 1), summary)
        coVerify(exactly = 0) { api.list_attachments(any()) }
    }

    @Test
    fun a_password_change_on_an_admitted_account_never_rewrites_level_two_copies() = runTest {
        val data_kek = ByteArray(32) { (it + 11).toByte() }
        val store = mockk<SessionKeyStore>(relaxed = true)
        every { store.is_level2_admitted() } returns true
        every { store.get_data_kek() } answers { data_kek.copyOf() }
        every { store.get_decrypt_keks() } returns emptyList()
        val level_two = MailItem(
            id = "two",
            item_type = "sent",
            encrypted_envelope = LevelTwoEnvelope.seal_b64("kept".toByteArray(), data_kek),
            envelope_nonce = LevelTwoEnvelope.marker_b64(),
        )
        val level_two_with_files = level_two.copy(id = "two-files", has_attachments = true)
        val old_copy = sent_item("one", SentMailResealCrypto.seal("moved".toByteArray(), old_pass))
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(level_two, level_two_with_files, old_copy), has_more = false)
        coEvery { api.list_attachments("two-files") } returns AttachmentListResponse(
            attachments = listOf(
                attachment("att-two", LevelTwoEnvelope.seal_b64("meta".toByteArray(), data_kek))
                    .copy(meta_nonce = Base64.getEncoder().encodeToString(ByteArray(12) { 7 })),
            ),
        )
        val written = slot<UpdateMailItemEnvelopeRequest>()
        coEvery { api.update_envelope("one", capture(written)) } returns Unit

        val summary = SentMailResealer(api, store).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(checked = 3, rewritten = 1), summary)
        coVerify(exactly = 0) { api.update_envelope("two", any()) }
        coVerify(exactly = 0) { api.update_envelope("two-files", any()) }
        coVerify(exactly = 0) { api.update_attachment_meta(any(), any()) }
        assertTrue(LevelTwoEnvelope.is_marker_b64(written.captured.envelope_nonce))
        assertEquals(
            LevelTwoEnvelope.stored_sha256_hex(old_copy.encrypted_envelope),
            written.captured.expected_envelope_sha256,
        )
    }

    @Test
    fun a_level_two_attachment_reseal_writes_the_shared_meta_marker() = runTest {
        val data_kek = ByteArray(32) { (it + 11).toByte() }
        val store = mockk<SessionKeyStore>(relaxed = true)
        every { store.is_level2_admitted() } returns true
        every { store.get_data_kek() } answers { data_kek.copyOf() }
        every { store.get_decrypt_keks() } returns emptyList()
        val converted = MailItem(
            id = "a",
            item_type = "sent",
            encrypted_envelope = "pgp",
            envelope_nonce = "",
            has_attachments = true,
        )
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(converted), has_more = false)
        val legacy_nonce = Base64.getEncoder().encodeToString(ByteArray(12) { 7 })
        coEvery { api.list_attachments("a") } returns AttachmentListResponse(
            attachments = listOf(
                attachment("att-old", SentMailResealCrypto.seal("old".toByteArray(), old_pass)).copy(meta_nonce = legacy_nonce),
            ),
        )
        val meta = slot<UpdateAttachmentMetaRequest>()
        coEvery { api.update_attachment_meta("att-old", capture(meta)) } returns Unit

        val summary = SentMailResealer(api, store).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(checked = 1, rewritten = 1), summary)
        assertEquals("AgAAAAAAAAAAAAAA", meta.captured.meta_nonce)
        assertArrayEquals("old".toByteArray(), LevelTwoEnvelope.open_b64(meta.captured.encrypted_meta, listOf(data_kek)))
    }

    @Test
    fun the_resealed_meta_nonce_keeps_non_level_two_writes_unchanged() {
        val legacy_nonce = Base64.getEncoder().encodeToString(ByteArray(12) { 7 })
        val zeros = Base64.getEncoder().encodeToString(ByteArray(12))
        assertEquals("AgAAAAAAAAAAAAAA", SentMailResealCrypto.resealed_meta_nonce_b64(LevelTwoEnvelope.marker_b64(), legacy_nonce))
        assertEquals(legacy_nonce, SentMailResealCrypto.resealed_meta_nonce_b64(null, legacy_nonce))
        assertEquals(zeros, SentMailResealCrypto.resealed_meta_nonce_b64(null, null))
        assertEquals(zeros, SentMailResealCrypto.resealed_meta_nonce_b64(SentMailResealCrypto.sentinel_nonce_b64(), "AQ=="))
    }

    @Test
    fun reseals_attachment_details_on_imported_mail() = runTest {
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false)
        val meta_text = "{\"filename\":\"report.pdf\"}".toByteArray()
        val random_nonce = Base64.getEncoder().encodeToString(ByteArray(12) { (it + 1).toByte() })
        coEvery { api.list_imported_password_meta(null, any()) } returns ImportedPasswordMetaPage(
            attachments = listOf(
                imported_row("imp-old", SentMailResealCrypto.seal(meta_text, old_pass), random_nonce),
                imported_row("imp-new", SentMailResealCrypto.seal(meta_text, new_pass), random_nonce),
            ),
            next_cursor = "imp-new",
        )
        coEvery { api.list_imported_password_meta("imp-new", any()) } returns ImportedPasswordMetaPage(
            attachments = listOf(
                imported_row("imp-lost", SentMailResealCrypto.seal(meta_text, "older".toByteArray()), random_nonce),
            ),
            next_cursor = null,
        )
        val meta = slot<UpdateAttachmentMetaRequest>()
        coEvery { api.update_attachment_meta("imp-old", capture(meta)) } returns Unit

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(rewritten = 1, locked_attachments = 1), summary)
        assertEquals(1, summary.locked_after_reseal())
        assertEquals(random_nonce, meta.captured.meta_nonce)
        assertArrayEquals(meta_text, SentMailResealCrypto.open(meta.captured.encrypted_meta, new_pass))
        coVerify(exactly = 1) { api.update_attachment_meta(any(), any()) }
    }

    @Test
    fun counts_a_failed_imported_listing_or_write_as_failed() = runTest {
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false)
        coEvery { api.list_imported_password_meta(null, any()) } returns ImportedPasswordMetaPage(
            attachments = listOf(
                imported_row("imp-a", SentMailResealCrypto.seal("{}".toByteArray(), old_pass), "AQIDBAUGBwgJCgsM"),
            ),
            next_cursor = "imp-a",
        )
        coEvery { api.list_imported_password_meta("imp-a", any()) } throws IllegalStateException("offline")
        coEvery { api.update_attachment_meta("imp-a", any()) } throws IllegalStateException("rejected")

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(failed = 2), summary)
        coVerify(exactly = 3) { api.list_imported_password_meta("imp-a", any()) }
    }

    @Test
    fun stops_imported_paging_when_the_cursor_does_not_advance() = runTest {
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false)
        val already_new = imported_row("imp-a", SentMailResealCrypto.seal("{}".toByteArray(), new_pass), "AQIDBAUGBwgJCgsM")
        coEvery { api.list_imported_password_meta(null, any()) } returns
            ImportedPasswordMetaPage(attachments = listOf(already_new), next_cursor = "imp-a")
        coEvery { api.list_imported_password_meta("imp-a", any()) } returns
            ImportedPasswordMetaPage(attachments = listOf(already_new), next_cursor = "imp-a")

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(), summary)
        coVerify(exactly = 1) { api.list_imported_password_meta("imp-a", any()) }
    }

    @Test
    fun reseals_several_imported_rows_at_the_same_time() = runTest {
        val api = mail_api()
        coEvery { api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false)
        val nonce = "AQIDBAUGBwgJCgsM"
        coEvery { api.list_imported_password_meta(null, any()) } returns ImportedPasswordMetaPage(
            attachments = (1..6).map { imported_row("imp-$it", SentMailResealCrypto.seal("{}".toByteArray(), old_pass), nonce) },
            next_cursor = null,
        )
        val in_flight = java.util.concurrent.atomic.AtomicInteger(0)
        val peak = java.util.concurrent.atomic.AtomicInteger(0)
        coEvery { api.update_attachment_meta(any(), any()) } coAnswers {
            val now = in_flight.incrementAndGet()
            peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            Thread.sleep(150)
            in_flight.decrementAndGet()
            Unit
        }

        val summary = SentMailResealer(api).run(old_pass, new_pass)

        assertEquals(SentMailResealSummary(rewritten = 6), summary)
        assertTrue("peak ${peak.get()}", peak.get() > 1)
        assertTrue("peak ${peak.get()}", peak.get() <= SentMailResealer.IMPORTED_RESEAL_CONCURRENCY)
    }

    @Test
    fun probe_reports_imported_rows_the_current_password_cannot_open() = runTest {
        val nonce = "AQIDBAUGBwgJCgsM"
        val locked_api = mail_api()
        coEvery { locked_api.list_imported_password_meta(null, SentMailResealer.IMPORTED_PROBE_SIZE) } returns
            ImportedPasswordMetaPage(
                attachments = listOf(
                    imported_row("imp-a", SentMailResealCrypto.seal("{}".toByteArray(), new_pass), nonce),
                    imported_row("imp-b", SentMailResealCrypto.seal("{}".toByteArray(), old_pass), nonce),
                ),
            )
        val open_api = mail_api()
        coEvery { open_api.list_imported_password_meta(null, SentMailResealer.IMPORTED_PROBE_SIZE) } returns
            ImportedPasswordMetaPage(
                attachments = listOf(imported_row("imp-a", SentMailResealCrypto.seal("{}".toByteArray(), new_pass), nonce)),
            )
        val failing_api = mail_api()
        coEvery { failing_api.list_imported_password_meta(any(), any()) } throws IllegalStateException("offline")

        assertEquals(true, SentMailResealer(locked_api).imported_attachments_locked(new_pass))
        assertEquals(false, SentMailResealer(open_api).imported_attachments_locked(new_pass))
        assertNull(SentMailResealer(failing_api).imported_attachments_locked(new_pass))
    }

    private fun mail_api(): MailApi = mockk<MailApi>().also {
        coEvery { it.list_imported_password_meta(any(), any()) } returns ImportedPasswordMetaPage()
    }

    private fun imported_row(id: String, encrypted_meta: String, meta_nonce: String) = AttachmentMetaItem(
        id = id,
        mail_item_id = "mail-$id",
        encrypted_meta = encrypted_meta,
        meta_nonce = meta_nonce,
        size_bytes = 10,
    )

    private fun attachment(id: String, encrypted_meta: String) = AttachmentResponse(
        id = id,
        mail_item_id = "a",
        encrypted_data = "",
        data_nonce = "",
        size_bytes = 0,
        encrypted_meta = encrypted_meta,
        meta_nonce = Base64.getEncoder().encodeToString(ByteArray(12)),
    )

    private companion object {
        const val PGP_META = "-----BEGIN PGP MESSAGE-----\n\nwV4D\n-----END PGP MESSAGE-----\n"
    }

    private fun sent_item(id: String, sealed: String) = MailItem(
        id = id,
        item_type = "sent",
        encrypted_envelope = sealed,
        envelope_nonce = SentMailResealCrypto.sentinel_nonce_b64(),
    )
}
