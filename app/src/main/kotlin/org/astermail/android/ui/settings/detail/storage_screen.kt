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

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import org.astermail.android.R
import org.astermail.android.billing.BillingViewModel
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import compose.icons.TablerIcons
import compose.icons.tablericons.AlertTriangle
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.design.components.AsterButton
import org.astermail.android.ui.upgrade.UpgradeStore
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.DialogConfirmStyle
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.ui.common.open_external_url
import org.astermail.android.ui.settings.join_launched

internal fun format_bytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.1f MB".format(mb)
    val gb = mb / 1024.0
    if (gb < 1024) return "%.1f GB".format(gb)
    val tb = gb / 1024.0
    return "%.1f TB".format(tb)
}

internal fun open_storage_upgrade(over_limit: Boolean, almost_full_message: String) {
    if (over_limit) UpgradeStore.show_storage_full(null) else UpgradeStore.show_feature(null, almost_full_message)
}

@Composable
internal fun storage_browser_note(play_install: Boolean) {
    if (play_install) return
    Text(
        text = stringResource(R.string.buy_more_storage_note),
        color = AsterMaterial.colors.text_tertiary,
        fontSize = 13.sp,
    )
    v_gap(AsterSpacing.sm)
}

@Composable
private fun storage_skeleton() {
    skeleton_hero_card(lines = 1, bar = true)
    v_gap(AsterSpacing.lg)
    skeleton_section_label()
    skeleton_card_list(rows = 4)
    v_gap(AsterSpacing.lg)
    skeleton_section_label()
    skeleton_card_list(rows = 3)
    v_gap(AsterSpacing.lg)
    skeleton_section_label()
    skeleton_card_list(rows = 2)
}

