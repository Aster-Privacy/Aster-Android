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

package org.astermail.android.contacts

import kotlinx.coroutines.runBlocking
import org.astermail.android.ui.contacts.Contact
import org.junit.Assert.assertEquals
import org.junit.Test

class ContactGroupTransferTest {

    private val names = listOf(
        "Work",
        "Friends, old; and \\ new",
        "A very long group name that forces the categories line to be folded in the exported file",
    )

    private val groups = names.mapIndexed { index, name ->
        ContactGroup(id = "g$index", name = name, color = "#3b82f6", contact_count = 0)
    }

    private val contacts = listOf(
        Contact(id = "ann", name = "Ann Doe", email = "ann@example.com", groups = listOf("g0")),
        Contact(id = "bob", name = "Bob Doe", email = "bob@example.com"),
    )

    private val memberships = mapOf("g0" to setOf("ann", "bob"), "g1" to setOf("ann"), "g2" to setOf("bob"))

    private fun exported(): List<Contact> =
        parse_vcards(contacts_to_vcard(with_group_names(contacts, groups, memberships)))

    private fun restore(existing: List<ContactGroup>): Pair<List<String>, Map<String, Set<String>>> {
        val all = existing.toMutableList()
        val members = mutableMapOf<String, Set<String>>()
        runBlocking {
            restore_contact_groups(
                plan_group_assignments(exported(), contacts),
                existing,
                create_group = { name, position ->
                    all.add(ContactGroup(id = "new$position", name = name, color = "", contact_count = 0))
                    "new$position"
                },
                add_members = { group_id, ids ->
                    val name = all.first { it.id == group_id }.name
                    members[name] = members[name].orEmpty() + ids
                },
            )
        }
        return all.map { it.name } to members
    }

    private val expected = mapOf(
        names[0] to setOf("ann", "bob"),
        names[1] to setOf("ann"),
        names[2] to setOf("bob"),
    )

    @Test
    fun `export then import recreates missing groups with the same members`() {
        val (created, members) = restore(emptyList())

        assertEquals(names.toSet(), created.toSet())
        assertEquals(expected, members)
    }

    @Test
    fun `import reuses existing groups by name`() {
        val (all, members) = restore(groups)

        assertEquals(names, all)
        assertEquals(expected, members)
    }
}
