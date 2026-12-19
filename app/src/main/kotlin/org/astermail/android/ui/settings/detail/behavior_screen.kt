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

import compose.icons.TablerIcons
import compose.icons.tablericons.*

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import org.astermail.android.design.aster_reduce_motion
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.astermail.android.R
import org.astermail.android.contacts.sync.ContactFieldScope
import org.astermail.android.contacts.sync.ContactSyncAccounts
import org.astermail.android.design.components.AsterSwitch
import org.astermail.android.ui.theme.ThemeViewModel
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.ui.settings.settings_search_anchor
import org.astermail.android.translation.TranslationAssets
import org.astermail.android.translation.TranslationDownloadPolicy
import org.astermail.android.translation.language_display_name
import org.astermail.android.translation.translation_language_codes
import org.astermail.android.translation.translation_supported
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.ui.settings.join_launched

private const val retention_days_options_count = 8

@Composable
private fun retention_days_options(): List<Pair<Int, String>> = listOf(
    7 to stringResource(R.string.auto_delete_spam_7),
    14 to stringResource(R.string.auto_delete_spam_14),
    30 to stringResource(R.string.auto_delete_spam_30),
    60 to stringResource(R.string.auto_delete_spam_60),
    90 to stringResource(R.string.auto_delete_spam_90),
    180 to stringResource(R.string.auto_delete_spam_180),
    365 to stringResource(R.string.auto_delete_spam_365),
    0 to stringResource(R.string.auto_delete_spam_never),
)

@Composable
private fun behavior_toggle(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    info_title: String? = null,
    info_description: String? = null,
    on_change: (Boolean) -> Unit,
) {
    settings_toggle_row(
        title = title,
        subtitle = subtitle,
        checked = checked,
        info_title = info_title,
        info_description = info_description,
        on_change = on_change,
    )
}

@Composable
private fun emoji_skin_tone_row(selected: String, on_select: (String) -> Unit) {
    val colors = AsterMaterial.colors
    val title = stringResource(R.string.emoji_skin_tone)
    val subtitle = stringResource(R.string.emoji_skin_tone_subtitle)
    Column(
        modifier = Modifier
            .settings_search_anchor(title, subtitle)
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = colors.text_primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f, fill = false),
            )
            androidx.compose.foundation.layout.Spacer(Modifier.size(AsterSpacing.xs))
            info_dialog_button(
                title = stringResource(R.string.emoji_skin_tone_info_title),
                description = stringResource(R.string.emoji_skin_tone_info_desc),
            )
        }
        Text(
            text = subtitle,
            color = colors.text_tertiary,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
        org.astermail.android.ui.mail.skin_tone_swatch_row(
            selected = selected,
            on_select = on_select,
            modifier = Modifier.padding(top = AsterSpacing.sm),
        )
    }
}

