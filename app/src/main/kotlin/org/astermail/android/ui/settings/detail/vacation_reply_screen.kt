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

package org.astermail.android.ui.settings.detail

import org.astermail.android.ui.mail.with_account_week_start
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import org.astermail.android.R
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.aster_show
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterDestructiveButton
import org.astermail.android.design.components.AsterSwitch
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.design.components.UpgradeGate
import org.astermail.android.ui.common.picker_theme_res
import org.astermail.android.vacation.VacationReplyViewModel
import org.astermail.android.ui.settings.join_launched

@Composable
fun VacationReplyScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit = {},
    vm: VacationReplyViewModel = hiltViewModel(),
    plan_vm: PlanLimitsViewModel = hiltViewModel(),
) {
    val colors = AsterMaterial.colors
    val state by vm.state.collectAsStateWithLifecycle()
    val plan_state by plan_vm.state.collectAsStateWithLifecycle()

    var confirm_delete by remember { mutableStateOf(false) }
    var show_discard by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = state.dirty) { show_discard = true }

    LaunchedEffect(state.dirty) {
        if (!state.dirty) show_discard = false
    }

    LaunchedEffect(Unit) { vm.load() }

    if (confirm_delete) {
        org.astermail.android.design.components.AsterAlertDialog(
            on_dismiss = { confirm_delete = false },
            title = stringResource(R.string.delete_vacation_reply),
            message = stringResource(R.string.delete_vacation_reply_confirm),
            confirm_label = stringResource(R.string.delete),
            cancel_label = stringResource(R.string.cancel),
            confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
            on_confirm = {
                confirm_delete = false
                vm.delete()
            },
        )
    }

    if (show_discard && state.dirty) {
        discard_changes_dialog(
            on_keep = { show_discard = false },
            on_discard = {
                show_discard = false
                on_back()
            },
        )
    }

    detail_scaffold(
        title = stringResource(R.string.vacation_reply),
        on_back = { if (state.dirty) show_discard = true else on_back() },
        on_refresh = { vm.join_launched { vm.load(quiet = true) } },
        refresh_enabled = !state.is_loading && !state.is_busy && !state.dirty,
    ) {
        if (plan_vm.is_feature_locked("has_vacation_reply") && !plan_state.is_loading) {
            UpgradeGate(
                title = stringResource(R.string.vacation_reply),
                description = stringResource(R.string.vacation_reply_description),
                plan_name = "Star",
                on_upgrade = { on_open("billing") },
                requires_label = stringResource(R.string.requires_plan, "Star"),
                button_label = stringResource(R.string.upgrade),
            )
            return@detail_scaffold
        }
        if (state.is_loading) {
            vacation_reply_skeleton()
            return@detail_scaffold
        }

        if (state.load_failed) {
            load_failed_card(state.error) { vm.load() }
            return@detail_scaffold
        }

        state.error?.let { err ->
            error_banner(err)
            v_gap(AsterSpacing.md)
        }

        state.saved_message?.let { msg ->
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = msg,
                    color = colors.success,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(AsterSpacing.md),
                )
            }
            v_gap(AsterSpacing.md)
        }

        val status = vacation_status_on(
            is_enabled = state.is_enabled,
            start_date = state.start_date,
            end_date = state.end_date,
            today = java.time.LocalDate.now(java.time.ZoneOffset.UTC),
        )
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(AsterSpacing.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (status) {
                            vacation_status.active -> stringResource(R.string.vacation_active)
                            vacation_status.scheduled -> stringResource(
                                R.string.vacation_starts_on,
                                format_vacation_date(state.start_date.orEmpty()),
                            )
                            vacation_status.ended -> stringResource(
                                R.string.vacation_ended_on,
                                format_vacation_date(state.end_date.orEmpty()),
                            )
                            vacation_status.off -> stringResource(R.string.vacation_off)
                        },
                        color = colors.text_primary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (status == vacation_status.active) {
                            stringResource(R.string.vacation_active_subtitle)
                        } else {
                            stringResource(R.string.vacation_off_subtitle)
                        },
                        color = colors.text_tertiary,
                        fontSize = 13.sp,
                    )
                }
                AsterSwitch(
                    checked = state.is_enabled,
                    onCheckedChange = { vm.set_enabled(it) },
                    modifier = Modifier.testTag("vacation_toggle"),
                    enabled = !state.is_busy,
                )
            }
        }
        v_gap(AsterSpacing.lg)

        section_label(stringResource(R.string.vacation_subject))
        AsterTextField(
            value = state.subject,
            onValueChange = { vm.update_subject(it) },
            placeholder = stringResource(R.string.vacation_subject_placeholder),
        )
        v_gap(AsterSpacing.lg)

        section_label(stringResource(R.string.vacation_reply_body))
        AsterTextField(
            value = state.body,
            onValueChange = { vm.update_body(it) },
            placeholder = stringResource(R.string.vacation_reply_placeholder),
            singleLine = false,
        )
        v_gap(AsterSpacing.lg)

        section_label(stringResource(R.string.vacation_start_date))
        vacation_date_row(
            value = state.start_date,
            max_date = state.end_date,
            on_pick = { vm.set_start_date(it) },
            on_clear = { vm.set_start_date(null) },
        )
        v_gap(AsterSpacing.md)

        section_label(stringResource(R.string.vacation_end_date))
        vacation_date_row(
            value = state.end_date,
            min_date = state.start_date,
            on_pick = { vm.set_end_date(it) },
            on_clear = { vm.set_end_date(null) },
        )
        v_gap(AsterSpacing.lg)

        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(AsterSpacing.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.external_senders_only),
                        color = colors.text_primary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.external_senders_subtitle),
                        color = colors.text_tertiary,
                        fontSize = 12.sp,
                    )
                }
                AsterSwitch(
                    checked = state.external_only,
                    onCheckedChange = { vm.set_external_only(it) },
                )
            }
        }
        v_gap(AsterSpacing.lg)

        AnimatedVisibility(
            visible = state.exists && state.reply_count > 0,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                Text(
                    text = pluralStringResource(R.plurals.replies_sent_count, state.reply_count, state.reply_count),
                    color = colors.text_tertiary,
                    fontSize = 12.sp,
                )
                v_gap(AsterSpacing.md)
            }
        }

        AsterButton(
            label = if (state.is_busy) stringResource(R.string.saving) else stringResource(R.string.save),
            onClick = { vm.save() },
            enabled = !state.is_busy,
        )
        AnimatedVisibility(
            visible = state.exists,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                v_gap(AsterSpacing.sm)
                AsterDestructiveButton(
                    label = stringResource(R.string.delete_vacation_reply),
                    onClick = { confirm_delete = true },
                    enabled = !state.is_busy,
                )
            }
        }
        Spacer(Modifier.size(AsterSpacing.xxl))
    }
}

