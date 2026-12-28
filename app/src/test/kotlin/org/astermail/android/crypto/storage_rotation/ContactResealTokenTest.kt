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

package org.astermail.android.crypto.storage_rotation

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class ContactResealTokenTest {
    private fun record(emails: List<String>, phone: String) = JsonObject(
        mapOf(
            "first_name" to JsonPrimitive("John"),
            "last_name" to JsonPrimitive("Smith"),
            "emails" to JsonArray(emails.map { JsonPrimitive(it) }),
            "phone" to JsonPrimitive(phone),
        ),
    )

    @Test
    fun `a key change keeps the phone number in the token of a contact without an email`() {
        assertEquals("john smith \u0000555 0100", contact_reseal_token_input(record(emptyList(), "555 0100")))
    }

    @Test
    fun `a contact with an email keeps the earlier token input`() {
        assertEquals("john smith a@b.co", contact_reseal_token_input(record(listOf("a@b.co"), "555 0100")))
    }
}
