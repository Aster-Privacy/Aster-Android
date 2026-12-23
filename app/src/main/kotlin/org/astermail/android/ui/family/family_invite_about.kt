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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.Check
import compose.icons.tablericons.InfoCircle
import org.astermail.android.R
import org.astermail.android.api.family.FamilyInvitation
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogPrimaryButton
import org.astermail.android.design.components.AsterIconButton

private val invite_benefits = listOf(
    R.string.family_invite_about_gets_inbox,
    R.string.family_invite_about_gets_separate,
    R.string.family_invite_about_gets_e2e,
    R.string.family_invite_about_gets_no_tracking,
)

@Composable
internal fun invite_heading(invitation: FamilyInvitation, modifier: Modifier = Modifier) {
    val colors = AsterMaterial.colors
    var shows_about by rememberSaveable(invitation.id) { mutableStateOf(false) }
    Row(modifier = modifier, verticalAlignment = Alignment.Top) {
        Text(
            text = invite_headline(invitation.owner_name),
            color = colors.text_primary,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(top = 14.dp),
        )
        AsterIconButton(
            icon = TablerIcons.InfoCircle,
            content_description = stringResource(R.string.family_invite_about_label),
            onClick = { shows_about = true },
            icon_size = 20,
        )
    }
    if (shows_about) invite_about_dialog(invitation, on_dismiss = { shows_about = false })
}

@Composable
internal fun invite_about_dialog(invitation: FamilyInvitation, on_dismiss: () -> Unit) {
    AsterDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.family_invite_about_title),
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = stringResource(R.string.family_invite_about_gets_title),
                    color = AsterMaterial.colors.text_primary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
                invite_benefits.forEach { benefit_row(stringResource(it)) }
                about_text(stringResource(R.string.family_invite_about_features))
                about_text(stringResource(R.string.family_invite_about_visible))
                about_text(stringResource(R.string.family_invite_about_private))
                about_text(stringResource(R.string.family_invite_about_rules))
                about_text(
                    invitation.replaces_plan?.let { stringResource(replaced_plan_text(it), it.name) }
                        ?: stringResource(R.string.family_invite_about_paid),
                )
            }
        },
    ) {
        AsterDialogPrimaryButton(label = stringResource(R.string.got_it), onClick = on_dismiss)
    }
}

@Composable
private fun about_text(text: String) {
    Text(text = text, color = AsterMaterial.colors.text_secondary, fontSize = 14.sp, lineHeight = 20.sp)
}

@Composable
private fun benefit_row(text: String) {
    val line_height = with(LocalDensity.current) { 20.sp.toDp() }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(modifier = Modifier.height(line_height), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = TablerIcons.Check,
                contentDescription = null,
                tint = AsterMaterial.colors.success,
                modifier = Modifier.size(line_height),
            )
        }
        about_text(text)
    }
}
