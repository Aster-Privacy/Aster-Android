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

class bulk_label_session {
    var ids: List<String>? = null
        private set

    var changed: Boolean = false
        private set

    fun run(gather: ((List<String>) -> Unit) -> Unit, action: (List<String>) -> Unit) {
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