@Composable
private fun vacation_reply_skeleton() {
    Column(modifier = Modifier.fillMaxWidth()) {
        skeleton_hero_card(lines = 1)
        skeleton_section_label()
        skeleton_hero_card(lines = 0)
        skeleton_section_label()
        skeleton_hero_card(lines = 3)
        skeleton_section_label()
        skeleton_hero_card(lines = 0)
    }
}

@Composable
private fun vacation_date_row(
    value: String?,
    on_pick: (String) -> Unit,
    on_clear: () -> Unit,
    min_date: String? = null,
    max_date: String? = null,
) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val theme_res = picker_theme_res()
    val label = value?.let { format_vacation_date(it) } ?: stringResource(R.string.vacation_date_not_set)

    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    val cal = org.astermail.android.ui.mail.AsterTimePreferences.account_calendar()
                    parse_vacation_date(value)?.let { parsed ->
                        cal.set(java.util.Calendar.YEAR, parsed[0])
                        cal.set(java.util.Calendar.MONTH, parsed[1] - 1)
                        cal.set(java.util.Calendar.DAY_OF_MONTH, parsed[2])
                    }
                    val dialog = android.app.DatePickerDialog(
                        context,
                        theme_res,
                        { _, year, month, day ->
                            val m = if (month + 1 < 10) "0${month + 1}" else "${month + 1}"
                            val d = if (day < 10) "0$day" else "$day"
                            on_pick("$year-$m-$d")
                        },
                        cal.get(java.util.Calendar.YEAR),
                        cal.get(java.util.Calendar.MONTH),
                        cal.get(java.util.Calendar.DAY_OF_MONTH),
                    )

                    vacation_bound_millis(min_date, false)?.let {
                        dialog.datePicker.minDate = it
                    }
                    vacation_bound_millis(max_date, true)?.let {
                        dialog.datePicker.maxDate = it
                    }
                    dialog.with_account_week_start()
                    dialog.aster_show()
                }
                .padding(AsterSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = if (value == null) colors.text_tertiary else colors.text_primary,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f),
            )
            if (value != null) {
                Text(
                    text = stringResource(R.string.clear),
                    color = colors.accent_blue,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { on_clear() },
                )
            }
        }
    }
}

private fun vacation_bound_millis(value: String?, end_of_day: Boolean): Long? {
    val parsed = parse_vacation_date(value) ?: return null
    val cal = java.util.Calendar.getInstance()

    cal.set(java.util.Calendar.YEAR, parsed[0])
    cal.set(java.util.Calendar.MONTH, parsed[1] - 1)
    cal.set(java.util.Calendar.DAY_OF_MONTH, parsed[2])
    cal.set(java.util.Calendar.HOUR_OF_DAY, if (end_of_day) 23 else 0)
    cal.set(java.util.Calendar.MINUTE, if (end_of_day) 59 else 0)
    cal.set(java.util.Calendar.SECOND, if (end_of_day) 59 else 0)
    cal.set(java.util.Calendar.MILLISECOND, if (end_of_day) 999 else 0)

    return cal.timeInMillis
}

internal enum class vacation_status { off, scheduled, active, ended }

internal fun vacation_status_on(
    is_enabled: Boolean,
    start_date: String?,
    end_date: String?,
    today: java.time.LocalDate,
): vacation_status {
    if (!is_enabled) return vacation_status.off
    val start = vacation_local_date(start_date)
    val end = vacation_local_date(end_date)
    return when {
        end != null && today.isAfter(end) -> vacation_status.ended
        start != null && today.isBefore(start) -> vacation_status.scheduled
        else -> vacation_status.active
    }
}

private fun vacation_local_date(value: String?): java.time.LocalDate? {
    val parts = parse_vacation_date(value) ?: return null
    return runCatching { java.time.LocalDate.of(parts[0], parts[1], parts[2]) }.getOrNull()
}

private fun parse_vacation_date(value: String?): IntArray? {
    val parts = value?.split("-") ?: return null
    if (parts.size != 3) return null
    val year = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull() ?: return null
    val day = parts[2].toIntOrNull() ?: return null

    return intArrayOf(year, month, day)
}

private fun format_vacation_date(value: String): String {
    val parts = parse_vacation_date(value) ?: return value

    return runCatching {
        java.time.format.DateTimeFormatter
            .ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
            .withZone(org.astermail.android.ui.mail.AsterTimePreferences.account_zone_id())
            .format(
                java.time.LocalDate.of(parts[0], parts[1], parts[2])
                    .atStartOfDay(org.astermail.android.ui.mail.AsterTimePreferences.account_zone_id())
                    .toInstant(),
            )
    }.getOrDefault(value)
}
