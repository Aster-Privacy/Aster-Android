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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.ui.common.DISPLAY_ADDRESS_PRIMARY
import org.astermail.android.ui.common.display_address_options
import org.astermail.android.ui.common.display_option_matches
import org.astermail.android.ui.common.effective_display_sender_id
import org.astermail.android.ui.settings.join_launched
import org.astermail.android.ui.upgrade.UpgradeStore

@Composable
fun DisplayAddressScreen(on_back: () -> Unit) {
    val vm: SettingsViewModel = shared_settings_view_model()
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors

    LaunchedEffect(Unit) {
        vm.load_profile()
        vm.load_aliases()
        vm.load_custom_domain_addresses()
        vm.load_domains(prefetch_dns = false)
        vm.load_display_address()
    }

    val user_email = state.user?.email.orEmpty()
    val options = remember(state.aliases, state.custom_domain_addresses, state.domains) {
        display_address_options(state.aliases, state.custom_domain_addresses, state.domains)
    }
    val effective_id = effective_display_sender_id(state.display_sender_id, state.display_address_entitled)
    val selected_id = options.firstOrNull { display_option_matches(it.id, effective_id) }?.id
        ?: DISPLAY_ADDRESS_PRIMARY
    val locked = state.display_address_loaded && !state.display_address_entitled
    val upgrade_message = stringResource(
        R.string.plan_required_for_display_address,
        stringResource(R.string.plan_name_supernova),
    )

    detail_scaffold(
        title = stringResource(R.string.display_address_title),
        on_back = on_back,
        on_refresh = {
            vm.join_launched {
                vm.refresh_display_address_picker()
            }
        },
        refresh_enabled = !state.display_address_saving,
    ) {
        val info_text = stringResource(R.string.display_address_info)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = AsterSpacing.xs, end = AsterSpacing.xs, bottom = AsterSpacing.md),
        ) {
            Text(
                text = stringResource(
                    R.string.display_address_description,
                ),
                color = colors.text_tertiary,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!locked) {
                Spacer(Modifier.width(2.dp))
                info_dialog_button(
                    title = stringResource(R.string.display_address_title),
                    description = info_text,
                    content_description = info_text,
                )
            }
        }

        if (locked) {
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth().padding(AsterSpacing.lg)) {
                    Text(
                        text = info_text,
                        color = colors.text_secondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.testTag("display_address_locked_explanation"),
                    )
                    AsterButton(
                        label = stringResource(R.string.upgrade),
                        onClick = { UpgradeStore.show_feature("supernova", upgrade_message) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = AsterSpacing.lg)
                            .testTag("display_address_upgrade"),
                    )
                }
            }
        } else if (state.display_address_load_failed && !state.display_address_loaded) {
            load_failed_card(stringResource(R.string.display_address_load_failed)) {
                vm.load_display_address(force = true)
            }
        } else if (!state.display_address_loaded) {
            settings_loading_row(title = stringResource(R.string.display_address_title))
        } else {
            val enabled = !state.display_address_saving
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (user_email.isNotBlank()) {
                        choice_option_row(
                            label = user_email,
                            subtitle = stringResource(R.string.default_sender_primary_note),
                            selected = selected_id == DISPLAY_ADDRESS_PRIMARY,
                            enabled = enabled,
                            test_tag = "display_address_primary",
                            on_click = { vm.set_display_address(null) },
                        )
                    }
                    options.forEach { option ->
                        choice_option_row(
                            label = option.email,
                            selected = selected_id == option.id,
                            enabled = enabled,
                            on_click = { vm.set_display_address(option.id) },
                        )
                    }
                }
            }
            if (options.isEmpty() && state.aliases_loaded && state.custom_domain_addresses_loaded) {
                Text(
                    text = stringResource(R.string.display_address_no_addresses),
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = AsterSpacing.xs, end = AsterSpacing.xs, top = AsterSpacing.md),
                )
            }
        }
    }
}
