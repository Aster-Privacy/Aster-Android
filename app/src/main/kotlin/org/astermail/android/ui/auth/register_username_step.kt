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

package org.astermail.android.ui.auth

import compose.icons.TablerIcons
import compose.icons.tablericons.*

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.astermail.android.design.components.aster_menu
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.AsterExpandVisibility
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.ui.common.pill_toggle

@Composable
fun RegisterUsernameStep(
    state: RegisterFlowState,
    error_message: String?,
    on_next: () -> Unit,
    is_checking: Boolean = false,
    on_sign_in: () -> Unit,
) {
    val colors = AsterMaterial.colors

    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.register_title),
            subtitle = stringResource(R.string.onboarding_address_subtitle),
        )

        var held_error by remember { mutableStateOf(error_message) }
        LaunchedEffect(error_message) { if (error_message != null) held_error = error_message }
        AsterExpandVisibility(visible = error_message != null) {
            Column {
                error_banner(message = error_message ?: held_error.orEmpty())
                Spacer(Modifier.height(AsterSpacing.lg))
            }
        }

        AsterTextField(
            value = state.username.value,
            onValueChange = { input ->
                val filtered = input.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '.' }
                state.username.value = filtered.replace(Regex("\\.{2,}"), ".").trimStart('.')
            },
            label = stringResource(R.string.onboarding_address_label),
            placeholder = stringResource(R.string.username_placeholder),
            keyboard_options = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Done,
            ),
            keyboard_actions = KeyboardActions(
                onDone = {
                    if (!is_checking && state.username.value.replace(".", "").length in 3..40) on_next()
                },
            ),
            trailing_icon = {
                domain_picker(
                    selected = state.email_domain.value,
                    on_select = { state.email_domain.value = it },
                )
            },
            content_type = ContentType.NewUsername,
        )

        Spacer(Modifier.height(AsterSpacing.xl))

        AsterButton(
            label = stringResource(if (is_checking) R.string.checking_availability else R.string.continue_action),
            onClick = on_next,
            enabled = !is_checking && state.username.value.replace(".", "").length in 3..40,
            is_loading = is_checking,
        )

        Spacer(Modifier.height(AsterSpacing.lg))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Text(
                text = stringResource(R.string.have_account_prompt),
                color = colors.text_tertiary,
                fontSize = 14.sp,
            )
            Text(
                text = stringResource(R.string.sign_in),
                color = colors.accent_blue,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = on_sign_in),
            )
        }
    }
}

@Composable
internal fun domain_toggle(
    selected: String,
    on_select: (String) -> Unit,
) {
    val options = listOf("astermail.org", "aster.cx")
    pill_toggle(
        labels = options.map { "@$it" },
        selected_index = options.indexOf(selected).coerceAtLeast(0),
        on_select = { on_select(options[it]) },
    )
}

@Composable
private fun domain_picker(
    selected: String,
    on_select: (String) -> Unit,
) {
    val colors = AsterMaterial.colors
    val options = listOf("astermail.org", "aster.cx")
    var expanded by remember { mutableStateOf(false) }
    val switch_label = stringResource(R.string.switch_domain)
    Box {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClickLabel = switch_label) { expanded = true }
                .semantics { contentDescription = "$switch_label, @$selected" }
                .padding(start = AsterSpacing.sm, end = AsterSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "@$selected",
                color = colors.text_secondary,
                fontSize = 15.sp,
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = TablerIcons.ChevronDown,
                contentDescription = null,
                tint = colors.text_muted,
                modifier = Modifier.size(16.dp),
            )
        }
        aster_menu(
            expanded = expanded,
            on_dismiss = { expanded = false },
            min_width = 180.dp,
        ) {
            options.forEach { domain ->
                aster_menu_item(
                    label = "@$domain",
                    selected = domain == selected,
                    on_click = {
                        on_select(domain)
                        expanded = false
                    },
                )
            }
        }
    }
}
