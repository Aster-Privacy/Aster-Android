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

package org.astermail.android.ui.settings.mail_rules

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import org.astermail.android.R
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.labels.flatten_tag_tree
import org.astermail.android.labels.label_rows
import org.astermail.android.labels.tag_display_name
import org.astermail.android.mail_rules.RuleSystemFolder
import org.astermail.android.mail_rules.sieve.RuleScriptOutcome
import org.astermail.android.mail_rules.sieve.ScriptStrings
import org.astermail.android.mail_rules.sieve.SieveFolderDirectory
import org.astermail.android.settings.SettingsUiState

@Composable
internal fun remember_script_strings(): ScriptStrings {
    val context = LocalContext.current
    return remember(context) { { id, args -> context.getString(id, *args.toTypedArray()) } }
}

@Composable
internal fun remember_directory_builder(
    settings_state: SettingsUiState,
): (List<LabelItem>) -> SieveFolderDirectory {
    val system_names = RuleSystemFolder.entries.associateWith { stringResource(rule_system_folder_name_res(it)) }
    val closed_names = listOf(stringResource(R.string.folder_sent), stringResource(R.string.folder_drafts))
    return remember(settings_state.tags, settings_state.labels, system_names, closed_names) {
        val label_names = flatten_tag_tree(settings_state.tags).map { tag_display_name(it.tag, "") } +
            label_rows(settings_state.labels).map { it.encrypted_name.orEmpty() }
        val build = { folders: List<LabelItem> ->
            SieveFolderDirectory(
                folders,
                label_names.filter { it.isNotBlank() },
                { system_names.getValue(it) },
                closed_names,
            )
        }
        build
    }
}

internal fun script_outcome_message(outcome: RuleScriptOutcome): Int = when (outcome) {
    RuleScriptOutcome.CHANGED -> R.string.rule_script_changed
    RuleScriptOutcome.PLAN_LIMIT -> R.string.error_plan_limit_reached
    RuleScriptOutcome.TOO_LARGE -> R.string.rule_script_problem_too_large
    RuleScriptOutcome.TOO_MANY_SAVES -> R.string.rule_script_too_many_saves
    else -> R.string.rule_script_save_failed
}
