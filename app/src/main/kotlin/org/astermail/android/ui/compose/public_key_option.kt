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

package org.astermail.android.ui.compose

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.Check
import compose.icons.tablericons.Key
import compose.icons.tablericons.X
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.acrylic
import org.astermail.android.crypto.PublicKeyExport
import org.astermail.android.mail.DraftSendOptions
import org.astermail.android.mail.MailViewModel
import org.astermail.android.mail.carried_public_key_choice
import org.astermail.android.mail.wants_public_key
import org.astermail.android.settings.SettingsUiState
import org.astermail.android.ui.common.app_toast

internal class public_key_attachment_state {
    private var choice by mutableStateOf<Boolean?>(null)
    private var initial by mutableStateOf<Boolean?>(null)
    var preference by mutableStateOf(false)
    var export by mutableStateOf<PublicKeyExport?>(null)

    val wanted: Boolean get() = wants_public_key(choice, preference)
    val shown: PublicKeyExport? get() = export.takeIf { wanted }
    val changed: Boolean get() = choice != initial

    fun choose(attach: Boolean) {
        choice = attach
    }

    fun restore(options: DraftSendOptions) {
        choice = options.public_key_choice()
        initial = choice
    }

    fun apply_to(options: DraftSendOptions): DraftSendOptions = options.with_public_key_choice(choice)

    fun snapshot(): public_key_request = public_key_request(choice, wanted)
}

internal class public_key_request(private val choice: Boolean?, private val wanted: Boolean) {
    suspend fun resolve(context: Context, mail_vm: MailViewModel, sender: String): public_key_outcome {
        val export = if (wanted) mail_vm.public_key_export_for(sender) else null
        if (wanted && export == null) app_toast.show(context.getString(R.string.public_key_not_attached))
        return public_key_outcome(export, carried_public_key_choice(choice, export != null))
    }
}

internal class public_key_outcome(val export: PublicKeyExport?, val carried: Boolean?) {
    fun notify_scheduled(context: Context) {
        if (export != null) app_toast.show(context.getString(R.string.scheduled_no_public_key))
    }
}

@Composable
internal fun remember_public_key_state(
    mail_vm: MailViewModel,
    settings_state: SettingsUiState,
    sender: String,
): public_key_attachment_state {
    val state = remember { public_key_attachment_state() }
    state.preference = settings_state.preferences?.attach_public_key == true
    LaunchedEffect(sender, settings_state.encryption_settings?.alias_pgp_enabled) {
        state.export = null
        state.export = mail_vm.public_key_export_for(sender)
    }
    return state
}

@Composable
internal fun public_key_attachment_row(state: public_key_attachment_state, on_change: () -> Unit) {
    val key = state.shown ?: return
    Box(modifier = Modifier.padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm)) {
        public_key_chip(
            name = key.filename,
            size_label = format_file_size(key.bytes.size.toLong()),
            on_remove = {
                state.choose(false)
                on_change()
            },
        )
    }
}

@Composable
internal fun public_key_sheet_row(
    available: Boolean,
    active: Boolean,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SquircleShape(8.dp))
            .selectable(selected = active, enabled = available, onClick = on_click)
            .padding(horizontal = AsterSpacing.sm, vertical = 10.dp)
            .testTag("compose_public_key_option"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = TablerIcons.Key,
            contentDescription = null,
            tint = if (active) colors.accent_blue else colors.text_muted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(AsterSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.attach_public_key),
                color = if (available) colors.text_primary else colors.text_muted,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            if (!available) {
                Text(
                    text = stringResource(R.string.no_public_key_for_address),
                    color = colors.text_tertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (active) {
            Icon(
                imageVector = TablerIcons.Check,
                contentDescription = null,
                tint = colors.accent_blue,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun public_key_chip(
    name: String,
    size_label: String,
    on_remove: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val description = "$name, $size_label"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .acrylic(colors, SquircleShape(18.dp), colors.bg_secondary)
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .testTag("compose_public_key_chip"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = TablerIcons.Key,
            contentDescription = null,
            tint = colors.text_muted,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = name,
            color = colors.text_primary,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        Text(text = size_label, color = colors.text_muted, fontSize = 12.sp)
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .clickable(onClick = on_remove)
                .testTag("remove_public_key"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = TablerIcons.X,
                contentDescription = stringResource(R.string.remove),
                tint = colors.text_muted,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
