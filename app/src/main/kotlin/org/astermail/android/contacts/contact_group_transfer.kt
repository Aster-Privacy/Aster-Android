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

import java.util.Locale
import org.astermail.android.ui.contacts.Contact

data class GroupAssignment(val name: String, val contact_ids: List<String>)

private fun group_name_key(name: String): String = name.trim().lowercase(Locale.ROOT)

fun with_group_names(
    contacts: List<Contact>,
    groups: List<ContactGroup>,
    memberships: Map<String, Set<String>>,
): List<Contact> =
    contacts.map { contact ->
        contact.copy(
            groups = groups.filter { memberships[it.id]?.contains(contact.id) == true }.map { it.name },
        )
    }

fun plan_group_assignments(incoming: List<Contact>, stored: List<Contact>): List<GroupAssignment> {
    val active = stored.filter { it.deleted_at.isBlank() && it.id.isNotBlank() }
    val find_match = import_matcher(active)
    val names = LinkedHashMap<String, String>()
    val members = LinkedHashMap<String, LinkedHashSet<String>>()
    for (contact in incoming) {
        if (contact.groups.isEmpty()) continue
        val target = find_match(contact) ?: continue
        for (group in contact.groups) {
            val key = group_name_key(group)
            if (key.isEmpty()) continue
            names.getOrPut(key) { group.trim() }
            members.getOrPut(key) { LinkedHashSet() }.add(target.id)
        }
    }
    return members.map { (key, ids) -> GroupAssignment(names.getValue(key), ids.toList()) }
}

suspend fun restore_contact_groups(
    assignments: List<GroupAssignment>,
    existing: List<ContactGroup>,
    create_group: suspend (name: String, position: Int) -> String,
    add_members: suspend (group_id: String, contact_ids: List<String>) -> Unit,
) {
    val ids_by_name = LinkedHashMap<String, String>()
    for (group in existing) ids_by_name.putIfAbsent(group_name_key(group.name), group.id)
    var position = existing.size
    for (assignment in assignments) {
        val group_id = ids_by_name.getOrPut(group_name_key(assignment.name)) {
            create_group(assignment.name, position++)
        }
        add_members(group_id, assignment.contact_ids)
    }
}
