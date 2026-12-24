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

package org.astermail.android.ui.settings.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.ChevronDown
import compose.icons.tablericons.Search
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.design.components.aster_menu
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.design.field_surface_color
import org.astermail.android.ui.search.fold_text

private const val alias_search_threshold = 8
private const val alias_list_max_height_dp = 256

@Composable
internal fun primary_address_alias_picker(
    aliases: List<String>,
    selected: String?,
    on_select: (String) -> Unit,
) {
    val colors = AsterMaterial.colors
    var open by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(AsterShapes.control)
                .background(field_surface_color(colors), AsterShapes.control)
                .testTag("primary_alias_trigger")
                .clickable(role = Role.DropdownList) { open = true }
                .padding(horizontal = AsterSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = selected ?: stringResource(R.string.address_change_choose_alias),
                color = if (selected == null) colors.text_muted else colors.text_primary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = TablerIcons.ChevronDown,
                contentDescription = null,
                tint = colors.text_muted,
                modifier = Modifier.size(20.dp),
            )
        }
        aster_menu(expanded = open, on_dismiss = { open = false }) {
            alias_options(
                aliases = aliases,
                selected = selected,
                on_select = { alias ->
                    on_select(alias)
                    open = false
                },
            )
        }
    }
}

@Composable
private fun alias_options(
    aliases: List<String>,
    selected: String?,
    on_select: (String) -> Unit,
) {
    val colors = AsterMaterial.colors
    var query by remember { mutableStateOf("") }
    val matches = remember(aliases, query) {
        val needle = fold_text(query.trim())
        aliases.filter { fold_text(it).contains(needle) }
    }

    if (aliases.size > alias_search_threshold) {
        AsterTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.sm, vertical = AsterSpacing.xs)
                .testTag("primary_alias_search"),
            placeholder = stringResource(R.string.mail_rules_search_aliases),
            keyboard_options = KeyboardOptions(imeAction = ImeAction.Search),
            leading_icon = {
                Icon(
                    imageVector = TablerIcons.Search,
                    contentDescription = null,
                    tint = colors.text_muted,
                    modifier = Modifier.size(20.dp),
                )
            },
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = alias_list_max_height_dp.dp)
            .testTag("primary_alias_list")
            .verticalScroll(rememberScrollState()),
    ) {
        matches.forEach { alias ->
            aster_menu_item(
                label = alias,
                selected = alias == selected,
                on_click = { on_select(alias) },
            )
        }
        if (matches.isEmpty()) {
            Text(
                text = stringResource(R.string.mail_rules_no_alias_matches),
                color = colors.text_muted,
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
            )
        }
    }
}