@Composable
fun StorageScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit = {},
    on_open_folder: (folder_id: String, folder_name: String) -> Unit = { _, _ -> },
) {
    val vm: SettingsViewModel = shared_settings_view_model()
    val state by vm.state.collectAsStateWithLifecycle()
    val mail_vm: org.astermail.android.mail.MailViewModel = hiltViewModel()
    val inbox_state by mail_vm.inbox_state.collectAsStateWithLifecycle()
    val is_emptying_spam by mail_vm.emptying_spam_state.collectAsStateWithLifecycle()
    val is_emptying_trash by mail_vm.emptying_trash_state.collectAsStateWithLifecycle()
    val billing_vm: BillingViewModel = org.astermail.android.billing.billing_view_model()
    val billing_state by billing_vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors
    val context = LocalContext.current

    val storage_load_settled = remember_load_settled(state.is_loading)
    var load_requested by remember { mutableStateOf(false) }
    var show_empty_trash_confirm by remember { mutableStateOf(false) }
    var show_empty_spam_confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        load_requested = true
        vm.load_storage()
        vm.load_subscription(force = false)
        vm.load_encryption_settings()
        mail_vm.load_stats()
    }

    LaunchedEffect(Unit) {
        mail_vm.toast_events.collect { event ->
            org.astermail.android.ui.common.app_toast.show(event.message.toString())
        }
    }

    LaunchedEffect(vm) {
        vm.storage_format_events.collect { saved ->
            val message = if (saved) R.string.storage_format_updated else R.string.storage_format_update_failed
            org.astermail.android.ui.common.app_toast.show(context.getString(message))
        }
    }

    var cleanup_was_running by remember { mutableStateOf(false) }
    LaunchedEffect(is_emptying_trash, is_emptying_spam) {
        val running = is_emptying_trash || is_emptying_spam
        if (cleanup_was_running && !running) vm.load_storage(force = true)
        cleanup_was_running = running
    }

    LaunchedEffect(billing_state.portal_url) {
        val url = billing_state.portal_url ?: return@LaunchedEffect
        org.astermail.android.billing.open_billing_tab(context, url)
        billing_vm.consume_portal_url()
    }

    val lifecycle_owner = LocalLifecycleOwner.current
    DisposableEffect(lifecycle_owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                billing_vm.on_resume()
                vm.load_storage()
                mail_vm.load_stats(force = false)
            }
        }
        lifecycle_owner.lifecycle.addObserver(observer)
        onDispose { lifecycle_owner.lifecycle.removeObserver(observer) }
    }

    detail_scaffold(
        title = stringResource(R.string.storage_title),
        on_back = on_back,
        on_refresh = {
            kotlinx.coroutines.coroutineScope {
                launch { mail_vm.join_launched { mail_vm.load_stats(force = true) } }
                launch {
                    vm.join_launched {
                        vm.load_storage(force = true)
                        vm.load_subscription(force = true)
                        vm.load_encryption_settings()
                    }
                }
            }
        },
        refresh_enabled = !is_emptying_spam && !is_emptying_trash,
    ) {
        val storage = state.storage
        val stats = inbox_state.stats
        val has_usable_storage = (storage != null && storage.total_bytes > 0L) ||
            (stats != null && stats.storage_total_bytes > 0L)
        val awaiting_first_load = !has_usable_storage &&
            (!load_requested || state.is_loading || (state.error == null && !storage_load_settled))
        if (awaiting_first_load) {
            storage_skeleton()
        } else if (storage == null && (stats == null || stats.storage_total_bytes <= 0L)) {
            load_failed_card(state.error ?: stringResource(R.string.storage_load_error)) {
                vm.load_storage()
                vm.load_subscription(force = true)
                mail_vm.load_stats()
            }
        } else {
            val used_bytes = when {
                storage != null && storage.used_bytes > 0 -> storage.used_bytes
                stats != null && stats.storage_used_bytes > 0 -> stats.storage_used_bytes
                else -> storage?.used_bytes ?: 0L
            }
            val total_bytes = when {
                storage != null && storage.total_bytes > 0 -> storage.total_bytes
                stats != null && stats.storage_total_bytes > 0 -> stats.storage_total_bytes
                else -> storage?.total_bytes ?: 0L
            }
            val used = format_bytes(used_bytes)
            val total = format_bytes(total_bytes)
            val pct_from_api = storage?.percentage_used ?: 0.0
            val fraction = when {
                total_bytes > 0 -> (used_bytes.toFloat() / total_bytes).coerceIn(0f, 1f)
                pct_from_api > 0 -> (pct_from_api / 100.0).toFloat().coerceIn(0f, 1f)
                else -> 0f
            }
            val display_fraction = if (used_bytes > 0) fraction.coerceAtLeast(0.02f) else fraction
            val pct = fraction * 100
            val pct_label = when {
                pct <= 0f -> "0%"
                pct < 0.1f -> "<0.1%"
                pct < 1f -> "%.1f%%".format(pct)
                else -> "${pct.toInt()}%"
            }

            val over_limit = storage?.is_over_limit == true
            val bar_color = when {
                over_limit || fraction >= 0.95f -> colors.danger
                fraction >= 0.8f -> colors.warning
                else -> colors.accent_blue
            }
            val free_bytes = (total_bytes - used_bytes).coerceAtLeast(0L)
            val segments = stats?.let { storage_segments(it) }.orEmpty()
            val show_segments = !over_limit && fraction < 0.8f && segments.any { it.count > 0 }

            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(AsterSpacing.lg)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.storage_used_of_total, used, total),
                            color = colors.text_primary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(AsterSpacing.sm))
                        Text(
                            text = pct_label,
                            color = colors.text_muted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Spacer(Modifier.height(AsterSpacing.md))
                    val animated_fraction by animateFloatAsState(
                        targetValue = display_fraction,
                        animationSpec = tween(durationMillis = org.astermail.android.design.AsterMotionSpec.expand_ms, easing = org.astermail.android.design.AsterEasing.emphasized),
                        label = "storage_bar",
                    )
                    storage_usage_bar(
                        segments = if (show_segments) segments else emptyList(),
                        fraction = animated_fraction,
                        fallback_color = bar_color,
                    )
                    if (show_segments) {
                        Spacer(Modifier.height(AsterSpacing.md))
                        storage_legend(segments)
                    }
                }
            }
            if (over_limit || fraction >= 0.9f) {
                v_gap(AsterSpacing.md)
                AsterCard(modifier = Modifier.fillMaxWidth()) {
                    detail_row(
                        title = stringResource(
                            if (over_limit) R.string.storage_locked_title
                            else R.string.storage_almost_full_title,
                        ),
                        subtitle = stringResource(
                            if (over_limit) R.string.storage_locked_description
                            else R.string.storage_almost_full_body,
                        ),
                        icon = TablerIcons.AlertTriangle,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = AsterSpacing.md,
                                end = AsterSpacing.md,
                                bottom = AsterSpacing.md,
                            ),
                    ) {
                        val almost_full = stringResource(R.string.storage_almost_full_body)
                        AsterButton(
                            label = stringResource(R.string.upgrade),
                            onClick = { open_storage_upgrade(over_limit, almost_full) },
                        )
                    }
                }
            }
            v_gap(AsterSpacing.lg)
            storage_distribution_section(segments, on_open_folder)
            val live_trash_count = stats?.trash ?: 0
            val live_spam_count = stats?.spam ?: 0
            val frozen_trash_count = remember(is_emptying_trash) { live_trash_count }
            val frozen_spam_count = remember(is_emptying_spam) { live_spam_count }
            storage_cleanup_section(
                trash_count = if (is_emptying_trash) frozen_trash_count else live_trash_count,
                spam_count = if (is_emptying_spam) frozen_spam_count else live_spam_count,
                is_emptying_spam = is_emptying_spam,
                is_emptying_trash = is_emptying_trash,
                on_empty_trash = { show_empty_trash_confirm = true },
                on_empty_spam = { show_empty_spam_confirm = true },
                on_open_folder = on_open_folder,
            )
            storage_plan_section(
                plan_name = state.subscription?.effective_plan_name,
                total_bytes = total_bytes,
                addon_bytes = storage?.addon_bytes ?: 0L,
                free_bytes = free_bytes,
                family_allocation_bytes = storage?.family_allocation_bytes ?: 0L,
                plan_limit_bytes = storage?.plan_limit_bytes ?: 0L,
            )
            section_label(stringResource(R.string.storage_format))
            val prefs = state.preferences
            if (prefs == null) {
                skeleton_card_list(rows = 2)
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AsterSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(AsterSpacing.md),
                ) {
                    illustrated_option_card(
                        image = R.drawable.settings_aster_server,
                        title = stringResource(R.string.storage_format_aster),
                        subtitle = stringResource(R.string.storage_format_aster_sub),
                        selected = prefs.storage_format != "ipfs",
                        modifier = Modifier.fillMaxWidth(),
                        on_click = { vm.set_storage_format("aster") },
                    )
                    illustrated_option_card(
                        image = R.drawable.settings_decentralized,
                        title = stringResource(R.string.storage_format_ipfs),
                        subtitle = stringResource(R.string.storage_format_ipfs_sub),
                        selected = prefs.storage_format == "ipfs",
                        modifier = Modifier.fillMaxWidth(),
                        on_click = { vm.set_storage_format("ipfs") },
                    )
                }
            }
            v_gap(AsterSpacing.lg)
            storage_mailbox_section(stats, used_bytes)
            storage_browser_note(play_install = org.astermail.android.billing.remember_play_install())
            AsterButton(
                label = stringResource(R.string.buy_more_storage),
                onClick = { on_open("billing_addons") },
            )
        }
        v_gap(AsterSpacing.xxl)
    }

    if (show_empty_trash_confirm) {
        AsterAlertDialog(
            on_dismiss = { show_empty_trash_confirm = false },
            title = stringResource(R.string.empty_trash),
            message = stringResource(R.string.empty_trash_confirm),
            confirm_label = stringResource(R.string.empty_trash),
            cancel_label = stringResource(R.string.cancel),
            confirm_style = DialogConfirmStyle.destructive,
            on_confirm = {
                show_empty_trash_confirm = false
                mail_vm.empty_trash()
            },
        )
    }

    if (show_empty_spam_confirm) {
        AsterAlertDialog(
            on_dismiss = { show_empty_spam_confirm = false },
            title = stringResource(R.string.empty_spam),
            message = stringResource(R.string.empty_spam_confirm),
            confirm_label = stringResource(R.string.empty_spam),
            cancel_label = stringResource(R.string.cancel),
            confirm_style = DialogConfirmStyle.destructive,
            on_confirm = {
                show_empty_spam_confirm = false
                mail_vm.empty_spam()
            },
        )
    }
}
