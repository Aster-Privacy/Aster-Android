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

import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.tags.TagCountItem

fun unread_counts_by_tag(items: List<TagCountItem>): Map<String, Int> =
    items.mapNotNull { item ->
        val unread = item.unread_count?.takeIf { it > 0 } ?: return@mapNotNull null
        item.tag_token to unread.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }.toMap()

fun tag_unread_badge(enabled: Boolean, counts: Map<String, Int>, tag_token: String): Int =
    if (enabled) counts[tag_token] ?: 0 else 0

fun folder_unread_badge(label: LabelItem, deltas: Map<String, Int>, locked: Boolean): Int =
    if (locked) {
        0
    } else {
        ((label.unread_count?.toInt() ?: 0) + (deltas[label.label_token] ?: 0)).coerceAtLeast(0)
    }
