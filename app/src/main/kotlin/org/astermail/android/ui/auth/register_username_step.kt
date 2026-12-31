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
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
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

internal data class typed_address(val text: String, val name: String, val domain: String?)

internal fun clean_address_name(input: String): String =
    input.lowercase()
        .filter { it in 'a'..'z' || it in '0'..'9' || it == '.' }
        .replace(Regex("\\.{2,}"), ".")
        .trimStart('.')
        .take(40)

internal fun read_typed_address(input: String): typed_address {
    val typed = input.trim().lowercase()
    val name = clean_address_name(typed.substringBefore('@'))
    if ('@' !in typed) return typed_address(name, name, null)
    val domain = typed.substringAfter('@')
        .filter { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }
    return typed_address("$name@$domain", name, domain)
}

internal fun is_name_too_short(name: String): Boolean =
    name.isNotEmpty() && name.replace(".", "").length < 3

internal fun display_name_from_address(local_part: String): String =
    local_part.split('.', '_', '-')
        .map { word -> word.filterNot { it.isDigit() } }
        .filter { it.isNotEmpty() }
        .joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(java.util.Locale.ROOT) } }

@Composable
internal fun setup_display_name_field(value: String, on_change: (String) -> Unit) {
    AsterTextField(
        value = value,
        onValueChange = { on_change(it.take(100)) },
        label = stringResource(R.string.display_name),
        placeholder = stringResource(R.string.your_name),
        keyboard_options = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
        ),
        content_type = ContentType.PersonFullName,
    )
    Spacer(Modifier.height(AsterSpacing.lg))
}

@Composable
internal fun name_too_short_line() {
    val tint = AsterMaterial.colors.warning
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 20.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Error,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(R.string.create_alias_too_short).trimEnd('.', '\u3002', '\u0964'),
            color = tint,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
fun RegisterUsernameStep(
    state: RegisterFlowState,
    domain_options: List<String>,
    error_message: String?,
    on_next: () -> Unit,
    is_checking: Boolean = false,
    on_sign_in: () -> Unit,
) {
    val colors = AsterMaterial.colors
    var typed by rememberSaveable { mutableStateOf(state.username.value) }
    val submit: () -> Unit = {
        typed = state.username.value
        on_next()
    }

    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.register_title),
            subtitle = stringResource(R.string.onboarding_address_subtitle),
        )

        AsterTextField(
            value = typed,
            onValueChange = { input ->
                val read = read_typed_address(input)
                state.username.value = read.name
                if (read.domain != null && read.domain in domain_options) {
                    state.email_domain.value = read.domain
                    state.email_domain_chosen.value = true
                    typed = read.name
                } else {
                    typed = read.text
                }
            },
            modifier = Modifier.onFocusChanged { if (!it.hasFocus) typed = state.username.value },
            label = stringResource(R.string.onboarding_address_label),
            placeholder = stringResource(R.string.username_placeholder),
            error_text = error_message?.let { as_field_hint(it) },
            keyboard_options = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Done,
            ),
            keyboard_actions = KeyboardActions(
                onDone = {
                    if (!is_checking && state.username.value.replace(".", "").length in 3..40) submit()
                },
            ),
            trailing_icon = {
                domain_picker(
                    selected = state.email_domain.value,
                    options = domain_options,
                    on_select = {
                        state.email_domain.value = it
                        state.email_domain_chosen.value = true
                        typed = state.username.value
                    },
                )
            },
            content_type = ContentType.NewUsername,
        )
        if (is_name_too_short(state.username.value)) {
            Spacer(Modifier.height(AsterSpacing.sm))
            name_too_short_line()
        }

        Spacer(Modifier.height(AsterSpacing.xl))

        AsterButton(
            label = stringResource(if (is_checking) R.string.checking_availability else R.string.continue_action),
            onClick = submit,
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
internal fun domain_picker(
    selected: String,
    options: List<String>,
    on_select: (String) -> Unit,
) {
    val colors = AsterMaterial.colors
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
