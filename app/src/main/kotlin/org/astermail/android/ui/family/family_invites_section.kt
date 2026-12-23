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

package org.astermail.android.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.R
import org.astermail.android.api.family.FamilyInvitation
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterCompactButton
import org.astermail.android.design.control_surface_color
import org.astermail.android.family.FamilyInvitesViewModel
import org.astermail.android.family.family_invite_states
import org.astermail.android.ui.settings.detail.section_label

@Composable
internal fun family_invites_section(vm: FamilyInvitesViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val active_account_id by vm.active_account_id.collectAsStateWithLifecycle()
    LaunchedEffect(active_account_id) { vm.controller.refresh() }

    val invitations = state.visible_to(active_account_id)
    val load_failed = state.load_failed && active_account_id != null && state.account_id == active_account_id
    if (invitations.isEmpty() && !load_failed) return

    section_label(stringResource(R.string.family_invite_section))
    Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.md)) {
        invitations.forEach { invitation ->
            val id = invitation.id ?: return@forEach
            invitation_card(
                invitation = invitation,
                is_busy = state.busy_id == id,
                on_accept = { vm.controller.accept(id) },
                on_decline = { vm.controller.decline(id) },
            )
        }
        if (load_failed) {
            load_failed_notice(is_loading = state.is_loading, on_retry = { vm.controller.refresh(force = true) })
        }
    }
    Spacer(Modifier.height(AsterSpacing.xl))
}

@Composable
private fun invitation_card(
    invitation: FamilyInvitation,
    is_busy: Boolean,
    on_accept: () -> Unit,
    on_decline: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val is_ready = invitation.state == family_invite_states.ready
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = AsterSpacing.lg, bottom = AsterSpacing.lg)) {
            invite_heading(invitation)
            Column(Modifier.padding(end = AsterSpacing.lg)) {
                val details = listOfNotNull(
                    invite_plan_line(invitation.plan_name, invitation.allocated_storage_bytes),
                    invite_date(invitation.expires_at)?.let { stringResource(R.string.family_invite_expires, it) },
                    if (is_ready) null else blocked_text(invitation),
                    if (invitation.require_two_factor) stringResource(R.string.family_invite_two_factor) else null,
                )
                details.forEach { line ->
                    Spacer(Modifier.height(AsterSpacing.xs))
                    Text(text = line, color = colors.text_secondary, fontSize = 13.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.height(12.dp))
                invite_buttons(is_busy = is_busy, can_accept = is_ready, on_accept = on_accept, on_decline = on_decline)
            }
        }
    }
}

@Composable
private fun load_failed_notice(is_loading: Boolean, on_retry: () -> Unit) {
    val colors = AsterMaterial.colors
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AsterSpacing.lg)) {
            Text(
                text = stringResource(R.string.family_invite_load_failed),
                color = colors.text_secondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(12.dp))
            AsterCompactButton(
                label = stringResource(R.string.retry),
                onClick = on_retry,
                enabled = !is_loading,
                is_loading = is_loading,
                fill = control_surface_color(colors),
                content_color = colors.text_primary,
            )
        }
    }
}
