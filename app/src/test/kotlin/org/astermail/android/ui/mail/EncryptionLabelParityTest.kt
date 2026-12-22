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

package org.astermail.android.ui.mail

import org.astermail.android.crypto.PgpSignatureStatus
import org.astermail.android.crypto.SentEncryptionScope
import org.junit.Assert.assertEquals
import org.junit.Test

class EncryptionLabelParityTest {

    private enum class Label { END_TO_END_PGP, END_TO_END, IN_TRANSIT }

    private class Case(val name: String, val message: ThreadMessage, val expected: Label)

    private fun message(
        sender_email: String = "sender@astermail.org",
        is_external: Boolean = false,
        system_origin: Boolean = false,
        item_type: String = "received",
        has_recipient_key: Boolean? = null,
        pgp_encrypted: Boolean = false,
        pgp_signature: PgpSignatureStatus = PgpSignatureStatus.NONE,
        e2e_verified: Boolean = false,
        sent_encryption_scope: SentEncryptionScope? = null,
    ) = ThreadMessage(
        id = "m1",
        sender_name = "Sender",
        sender_email = sender_email,
        to_label = "me",
        timestamp = 0L,
        body = "body",
        is_external = is_external,
        system_origin = system_origin,
        item_type = item_type,
        has_recipient_key = has_recipient_key,
        pgp_encrypted = pgp_encrypted,
        pgp_signature = pgp_signature,
        e2e_verified = e2e_verified,
        sent_encryption_scope = sent_encryption_scope,
    )

    private val cases = listOf(
        Case("aster to aster ratchet", message(e2e_verified = true), Label.END_TO_END),
        Case("aster to aster not opened", message(), Label.IN_TRANSIT),
        Case(
            "outside pgp valid signature",
            message(sender_email = "a@example.com", is_external = true, pgp_encrypted = true, pgp_signature = PgpSignatureStatus.VALID),
            Label.END_TO_END_PGP,
        ),
        Case(
            "outside pgp invalid signature",
            message(sender_email = "a@example.com", is_external = true, pgp_encrypted = true, pgp_signature = PgpSignatureStatus.INVALID),
            Label.END_TO_END_PGP,
        ),
        Case(
            "outside pgp unsigned",
            message(sender_email = "a@example.com", is_external = true, pgp_encrypted = true),
            Label.END_TO_END_PGP,
        ),
        Case(
            "internal pgp unsigned",
            message(pgp_encrypted = true),
            Label.IN_TRANSIT,
        ),
        Case(
            "internal pgp invalid signature",
            message(pgp_encrypted = true, pgp_signature = PgpSignatureStatus.INVALID),
            Label.IN_TRANSIT,
        ),
        Case(
            "internal pgp valid signature",
            message(pgp_encrypted = true, pgp_signature = PgpSignatureStatus.VALID),
            Label.END_TO_END_PGP,
        ),
        Case("outside plain", message(sender_email = "a@example.com", is_external = true), Label.IN_TRANSIT),
        Case(
            "outside plain with server flag",
            message(sender_email = "a@example.com", is_external = true, e2e_verified = true),
            Label.IN_TRANSIT,
        ),
        Case(
            "sent to aster recipients",
            message(item_type = "sent", sent_encryption_scope = SentEncryptionScope.INTERNAL),
            Label.END_TO_END,
        ),
        Case(
            "sent to outside recipients with keys",
            message(item_type = "sent", sent_encryption_scope = SentEncryptionScope.OUTSIDE),
            Label.END_TO_END_PGP,
        ),
        Case("sent to outside recipients without keys", message(item_type = "sent", is_external = true), Label.IN_TRANSIT),
        Case(
            "system mail from noreply",
            message(sender_email = "no-reply@astermail.org", system_origin = true),
            Label.IN_TRANSIT,
        ),
    )

    private fun detail_label(message: ThreadMessage): Label = when (message.encryption_display) {
        MessageEncryptionDisplay.END_TO_END_PGP -> Label.END_TO_END_PGP
        MessageEncryptionDisplay.END_TO_END -> Label.END_TO_END
        MessageEncryptionDisplay.UNSIGNED_INTERNAL, MessageEncryptionDisplay.IN_TRANSIT -> Label.IN_TRANSIT
    }

    private fun header_label(messages: List<ThreadMessage>): Label = when {
        thread_is_pgp_encrypted(messages) -> Label.END_TO_END_PGP
        thread_is_end_to_end_encrypted(messages) -> Label.END_TO_END
        else -> Label.IN_TRANSIT
    }

    @Test
    fun header_and_details_agree_for_every_mail_type() {
        for (case in cases) {
            assertEquals(case.name, case.expected, detail_label(case.message))
            assertEquals(case.name, case.expected, header_label(listOf(case.message)))
        }
    }

    @Test
    fun mixed_thread_header_never_claims_more_than_its_weakest_message() {
        val sealed = message(e2e_verified = true)
        val plain = message(sender_email = "a@example.com", is_external = true)
        assertEquals(Label.IN_TRANSIT, header_label(listOf(sealed, plain)))
        assertEquals(Label.END_TO_END, detail_label(sealed))
        assertEquals(Label.IN_TRANSIT, detail_label(plain))
    }

    @Test
    fun a_message_the_server_marked_as_its_own_is_from_aster() {
        val marked = message(sender_email = "updates@astermail.org", system_origin = true)
        assertEquals(true, thread_is_from_aster(listOf(marked)))
        assertEquals(true, thread_is_from_aster(listOf(marked, marked)))
        assertEquals(Label.IN_TRANSIT, header_label(listOf(marked)))
    }

    @Test
    fun an_official_looking_sender_without_the_mark_is_not_from_aster() {
        assertEquals(false, thread_is_from_aster(emptyList()))
        assertEquals(false, thread_is_from_aster(listOf(message(sender_email = "updates@astermail.org"))))
        assertEquals(
            false,
            thread_is_from_aster(
                listOf(message(sender_email = "updates@astermail.org", system_origin = true, is_external = true)),
            ),
        )
    }

    @Test
    fun a_mixed_thread_is_not_from_aster() {
        val marked = message(sender_email = "hello@astermail.org", system_origin = true)
        assertEquals(false, thread_is_from_aster(listOf(marked, message())))
    }
}
