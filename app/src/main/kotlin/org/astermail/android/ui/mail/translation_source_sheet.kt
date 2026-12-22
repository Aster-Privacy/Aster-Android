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

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterDragHandle
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.design.components.aster_menu_section_label
import org.astermail.android.translation.language_display_name
import org.astermail.android.translation.translation_language_codes
import org.astermail.android.ui.common.aster_modal_sheet
import org.astermail.android.ui.common.sheet_container_color

internal object translation_requests {
    private val open_bodies = mutableStateListOf<String>()

    var pending by mutableStateOf<String?>(null)
        private set

    fun can_translate(body_key: String): Boolean = body_key in open_bodies

    fun request(body_key: String) {
        if (can_translate(body_key)) pending = body_key
    }

    fun take(body_key: String): Boolean {
        if (pending != body_key) return false
        pending = null
        return true
    }

    fun body_opened(body_key: String) {
        open_bodies.add(body_key)
    }

    fun body_closed(body_key: String) {
        open_bodies.remove(body_key)
        if (!can_translate(body_key)) take(body_key)
    }
}

@Composable
internal fun translation_request_effect(body_key: String, enabled: Boolean, on_request: () -> Unit) {
    val current_on_request by rememberUpdatedState(on_request)
    DisposableEffect(body_key, enabled) {
        if (enabled) translation_requests.body_opened(body_key)
        onDispose {
            if (enabled) translation_requests.body_closed(body_key)
        }
    }
    LaunchedEffect(translation_requests.pending, body_key, enabled) {
        if (enabled && translation_requests.take(body_key)) current_on_request()
    }
}

internal sealed interface manual_translation_step {
    object pick_language : manual_translation_step
    object show_kept : manual_translation_step
    data class translate_from(val language: String) : manual_translation_step
}

internal fun manual_translation_step_for(
    is_translated: Boolean,
    has_kept_translation: Boolean,
    known_language: String?,
    target: String,
): manual_translation_step = when {
    is_translated -> manual_translation_step.pick_language
    has_kept_translation -> manual_translation_step.show_kept
    known_language != null && known_language != target -> manual_translation_step.translate_from(known_language)
    else -> manual_translation_step.pick_language
}

internal fun translation_source_options(target: String): List<Pair<String, String>> =
    translation_language_codes
        .filter { it != target }
        .map { it to language_display_name(it) }
        .sortedBy { it.second }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun translation_source_sheet(target: String, on_select: (String) -> Unit, on_dismiss: () -> Unit) {
    aster_modal_sheet(
        on_dismiss_request = on_dismiss,
        sheet_state = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        container_color = sheet_container_color(AsterMaterial.colors),
        drag_handle = { AsterDragHandle() },
    ) {
        translation_source_list(target, on_select)
    }
}

@Composable
internal fun ColumnScope.translation_source_list(target: String, on_select: (String) -> Unit) {
    Text(
        text = stringResource(R.string.translation_bar_translate_to, language_display_name(target)),
        color = AsterMaterial.colors.text_primary,
        fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
    )
    Column(
        modifier = Modifier
            .weight(1f, fill = false)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = AsterSpacing.sm, end = AsterSpacing.sm, bottom = 24.dp)
            .testTag("translation_source_list"),
    ) {
        aster_menu_section_label(stringResource(R.string.translation_message_language))
        translation_source_options(target).forEach { (code, name) ->
            aster_menu_item(name, { on_select(code) }, test_tag = "translation_source_$code")
        }
    }
}
