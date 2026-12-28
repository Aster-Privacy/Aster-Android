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

package org.astermail.android.ui.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContactWithoutEmailTest {
    private val phone_only = Contact(id = "c_phone", name = "", email = "", phone = "+1 555 0100")

    @Test
    fun `a contact without a name sorts by the title it shows`() {
        val company_only = Contact(id = "c_company", name = "", email = "", company = "aster")
        val named = Contact(id = "c_named", name = "Zed", email = "")

        assertEquals(
            listOf("c_phone", "c_company", "c_named"),
            listOf(named, company_only, phone_only).sortedBy(::contact_sort_key).map { it.id },
        )
    }

    @Test
    fun `compose has no addresses for contacts without an email`() {
        val mail = Contact(id = "c_mail", name = "Ada", email = "ada@example.org")

        assertEquals(emptyList<String>(), contact_compose_addresses(listOf(phone_only)))
        assertEquals(listOf("ada@example.org"), contact_compose_addresses(listOf(phone_only, mail)))
    }

    @Test
    fun `a favorite without a name shows the whole phone number`() {
        assertEquals("+1 555 0100", contact_short_name(phone_only))
        assertEquals("Ada", contact_short_name(Contact(id = "c_mail", name = "Ada Byron", email = "")))
    }

    @Test
    fun `a sender is found by their work address`() {
        val contacts = listOf(Contact(id = "c_work", name = "Ada", email = "ada@example.org", work_email = "ada@example.net"))

        assertEquals("c_work", contact_for_sender(contacts, "ada@example.net")?.id)
    }

    @Test
    fun `a blank sender address matches no contact`() {
        assertNull(contact_for_sender(listOf(phone_only), ""))
    }
}
