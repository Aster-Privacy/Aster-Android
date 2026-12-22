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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import org.astermail.android.R
import org.astermail.android.api.tags.TagItem
import org.astermail.android.labels.bulk_label_session
import org.astermail.android.labels.tag_display_name
import org.astermail.android.labels.tag_rows

@Composable
internal fun bulk_label_sheet(
    tags: List<TagItem>,
    selected_ids: List<String>,
    tag_tokens_of: (ids: Set<String>) -> List<List<String>>,
    gather: (deliver: (List<String>) -> Unit) -> Unit,
    on_apply: (ids: List<String>, tag_token: String, display_name: String) -> Unit,
    on_remove: (ids: List<String>, tag_token: String, display_name: String) -> Unit,
    create_tag: (
        name: String,
        color: String,
        icon: String?,
        parent_token: String?,
        on_created: (String) -> Unit,
    ) -> Unit,
    on_close: (changed: Boolean) -> Unit,
) {
    val latest_gather by rememberUpdatedState(gather)
    val session = remember { bulk_label_session { deliver -> latest_gather(deliver) } }
    val applied_tags = tag_tokens_of((session.ids ?: selected_ids).toSet())
        .map { it.toSet() }
        .reduceOrNull { shared, tokens -> shared intersect tokens }
        .orEmpty()
    val unknown_label = stringResource(R.string.label_decrypt_failed)
    tag_picker_sheet(
        title = stringResource(R.string.edit_labels),
        empty_message = stringResource(R.string.no_labels_yet),
        items = tag_rows(tags),
        on_close = { on_close(session.changed) },
        on_pick = { picked ->
            val display = tag_display_name(picked, unknown_label)
            session.toggle(
                tag_token = picked.tag_token,
                applied = applied_tags,
                on_apply = { ids -> on_apply(ids, picked.tag_token, display) },
                on_remove = { ids -> on_remove(ids, picked.tag_token, display) },
            )
        },
        applied_tokens = applied_tags,
        on_create = { name, color, icon, parent_token ->
            session.create(
                create_tag = { on_created -> create_tag(name, color, icon, parent_token, on_created) },
                on_apply = { ids, tag_token -> on_apply(ids, tag_token, name) },
            )
        },
    )
}
