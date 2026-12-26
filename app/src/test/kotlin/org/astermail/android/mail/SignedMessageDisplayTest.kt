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

import org.astermail.android.crypto.PgpDecryptionResult
import org.astermail.android.crypto.PgpSignatureStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignedMessageDisplayTest {

    private fun shown_status(signed_from: String?, sender: String): PgpSignatureStatus {
        val from = signed_from?.let { "From: $it\r\n" }.orEmpty()
        val entity = "Content-Type: text/plain; charset=utf-8\r\n${from}\r\nhello\r\n"
        return resolve_pgp_body_fields(
            PgpBodyFields("-----BEGIN PGP MESSAGE-----", null, false, PgpSignatureStatus.NONE, sender_email = sender),
        ) { PgpDecryptionResult(entity, PgpSignatureStatus.VALID) }.pgp_signature
    }

    @Test
    fun a_signed_from_that_differs_from_the_sender_is_not_verified() {
        val sender = "sender@example.test"

        assertEquals(PgpSignatureStatus.UNVERIFIED, shown_status("Other <other@example.test>", sender))
        assertEquals(PgpSignatureStatus.VALID, shown_status("\"Sender <x>\"\r\n <Sender@Example.test>", sender))
        assertEquals(PgpSignatureStatus.VALID, shown_status("sender@example.test", "Sender <SENDER@example.test>"))
        assertEquals(PgpSignatureStatus.VALID, shown_status(null, sender))
    }

    private val from = "From: sender@example.test\r\n"
    private val subject = "Subject: Quarterly plan\r\n"

    private fun signed_entity(signed_headers: String, body: String = "hello"): String =
        "Content-Type: text/plain; charset=utf-8\r\n$signed_headers\r\n$body\r\n"

    private fun opened(signed_headers: String, html: String? = null): PgpBodyFields =
        resolve_pgp_body_fields(
            PgpBodyFields(
                "-----BEGIN PGP MESSAGE-----text",
                html?.let { "-----BEGIN PGP MESSAGE-----html" },
                false,
                PgpSignatureStatus.NONE,
                sender_email = "sender@example.test",
                subject = "Quarterly plan",
            ),
        ) { armored ->
            val plaintext = if (armored.endsWith("html")) html.orEmpty() else signed_entity(signed_headers)
            PgpDecryptionResult(plaintext, PgpSignatureStatus.VALID)
        }

    private fun signed_only(
        signed_headers: String,
        is_external: Boolean = true,
        sender_name: String = "",
        display_sender_name: String? = null,
        display_sender_email: String? = null,
    ): Boolean {
        val fields = opened(signed_headers)
        return is_signed_only(
            fields.pgp_signature,
            covered_sender_name(null, fields, null, null),
            sender_name,
            "sender@example.test",
            display_sender_name,
            display_sender_email,
            is_external,
            "received",
        )
    }

    @Test
    fun outside_mail_is_verified_only_when_signed_headers_cover_what_is_shown() {
        assertTrue(signed_only(""))
        assertTrue(signed_only(from))
        assertTrue(signed_only(subject))
        assertTrue(signed_only("${from}Subject: Another subject\r\n"))
        assertFalse(signed_only(from + subject))
        assertFalse(signed_only("${from}Subject: =?utf-8?q?Quarterly_plan?=\r\n"))
        assertFalse(signed_only("", is_external = false))
    }

    @Test
    fun another_shown_sender_address_is_not_covered() {
        assertTrue(signed_only(from + subject, display_sender_email = "other@example.test"))
        assertFalse(signed_only(from + subject, display_sender_email = "Sender@Example.test"))
    }

    @Test
    fun another_shown_sender_name_is_not_covered() {
        val named = "From: \"Jane Doe\" <sender@example.test>\r\n$subject"

        assertTrue(signed_only(from + subject, sender_name = "Jane Doe"))
        assertTrue(signed_only(named, sender_name = "Support"))
        assertTrue(signed_only(named, display_sender_name = "Support"))
        assertFalse(signed_only(named, sender_name = "Jane Doe"))
        assertFalse(signed_only(from + subject, sender_name = "sender@example.test"))
        assertFalse(signed_only(from + subject, sender_name = "sender"))
    }

    @Test
    fun a_separately_signed_html_part_is_not_covered() {
        val fields = opened(from + subject, html = "<p>different</p>")

        assertNull(covered_sender_name(null, fields, null, null))
        assertNull(covered_sender_name(null, fields, "Jane Doe", "Quarterly plan"))
    }

    @Test
    fun sealed_details_need_a_signed_subject_to_cover() {
        val fields = opened("")

        assertNull(covered_sender_name(null, fields, "Jane Doe", null))
        assertEquals("Jane Doe", covered_sender_name(null, fields, "Jane Doe", "Quarterly plan"))
    }
}
