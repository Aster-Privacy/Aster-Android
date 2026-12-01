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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InternalSenderAuthenticationTest {

    private fun message(
        is_external: Boolean = false,
        item_type: String = "received",
        pgp_encrypted: Boolean = true,
        pgp_signature: PgpSignatureStatus = PgpSignatureStatus.NONE,
        e2e_verified: Boolean = false,
    ) = ThreadMessage(
        id = "m1",
        sender_name = "Sender",
        sender_email = "sender@astermail.org",
        to_label = "me",
        timestamp = 0L,
        body = "body",
        is_external = is_external,
        item_type = item_type,
        pgp_encrypted = pgp_encrypted,
        pgp_signature = pgp_signature,
        e2e_verified = e2e_verified,
    )

    @Test
    fun internal_mail_needs_a_verified_body_signature() {
        for (status in listOf(PgpSignatureStatus.NONE, PgpSignatureStatus.UNVERIFIED, PgpSignatureStatus.INVALID)) {
            val unsigned = message(pgp_signature = status)
            assertFalse(status.name, unsigned.is_e2e_encrypted)
            assertFalse(status.name, unsigned.shows_pgp_label)
            assertTrue(status.name, unsigned.is_unsigned_internal)
            assertEquals(status.name, MessageEncryptionDisplay.UNSIGNED_INTERNAL, unsigned.encryption_display)
        }
        val signed = message(pgp_signature = PgpSignatureStatus.VALID)
        assertTrue(signed.is_e2e_encrypted)
        assertFalse(signed.is_unsigned_internal)
        assertEquals(MessageEncryptionDisplay.END_TO_END_PGP, signed.encryption_display)
    }

    @Test
    fun outside_and_own_mail_keep_the_previous_rule() {
        val outside = message(is_external = true)
        assertTrue(outside.is_e2e_encrypted)
        assertFalse(outside.is_unsigned_internal)
        for (item_type in listOf("sent", "scheduled")) {
            val own = message(item_type = item_type)
            assertTrue(item_type, own.has_end_to_end_pgp)
            assertFalse(item_type, own.is_unsigned_internal)
        }
    }

    @Test
    fun ratchet_verified_internal_mail_stays_end_to_end() {
        val sealed = message(pgp_encrypted = false, e2e_verified = true)
        assertTrue(sealed.is_e2e_encrypted)
        assertEquals(MessageEncryptionDisplay.END_TO_END, sealed.encryption_display)
    }

    @Test
    fun undecrypted_body_never_counts() {
        assertFalse(pgp_body_end_to_end(false, PgpSignatureStatus.VALID, false, "received"))
        assertFalse(pgp_body_end_to_end(false, PgpSignatureStatus.NONE, true, "received"))
        val plain = message(pgp_encrypted = false)
        assertFalse(plain.is_unsigned_internal)
        assertEquals(MessageEncryptionDisplay.IN_TRANSIT, plain.encryption_display)
    }
}
