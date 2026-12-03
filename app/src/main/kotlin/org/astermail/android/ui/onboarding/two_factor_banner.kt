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


package org.astermail.android.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.ShieldCheck
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.security.TwoFactorPromptSignals
import org.astermail.android.security.should_show_two_factor_prompt
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.ui.common.accent_banner_pill

object TwoFactorBannerSession {
    private var requested_for: String? = null
    var account_id by mutableStateOf<String?>(null)
        private set
    var signals by mutableStateOf<TwoFactorPromptSignals?>(null)
        private set
    var dismissed by mutableStateOf(false)
        private set

    fun claim(account: String): Boolean {
        if (requested_for == account) return false
        requested_for = account
        account_id = account
        signals = null
        dismissed = false
        return true
    }

    fun release(account: String) {
        if (requested_for == account) requested_for = null
    }

    fun store(account: String, loaded: TwoFactorPromptSignals?) {
        if (requested_for == account) signals = loaded
    }

    fun dismiss() {
        dismissed = true
    }
}

@Stable
class TwoFactorBannerHost internal constructor(
    val is_banner_visible: Boolean,
    val on_turn_on: () -> Unit,
    val on_not_now: () -> Unit,
)

@Composable
fun two_factor_banner_host(
    account_id: String?,
    is_blocked: Boolean,
    settings_vm: SettingsViewModel,
    on_turn_on: () -> Unit,
): TwoFactorBannerHost {
    val state by settings_vm.state.collectAsStateWithLifecycle()
    val prefs = state.preferences
    val now_ms = System.currentTimeMillis()
    val snoozed_until_ms = prefs?.two_factor_prompt_snoozed_until ?: Long.MAX_VALUE
    val prefs_ready = account_id != null &&
        prefs != null &&
        state.preferences_authoritative &&
        snoozed_until_ms < now_ms
    LaunchedEffect(account_id, prefs_ready) {
        if (account_id == null || !prefs_ready) return@LaunchedEffect
        if (!TwoFactorBannerSession.claim(account_id)) return@LaunchedEffect
        var finished = false
        try {
            TwoFactorBannerSession.store(account_id, settings_vm.load_two_factor_prompt_signals())
            finished = true
        } finally {
            if (!finished) TwoFactorBannerSession.release(account_id)
        }
    }
    val signals = TwoFactorBannerSession.signals?.takeIf { TwoFactorBannerSession.account_id == account_id }
    val visible = prefs_ready &&
        !is_blocked &&
        !TwoFactorBannerSession.dismissed &&
        signals != null &&
        should_show_two_factor_prompt(
            now_ms = now_ms,
            created_at_ms = signals.created_at_ms,
            totp_enabled = signals.totp_enabled,
            hardware_key_count = signals.hardware_key_count,
            snoozed_until_ms = snoozed_until_ms,
        )
    return TwoFactorBannerHost(
        is_banner_visible = visible,
        on_turn_on = {
            TwoFactorBannerSession.dismiss()
            settings_vm.snooze_two_factor_prompt()
            on_turn_on()
        },
        on_not_now = {
            TwoFactorBannerSession.dismiss()
            settings_vm.snooze_two_factor_prompt()
        },
    )
}

@Composable
fun two_factor_banner(host: TwoFactorBannerHost, modifier: Modifier = Modifier) {
    two_factor_banner(
        on_turn_on = host.on_turn_on,
        on_not_now = host.on_not_now,
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun two_factor_banner(
    on_turn_on: () -> Unit,
    on_not_now: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(AsterShapes.island)
            .background(colors.accent_blue)
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = TablerIcons.ShieldCheck,
                contentDescription = null,
                tint = colors.on_accent,
                modifier = Modifier.size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.two_factor_prompt_title),
                    color = colors.on_accent,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.two_factor_prompt_body),
                    color = colors.on_accent.copy(alpha = 0.9f),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                )
            }
        }
        Spacer(Modifier.height(AsterSpacing.xs))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AsterSpacing.xs, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(AsterSpacing.xs),
        ) {
            accent_banner_pill(stringResource(R.string.two_factor_prompt_action), true, on_turn_on)
            accent_banner_pill(stringResource(R.string.two_factor_prompt_later), false, on_not_now)
        }
    }
}