@Composable
fun BehaviorScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit,
) {
    val vm: SettingsViewModel = shared_settings_view_model()
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors
    val prefs = state.preferences
    val current_prefs = rememberUpdatedState(prefs)

    LaunchedEffect(Unit) { vm.load_preferences() }
    LaunchedEffect(Unit) { vm.load_spam_settings() }
    LaunchedEffect(Unit) { vm.load_sent_copies() }

    val prefs_loaded = prefs != null && state.preferences_authoritative
    var mark_read by remember(prefs_loaded) { mutableStateOf(prefs?.mark_as_read ?: "1_second") }
    var calendar_auto_add by remember(prefs_loaded) {
        mutableStateOf(prefs?.calendar_auto_add_invitations ?: "when_responding")
    }
    var auto_advance by remember(prefs_loaded) { mutableStateOf(prefs?.auto_advance ?: "Go to next message") }
    var conversation_grouping by remember(prefs_loaded) { mutableStateOf(prefs?.conversation_grouping ?: true) }
    var inbox_categories by remember(prefs_loaded) { mutableStateOf(prefs?.inbox_categories_enabled ?: true) }
    var enabled_categories by remember(prefs_loaded) {
        mutableStateOf(prefs?.enabled_categories ?: emptyList())
    }
    var custom_categories by remember(prefs_loaded) {
        mutableStateOf(prefs?.custom_categories ?: emptyList())
    }
    val plan_vm: org.astermail.android.billing.PlanLimitsViewModel = hiltViewModel()
    val plan_state by plan_vm.state.collectAsStateWithLifecycle()
    val custom_category_limit =
        plan_state.limits?.limits?.get("max_custom_categories")?.limit ?: -1
    var inbox_sort_oldest_first by remember(prefs_loaded) {
        mutableStateOf(org.astermail.android.api.preferences.resolve_inbox_sort_oldest_first(prefs))
    }
    var inbox_page_size by remember(prefs_loaded) { mutableIntStateOf(prefs?.inbox_page_size ?: 50) }
    var show_message_size by remember(prefs_loaded) { mutableStateOf(prefs?.show_message_size ?: false) }
    var relative_dates by remember(prefs_loaded) { mutableStateOf(prefs?.relative_dates != false) }
    var show_date_headers by remember(prefs_loaded) { mutableStateOf(prefs?.show_date_headers == true) }
    var emoji_skin_tone by remember(prefs_loaded) {
        mutableStateOf(prefs?.emoji_skin_tone ?: org.astermail.android.api.preferences.EMOJI_SKIN_TONE_DEFAULT)
    }
    var show_alias_indicators by remember(prefs_loaded) { mutableStateOf(prefs?.show_alias_indicators ?: true) }
    var show_profile_pictures by remember(prefs_loaded) { mutableStateOf(prefs?.show_profile_pictures ?: true) }
    var show_email_preview by remember(prefs_loaded) { mutableStateOf(prefs?.show_email_preview != false) }
    var force_dark_emails by remember(prefs_loaded) { mutableStateOf(prefs?.force_dark_emails ?: false) }
    var show_reply_buttons by remember(prefs_loaded) { mutableStateOf(prefs?.show_reply_buttons != false) }
    var show_detail_action_bar by remember(prefs_loaded) { mutableStateOf(prefs?.show_detail_action_bar != false) }
    var default_reply by remember(prefs_loaded) { mutableStateOf(prefs?.default_reply_behavior ?: "reply") }
    var draft_save_mode by remember(prefs_loaded) {
        mutableStateOf(org.astermail.android.api.preferences.normalize_draft_save_mode(prefs?.draft_save_mode))
    }
    var auto_save_recipients by remember(prefs_loaded) { mutableStateOf(prefs?.auto_save_recent_recipients ?: true) }
    var reply_include_quoted by remember(prefs_loaded) { mutableStateOf(prefs?.reply_include_quoted != false) }
    var reply_prefix_subject by remember(prefs_loaded) { mutableStateOf(prefs?.reply_prefix_subject != false) }
    var compose_from_selected_alias by remember(prefs_loaded) {
        mutableStateOf(prefs?.compose_from_selected_alias == true)
    }
    var undo_send by remember(prefs_loaded) {
        mutableStateOf(org.astermail.android.mail.is_undo_send_active(prefs?.undo_send_enabled ?: true, prefs?.undo_send_seconds))
    }
    var undo_send_secs by remember(prefs_loaded) {
        mutableIntStateOf(
            org.astermail.android.mail.clamp_undo_send_seconds(
                prefs?.undo_send_seconds ?: org.astermail.android.mail.UNDO_SEND_DEFAULT_SECONDS,
            ),
        )
    }
    var confirm_delete by remember(prefs_loaded) { mutableStateOf(prefs?.confirm_delete ?: false) }
    var confirm_archive by remember(prefs_loaded) { mutableStateOf(prefs?.confirm_archive ?: false) }
    var confirm_spam by remember(prefs_loaded) { mutableStateOf(prefs?.confirm_spam ?: false) }
    val spam_settings = state.spam_settings
    var spam_filter_enabled by remember(prefs_loaded, spam_settings != null) {
        mutableStateOf(spam_settings?.spam_filter_enabled ?: prefs?.spam_filter_enabled ?: true)
    }
    var spam_sensitivity by remember(prefs_loaded, spam_settings != null) {
        mutableStateOf(spam_settings?.spam_sensitivity ?: prefs?.spam_sensitivity ?: "medium")
    }
    var auto_delete_spam_days by remember(prefs_loaded, spam_settings != null) {
        mutableIntStateOf(spam_settings?.spam_retention_days ?: prefs?.auto_delete_spam_days ?: 30)
    }
    var auto_delete_trash_days by remember(prefs_loaded, spam_settings != null) {
        mutableIntStateOf(spam_settings?.trash_retention_days ?: prefs?.auto_delete_trash_days ?: 30)
    }
    var folder_lock_mode by remember(prefs_loaded) { mutableStateOf(prefs?.folder_lock_mode ?: "session") }
    var purge_locked_folder_on_delete by remember(prefs_loaded) {
        mutableStateOf(prefs?.purge_locked_folder_on_delete ?: false)
    }
    val theme_vm: ThemeViewModel = hiltViewModel()
    var haptic by remember(prefs_loaded) { mutableStateOf(prefs?.haptic_enabled ?: true) }
    var dev_mode by remember(prefs_loaded) { mutableStateOf(prefs?.dev_mode ?: false) }
    var translate_incoming by remember(prefs_loaded) { mutableStateOf(prefs?.translate_incoming ?: "off") }
    var translate_languages by remember(prefs_loaded) { mutableStateOf((prefs?.translate_languages ?: emptyList()).toSet()) }
    var translate_never by remember(prefs_loaded) { mutableStateOf((prefs?.translate_never_languages ?: emptyList()).toSet()) }
    val context = LocalContext.current
    var pending_translate_mode by remember { mutableStateOf<String?>(null) }
    var translate_wifi_only by remember { mutableStateOf(TranslationDownloadPolicy.wifi_only(context)) }
    var translate_pack_bytes by remember { mutableStateOf(0L) }
    var translate_pack_trigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(translate_pack_trigger, translate_incoming) {
        translate_pack_bytes = TranslationAssets.cached_bytes(context)
    }
    var save_trigger by remember { mutableIntStateOf(0) }
    var loaded_signature by remember { mutableStateOf<Int?>(null) }
    var reseed_token by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.save_status) {
        if (state.save_status != org.astermail.android.settings.SaveStatus.ERROR) return@LaunchedEffect
        if (prefs == null) return@LaunchedEffect
        save_trigger = 0
        loaded_signature = null
        reseed_token += 1
    }

    LaunchedEffect(prefs, reseed_token) {
        if (prefs != null) {
            val sig = prefs.hashCode()
            if (loaded_signature != sig && save_trigger == 0) {
                loaded_signature = sig
                mark_read = prefs.mark_as_read
                calendar_auto_add = prefs.calendar_auto_add_invitations
                auto_advance = prefs.auto_advance
                conversation_grouping = prefs.conversation_grouping
                inbox_categories = prefs.inbox_categories_enabled
                enabled_categories = prefs.enabled_categories
                custom_categories = prefs.custom_categories
                inbox_sort_oldest_first =
                    org.astermail.android.api.preferences.resolve_inbox_sort_oldest_first(prefs)
                inbox_page_size = prefs.inbox_page_size
                show_message_size = prefs.show_message_size
                relative_dates = prefs.relative_dates
                show_date_headers = prefs.show_date_headers
                emoji_skin_tone = prefs.emoji_skin_tone
                show_alias_indicators = prefs.show_alias_indicators
                show_profile_pictures = prefs.show_profile_pictures
                show_email_preview = prefs.show_email_preview
                force_dark_emails = prefs.force_dark_emails
                show_reply_buttons = prefs.show_reply_buttons
                show_detail_action_bar = prefs.show_detail_action_bar
                default_reply = prefs.default_reply_behavior
                auto_save_recipients = prefs.auto_save_recent_recipients
                draft_save_mode = org.astermail.android.api.preferences.normalize_draft_save_mode(prefs.draft_save_mode)
                reply_include_quoted = prefs.reply_include_quoted
                reply_prefix_subject = prefs.reply_prefix_subject
                compose_from_selected_alias = prefs.compose_from_selected_alias
                undo_send = org.astermail.android.mail.is_undo_send_active(prefs.undo_send_enabled, prefs.undo_send_seconds)
                undo_send_secs = org.astermail.android.mail.clamp_undo_send_seconds(prefs.undo_send_seconds)
                confirm_delete = prefs.confirm_delete
                confirm_archive = prefs.confirm_archive
                confirm_spam = prefs.confirm_spam
                if (spam_settings == null) {
                    spam_filter_enabled = prefs.spam_filter_enabled
                    spam_sensitivity = prefs.spam_sensitivity
                    auto_delete_spam_days = prefs.auto_delete_spam_days
                    auto_delete_trash_days = prefs.auto_delete_trash_days
                }
                folder_lock_mode = prefs.folder_lock_mode
                purge_locked_folder_on_delete = prefs.purge_locked_folder_on_delete
                haptic = prefs.haptic_enabled
                theme_vm.set_haptic_enabled(prefs.haptic_enabled)
                dev_mode = prefs.dev_mode
                translate_incoming = prefs.translate_incoming
                translate_languages = prefs.translate_languages.toSet()
                translate_never = prefs.translate_never_languages.toSet()
            }
        }
    }

    LaunchedEffect(spam_settings) {
        val server = spam_settings ?: return@LaunchedEffect
        spam_filter_enabled = server.spam_filter_enabled
        spam_sensitivity = server.spam_sensitivity
        auto_delete_spam_days = server.spam_retention_days
        auto_delete_trash_days = server.trash_retention_days
    }

    val toast_context = LocalContext.current
    LaunchedEffect(state.action_result) {
        val message = state.action_result ?: return@LaunchedEffect
        org.astermail.android.ui.common.app_toast.show(org.astermail.android.ui.common.TopToastState(message = message.toString(), duration_ms = org.astermail.android.ui.common.toast_action_duration_ms))
        vm.clear_action_result()
    }

    fun push_spam_settings() {
        vm.save_spam_settings(
            org.astermail.android.api.preferences.SpamSettings(
                spam_retention_days = auto_delete_spam_days,
                spam_sensitivity = spam_sensitivity,
                spam_filter_enabled = spam_filter_enabled,
                trash_retention_days = auto_delete_trash_days,
            ),
        )
    }

    fun save(snap: UserPreferences? = null) {
        val base = snap ?: vm.state.value.preferences ?: return
        vm.save_preferences(
            base.copy(
                mark_as_read = mark_read,
                calendar_auto_add_invitations = calendar_auto_add,
                auto_advance = auto_advance,
                conversation_grouping = conversation_grouping,
                inbox_categories_enabled = inbox_categories,
                enabled_categories = enabled_categories,
                custom_categories = org.astermail.android.mail.sanitize_custom_categories(custom_categories),
                inbox_sort_order =
                    org.astermail.android.api.preferences.inbox_sort_order_value(inbox_sort_oldest_first),
                inbox_page_size = inbox_page_size.coerceIn(10, 100),
                show_message_size = show_message_size,
                relative_dates = relative_dates,
                show_date_headers = show_date_headers,
                emoji_skin_tone = org.astermail.android.api.preferences.normalize_emoji_skin_tone(emoji_skin_tone),
                show_alias_indicators = show_alias_indicators,
                show_profile_pictures = show_profile_pictures,
                show_email_preview = show_email_preview,
                force_dark_emails = force_dark_emails,
                show_reply_buttons = show_reply_buttons,
                show_detail_action_bar = show_detail_action_bar,
                default_reply_behavior = default_reply,
                auto_save_recent_recipients = auto_save_recipients,
                draft_save_mode = draft_save_mode,
                reply_include_quoted = reply_include_quoted,
                reply_prefix_subject = reply_prefix_subject,
                compose_from_selected_alias = compose_from_selected_alias,
                undo_send_enabled = undo_send,
                undo_send_seconds = org.astermail.android.mail.clamp_undo_send_seconds(undo_send_secs),
                confirm_delete = confirm_delete,
                confirm_archive = confirm_archive,
                confirm_spam = confirm_spam,
                spam_filter_enabled = spam_filter_enabled,
                spam_sensitivity = spam_sensitivity,
                auto_delete_spam_days = auto_delete_spam_days,
                auto_delete_trash_days = auto_delete_trash_days,
                folder_lock_mode = folder_lock_mode,
                purge_locked_folder_on_delete = purge_locked_folder_on_delete,
                haptic_enabled = haptic,
                dev_mode = dev_mode,
                translate_incoming = translate_incoming,
                translate_languages = translate_languages.toList(),
                translate_never_languages = translate_never.toList(),
            ),
        )
    }

    LaunchedEffect(save_trigger) {
        if (save_trigger == 0) return@LaunchedEffect
        if (loaded_signature == null || prefs == null) return@LaunchedEffect
        delay(400)
        save()
        save_trigger = 0
    }

    val flush_on_exit: androidx.compose.runtime.State<() -> Unit> =
        rememberUpdatedState({
            if (save_trigger > 0 && loaded_signature != null) save(current_prefs.value)
        })

    DisposableEffect(Unit) {
        onDispose { flush_on_exit.value() }
    }

    detail_scaffold(
        title = stringResource(R.string.settings_behavior),
        on_back = on_back,
        on_refresh = {
            vm.join_launched {
                vm.load_preferences(force = true)
                vm.load_spam_settings()
                vm.load_sent_copies(force = true)
            }
        },
        refresh_enabled = save_trigger == 0,
    ) {
        preferences_save_error_banner()
        if (!prefs_loaded) {
            preferences_load_placeholder()
        } else {
            section_label(stringResource(R.string.section_reading_conversations))
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                choice_group_title(stringResource(R.string.mark_as_read))
                listOf(
                    "immediate" to stringResource(R.string.immediately),
                    "1_second" to stringResource(R.string.after_1_second),
                    "3_seconds" to stringResource(R.string.after_3_seconds),
                    "never" to stringResource(R.string.never_manual),
                ).forEachIndexed { i, (id, label) ->
                    choice_option_row(label, mark_read == id) { mark_read = id; save_trigger++ }
                    if (i < 3) settings_row_gap(modifier = Modifier)
                }
            }
            v_gap(AsterSpacing.md)
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                choice_group_title(stringResource(R.string.auto_advance_label))
                listOf(
                    "Go to next message" to stringResource(R.string.auto_advance_next),
                    "Go to previous message" to stringResource(R.string.auto_advance_previous),
                    "Go back to message list" to stringResource(R.string.auto_advance_back),
                ).forEachIndexed { i, (id, label) ->
                    choice_option_row(label, auto_advance == id) { auto_advance = id; save_trigger++ }
                    if (i < 2) settings_row_gap(modifier = Modifier)
                }
            }
            v_gap(AsterSpacing.md)
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                behavior_toggle(
                    title = stringResource(R.string.conversation_grouping),
                    subtitle = stringResource(R.string.conversation_grouping_subtitle),
                    checked = conversation_grouping,
                    on_change = { conversation_grouping = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.inbox_categories),
                    subtitle = stringResource(R.string.inbox_categories_subtitle),
                    checked = inbox_categories,
                    on_change = { inbox_categories = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                launch_folder_row(
                    categories_enabled = inbox_categories,
                    enabled_categories = enabled_categories,
                )
                settings_row_gap(modifier = Modifier)
                choice_group_title(stringResource(R.string.sort_by))
                listOf(
                    false to stringResource(R.string.sort_newest),
                    true to stringResource(R.string.sort_oldest),
                ).forEachIndexed { i, (oldest_first, label) ->
                    choice_option_row(label, inbox_sort_oldest_first == oldest_first) {
                        inbox_sort_oldest_first = oldest_first
                        save_trigger++
                    }
                    if (i == 0) settings_row_gap(modifier = Modifier)
                }
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.itip_auto_add_title),
                    subtitle = stringResource(R.string.itip_auto_add_subtitle),
                    checked = calendar_auto_add == "always",
                    on_change = { calendar_auto_add = if (it) "always" else "when_responding"; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.show_message_size),
                    subtitle = stringResource(R.string.show_message_size_subtitle),
                    checked = show_message_size,
                    on_change = { show_message_size = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.relative_dates),
                    subtitle = stringResource(R.string.relative_dates_subtitle),
                    checked = relative_dates,
                    info_title = stringResource(R.string.relative_dates_info_title),
                    info_description = stringResource(R.string.relative_dates_info_desc),
                    on_change = { relative_dates = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.date_headers),
                    subtitle = stringResource(R.string.date_headers_description),
                    checked = show_date_headers,
                    on_change = { show_date_headers = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                emoji_skin_tone_row(
                    selected = emoji_skin_tone,
                    on_select = { emoji_skin_tone = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.show_alias_indicators),
                    subtitle = stringResource(R.string.show_alias_indicators_subtitle),
                    checked = show_alias_indicators,
                    on_change = { show_alias_indicators = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.show_sender_pictures),
                    subtitle = stringResource(R.string.show_sender_pictures_subtitle),
                    checked = show_profile_pictures,
                    on_change = { show_profile_pictures = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.show_email_preview),
                    subtitle = stringResource(R.string.show_email_preview_subtitle),
                    checked = show_email_preview,
                    on_change = { show_email_preview = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.force_dark_emails),
                    subtitle = stringResource(R.string.force_dark_emails_subtitle),
                    checked = force_dark_emails,
                    on_change = { force_dark_emails = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.show_reply_buttons),
                    subtitle = stringResource(R.string.show_reply_buttons_subtitle),
                    checked = show_reply_buttons,
                    on_change = { show_reply_buttons = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.show_detail_action_bar),
                    subtitle = stringResource(R.string.show_detail_action_bar_subtitle),
                    checked = show_detail_action_bar,
                    on_change = { show_detail_action_bar = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                val exit_pref_context = LocalContext.current
                var confirm_back_exit by remember { mutableStateOf(org.astermail.android.settings.ExitConfirmPref.is_enabled(exit_pref_context)) }
                behavior_toggle(
                    title = stringResource(R.string.confirm_back_exit),
                    subtitle = stringResource(R.string.confirm_back_exit_subtitle),
                    checked = confirm_back_exit,
                    on_change = {
                        confirm_back_exit = it
                        org.astermail.android.settings.ExitConfirmPref.set_enabled(exit_pref_context, it)
                    },
                )
            }
            v_gap(AsterSpacing.md)
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                choice_group_title(stringResource(R.string.emails_per_page), stringResource(R.string.emails_per_page_subtitle))
                listOf(10, 20, 30, 50, 100).forEachIndexed { i, n ->
                    choice_option_row("$n", inbox_page_size == n) { inbox_page_size = n; save_trigger++ }
                    if (i < 4) settings_row_gap(modifier = Modifier)
                }
            }

            SettingsExpand(visible = inbox_categories) {
                Column(modifier = Modifier.fillMaxWidth()) {
                v_gap(AsterSpacing.lg)
                category_settings_section(
                    enabled_categories = enabled_categories,
                    custom_categories = custom_categories,
                    custom_category_limit = custom_category_limit,
                    muted_categories = state.muted_categories_override
                        ?: prefs?.muted_notification_categories
                        ?: emptyList(),
                    on_enabled_change = { enabled_categories = it; save_trigger++ },
                    on_custom_change = { custom_categories = it; save_trigger++ },
                    on_toggle_muted = { vm.toggle_category_notifications(it) },
                    on_upgrade = { on_open("billing") },
                    learn_from_moves = prefs?.learn_from_category_moves ?: true,
                    learned_sender_count = prefs?.learned_category_senders?.size ?: 0,
                    on_learn_change = { vm.set_learn_from_category_moves(it) },
                    on_forget_learned = { vm.forget_learned_category_senders() },
                )
                }
            }

            translation_settings_section(
                context = context,
                translate_incoming = translate_incoming,
                translate_languages = translate_languages,
                translate_never = translate_never,
                wifi_only = translate_wifi_only,
                pack_bytes = translate_pack_bytes,
                on_request_mode = { pending_translate_mode = it },
                on_mode_change = { translate_incoming = it; save_trigger++ },
                on_languages_change = { translate_languages = it; save_trigger++ },
                on_never_change = { translate_never = it; save_trigger++ },
                on_wifi_only_change = { translate_wifi_only = it },
                on_packs_cleared = { translate_pack_trigger++ },
            )

            if (prefs != null && prefs_loaded) {
                v_gap(AsterSpacing.lg)
                sidebar_layout_settings(
                    preferences = prefs,
                    on_move = { id, direction -> vm.move_sidebar_section(id, direction) },
                    on_set_hidden = { id, hidden -> vm.set_sidebar_item_hidden(id, hidden) },
                    on_reset = { vm.reset_sidebar_layout() },
                )
            }

            v_gap(AsterSpacing.lg)

            section_label(stringResource(R.string.section_composing_replies))
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                choice_group_title(stringResource(R.string.default_reply))
                choice_option_row(stringResource(R.string.reply_to_sender), default_reply == "reply") { default_reply = "reply"; save_trigger++ }
                settings_row_gap(modifier = Modifier)
                choice_option_row(stringResource(R.string.reply_to_all), default_reply == "reply_all") { default_reply = "reply_all"; save_trigger++ }
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.auto_save_recipients),
                    subtitle = stringResource(R.string.auto_save_recipients_subtitle),
                    checked = auto_save_recipients,
                    on_change = { auto_save_recipients = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.reply_include_quoted),
                    subtitle = stringResource(R.string.reply_include_quoted_subtitle),
                    checked = reply_include_quoted,
                    on_change = { reply_include_quoted = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.reply_prefix_subject),
                    subtitle = stringResource(R.string.reply_prefix_subject_subtitle),
                    checked = reply_prefix_subject,
                    on_change = { reply_prefix_subject = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.compose_from_selected_alias),
                    subtitle = stringResource(R.string.compose_from_selected_alias_subtitle),
                    checked = compose_from_selected_alias,
                    info_title = stringResource(R.string.compose_from_selected_alias_info_title),
                    info_description = stringResource(R.string.compose_from_selected_alias_info_desc),
                    on_change = { compose_from_selected_alias = it; save_trigger++ },
                )
                settings_row_gap(modifier = Modifier)
                val compose_window_context = LocalContext.current
                var compose_separate_window by remember {
                    mutableStateOf(org.astermail.android.settings.ComposeWindowPref.is_separate_window(compose_window_context))
                }
                behavior_toggle(
                    title = stringResource(R.string.compose_separate_window),
                    subtitle = stringResource(R.string.compose_separate_window_subtitle),
                    checked = compose_separate_window,
                    on_change = {
                        compose_separate_window = it
                        org.astermail.android.settings.ComposeWindowPref.set_separate_window(compose_window_context, it)
                    },
                )
                settings_row_gap(modifier = Modifier)
                choice_group_title(stringResource(R.string.draft_saving))
                choice_option_row(
                    stringResource(R.string.draft_saving_manual),
                    draft_save_mode == org.astermail.android.api.preferences.DRAFT_SAVE_MODE_MANUAL,
                ) {
                    draft_save_mode = org.astermail.android.api.preferences.DRAFT_SAVE_MODE_MANUAL
                    save_trigger++
                }
                settings_row_gap(modifier = Modifier)
                choice_option_row(
                    stringResource(R.string.draft_saving_automatic),
                    draft_save_mode == org.astermail.android.api.preferences.DRAFT_SAVE_MODE_AUTOMATIC,
                ) {
                    draft_save_mode = org.astermail.android.api.preferences.DRAFT_SAVE_MODE_AUTOMATIC
                    save_trigger++
                }
            }

            v_gap(AsterSpacing.lg)

            phone_contacts_sync_section()

            v_gap(AsterSpacing.lg)

            section_label(stringResource(R.string.undo_send))
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                behavior_toggle(
                    title = stringResource(R.string.enable_undo_send),
                    subtitle = if (undo_send) stringResource(R.string.undo_send_cancel_window, undo_send_secs) else stringResource(R.string.enable_undo_send_subtitle),
                    checked = undo_send,
                    on_change = { undo_send = it; save_trigger++ },
                )
                AnimatedVisibility(
                    visible = undo_send,
                    enter = settings_expand_in(aster_reduce_motion()),
                    exit = org.astermail.android.design.aster_collapse_out(aster_reduce_motion()),
                ) {
                    Column {
                        settings_row_gap(modifier = Modifier)
                        choice_group_title(stringResource(R.string.cancellation_period))
                        val undo_send_options = remember(prefs_loaded, prefs?.undo_send_seconds) {
                            org.astermail.android.mail.undo_send_delay_options(undo_send_secs)
                        }
                        undo_send_options.forEachIndexed { i, secs ->
                            choice_option_row(pluralStringResource(R.plurals.undo_send_delay_seconds, secs, secs), undo_send_secs == secs) { undo_send_secs = secs; save_trigger++ }
                            if (i < undo_send_options.lastIndex) settings_row_gap(modifier = Modifier)
                        }
                    }
                }
            }

            v_gap(AsterSpacing.lg)

            sent_mail_section(
                saves_sent_copies = state.save_sent_copies,
                available = state.save_sent_copies_available,
                on_change = { vm.set_save_sent_copies(it) },
            )

            v_gap(AsterSpacing.lg)

            section_label(stringResource(R.string.confirmations))
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                behavior_toggle(stringResource(R.string.confirm_before_delete), null, confirm_delete) { confirm_delete = it; save_trigger++ }
                settings_row_gap(modifier = Modifier)
                behavior_toggle(stringResource(R.string.confirm_before_archive), null, confirm_archive) { confirm_archive = it; save_trigger++ }
                settings_row_gap(modifier = Modifier)
                behavior_toggle(stringResource(R.string.confirm_before_spam), null, confirm_spam) { confirm_spam = it; save_trigger++ }
            }

            v_gap(AsterSpacing.lg)

            section_label(stringResource(R.string.section_spam_filtering))
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                behavior_toggle(
                    title = stringResource(R.string.enable_spam_filtering),
                    subtitle = stringResource(R.string.enable_spam_filtering_subtitle),
                    checked = spam_filter_enabled,
                    on_change = { spam_filter_enabled = it; push_spam_settings(); save_trigger++ },
                )
                AnimatedVisibility(
                    visible = spam_filter_enabled,
                    enter = settings_expand_in(aster_reduce_motion()),
                    exit = org.astermail.android.design.aster_collapse_out(aster_reduce_motion()),
                ) {
                    Column {
                        settings_row_gap(modifier = Modifier)
                        choice_group_title(stringResource(R.string.spam_sensitivity))
                        listOf(
                            "low" to stringResource(R.string.spam_sensitivity_low),
                            "medium" to stringResource(R.string.spam_sensitivity_medium),
                            "high" to stringResource(R.string.spam_sensitivity_high),
                        ).forEachIndexed { i, (id, label) ->
                            choice_option_row(label, spam_sensitivity == id) { spam_sensitivity = id; push_spam_settings(); save_trigger++ }
                            if (i < 2) settings_row_gap(modifier = Modifier)
                        }
                        settings_row_gap(modifier = Modifier)
                        choice_group_title(stringResource(R.string.auto_delete_spam))
                        retention_days_options().forEachIndexed { i, (days, label) ->
                            choice_option_row(label, auto_delete_spam_days == days) { auto_delete_spam_days = days; push_spam_settings(); save_trigger++ }
                            if (i < retention_days_options_count - 1) settings_row_gap(modifier = Modifier)
                        }
                    }
                }
            }

            v_gap(AsterSpacing.lg)

            section_label(stringResource(R.string.folder_trash))
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                choice_group_title(
                    stringResource(R.string.auto_delete_trash),
                    stringResource(R.string.auto_delete_trash_subtitle),
                )
                retention_days_options().forEachIndexed { i, (days, label) ->
                    choice_option_row(label, auto_delete_trash_days == days) { auto_delete_trash_days = days; push_spam_settings(); save_trigger++ }
                    if (i < retention_days_options_count - 1) settings_row_gap(modifier = Modifier)
                }
            }

            v_gap(AsterSpacing.lg)

            section_label(stringResource(R.string.section_protected_folders))
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                choice_group_title(stringResource(R.string.folder_lock_mode))
                choice_option_row(
                    label = stringResource(R.string.folder_lock_session),
                    selected = folder_lock_mode == "session",
                ) { folder_lock_mode = "session"; save_trigger++ }
                settings_row_gap(modifier = Modifier)
                choice_option_row(
                    label = stringResource(R.string.folder_lock_on_leave),
                    selected = folder_lock_mode == "on_leave",
                ) { folder_lock_mode = "on_leave"; save_trigger++ }
                settings_row_gap(modifier = Modifier)
                behavior_toggle(
                    title = stringResource(R.string.purge_locked_folder_on_delete),
                    subtitle = stringResource(R.string.purge_locked_folder_on_delete_subtitle),
                    checked = purge_locked_folder_on_delete,
                    on_change = { purge_locked_folder_on_delete = it; save_trigger++ },
                )
            }
            v_gap(AsterSpacing.xs)
            Text(
                text = stringResource(R.string.folder_lock_explanation),
                color = colors.text_tertiary,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = AsterSpacing.xs),
            )

            v_gap(AsterSpacing.lg)

            section_label(stringResource(R.string.section_advanced))
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                behavior_toggle(
                    title = stringResource(R.string.haptic_feedback),
                    subtitle = stringResource(R.string.haptic_feedback_subtitle),
                    checked = haptic,
                    on_change = { haptic = it; theme_vm.set_haptic_enabled(it); save_trigger++ },
                )
            }
        }
        v_gap(AsterSpacing.xxl)
    }

    val confirm_mode = pending_translate_mode
    if (confirm_mode != null) {
        AsterAlertDialog(
            on_dismiss = { pending_translate_mode = null },
            title = stringResource(R.string.translate_confirm_title),
            message = stringResource(R.string.translate_confirm_message),
            confirm_label = stringResource(R.string.translate_confirm_enable),
            cancel_label = stringResource(R.string.cancel),
            on_confirm = {
                translate_incoming = confirm_mode
                save_trigger++
                pending_translate_mode = null
            },
        )
    }
}

