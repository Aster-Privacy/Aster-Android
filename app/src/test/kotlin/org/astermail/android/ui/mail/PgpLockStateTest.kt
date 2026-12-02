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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PgpLockStateTest {

    private fun message(
        is_external: Boolean,
        signature: PgpSignatureStatus,
        item_type: String = "received",
        pgp_encrypted: Boolean = true,
    ) = ThreadMessage(
        id = "1",
        sender_name = "Someone",
        sender_email = "someone@example.com",
        to_label = "me",
        timestamp = 0L,
        body = "",
        item_type = item_type,
        is_external = is_external,
        pgp_encrypted = pgp_encrypted,
        pgp_signature = signature,
    )

    @Test
    fun internal_received_pgp_without_valid_signature_is_not_end_to_end() {
        assertFalse(message(false, PgpSignatureStatus.NONE).is_e2e_encrypted)
        assertFalse(message(false, PgpSignatureStatus.UNVERIFIED).is_e2e_encrypted)
        assertFalse(message(false, PgpSignatureStatus.INVALID).is_e2e_encrypted)
    }

    @Test
    fun internal_received_pgp_with_valid_signature_is_end_to_end() {
        assertTrue(message(false, PgpSignatureStatus.VALID).is_e2e_encrypted)
    }

    @Test
    fun external_received_pgp_stays_end_to_end_without_signature() {
        assertTrue(message(true, PgpSignatureStatus.NONE).is_e2e_encrypted)
    }

    @Test
    fun internal_sent_copy_pgp_stays_end_to_end() {
        assertTrue(message(false, PgpSignatureStatus.NONE, item_type = "sent").is_e2e_encrypted)
    }

    @Test
    fun message_without_pgp_is_not_end_to_end_by_pgp() {
        assertFalse(message(false, PgpSignatureStatus.VALID, pgp_encrypted = false).has_end_to_end_pgp)
    }
}
