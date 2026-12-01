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
package org.astermail.android.ui.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterCompactButton
import org.astermail.android.design.island_surface_color
import org.astermail.android.mail.detect_verification_code
import org.astermail.android.security.PhishingLevel
import org.astermail.android.ui.common.show_copy_failed_toast
import org.astermail.android.ui.common.system_confirms_copy
import org.astermail.android.ui.common.write_sensitive_to_clipboard
import org.astermail.android.ui.common.app_toast

private val CODE_PATTERN = Regex("^[A-Za-z0-9]{4,8}$")

internal fun code_card_value(
    subject: String?,
    msg: ThreadMessage,
    enabled: Boolean,
    is_own_message: Boolean,
    phishing_level: PhishingLevel?,
    sender_failed_auth: Boolean,
): String? {
    if (!enabled || is_own_message || sender_failed_auth) return null
    if (msg.item_type != "received" || msg.send_status != null) return null
    if (msg.is_undecryptable || msg.is_body_pending) return null
    if (phishing_level != PhishingLevel.safe) return null
    val code = detect_verification_code(subject, msg.body, msg.sender_email) ?: return null
    return code.takeIf { CODE_PATTERN.matches(it) }
}

@Composable
internal fun verification_code_card(code: String) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val copy_label = stringResource(R.string.copy_code_value, code)
    val title = stringResource(R.string.code_card_title)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.md)
            .padding(bottom = AsterSpacing.sm)
            .clip(AsterShapes.island)
            .background(island_surface_color(colors), AsterShapes.island)
            .padding(AsterSpacing.md)
            .testTag("verification_code_card"),
    ) {
        Text(
            text = title,
            color = colors.text_primary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SelectionContainer(modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    text = code,
                    color = colors.text_primary,
                    fontSize = 28.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 4.sp,
                    style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr),
                    modifier = Modifier.testTag("verification_code_value"),
                )
            }
            Spacer(Modifier.width(AsterSpacing.md))
            AsterCompactButton(
                label = stringResource(R.string.copy_code),
                onClick = {
                    val ok = write_sensitive_to_clipboard(context, context.getString(R.string.app_name), code)
                    if (!ok) {
                        show_copy_failed_toast(context)
                    } else {
                        if (!system_confirms_copy()) app_toast.show(context.getString(R.string.code_copied))
                    }
                },
                modifier = Modifier
                    .semantics { contentDescription = copy_label }
                    .testTag("verification_code_copy"),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.code_card_caption),
            color = colors.text_muted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}
