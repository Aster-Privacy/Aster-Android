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

    private fun signed_only(signed_headers: String, is_external: Boolean = true): Boolean {
        val entity = "Content-Type: text/plain; charset=utf-8\r\n$signed_headers\r\nhello\r\n"
        val opened = resolve_pgp_body_fields(
            PgpBodyFields(
                "-----BEGIN PGP MESSAGE-----",
                null,
                false,
                PgpSignatureStatus.NONE,
                sender_email = "sender@example.test",
                subject = "Quarterly plan",
            ),
        ) { PgpDecryptionResult(entity, PgpSignatureStatus.VALID) }
        return is_signed_only(opened.pgp_signature, opened.signed_headers_cover, is_external, "received")
    }

    @Test
    fun outside_mail_is_verified_only_when_signed_headers_cover_what_is_shown() {
        val from = "From: sender@example.test\r\n"

        assertTrue(signed_only(""))
        assertTrue(signed_only(from))
        assertTrue(signed_only("Subject: Quarterly plan\r\n"))
        assertTrue(signed_only("${from}Subject: Another subject\r\n"))
        assertFalse(signed_only("${from}Subject: Quarterly plan\r\n"))
        assertFalse(signed_only("${from}Subject: =?utf-8?q?Quarterly_plan?=\r\n"))
        assertFalse(signed_only("", is_external = false))
    }
}
