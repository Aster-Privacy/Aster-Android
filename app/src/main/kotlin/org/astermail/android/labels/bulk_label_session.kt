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

package org.astermail.android.labels

class bulk_label_session(private val gather: (deliver: (List<String>) -> Unit) -> Unit) {
    var ids: List<String>? = null
        private set

    var changed: Boolean = false
        private set

    fun toggle(
        tag_token: String,
        applied: Set<String>,
        on_apply: (List<String>) -> Unit,
        on_remove: (List<String>) -> Unit,
    ) {
        val remove = tag_token in applied
        with_ids { target -> if (remove) on_remove(target) else on_apply(target) }
    }

    fun create(
        create_tag: (on_created: (String) -> Unit) -> Unit,
        on_apply: (ids: List<String>, tag_token: String) -> Unit,
    ) {
        with_ids { target -> create_tag { tag_token -> on_apply(target, tag_token) } }
    }

    private fun with_ids(action: (List<String>) -> Unit) {
        changed = true
        val known = ids
        if (known != null) {
            action(known)
            return
        }
        gather { gathered ->
            val target = ids ?: gathered.also { ids = it }
            action(target)
        }
    }
}
