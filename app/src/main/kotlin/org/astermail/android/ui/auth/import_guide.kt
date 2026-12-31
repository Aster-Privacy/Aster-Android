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

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.auth.mail_provider
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.ui.settings.detail.detail_row
import org.astermail.android.ui.settings.detail.settings_group
import org.astermail.android.ui.settings.detail.settings_row_gap

internal data class import_guide_page(
    val title: Int,
    val body: Int,
    val rows: List<Int>,
    val example: String? = null,
    val note: Int? = null,
    val action: Int? = null,
    val url: String? = null,
)

private fun code_page(steps: List<Int>, url: String, example: String? = null) = import_guide_page(
    title = R.string.setup_guide_code_title,
    body = R.string.setup_guide_code_body,
    rows = listOf(R.string.setup_guide_sign_in) + steps + R.string.setup_guide_copy,
    example = example,
    note = R.string.setup_guide_missing,
    action = R.string.setup_guide_open,
    url = url,
)

internal val import_guide_brands = mapOf(
    mail_provider.gmail to "Google",
    mail_provider.yahoo to "Yahoo",
    mail_provider.icloud to "Apple",
    mail_provider.proton to "Proton",
)

internal fun import_guide_pages(provider: mail_provider): List<import_guide_page> = when (provider) {
    mail_provider.gmail -> listOf(
        import_guide_page(
            title = R.string.setup_guide_two_title,
            body = R.string.setup_guide_two_body,
            rows = listOf(
                R.string.setup_guide_sign_in,
                R.string.setup_guide_two_select,
                R.string.setup_guide_two_return,
            ),
            action = R.string.setup_guide_open,
            url = "https://myaccount.google.com/signinoptions/two-step-verification",
        ),
        code_page(
            listOf(R.string.setup_guide_gmail_create),
            "https://myaccount.google.com/apppasswords",
            "abcd efgh ijkl mnop",
        ),
    )
    mail_provider.yahoo -> listOf(
        code_page(
            listOf(R.string.setup_guide_yahoo_create, R.string.setup_guide_yahoo_generate),
            "https://login.yahoo.com/account/security",
        ),
    )
    mail_provider.icloud -> listOf(
        code_page(
            listOf(R.string.setup_guide_icloud_open, R.string.setup_guide_icloud_generate),
            "https://account.apple.com",
            "abcd-efgh-ijkl-mnop",
        ),
    )
    mail_provider.outlook -> emptyList()
    mail_provider.proton -> listOf(
        import_guide_page(
            title = R.string.setup_guide_export_title,
            body = R.string.setup_guide_export_body,
            rows = listOf(
                R.string.setup_guide_proton_get,
                R.string.setup_guide_proton_run,
                R.string.setup_guide_proton_files,
            ),
            action = R.string.setup_guide_proton_button,
            url = "https://proton.me/support/proton-mail-export-tool",
        ),
    )
    mail_provider.other -> listOf(
        import_guide_page(
            title = R.string.setup_guide_export_title,
            body = R.string.setup_guide_export_body,
            rows = listOf(
                R.string.setup_guide_other_find,
                R.string.setup_guide_other_format,
                R.string.setup_guide_other_choose,
            ),
        ),
    )
}

private val import_guide_icons = mapOf(
    R.string.setup_guide_two_select to Icons.Filled.VerifiedUser,
    R.string.setup_guide_two_return to Icons.Filled.CheckCircle,
    R.string.setup_guide_gmail_create to Icons.Filled.Key,
    R.string.setup_guide_yahoo_create to Icons.Filled.Key,
    R.string.setup_guide_yahoo_generate to Icons.Filled.Edit,
    R.string.setup_guide_icloud_open to Icons.Filled.Key,
    R.string.setup_guide_icloud_generate to Icons.Filled.Edit,
    R.string.setup_guide_copy to Icons.Filled.ContentCopy,
    R.string.setup_guide_proton_run to Icons.Filled.Terminal,
    R.string.setup_guide_proton_files to Icons.Filled.Folder,
    R.string.setup_guide_other_find to Icons.Filled.Settings,
    R.string.setup_guide_other_format to Icons.Filled.Description,
    R.string.setup_guide_other_choose to Icons.Filled.UploadFile,
)

@Composable
internal fun import_guide_content(
    pages: List<import_guide_page>,
    page: Int,
    name: String,
    logo: Int?,
    on_page: (Int) -> Unit,
    on_open: (String) -> Unit,
    on_leave: () -> Unit,
    on_done: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val current = pages[page]
    onboarding_title(
        title = stringResource(current.title, name),
        subtitle = stringResource(R.string.setup_guide_step, page + 1, pages.size + 1) + "\n" +
            stringResource(current.body),
    )
    settings_group {
        current.rows.forEachIndexed { index, row ->
            if (index > 0) settings_row_gap()
            detail_row(
                title = stringResource(row, name),
                title_max_lines = 6,
                subtitle = current.example
                    ?.takeIf { row == R.string.setup_guide_copy }
                    ?.let { stringResource(R.string.setup_guide_example, it) },
                leading = {
                    val icon = import_guide_icons[row]
                    if (icon != null) {
                        Icon(icon, null, Modifier.size(22.dp), colors.text_secondary)
                    } else if (logo != null) {
                        Image(painterResource(logo), null, Modifier.size(22.dp))
                    }
                },
            )
        }
    }
    if (current.note != null) {
        Spacer(Modifier.height(AsterSpacing.md))
        Text(
            text = stringResource(current.note),
            color = colors.text_tertiary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Spacer(Modifier.height(AsterSpacing.xl))
    if (current.action != null && current.url != null) {
        AsterButton(label = stringResource(current.action, name), onClick = { on_open(current.url) })
        Spacer(Modifier.height(AsterSpacing.md))
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AsterSpacing.md),
    ) {
        Box(Modifier.weight(1f)) {
            AsterSecondaryButton(
                label = stringResource(R.string.back),
                onClick = { if (page == 0) on_leave() else on_page(page - 1) },
            )
        }
        Box(Modifier.weight(1f)) {
            if (current.action == null) {
                AsterButton(label = stringResource(R.string.setup_guide_next), onClick = { on_page(page + 1) })
            } else {
                AsterSecondaryButton(label = stringResource(R.string.setup_guide_next), onClick = { on_page(page + 1) })
            }
        }
    }
    Spacer(Modifier.height(AsterSpacing.sm))
    if (page == 0) {
        onboarding_text_link(label = stringResource(R.string.setup_guide_skip), on_click = { on_page(pages.size) })
    }
    onboarding_text_link(label = stringResource(R.string.skip_for_now), on_click = on_done)
}
