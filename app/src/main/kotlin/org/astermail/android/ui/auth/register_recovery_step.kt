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

import org.astermail.android.ui.settings.detail.detail_row
import org.astermail.android.ui.settings.detail.settings_group
import org.astermail.android.ui.settings.detail.settings_row_gap

import android.content.ClipData
import org.astermail.android.design.acrylic
import org.astermail.android.ui.common.show_copy_failed_toast
import org.astermail.android.ui.common.write_to_clipboard
import android.content.ClipboardManager
import android.content.Context
import android.print.PrintJob
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.DialogConfirmStyle
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.components.aster_spinner
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.island_surface_color
import org.astermail.android.design.tonal_surface_color

@Composable
fun RegisterRecoveryStep(
    codes: List<String>,
    account_email: String = "",
    backup_failed: Boolean = false,
    is_retrying_backup: Boolean = false,
    on_retry_backup: () -> Unit = {},
    load_failed: Boolean = false,
    on_reload: () -> Unit = {},
    on_continue: () -> Unit,
) {
    org.astermail.android.ui.common.secure_screen()
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val request_storage_access = org.astermail.android.util.remember_downloads_permission_gate()
    val copied_message = stringResource(R.string.recovery_codes_copied_paste_soon)
    val saved_message = stringResource(R.string.saved_file, RECOVERY_CODES_FILE_NAME)
    val failed_message = stringResource(R.string.failed_to_save)
    val print_failed_message = stringResource(R.string.print_not_available)
    var has_saved by remember { mutableStateOf(false) }
    var print_job by remember { mutableStateOf<PrintJob?>(null) }
    var show_skip_confirm by remember { mutableStateOf(false) }
    val last_codes = remember { arrayOf(codes) }
    if (codes.isNotEmpty()) last_codes[0] = codes
    val shown_codes = last_codes[0]
    val continue_once_saved: () -> Unit = {
        if (has_saved || is_printing(print_job)) on_continue() else show_skip_confirm = true
    }

    if (show_skip_confirm) {
        AsterAlertDialog(
            on_dismiss = { show_skip_confirm = false },
            title = stringResource(R.string.are_you_sure),
            message = stringResource(R.string.recovery_codes_skip_warning),
            confirm_label = stringResource(R.string.continue_anyway),
            cancel_label = stringResource(R.string.go_back),
            on_confirm = {
                show_skip_confirm = false
                on_continue()
            },
            confirm_style = DialogConfirmStyle.destructive,
        )
    }

    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.new_recovery_codes_title),
            subtitle = stringResource(R.string.onboarding_recovery_subtitle),
        )

        if (shown_codes.isEmpty() && !load_failed) {
            aster_spinner(
                color = colors.accent_blue,
                stroke_width = 3.dp,
                modifier = Modifier.size(36.dp).align(Alignment.CenterHorizontally),
            )
            return@onboarding_column
        }
        if (shown_codes.isEmpty()) {
            onboarding_note(
                icon = Icons.Filled.Warning,
                text = stringResource(R.string.error_generic),
            )
            Spacer(Modifier.height(AsterSpacing.lg))
            AsterSecondaryButton(label = stringResource(R.string.retry), onClick = on_reload)
            Spacer(Modifier.height(AsterSpacing.md))
            AsterButton(label = stringResource(R.string.continue_action), onClick = continue_once_saved)
            return@onboarding_column
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .acrylic(colors, AsterShapes.island, island_surface_color(colors))
                .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            shown_codes.forEachIndexed { index, code ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
                ) {
                    Text(
                        text = "${index + 1}.",
                        color = colors.text_muted,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(28.dp),
                    )
                    Text(
                        text = code,
                        color = colors.text_primary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        if (backup_failed) {
            Spacer(Modifier.height(AsterSpacing.lg))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .acrylic(colors, AsterShapes.island, tonal_surface_color(colors, colors.danger))
                    .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
                verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
            ) {
                Text(
                    text = stringResource(R.string.recovery_backup_not_saved),
                    color = colors.danger,
                    fontSize = 13.sp,
                )
                AsterSecondaryButton(
                    label = stringResource(R.string.retry),
                    onClick = on_retry_backup,
                    is_loading = is_retrying_backup,
                )
            }
        }

        Spacer(Modifier.height(AsterSpacing.md))

        onboarding_note(
            icon = Icons.Filled.Warning,
            text = stringResource(R.string.onboarding_recovery_note),
        )

        Spacer(Modifier.height(AsterSpacing.lg))

        settings_group {
            detail_row(
                title = stringResource(R.string.download),
                icon = Icons.Filled.Download,
                on_click = {
                    request_storage_access {
                        org.astermail.android.util.save_recovery_codes_file(
                            context,
                            RECOVERY_CODES_FILE_NAME,
                            shown_codes,
                        ) { saved ->
                            if (saved) has_saved = true
                            org.astermail.android.ui.common.app_toast.show((if (saved) saved_message else failed_message).toString())
                        }
                    }
                },
            )
            settings_row_gap()
            detail_row(
                title = stringResource(R.string.copy_to_clipboard),
                icon = Icons.Filled.ContentCopy,
                on_click = {
                    if (copy_recovery_codes(context, shown_codes)) {
                        has_saved = true
                        org.astermail.android.ui.common.app_toast.show(copied_message.toString())
                    } else {
                        show_copy_failed_toast(context)
                    }
                },
            )
            settings_row_gap()
            detail_row(
                title = stringResource(R.string.print_codes),
                icon = Icons.Filled.Print,
                on_click = {
                    org.astermail.android.ui.common.print_recovery_codes(
                        context = context,
                        account_email = account_email,
                        codes = shown_codes,
                        on_started = { print_job = it },
                        on_failure = {
                            org.astermail.android.ui.common.app_toast.show(print_failed_message.toString())
                        },
                    )
                },
            )
        }

        Spacer(Modifier.height(AsterSpacing.xl))

        AsterButton(
            label = stringResource(R.string.continue_action),
            onClick = continue_once_saved,
        )
    }
}

private const val RECOVERY_CODES_FILE_NAME = "aster-recovery-codes.txt"

private fun is_printing(job: PrintJob?): Boolean =
    job != null && runCatching { !job.isCancelled }.getOrDefault(false)

private fun copy_recovery_codes(context: Context, codes: List<String>): Boolean {
    val text = codes.joinToString("\n")
    val clip = ClipData.newPlainText(context.getString(R.string.recovery_codes), text)
    clip.description.extras = android.os.PersistableBundle().apply {
        putBoolean("android.content.extra.IS_SENSITIVE", true)
    }
    if (!write_to_clipboard(context, clip)) return false
    org.astermail.android.util.schedule_sensitive_clipboard_clear(context)
    return true
}