@Composable
internal fun ColumnScope.translation_settings_section(
    context: android.content.Context,
    translate_incoming: String,
    translate_languages: Set<String>,
    translate_never: Set<String>,
    wifi_only: Boolean,
    pack_bytes: Long,
    on_request_mode: (String) -> Unit,
    on_mode_change: (String) -> Unit,
    on_languages_change: (Set<String>) -> Unit,
    on_never_change: (Set<String>) -> Unit,
    on_wifi_only_change: (Boolean) -> Unit,
    on_packs_cleared: () -> Unit,
) {
    if (!translation_supported) return
    val colors = AsterMaterial.colors
    v_gap(AsterSpacing.lg)

    section_label(stringResource(R.string.section_translation))
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        choice_group_title(stringResource(R.string.translate_incoming_label), stringResource(R.string.translate_incoming_subtitle))
        listOf(
            "off" to stringResource(R.string.translate_mode_off),
            "ask" to stringResource(R.string.translate_mode_ask),
            "always" to stringResource(R.string.translate_mode_always),
        ).forEachIndexed { i, (id, label) ->
            choice_option_row(label, translate_incoming == id) {
                if (id != "off" && translate_incoming == "off") {
                    on_request_mode(id)
                } else {
                    on_mode_change(id)
                }
            }
            if (i < 2) settings_row_gap(modifier = Modifier)
        }
    }
    val webview_supported = remember { org.astermail.android.translation.TranslationRuntime.webview_supported(context) }
    if (translate_incoming != "off" && !webview_supported) {
        v_gap(AsterSpacing.md)
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(
                    R.string.translate_webview_outdated_notice,
                    org.astermail.android.translation.TranslationRuntime.webview_name(context),
                ),
                color = colors.text_primary,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = AsterSpacing.lg, end = AsterSpacing.lg, top = AsterSpacing.md, bottom = 4.dp),
            )
            Text(
                text = stringResource(R.string.translation_webview_update),
                color = colors.accent_blue,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(start = AsterSpacing.lg, end = AsterSpacing.lg, bottom = AsterSpacing.md)
                    .clickable { org.astermail.android.translation.TranslationRuntime.open_webview_update(context) },
            )
        }
    }
    if (translate_incoming != "off") {
        v_gap(AsterSpacing.md)
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            choice_group_title(stringResource(R.string.translate_my_languages_label), stringResource(R.string.translate_my_languages_subtitle))
            translation_language_codes.forEachIndexed { i, code ->
                choice_option_row(language_display_name(code), translate_languages.contains(code), multi_select = true) {
                    on_languages_change(
                        if (translate_languages.contains(code)) {
                            translate_languages - code
                        } else {
                            translate_languages + code
                        },
                    )
                }
                if (i < translation_language_codes.size - 1) settings_row_gap(modifier = Modifier)
            }
        }
        v_gap(AsterSpacing.md)
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            choice_group_title(stringResource(R.string.translate_never_languages_label), stringResource(R.string.translate_never_languages_subtitle))
            translation_language_codes.forEachIndexed { i, code ->
                choice_option_row(language_display_name(code), translate_never.contains(code), multi_select = true) {
                    on_never_change(
                        if (translate_never.contains(code)) {
                            translate_never - code
                        } else {
                            translate_never + code
                        },
                    )
                }
                if (i < translation_language_codes.size - 1) settings_row_gap(modifier = Modifier)
            }
        }
        v_gap(AsterSpacing.md)
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            behavior_toggle(
                title = stringResource(R.string.translate_wifi_only_label),
                subtitle = stringResource(R.string.translate_wifi_only_subtitle),
                checked = wifi_only,
            ) {
                on_wifi_only_change(it)
                TranslationDownloadPolicy.set_wifi_only(context, it)
            }
        }
        v_gap(AsterSpacing.md)
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.translation_storage_label),
                color = colors.text_primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = AsterSpacing.lg, top = AsterSpacing.md, bottom = 4.dp),
            )
            Text(
                text = stringResource(R.string.translation_storage_subtitle),
                color = colors.text_tertiary,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = AsterSpacing.lg, end = AsterSpacing.lg, bottom = AsterSpacing.md),
            )
            settings_row_gap(modifier = Modifier)
            if (pack_bytes <= 0L) {
                Text(
                    text = stringResource(R.string.translation_storage_empty),
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(AsterSpacing.lg),
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.translation_storage_used,
                            android.text.format.Formatter.formatShortFileSize(context, pack_bytes),
                        ),
                        color = colors.text_primary,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.translation_storage_remove_all),
                        color = colors.accent_blue,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable {
                            TranslationAssets.clear_cache(context)
                            TranslationDownloadPolicy.clear_consent(context)
                            on_packs_cleared()
                            org.astermail.android.ui.common.app_toast.show(context.getString(R.string.translation_storage_removed).toString())
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun phone_contacts_sync_section() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled by remember { ContactSyncAccounts.enabled_flow(context) }.collectAsStateWithLifecycle()
    var permitted by remember { mutableStateOf(ContactSyncAccounts.has_permissions(context)) }
    var show_disclosure by remember { mutableStateOf(false) }
    var show_off_confirm by remember { mutableStateOf(false) }
    var show_settings_prompt by remember { mutableStateOf(false) }
    var show_all_details_confirm by remember { mutableStateOf(false) }
    val field_scope by remember { ContactSyncAccounts.field_scope_flow(context) }.collectAsStateWithLifecycle()
    var pending_enable by remember { mutableStateOf(false) }
    val setup_requested by ContactSyncAccounts.setup_requested.collectAsStateWithLifecycle()
    val section_requester = remember { BringIntoViewRequester() }

    LaunchedEffect(setup_requested) {
        if (!setup_requested || !ContactSyncAccounts.consume_setup_request()) return@LaunchedEffect
        section_requester.bringIntoView()
        val active = ContactSyncAccounts.is_enabled(context) && ContactSyncAccounts.has_permissions(context)
        if (!active) show_disclosure = true
    }

    fun apply(value: Boolean) {
        scope.launch(Dispatchers.IO) { ContactSyncAccounts.set_enabled(context, value) }
    }

    fun apply_scope(value: ContactFieldScope) {
        scope.launch(Dispatchers.IO) { ContactSyncAccounts.set_field_scope(context, value) }
    }

    val lifecycle_owner = LocalLifecycleOwner.current
    DisposableEffect(lifecycle_owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            val was_permitted = permitted
            permitted = ContactSyncAccounts.has_permissions(context)
            if (!permitted) return@LifecycleEventObserver
            if (pending_enable) {
                pending_enable = false
                apply(true)
            } else if (!was_permitted && ContactSyncAccounts.is_enabled(context)) {
                apply(true)
            }
        }
        lifecycle_owner.lifecycle.addObserver(observer)
        onDispose { lifecycle_owner.lifecycle.removeObserver(observer) }
    }

    val permission_launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        permitted = ContactSyncAccounts.has_permissions(context)
        if (result.isNotEmpty() && permitted) {
            apply(true)
        } else if (contacts_permission_blocked(context)) {
            show_settings_prompt = true
        } else {
            org.astermail.android.ui.common.app_toast.show(org.astermail.android.ui.common.TopToastState(message = context.getString(R.string.contact_sync_permission_denied).toString(), duration_ms = org.astermail.android.ui.common.toast_action_duration_ms))
        }
    }

    section_label(stringResource(R.string.contact_sync_section))
    AsterCard(modifier = Modifier.fillMaxWidth().bringIntoViewRequester(section_requester)) {
        behavior_toggle(
            title = stringResource(R.string.contact_sync_title),
            subtitle = stringResource(R.string.contact_sync_subtitle),
            checked = enabled == true && permitted,
            on_change = { on -> if (on) show_disclosure = true else show_off_confirm = true },
        )
        if (enabled == true && permitted) {
            settings_row_gap(modifier = Modifier)
            behavior_toggle(
                title = stringResource(R.string.contact_sync_all_details_title),
                subtitle = stringResource(R.string.contact_sync_all_details_subtitle),
                checked = field_scope == ContactFieldScope.ALL,
                on_change = { on ->
                    if (on) show_all_details_confirm = true else apply_scope(ContactFieldScope.NAMES_AND_EMAILS)
                },
            )
        }
    }

    if (show_all_details_confirm) {
        AsterAlertDialog(
            on_dismiss = { show_all_details_confirm = false },
            title = stringResource(R.string.contact_sync_all_details_confirm_title),
            message = stringResource(R.string.contact_sync_all_details_confirm_message),
            confirm_label = stringResource(R.string.contact_sync_all_details_confirm),
            cancel_label = stringResource(R.string.cancel),
            on_confirm = {
                show_all_details_confirm = false
                apply_scope(ContactFieldScope.ALL)
            },
        )
    }

    if (show_disclosure) {
        AsterAlertDialog(
            on_dismiss = { show_disclosure = false },
            title = stringResource(R.string.contact_sync_disclosure_title),
            message = stringResource(R.string.contact_sync_disclosure_message),
            confirm_label = stringResource(R.string.contact_sync_turn_on),
            cancel_label = stringResource(R.string.cancel),
            on_confirm = {
                show_disclosure = false
                if (ContactSyncAccounts.has_permissions(context)) {
                    permitted = true
                    apply(true)
                } else {
                    permission_launcher.launch(
                        arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS),
                    )
                }
            },
        )
    }

    if (show_off_confirm) {
        AsterAlertDialog(
            on_dismiss = { show_off_confirm = false },
            title = stringResource(R.string.contact_sync_off_title),
            message = stringResource(R.string.contact_sync_off_message),
            confirm_label = stringResource(R.string.contact_sync_turn_off),
            cancel_label = stringResource(R.string.cancel),
            confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
            on_confirm = {
                show_off_confirm = false
                apply(false)
            },
        )
    }

    if (show_settings_prompt) {
        AsterAlertDialog(
            on_dismiss = { show_settings_prompt = false },
            title = stringResource(R.string.contact_sync_settings_title),
            message = stringResource(R.string.contact_sync_settings_message),
            confirm_label = stringResource(R.string.contact_sync_open_settings),
            cancel_label = stringResource(R.string.cancel),
            on_confirm = {
                show_settings_prompt = false
                pending_enable = true
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + context.packageName),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }.onFailure { pending_enable = false }
            },
        )
    }
}

private fun contacts_permission_blocked(context: Context): Boolean {
    var current: Context? = context
    while (current is ContextWrapper && current !is Activity) current = current.baseContext
    val activity = current as? Activity ?: return false
    return listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS).any {
        androidx.core.content.ContextCompat.checkSelfPermission(activity, it) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !activity.shouldShowRequestPermissionRationale(it)
    }
}
