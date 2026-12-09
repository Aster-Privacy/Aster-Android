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

package org.astermail.android.ui.common

import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.astermail.android.design.AsterMaterial

internal val EMPTY_STATE_TEXT_MAX_WIDTH = 320.dp

fun empty_state_text_style(base: TextStyle): TextStyle =
    base.merge(TextStyle(textAlign = TextAlign.Center, lineBreak = LineBreak.Heading))

@Composable
fun empty_state_title(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = AsterMaterial.colors.text_primary,
    style: TextStyle = MaterialTheme.typography.titleMedium,
) {
    Text(
        text = text,
        modifier = modifier.widthIn(max = EMPTY_STATE_TEXT_MAX_WIDTH),
        style = empty_state_text_style(style),
        color = color,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
fun empty_state_message(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = AsterMaterial.colors.text_muted,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    Text(
        text = text,
        modifier = modifier.widthIn(max = EMPTY_STATE_TEXT_MAX_WIDTH),
        style = empty_state_text_style(style),
        color = color,
    )
}
