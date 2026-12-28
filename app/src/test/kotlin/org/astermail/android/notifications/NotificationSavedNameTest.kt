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

import org.astermail.android.security.SenderTrustContact
import org.astermail.android.security.SenderTrustStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotificationSavedNameTest {

    private fun message(verification: String? = null) = push_trust_message(
        item_type = "received",
        is_external = false,
        sender_name = "R. V.",
        sender_email = "robin@astermail.org",
        display_sender_name = null,
        display_sender_email = null,
        sender_verification = verification,
    )

    @Before
    fun save_contact() {
        SenderTrustStore.clear()
        SenderTrustStore.set_contacts(listOf(SenderTrustContact("Robin Vale", listOf("robin@astermail.org"))))
    }

    @After
    fun forget_contact() = SenderTrustStore.clear()

    @Test
    fun a_pushed_message_names_the_sender_the_way_the_contact_is_saved() {
        assertEquals("Robin Vale", push_sender_name(message(), "R. V."))
    }

    @Test
    fun a_sender_that_is_not_saved_keeps_the_typed_name() {
        SenderTrustStore.set_contacts(emptyList())
        assertEquals("R. V.", push_sender_name(message(), "R. V."))
    }

    @Test
    fun only_a_push_from_a_saved_contact_asks_for_the_sender_check() {
        assertTrue(push_needs_sender_check(null, "R. V.", "robin@astermail.org"))
        assertFalse(push_needs_sender_check(null, "Robin Vale", "robin@astermail.org"))
        assertFalse(push_needs_sender_check(null, "Dana", "dana@example.com"))
        assertFalse(push_needs_sender_check(message(), "R. V.", "robin@astermail.org"))
    }

    @Test
    fun a_push_without_a_checked_sender_keeps_the_typed_name() {
        assertEquals("R. V.", push_sender_name(null, "R. V."))
    }
}
