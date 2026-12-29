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

package org.astermail.android.security

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class SavedContactNamesTest {

    private val message = SenderTrustMessage(
        sender_name = "R. V.",
        sender_email = "robin@example.com",
        dmarc_result = "pass",
        sender_aligned = true,
        is_external = true,
    )

    @Before
    fun save_contacts() {
        SenderTrustStore.clear()
        SenderTrustStore.set_contacts(
            listOf(SenderTrustContact(" Robin Vale ", listOf("Robin@example.com", "rv@example.net"))),
        )
    }

    @After
    fun forget_contacts() = SenderTrustStore.clear()

    @Test
    fun finds_the_saved_name_by_exact_address() {
        assertEquals("Robin Vale", saved_contact_name(" ROBIN@example.com"))
        assertEquals("Robin Vale", saved_contact_name("rv@example.net"))
        assertEquals("", saved_contact_name("robin@example.com.other.test"))
        assertEquals("", saved_contact_name(null))
    }

    @Test
    fun a_contact_saved_without_a_name_keeps_the_typed_name() {
        SenderTrustStore.set_contacts(
            listOf(SenderTrustContact("rv@example.net", listOf("rv@example.net", "robin@example.com"))),
        )
        assertEquals("", saved_contact_name("robin@example.com"))
        assertEquals("R. V.", trusted_sender_name(message, "R. V.", "Unknown"))
    }

    @Test
    fun a_sender_is_named_the_way_the_contact_is_saved() {
        assertEquals("Robin Vale", trusted_sender_name(message, "R. V.", "Unknown"))
    }

    @Test
    fun a_renamed_or_deleted_contact_changes_the_name_at_once() {
        SenderTrustStore.set_contacts(listOf(SenderTrustContact("Robin", listOf("robin@example.com"))))
        assertEquals("Robin", trusted_sender_name(message, "R. V.", "Unknown"))

        SenderTrustStore.set_contacts(emptyList())
        assertEquals("R. V.", trusted_sender_name(message, "R. V.", "Unknown"))
    }

    @Test
    fun mail_that_failed_authentication_keeps_the_typed_name() {
        val failed = message.copy(dmarc_result = "fail", sender_aligned = false)
        assertEquals("R. V.", trusted_sender_name(failed, "R. V.", "Unknown"))
    }
}
