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

package org.astermail.android.ui.drawer

import org.astermail.android.api.preferences.SIDEBAR_SECTION_ALIASES
import org.astermail.android.api.preferences.SIDEBAR_SECTION_FOLDERS
import org.astermail.android.api.preferences.SIDEBAR_SECTION_IDS
import org.astermail.android.api.preferences.SIDEBAR_SECTION_LABELS
import org.astermail.android.api.preferences.SIDEBAR_SECTION_MAIL
import org.astermail.android.api.preferences.is_sidebar_item_hidden
import org.astermail.android.api.preferences.resolve_sidebar_section_order
import org.astermail.android.ui.common.aster_modal_sheet
import org.astermail.android.ui.common.copy_address_on_tap
import org.astermail.android.ui.common.copy_display_address_on_tap
import org.astermail.android.ui.common.vertical_scroll_with_indicator
import compose.icons.TablerIcons
import compose.icons.tablericons.*

import org.astermail.android.design.auto_mirrored
import org.astermail.android.design.components.AsterPlanTag
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.design.components.aster_menu
import org.astermail.android.BuildConfig
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.ui.common.account_row_avatar_size
import org.astermail.android.ui.common.plan_ring
import org.astermail.android.ui.common.remember_has_paid_plan
import org.astermail.android.ui.mail.SenderAvatar
import org.astermail.android.ui.mail.avatar_colors_for
import org.astermail.android.ui.mail.avatar_key_for
import org.astermail.android.ui.mail.avatar_initial_style
import org.astermail.android.ui.mail.initial_for
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.focusRequester
import org.astermail.android.R
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.island_surface_color
import org.astermail.android.design.AsterRadius
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.parse_hex_color_safe
import androidx.compose.animation.core.tween
import org.astermail.android.design.components.AsterDragHandle
import org.astermail.android.storage.StoredAccount
import org.astermail.android.ui.icons.alias_at_icon
import org.astermail.android.ui.icons.all_mail_icon
import org.astermail.android.ui.common.page_surface

data class drawer_folder_item(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val count: Int = 0,
    val depth: Int = 0,
    val trail: List<Boolean> = emptyList(),
    val has_next: Boolean = false,
    val has_children: Boolean = false,
    val label_id: String = "",
    val color: String? = null,
    val password_set: Boolean = false,
    val is_unlocked: Boolean = false,
    val muted: Boolean = false,
    val can_move_up: Boolean = false,
    val can_move_down: Boolean = false,
    val can_have_children: Boolean = false,
    val parent_token: String? = null,
    val blocked_parent_tokens: Set<String> = emptySet(),
)

data class folder_menu_actions(
    val on_rename: (drawer_folder_item, String) -> Unit = { _, _ -> },
    val on_recolor: (drawer_folder_item, String) -> Unit = { _, _ -> },
    val on_move_to: (drawer_folder_item, String?) -> Unit = { _, _ -> },
    val on_move_order: (drawer_folder_item, Int) -> Unit = { _, _ -> },
    val on_toggle_mute: (drawer_folder_item) -> Unit = {},
    val on_set_lock: (drawer_folder_item, String) -> Unit = { _, _ -> },
    val on_remove_lock: (
        drawer_folder_item,
        String,
        (ok: Boolean, wrong_password: Boolean) -> Unit,
    ) -> Unit = { _, _, _ -> },
    val on_lock_now: (drawer_folder_item) -> Unit = {},
    val on_lock_all: () -> Unit = {},
    val on_delete: (
        drawer_folder_item,
        String?,
        String?,
        Boolean,
        (org.astermail.android.folders.protected_delete_outcome) -> Unit,
    ) -> Unit = { _, _, _, _, _ -> },
)

private val dialog_focus_delay_ms = 120L

data class folder_parent_option(
    val token: String,
    val label: String,
    val depth: Int,
    val path_label: String,
    val color: String? = null,
)

fun tag_parent_options(
    index: org.astermail.android.labels.tag_tree_index,
): List<folder_parent_option> = index.nodes
    .filter { it.depth < org.astermail.android.labels.max_tag_depth }
    .filter { org.astermail.android.labels.tag_name_readable(it.tag) }
    .map { node ->
        folder_parent_option(
            token = node.tag.tag_token,
            label = node.tag.encrypted_name,
            depth = node.depth,
            path_label = index.path(node.tag.tag_token)
                .filter { org.astermail.android.labels.tag_name_readable(it) }
                .joinToString(" / ") { it.encrypted_name },
            color = node.tag.encrypted_color?.takeIf { it.startsWith("#") },
        )
    }

data class drawer_label_item(
    val id: String,
    val label: String,
    val color: Color,
    val icon: String? = null,
    val api_id: String = "",
    val kind: String = "tag",
    val color_hex: String? = null,
    val can_move_up: Boolean = false,
    val can_move_down: Boolean = false,
    val name_readable: Boolean = true,
    val depth: Int = 0,
    val trail: List<Boolean> = emptyList(),
    val has_next: Boolean = false,
    val parent_token: String? = null,
    val blocked_parent_tokens: Set<String> = emptySet(),
    val count: Int = 0,
)

data class label_menu_actions(
    val on_rename: (drawer_label_item, String) -> Unit = { _, _ -> },
    val on_recolor: (drawer_label_item, String) -> Unit = { _, _ -> },
    val on_set_icon: (drawer_label_item, String?) -> Unit = { _, _ -> },
    val on_move_order: (drawer_label_item, Int) -> Unit = { _, _ -> },
    val on_delete: (drawer_label_item) -> Unit = {},
    val on_move_to: (drawer_label_item, String?) -> Unit = { _, _ -> },
)

fun resolve_label_icon(key: String?): ImageVector =
    org.astermail.android.ui.common.label_icon_or_null(key) ?: TablerIcons.Tag

data class drawer_alias_item(
    val id: String,
    val address: String,
    val routing_token: String? = null,
)

private val default_folder_items = emptyList<drawer_folder_item>()

private val default_label_items = emptyList<drawer_label_item>()

private val default_alias_items = emptyList<drawer_alias_item>()

private val label_palette = listOf(
    Color(0xFF3B82F6),
    Color(0xFF22C55E),
    Color(0xFFF59E0B),
    Color(0xFFA855F7),
    Color(0xFFEC4899),
    Color(0xFF14B8A6),
    Color(0xFFF97316),
    Color(0xFF6366F1),
)

private const val default_label_color = "#3b82f6"

private val label_icon_presets: List<Pair<String, ImageVector>> =
    org.astermail.android.ui.common.label_icon_catalog

private fun parse_hex_color(hex: String): Color =
    parse_hex_color_safe(hex) ?: Color(0xFF3B82F6)

private const val sidebar_prefs_name = "aster_sidebar"
private const val key_more_collapsed = "more_collapsed"
private const val key_folders_collapsed = "folders_collapsed"
private const val key_labels_collapsed = "labels_collapsed"
private const val key_aliases_collapsed = "aliases_collapsed"
private const val key_categories_collapsed = "categories_collapsed"


private const val OFFER_ENTRY_ENTER_MS = 260
@Composable
fun DrawerContent(
    selected_id: String,
    on_select: (String) -> Unit,
    on_close: () -> Unit,
    on_navigate_folder: (String, String) -> Unit = { _, _ -> },
    on_navigate_label: (String, String) -> Unit = { _, _ -> },
    on_navigate_alias: (String, String, String?) -> Unit = { _, _, _ -> },
    inbox_unread: Int = 0,
    drafts_count: Int = 0,
    scheduled_count: Int = 0,
    snoozed_count: Int = 0,
    spam_count: Int = 0,
    trash_count: Int = 0,
    categories_enabled: Boolean = false,
    category_entries: List<org.astermail.android.mail.CategoryEntry> = emptyList(),
    category_unread: Map<String, Int> = emptyMap(),
    selected_category: String = "primary",
    on_select_category: (String) -> Unit = {},
    storage_used_fraction: Float = 0f,
    storage_label: String = "",
    user_email: String = "",
    display_email: String = "",
    api_folder_items: List<drawer_folder_item> = emptyList(),
    api_label_items: List<drawer_label_item> = emptyList(),
    api_alias_items: List<drawer_alias_item> = emptyList(),
    folders_settled: Boolean = true,
    labels_settled: Boolean = true,
    aliases_settled: Boolean = true,
    accounts: List<StoredAccount> = emptyList(),
    current_account_id: String? = null,
    can_add_account: Boolean = true,
    on_switch_account: (StoredAccount) -> Unit = {},
    on_add_account: () -> Unit = {},
    on_open_workspace_sheet: () -> Unit = {},
    on_create_label: (name: String, color: String, icon: String?, parent_token: String?) -> Unit = { _, _, _, _ -> },
    on_create_folder: (name: String, parent_token: String?) -> Unit = { _, _ -> },
    on_sort_folders: (() -> Unit)? = null,
    folder_parent_options: List<folder_parent_option> = emptyList(),
    folder_actions: folder_menu_actions = folder_menu_actions(),
    label_actions: label_menu_actions = label_menu_actions(),
    label_parent_options: List<folder_parent_option> = emptyList(),
    label_blocked_parent_tokens: (drawer_label_item) -> Set<String> = { it.blocked_parent_tokens },
    on_logout: () -> Unit = {},
    on_logout_all: () -> Unit = {},
    on_manage_account: () -> Unit = {},
    on_open_storage: () -> Unit = {},
    plan_code: String? = null,
    profile_storage_label: String = "",
    max_accounts: Int = 0,
    is_unlimited_accounts: Boolean = false,
    needs_sign_in: (StoredAccount) -> Boolean = { false },
    initial_more_collapsed: Boolean = false,
    initial_folders_collapsed: Boolean = false,
    initial_labels_collapsed: Boolean = false,
    initial_aliases_collapsed: Boolean = false,
    initial_categories_collapsed: Boolean = false,
    initial_folders_show_all: Boolean = false,
    initial_aliases_show_all: Boolean = false,
    preferences_loaded: Boolean = false,
    totp_enabled: Boolean = false,
    purge_locked_folder_default: Boolean = false,
    on_sidebar_toggle: (String, Boolean) -> Unit = { _, _ -> },
    sidebar_section_order: List<String> = SIDEBAR_SECTION_IDS,
    hidden_items: List<String> = emptyList(),
) {
    val colors = AsterMaterial.colors
    val folder_plan_vm: org.astermail.android.billing.PlanLimitsViewModel =
        androidx.hilt.navigation.compose.hiltViewModel()
    val folder_plan_state by folder_plan_vm.state.collectAsStateWithLifecycle()
    val folder_lock_locked = !folder_plan_state.is_loading &&
        folder_plan_vm.is_feature_locked("has_password_protected_folders")
    var show_workspace_sheet by remember { mutableStateOf(false) }
    val current_workspace = user_email

    val sidebar_prefs_context = LocalContext.current
    val sidebar_prefs = remember { sidebar_prefs_context.getSharedPreferences(sidebar_prefs_name, Context.MODE_PRIVATE) }

    var more_expanded by rememberSaveable {
        mutableStateOf(!sidebar_prefs.getBoolean(key_more_collapsed, false))
    }
    var folders_expanded by rememberSaveable {
        mutableStateOf(!sidebar_prefs.getBoolean(key_folders_collapsed, false))
    }
    var labels_expanded by rememberSaveable {
        mutableStateOf(!sidebar_prefs.getBoolean(key_labels_collapsed, false))
    }
    var aliases_expanded by rememberSaveable {
        mutableStateOf(!sidebar_prefs.getBoolean(key_aliases_collapsed, false))
    }
    var categories_expanded by rememberSaveable {
        mutableStateOf(!sidebar_prefs.getBoolean(key_categories_collapsed, false))
    }
    var stored_aliases_show_all by remember(current_account_id) {
        mutableStateOf(sidebar_show_all_store.load(sidebar_prefs_context, sidebar_show_all_section.aliases, current_account_id))
    }
    var stored_folders_show_all by remember(current_account_id) {
        mutableStateOf(sidebar_show_all_store.load(sidebar_prefs_context, sidebar_show_all_section.folders, current_account_id))
    }
    val aliases_show_all = stored_aliases_show_all ?: initial_aliases_show_all
    val aliases_collapsed_count = 5
    val folders_show_all = stored_folders_show_all ?: initial_folders_show_all
    val set_show_all: (sidebar_show_all_section, Boolean) -> Unit = { section, show_all ->
        when (section) {
            sidebar_show_all_section.folders -> stored_folders_show_all = show_all
            sidebar_show_all_section.aliases -> stored_aliases_show_all = show_all
        }
        sidebar_show_all_store.save(sidebar_prefs_context, section, current_account_id, show_all)
        on_sidebar_toggle(section.sync_key, show_all)
    }
    var expanded_folder_tokens by remember(current_account_id) {
        mutableStateOf(folder_expansion_store.load(sidebar_prefs_context, current_account_id))
    }
    val update_expanded_folders: (Set<String>) -> Unit = { next ->
        expanded_folder_tokens = next
        folder_expansion_store.save(sidebar_prefs_context, current_account_id, next)
    }
    var prefs_synced by rememberSaveable { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(preferences_loaded) {
        if (preferences_loaded && !prefs_synced) {
            if (!sidebar_prefs.contains(key_more_collapsed)) more_expanded = !initial_more_collapsed
            if (!sidebar_prefs.contains(key_folders_collapsed)) folders_expanded = !initial_folders_collapsed
            if (!sidebar_prefs.contains(key_labels_collapsed)) labels_expanded = !initial_labels_collapsed
            if (!sidebar_prefs.contains(key_aliases_collapsed)) aliases_expanded = !initial_aliases_collapsed
            if (!sidebar_prefs.contains(key_categories_collapsed)) {
                categories_expanded = !initial_categories_collapsed
            }
            sidebar_prefs.edit()
                .putBoolean(key_more_collapsed, !more_expanded)
                .putBoolean(key_folders_collapsed, !folders_expanded)
                .putBoolean(key_labels_collapsed, !labels_expanded)
                .putBoolean(key_aliases_collapsed, !aliases_expanded)
                .putBoolean(key_categories_collapsed, !categories_expanded)
                .apply()
            prefs_synced = true
        }
    }

    var show_create_folder by remember { mutableStateOf(false) }
    var show_create_label by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    var pending_subfolder by remember { mutableStateOf<drawer_folder_item?>(null) }
    var pending_rename by remember { mutableStateOf<drawer_folder_item?>(null) }
    var pending_recolor by remember { mutableStateOf<drawer_folder_item?>(null) }
    var pending_move by remember { mutableStateOf<drawer_folder_item?>(null) }
    var pending_set_lock by remember { mutableStateOf<drawer_folder_item?>(null) }
    var pending_remove_lock by remember { mutableStateOf<drawer_folder_item?>(null) }
    var pending_delete by remember { mutableStateOf<drawer_folder_item?>(null) }
    var pending_label_rename by remember { mutableStateOf<drawer_label_item?>(null) }
    var pending_label_recolor by remember { mutableStateOf<drawer_label_item?>(null) }
    var pending_label_icon by remember { mutableStateOf<drawer_label_item?>(null) }
    var pending_label_delete by remember { mutableStateOf<drawer_label_item?>(null) }
    var pending_label_move by remember { mutableStateOf<drawer_label_item?>(null) }

    val folder_items = api_folder_items.ifEmpty { default_folder_items }
    val label_items = api_label_items.ifEmpty { default_label_items }
    val alias_items = api_alias_items.ifEmpty { default_alias_items }
    val visible_sections = remember(sidebar_section_order, hidden_items) {
        resolve_sidebar_section_order(sidebar_section_order)
            .filter { !is_sidebar_item_hidden(hidden_items, it) }
    }

    val label_inbox = stringResource(R.string.folder_inbox)
    val label_sent = stringResource(R.string.folder_sent)
    val label_scheduled = stringResource(R.string.folder_scheduled)
    val label_snoozed = stringResource(R.string.folder_snoozed)
    val label_drafts = stringResource(R.string.folder_drafts)
    val label_starred = stringResource(R.string.folder_starred)
    val label_all_mail = stringResource(R.string.folder_all_mail)
    val label_archive = stringResource(R.string.folder_archive)
    val label_spam = stringResource(R.string.folder_spam)
    val label_trash = stringResource(R.string.folder_trash)
    val label_contacts = stringResource(R.string.folder_contacts)
    val label_subscriptions = stringResource(R.string.folder_subscriptions)

    val core_items = remember(categories_enabled, inbox_unread, drafts_count, spam_count, trash_count, label_inbox, label_sent, label_drafts, label_starred, label_archive, label_spam, label_trash, label_all_mail) {
        listOfNotNull(
            drawer_folder_item("inbox", label_inbox, TablerIcons.Inbox, inbox_unread),
            drawer_folder_item("sent", label_sent, TablerIcons.Send.auto_mirrored()),
            drawer_folder_item("drafts", label_drafts, TablerIcons.FileText, drafts_count),
            drawer_folder_item("starred", label_starred, TablerIcons.Star),
            drawer_folder_item("archive", label_archive, TablerIcons.Archive),
            drawer_folder_item("spam", label_spam, TablerIcons.AlertTriangle, spam_count),
            drawer_folder_item("trash", label_trash, TablerIcons.Trash, trash_count),
            drawer_folder_item("all", label_all_mail, all_mail_icon),
        )
    }

    val more_secondary = remember(scheduled_count, snoozed_count, label_scheduled, label_snoozed, label_subscriptions) {
        listOf(
            drawer_folder_item("scheduled", label_scheduled, TablerIcons.Clock, scheduled_count),
            drawer_folder_item("snoozed", label_snoozed, TablerIcons.BellMinus, snoozed_count),
            drawer_folder_item("subscriptions", label_subscriptions, TablerIcons.News),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth()
            .page_surface(colors)
            .navigationBarsPadding(),
    ) {
        val current_account = accounts.firstOrNull { it.id == current_account_id }
        workspace_header(
            current_address = display_email.ifBlank { current_workspace },
            account_email = current_account?.email ?: user_email,
            account_name = current_account?.display_name.orEmpty(),
            profile_picture = current_account?.profile_picture,
            profile_color = current_account?.profile_color,
            on_click = {
                on_open_workspace_sheet()
                show_workspace_sheet = true
            },
        )

        val offer_vm = org.astermail.android.ui.upgrade.special_offer_view_model()
        val offer_state by offer_vm.state.collectAsStateWithLifecycle()
        special_offer_drawer_entry(
            visible = org.astermail.android.ui.upgrade.special_offer_entry_visible(offer_state),
            percent_off = offer_state.effective_percent_off,
            on_click = {
                on_close()
                offer_vm.reopen()
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .vertical_scroll_with_indicator(),
        ) {
            Spacer(Modifier.height(AsterSpacing.sm))

            visible_sections.forEachIndexed { section_index, section_id ->
                androidx.compose.runtime.key(section_id) {
                    when (section_id) {
                        SIDEBAR_SECTION_MAIL -> {
                            if (section_index > 0) Spacer(Modifier.height(14.dp))
                            val category_children = if (categories_enabled) {
                                category_entries.filter { it.id != "primary" }
                            } else {
                                emptyList()
                            }

                            core_items.filter { !is_sidebar_item_hidden(hidden_items, it.id) }.forEach { item ->
                                if (item.id == "inbox" && categories_enabled) {
                                    drawer_row(
                                        icon = item.icon,
                                        label = item.label,
                                        count = item.count,
                                        is_unread_count = true,
                                        selected = selected_id == "inbox" && selected_category == "primary",
                                        on_click = {
                                            on_select_category("primary")
                                            on_close()
                                        },
                                        show_expand_slot = category_children.isNotEmpty(),
                                        can_expand = category_children.isNotEmpty(),
                                        expanded = categories_expanded,
                                        on_toggle_expand = {
                                            categories_expanded = !categories_expanded
                                            sidebar_prefs.edit()
                                                .putBoolean(key_categories_collapsed, !categories_expanded)
                                                .apply()
                                            on_sidebar_toggle("sidebar_categories_collapsed", !categories_expanded)
                                        },
                                    )
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = categories_expanded && category_children.isNotEmpty(),
                                        enter = section_expand_enter(),
                                        exit = section_expand_exit(),
                                    ) {
                                        androidx.compose.foundation.layout.Column {
                                            category_children.forEachIndexed { index, entry ->
                                                drawer_row(
                                                    icon = org.astermail.android.ui.common.category_icon_for(entry.icon),
                                                    label = entry.label,
                                                    count = category_unread[entry.id] ?: 0,
                                                    is_unread_count = true,
                                                    selected = selected_id == "inbox" && entry.id == selected_category,
                                                    on_click = {
                                                        on_select_category(entry.id)
                                                        on_close()
                                                    },
                                                    depth = 1,
                                                    has_next = index < category_children.lastIndex,
                                                    show_expand_slot = true,
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    drawer_row(
                                        icon = item.icon,
                                        label = item.label,
                                        count = item.count,
                                        is_unread_count = item.id == "inbox",
                                        selected = item.id == selected_id,
                                        on_click = {
                                            on_select(item.id)
                                            on_close()
                                        },
                                    )
                                }
                            }

                            if (!is_sidebar_item_hidden(hidden_items, "contacts")) {
                                drawer_row(
                                    icon = TablerIcons.Users,
                                    label = label_contacts,
                                    count = 0,
                                    is_unread_count = false,
                                    selected = selected_id == "contacts",
                                    on_click = {
                                        on_select("contacts")
                                        on_close()
                                    },
                                )
                            }

                            collapsible_section_header(
                                text = stringResource(R.string.drawer_more),
                                expanded = more_expanded,
                                on_toggle = {
                                    more_expanded = !more_expanded
                                    sidebar_prefs.edit().putBoolean(key_more_collapsed, !more_expanded).apply()
                                    on_sidebar_toggle("sidebar_more_collapsed", !more_expanded)
                                },
                            )
                            androidx.compose.animation.AnimatedVisibility(
                                visible = more_expanded,
                                enter = section_expand_enter(),
                                exit = section_expand_exit(),
                            ) {
                                androidx.compose.foundation.layout.Column {
                                    more_secondary.filter { !is_sidebar_item_hidden(hidden_items, it.id) }.forEach { item ->
                                        drawer_row(
                                            icon = item.icon,
                                            label = item.label,
                                            count = item.count,
                                            is_unread_count = false,
                                            selected = item.id == selected_id,
                                            on_click = {
                                                on_select(item.id)
                                                on_close()
                                            },
                                        )
                                    }
                                    drawer_row(
                                        icon = TablerIcons.MailOpened,
                                        label = stringResource(R.string.refer_a_friend),
                                        count = 0,
                                        is_unread_count = false,
                                        selected = false,
                                        on_click = {
                                            on_select("referral")
                                            on_close()
                                        },
                                    )
                                }
                            }
                        }
                        SIDEBAR_SECTION_FOLDERS -> {
                            collapsible_section_header(
                                text = stringResource(R.string.drawer_folders),
                                expanded = folders_expanded,
                                on_toggle = {
                                    folders_expanded = !folders_expanded
                                    sidebar_prefs.edit().putBoolean(key_folders_collapsed, !folders_expanded).apply()
                                    on_sidebar_toggle("sidebar_folders_collapsed", !folders_expanded)
                                },
                                show_add = true,
                                on_add = { show_create_folder = true },
                                add_test_tag = "create_folder",
                                add_description = stringResource(R.string.create_folder),
                                on_sort = on_sort_folders,
                                on_lock_all = if (folder_items.any { it.is_unlocked }) {
                                    { folder_actions.on_lock_all() }
                                } else {
                                    null
                                },
                            )
                            androidx.compose.animation.AnimatedVisibility(
                                visible = folders_expanded,
                                enter = section_expand_enter(),
                                exit = section_expand_exit(),
                            ) {
                                androidx.compose.foundation.layout.Column {
                                    if (folder_items.isEmpty()) {
                                        if (folders_settled) empty_section_hint(stringResource(R.string.no_folders_yet))
                                    } else {
                                        val root_count = root_folder_count(folder_items)
                                        val has_more_roots = root_count > folders_collapsed_root_count
                                        val visible_folders = visible_folder_items(
                                            items = folder_items,
                                            expanded_tokens = expanded_folder_tokens,
                                            max_root_count = if (folders_show_all) null else folders_collapsed_root_count,
                                        )
                                        val any_expandable = folder_items.any { it.has_children }
                                        visible_folders.forEach { item ->
                                            Box {
                                                var menu_open by remember(item.id) { mutableStateOf(false) }
                                                drawer_row(
                                                    icon = item.icon,
                                                    label = item.label,
                                                    count = item.count,
                                                    is_unread_count = true,
                                                    muted = item.muted,
                                                    selected = item.id == selected_id,
                                                    on_click = {
                                                        on_navigate_folder(item.id, item.label)
                                                        on_close()
                                                    },
                                                    depth = item.depth,
                                                    trail = item.trail,
                                                    has_next = item.has_next,
                                                    show_expand_slot = any_expandable,
                                                    can_expand = item.has_children,
                                                    expanded = item.id in expanded_folder_tokens,
                                                    on_toggle_expand = {
                                                        val next = expanded_folder_tokens.toMutableSet()
                                                        if (!next.add(item.id)) next.remove(item.id)
                                                        update_expanded_folders(next)
                                                    },
                                                    on_long_click = if (item.label_id.isBlank()) null else {
                                                        {
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            menu_open = true
                                                        }
                                                    },
                                                    icon_tint = item.color?.let { parse_hex_color_safe(it) },
                                                )
                                                folder_actions_menu(
                                                    item = item,
                                                    expanded = menu_open,
                                                    on_dismiss = { menu_open = false },
                                                    on_create_subfolder = { pending_subfolder = item },
                                                    on_expand_all = {
                                                        update_expanded_folders(
                                                            expanded_folder_tokens + expandable_subtree_tokens(folder_items, item.id),
                                                        )
                                                    },
                                                    on_collapse_all = {
                                                        update_expanded_folders(
                                                            expanded_folder_tokens - expandable_subtree_tokens(folder_items, item.id),
                                                        )
                                                    },
                                                    on_rename = { pending_rename = item },
                                                    on_recolor = { pending_recolor = item },
                                                    on_move_to = { pending_move = item },
                                                    on_lock = {
                                                        when {
                                                            item.password_set -> pending_remove_lock = item
                                                            folder_lock_locked -> on_select("plan")
                                                            else -> pending_set_lock = item
                                                        }
                                                    },
                                                    on_toggle_mute = { folder_actions.on_toggle_mute(item) },
                                                    on_move_up = { folder_actions.on_move_order(item, -1) },
                                                    on_move_down = { folder_actions.on_move_order(item, 1) },
                                                    on_sort_a_to_z = on_sort_folders,
                                                    on_lock_now = if (item.password_set && item.is_unlocked) {
                                                        { folder_actions.on_lock_now(item) }
                                                    } else {
                                                        null
                                                    },
                                                    on_unlock = if (item.password_set && !item.is_unlocked) {
                                                        {
                                                            on_navigate_folder(item.id, item.label)
                                                            on_close()
                                                        }
                                                    } else {
                                                        null
                                                    },
                                                    on_delete = { pending_delete = item },
                                                )
                                            }
                                        }
                                        if (has_more_roots) {
                                            val remaining = root_count - folders_collapsed_root_count
                                            show_more_row(
                                                text = if (folders_show_all) {
                                                    stringResource(R.string.show_less)
                                                } else {
                                                    pluralStringResource(R.plurals.show_n_more_folders, remaining, remaining)
                                                },
                                                expanded = folders_show_all,
                                                on_click = { set_show_all(sidebar_show_all_section.folders, !folders_show_all) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        SIDEBAR_SECTION_LABELS -> {
                            collapsible_section_header(
                                text = stringResource(R.string.drawer_labels),
                                expanded = labels_expanded,
                                on_toggle = {
                                    labels_expanded = !labels_expanded
                                    sidebar_prefs.edit().putBoolean(key_labels_collapsed, !labels_expanded).apply()
                                    on_sidebar_toggle("sidebar_labels_collapsed", !labels_expanded)
                                },
                                show_add = true,
                                on_add = { show_create_label = true },
                                add_test_tag = "create_label",
                                add_description = stringResource(R.string.create_label),
                            )
                            androidx.compose.animation.AnimatedVisibility(
                                visible = labels_expanded,
                                enter = section_expand_enter(),
                                exit = section_expand_exit(),
                            ) {
                                androidx.compose.foundation.layout.Column {
                                    if (label_items.isEmpty()) {
                                        if (labels_settled) empty_section_hint(stringResource(R.string.no_labels_yet))
                                    } else {
                                        label_items.forEach { item ->
                                            Box {
                                                var menu_open by remember(item.id) { mutableStateOf(false) }
                                                drawer_label_row(
                                                    color = item.color,
                                                    label = item.label,
                                                    icon = resolve_label_icon(item.icon),
                                                    selected = item.id == selected_id,
                                                    on_click = {
                                                        on_select(item.id)
                                                        on_navigate_label(item.id, item.label)
                                                        on_close()
                                                    },
                                                    on_long_click = if (item.api_id.isBlank()) null else {
                                                        {
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            menu_open = true
                                                        }
                                                    },
                                                    depth = item.depth,
                                                    trail = item.trail,
                                                    has_next = item.has_next,
                                                    count = item.count,
                                                )
                                                label_actions_menu(
                                                    item = item,
                                                    expanded = menu_open,
                                                    on_dismiss = { menu_open = false },
                                                    on_rename = if (item.kind == "tag" && !item.name_readable) {
                                                        null
                                                    } else {
                                                        { pending_label_rename = item }
                                                    },
                                                    on_recolor = { pending_label_recolor = item },
                                                    on_change_icon = { pending_label_icon = item },
                                                    on_move_up = { label_actions.on_move_order(item, -1) },
                                                    on_move_down = { label_actions.on_move_order(item, 1) },
                                                    on_delete = { pending_label_delete = item },
                                                    on_move_to = if (item.kind == "tag") {
                                                        { pending_label_move = item }
                                                    } else {
                                                        null
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        SIDEBAR_SECTION_ALIASES -> {
                            collapsible_section_header(
                                text = stringResource(R.string.drawer_aliases),
                                expanded = aliases_expanded,
                                on_toggle = {
                                    aliases_expanded = !aliases_expanded
                                    sidebar_prefs.edit().putBoolean(key_aliases_collapsed, !aliases_expanded).apply()
                                    on_sidebar_toggle("sidebar_aliases_collapsed", !aliases_expanded)
                                },
                                show_add = true,
                                on_add = {
                                    on_select("aliases_create")
                                    on_close()
                                },
                                add_description = stringResource(R.string.create_alias),
                            )
                            androidx.compose.animation.AnimatedVisibility(
                                visible = aliases_expanded,
                                enter = section_expand_enter(),
                                exit = section_expand_exit(),
                            ) {
                                androidx.compose.foundation.layout.Column {
                                    if (alias_items.isEmpty()) {
                                        if (aliases_settled) empty_section_hint(stringResource(R.string.no_aliases_yet))
                                    } else {
                                        val collapsed_aliases = alias_items.take(aliases_collapsed_count)
                                        val extra_aliases = if (alias_items.size > aliases_collapsed_count) {
                                            alias_items.drop(aliases_collapsed_count)
                                        } else emptyList()
                                        collapsed_aliases.forEach { item ->
                                            drawer_alias_row(
                                                address = item.address,
                                                selected = item.id == selected_id,
                                                on_click = {
                                                    on_navigate_alias(item.id, item.address, item.routing_token)
                                                    on_close()
                                                },
                                            )
                                        }
                                        androidx.compose.animation.AnimatedVisibility(
                                            visible = aliases_show_all,
                                            enter = section_expand_enter(),
                                            exit = section_expand_exit(),
                                        ) {
                                            androidx.compose.foundation.layout.Column {
                                                extra_aliases.forEach { item ->
                                                    drawer_alias_row(
                                                        address = item.address,
                                                        selected = item.id == selected_id,
                                                        on_click = {
                                                            on_navigate_alias(item.id, item.address, item.routing_token)
                                                            on_close()
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                        if (alias_items.size > aliases_collapsed_count) {
                                            val remaining = alias_items.size - aliases_collapsed_count
                                            show_more_row(
                                                text = if (aliases_show_all) {
                                                    stringResource(R.string.show_less)
                                                } else {
                                                    pluralStringResource(R.plurals.show_n_more_aliases, remaining, remaining)
                                                },
                                                expanded = aliases_show_all,
                                                on_click = { set_show_all(sidebar_show_all_section.aliases, !aliases_show_all) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(AsterSpacing.lg))
            drawer_row(
                icon = TablerIcons.Settings,
                label = stringResource(R.string.settings),
                count = 0,
                is_unread_count = false,
                selected = false,
                on_click = {
                    on_select("settings")
                    on_close()
                },
                test_tag = "settings",
            )
            if (storage_label.isNotBlank()) {
                drawer_footer(
                    used_fraction = storage_used_fraction,
                    storage_label = storage_label,
                    on_feedback = {
                        on_select("feedback")
                        on_close()
                    },
                )
            }
            Spacer(Modifier.height(AsterSpacing.lg))
        }
    }

    val resubscribe_vm: org.astermail.android.billing.ResubscribeViewModel =
        androidx.hilt.navigation.compose.hiltViewModel()
    val resubscribe_kind by resubscribe_vm.kind.collectAsStateWithLifecycle()
    val resubscribe_context = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(current_account_id, show_workspace_sheet) {
        resubscribe_vm.load(current_account_id)
    }
    val latest_open_workspace_sheet by androidx.compose.runtime.rememberUpdatedState(on_open_workspace_sheet)
    androidx.compose.runtime.LaunchedEffect(current_account_id) {
        latest_open_workspace_sheet()
    }
    val preloaded_paid_ids = remember_cached_paid_account_ids(
        accounts.map { it.id }.filter { it != current_account_id },
    )

    if (show_workspace_sheet) {
        val sheet_account = accounts.firstOrNull { it.id == current_account_id }
        workspace_switcher_sheet(
            all_accounts = accounts,
            current_account_id = current_account_id,
            current_email = current_workspace.ifBlank { sheet_account?.email.orEmpty() },
            current_display_email = display_email.ifBlank {
                current_workspace.ifBlank { sheet_account?.email.orEmpty() }
            },
            current_name = sheet_account?.display_name.orEmpty(),
            current_picture = sheet_account?.profile_picture,
            current_color = sheet_account?.profile_color,
            plan_code = plan_code,
            storage_used_fraction = storage_used_fraction,
            storage_used_label = profile_storage_label,
            max_accounts = max_accounts,
            is_unlimited_accounts = is_unlimited_accounts,
            can_add = can_add_account,
            can_resubscribe = resubscribe_kind != null,
            needs_sign_in = needs_sign_in,
            on_dismiss = { show_workspace_sheet = false },
            on_resubscribe = {
                show_workspace_sheet = false
                resubscribe_vm.resubscribe { message ->
                    org.astermail.android.ui.common.app_toast.show(message.toString())
                }
            },
            on_switch = { account ->
                show_workspace_sheet = false
                on_switch_account(account)
            },
            on_add = {
                show_workspace_sheet = false
                on_add_account()
            },
            on_manage_account = {
                show_workspace_sheet = false
                on_manage_account()
            },
            on_open_storage = {
                show_workspace_sheet = false
                on_open_storage()
            },
            on_logout = {
                show_workspace_sheet = false
                on_logout()
            },
            on_logout_all = {
                show_workspace_sheet = false
                on_logout_all()
            },
            preloaded_paid_ids = preloaded_paid_ids,
        )
    }

    if (show_create_folder) {
        create_folder_dialog(
            title = stringResource(R.string.create_folder),
            placeholder = stringResource(R.string.folder_name),
            parent_options = folder_parent_options,
            on_dismiss = { show_create_folder = false },
            on_create = { name, parent_token ->
                on_create_folder(name, parent_token)
                show_create_folder = false
            },
        )
    }

    if (show_create_label) {
        create_label_dialog(
            existing_names = api_label_items.filter { it.name_readable }.map { it.label },
            on_dismiss = { show_create_label = false },
            on_create = { name, color, icon, parent_token ->
                on_create_label(name, color, icon, parent_token)
                show_create_label = false
            },
            parent_options = label_parent_options,
        )
    }

    pending_subfolder?.let { target ->
        create_folder_dialog(
            title = stringResource(R.string.create_subfolder),
            placeholder = stringResource(R.string.folder_name),
            parent_options = folder_parent_options,
            initial_parent_token = target.id,
            on_dismiss = { pending_subfolder = null },
            on_create = { name, parent_token ->
                on_create_folder(name, parent_token ?: target.id)
                pending_subfolder = null
            },
        )
    }

    pending_rename?.let { target ->
        folder_rename_dialog(
            initial_name = target.label,
            on_dismiss = { pending_rename = null },
            on_confirm = { name ->
                folder_actions.on_rename(target, name)
                pending_rename = null
            },
        )
    }

    pending_recolor?.let { target ->
        folder_color_dialog(
            initial_color = target.color,
            on_dismiss = { pending_recolor = null },
            on_confirm = { color ->
                folder_actions.on_recolor(target, color)
                pending_recolor = null
            },
        )
    }

    pending_move?.let { target ->
        folder_move_dialog(
            target = target,
            parent_options = folder_parent_options,
            on_dismiss = { pending_move = null },
            on_confirm = { parent_token ->
                folder_actions.on_move_to(target, parent_token)
                pending_move = null
            },
        )
    }

    pending_set_lock?.let { target ->
        folder_password_dialog(
            title = stringResource(R.string.lock_folder),
            message = stringResource(R.string.lock_folder_message, target.label) +
                " " + stringResource(R.string.lock_folder_no_recovery),
            confirm_label = stringResource(R.string.save),
            needs_confirm = true,
            on_dismiss = { pending_set_lock = null },
            on_confirm = { password ->
                folder_actions.on_set_lock(target, password)
                pending_set_lock = null
            },
        )
    }

    pending_remove_lock?.let { target ->
        remove_folder_lock_dialog(
            folder_name = target.label,
            on_dismiss = { pending_remove_lock = null },
            on_remove = { password, on_result ->
                folder_actions.on_remove_lock(target, password, on_result)
            },
        )
    }

    pending_delete?.let { target ->
        if (target.password_set) {
            protected_folder_delete_dialog(
                folder_name = target.label,
                totp_enabled = totp_enabled,
                purge_default = purge_locked_folder_default,
                on_dismiss = { pending_delete = null },
                on_confirm = { password, totp_code, purge, on_outcome ->
                    folder_actions.on_delete(target, password, totp_code, purge, on_outcome)
                },
            )
        } else {
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { pending_delete = null },
                title = stringResource(R.string.delete_folder_confirm_title),
                message = if (target.has_children) {
                    stringResource(R.string.delete_folder_confirm_message, target.label) +
                        " " + stringResource(R.string.delete_folder_confirm_subfolders)
                } else {
                    stringResource(R.string.delete_folder_confirm_message, target.label)
                },
                footer = {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.cancel),
                        onClick = { pending_delete = null },
                    )
                    org.astermail.android.design.components.AsterDialogDestructiveButton(
                        label = stringResource(R.string.delete),
                        onClick = {
                            folder_actions.on_delete(target, null, null, false) {}
                            pending_delete = null
                        },
                    )
                },
            )
        }
    }

    pending_label_rename?.let { target ->
        folder_rename_dialog(
            initial_name = if (target.name_readable) target.label else "",
            title = stringResource(R.string.rename_label),
            placeholder = stringResource(R.string.label_name),
            on_dismiss = { pending_label_rename = null },
            on_confirm = { name ->
                label_actions.on_rename(target, name)
                pending_label_rename = null
            },
        )
    }

    pending_label_move?.let { target ->
        val blocked_parent_tokens = remember(target.id, label_parent_options) {
            label_blocked_parent_tokens(target)
        }
        label_move_dialog(
            target = target,
            parent_options = label_parent_options,
            blocked_parent_tokens = blocked_parent_tokens,
            on_dismiss = { pending_label_move = null },
            on_confirm = { parent_token ->
                label_actions.on_move_to(target, parent_token)
                pending_label_move = null
            },
        )
    }

    pending_label_recolor?.let { target ->
        folder_color_dialog(
            initial_color = target.color_hex,
            title = stringResource(R.string.change_label_color),
            on_dismiss = { pending_label_recolor = null },
            on_confirm = { color ->
                label_actions.on_recolor(target, color)
                pending_label_recolor = null
            },
        )
    }

    pending_label_icon?.let { target ->
        label_icon_dialog(
            initial_icon = target.icon,
            accent_color = target.color,
            on_dismiss = { pending_label_icon = null },
            on_confirm = { icon ->
                label_actions.on_set_icon(target, icon)
                pending_label_icon = null
            },
        )
    }

    pending_label_delete?.let { target ->
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { pending_label_delete = null },
            title = stringResource(R.string.delete_label_confirm_title),
            message = stringResource(R.string.delete_label_confirm_message, target.label),
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { pending_label_delete = null },
                )
                org.astermail.android.design.components.AsterDialogDestructiveButton(
                    label = stringResource(R.string.delete),
                    onClick = {
                        label_actions.on_delete(target)
                        pending_label_delete = null
                    },
                )
            },
        )
    }
}

@Composable
private fun folder_actions_menu(
    item: drawer_folder_item,
    expanded: Boolean,
    on_dismiss: () -> Unit,
    on_create_subfolder: () -> Unit,
    on_expand_all: () -> Unit,
    on_collapse_all: () -> Unit,
    on_rename: () -> Unit,
    on_recolor: () -> Unit,
    on_move_to: () -> Unit,
    on_lock: () -> Unit,
    on_lock_now: (() -> Unit)?,
    on_unlock: (() -> Unit)?,
    on_toggle_mute: () -> Unit,
    on_move_up: () -> Unit,
    on_move_down: () -> Unit,
    on_sort_a_to_z: (() -> Unit)?,
    on_delete: () -> Unit,
) {
    aster_menu(
        expanded = expanded,
        on_dismiss = on_dismiss,
        modifier = Modifier.testTag("folder_actions_menu"),
    ) {
        if (item.can_have_children) {
            aster_menu_item(
                label = stringResource(R.string.create_subfolder),
                icon = TablerIcons.FolderPlus,
                test_tag = "folder_action_create_subfolder",
                on_click = {
                    on_dismiss()
                    on_create_subfolder()
                },
            )
        }
        if (item.has_children) {
            aster_menu_item(
                label = stringResource(R.string.expand_all_folders),
                icon = TablerIcons.ChevronsDown,
                test_tag = "folder_action_expand_all",
                on_click = {
                    on_dismiss()
                    on_expand_all()
                },
            )
            aster_menu_item(
                label = stringResource(R.string.collapse_all_folders),
                icon = TablerIcons.ChevronsUp,
                test_tag = "folder_action_collapse_all",
                on_click = {
                    on_dismiss()
                    on_collapse_all()
                },
            )
        }
        aster_menu_item(
            label = stringResource(
                if (item.password_set) R.string.remove_folder_lock else R.string.lock_folder
            ),
            icon = if (item.password_set) TablerIcons.LockOpen else TablerIcons.Lock,
            test_tag = "folder_action_lock",
            on_click = {
                on_dismiss()
                on_lock()
            },
        )
        if (on_lock_now != null) {
            aster_menu_item(
                label = stringResource(R.string.lock_folder_now),
                icon = TablerIcons.Lock,
                test_tag = "folder_action_lock_now",
                on_click = {
                    on_dismiss()
                    on_lock_now()
                },
            )
        }
        if (on_unlock != null) {
            aster_menu_item(
                label = stringResource(R.string.folder_unlock_action),
                icon = TablerIcons.LockOpen,
                test_tag = "folder_action_unlock",
                on_click = {
                    on_dismiss()
                    on_unlock()
                },
            )
        }
        aster_menu_item(
            label = stringResource(R.string.rename),
            icon = TablerIcons.Pencil,
            test_tag = "folder_action_rename",
            on_click = {
                on_dismiss()
                on_rename()
            },
        )
        aster_menu_item(
            label = stringResource(R.string.change_folder_color),
            icon = TablerIcons.Palette,
            test_tag = "folder_action_color",
            on_click = {
                on_dismiss()
                on_recolor()
            },
        )
        aster_menu_item(
            label = stringResource(
                if (item.muted) R.string.unmute_folder_notifications else R.string.mute_folder_notifications
            ),
            icon = if (item.muted) TablerIcons.Bell else TablerIcons.BellOff,
            test_tag = "folder_action_mute",
            on_click = {
                on_dismiss()
                on_toggle_mute()
            },
        )
        aster_menu_item(
            label = stringResource(R.string.move_folder_to),
            icon = TablerIcons.Folder,
            test_tag = "folder_action_move_to",
            on_click = {
                on_dismiss()
                on_move_to()
            },
        )
        aster_menu_item(
            label = stringResource(R.string.move_folder_up),
            icon = TablerIcons.ArrowUp,
            enabled = item.can_move_up,
            test_tag = "folder_action_move_up",
            on_click = {
                on_dismiss()
                on_move_up()
            },
        )
        aster_menu_item(
            label = stringResource(R.string.move_folder_down),
            icon = TablerIcons.ArrowDown,
            enabled = item.can_move_down,
            test_tag = "folder_action_move_down",
            on_click = {
                on_dismiss()
                on_move_down()
            },
        )
        if (on_sort_a_to_z != null) {
            aster_menu_item(
                label = stringResource(R.string.sort_a_to_z),
                icon = TablerIcons.SortAscending,
                test_tag = "folder_action_sort_a_z",
                on_click = {
                    on_dismiss()
                    on_sort_a_to_z()
                },
            )
        }
        aster_menu_item(
            label = stringResource(R.string.delete),
            icon = TablerIcons.Trash,
            destructive = true,
            test_tag = "folder_action_delete",
            on_click = {
                on_dismiss()
                on_delete()
            },
        )
    }
}

@Composable
private fun label_actions_menu(
    item: drawer_label_item,
    expanded: Boolean,
    on_dismiss: () -> Unit,
    on_rename: (() -> Unit)?,
    on_recolor: () -> Unit,
    on_change_icon: () -> Unit,
    on_move_up: () -> Unit,
    on_move_down: () -> Unit,
    on_delete: () -> Unit,
    on_move_to: (() -> Unit)? = null,
) {
    aster_menu(
        expanded = expanded,
        on_dismiss = on_dismiss,
        modifier = Modifier.testTag("label_actions_menu"),
    ) {
        if (on_rename != null) {
            aster_menu_item(
                label = stringResource(R.string.rename),
                icon = TablerIcons.Pencil,
                test_tag = "label_action_rename",
                on_click = {
                    on_dismiss()
                    on_rename()
                },
            )
        }
        aster_menu_item(
            label = stringResource(R.string.change_label_color),
            icon = TablerIcons.Palette,
            test_tag = "label_action_color",
            on_click = {
                on_dismiss()
                on_recolor()
            },
        )
        aster_menu_item(
            label = stringResource(R.string.change_label_icon),
            icon = TablerIcons.Wand,
            test_tag = "label_action_icon",
            on_click = {
                on_dismiss()
                on_change_icon()
            },
        )
        if (on_move_to != null) {
            aster_menu_item(
                label = stringResource(R.string.move_folder_to),
                icon = TablerIcons.Tag,
                test_tag = "label_action_move_to",
                on_click = {
                    on_dismiss()
                    on_move_to()
                },
            )
        }
        aster_menu_item(
            label = stringResource(R.string.move_folder_up),
            icon = TablerIcons.ArrowUp,
            enabled = item.can_move_up,
            test_tag = "label_action_move_up",
            on_click = {
                on_dismiss()
                on_move_up()
            },
        )
        aster_menu_item(
            label = stringResource(R.string.move_folder_down),
            icon = TablerIcons.ArrowDown,
            enabled = item.can_move_down,
            test_tag = "label_action_move_down",
            on_click = {
                on_dismiss()
                on_move_down()
            },
        )
        aster_menu_item(
            label = stringResource(R.string.delete),
            icon = TablerIcons.Trash,
            destructive = true,
            test_tag = "label_action_delete",
            on_click = {
                on_dismiss()
                on_delete()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun label_icon_dialog(
    initial_icon: String?,
    accent_color: Color,
    on_dismiss: () -> Unit,
    on_confirm: (String?) -> Unit,
) {
    val colors = AsterMaterial.colors
    var selected_icon by remember { mutableStateOf(initial_icon) }
    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.change_label_icon),
        confirm_label = stringResource(R.string.save),
        cancel_label = stringResource(R.string.cancel),
        on_confirm = { on_confirm(selected_icon) },
        extra_content = {
            org.astermail.android.ui.common.label_icon_grid(
                selected_icon = selected_icon,
                accent_color = accent_color,
                on_select = { selected_icon = it },
            )
        },
    )
}

@Composable
fun folder_rename_dialog(
    initial_name: String,
    on_dismiss: () -> Unit,
    on_confirm: (String) -> Unit,
    title: String = stringResource(R.string.rename_folder),
    placeholder: String = stringResource(R.string.folder_name),
) {
    var text_value by remember { mutableStateOf(initial_name) }
    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = title,
        confirm_label = stringResource(R.string.save),
        cancel_label = stringResource(R.string.cancel),
        confirm_enabled = text_value.isNotBlank(),
        on_confirm = { if (text_value.isNotBlank()) on_confirm(text_value.trim()) },
        extra_content = {
            org.astermail.android.design.components.AsterTextField(
                value = text_value,
                onValueChange = { text_value = it },
                placeholder = placeholder,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("folder_rename_input"),
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun folder_color_dialog(
    initial_color: String?,
    on_dismiss: () -> Unit,
    on_confirm: (String) -> Unit,
    title: String = stringResource(R.string.folder_color),
) {
    val colors = AsterMaterial.colors
    var selected_color by remember { mutableStateOf(initial_color ?: default_label_color) }
    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = title,
        confirm_label = stringResource(R.string.save),
        cancel_label = stringResource(R.string.cancel),
        on_confirm = { on_confirm(selected_color) },
        extra_content = {
            org.astermail.android.ui.common.color_swatch_row(
                value = selected_color,
                on_pick = { selected_color = it },
                test_tag_prefix = "folder_color_swatch",
                custom_test_tag = "folder_color_custom",
            )
        },
    )
}

@Composable
private fun folder_move_dialog(
    target: drawer_folder_item,
    parent_options: List<folder_parent_option>,
    on_dismiss: () -> Unit,
    on_confirm: (String?) -> Unit,
) {
    val colors = AsterMaterial.colors
    val none_label = stringResource(R.string.parent_folder_none)
    val options = remember(parent_options, target.id, target.blocked_parent_tokens) {
        parent_options.filter {
            it.token != target.id && it.token !in target.blocked_parent_tokens
        }
    }
    var selected_parent by remember(target.id, options) {
        mutableStateOf(options.firstOrNull { it.token == target.parent_token })
    }
    val initial_parent_token = remember(target.id, options) {
        options.firstOrNull { it.token == target.parent_token }?.token
    }
    var menu_open by remember { mutableStateOf(false) }

    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.move_folder_to),
        confirm_label = stringResource(R.string.save),
        cancel_label = stringResource(R.string.cancel),
        confirm_enabled = selected_parent?.token != initial_parent_token,
        on_confirm = { on_confirm(selected_parent?.token) },
        extra_content = {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(AsterRadius.item))
                        .background(island_surface_color(colors))
                        .clickable { menu_open = true }
                        .testTag("folder_move_selector")
                        .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = selected_parent?.label ?: none_label,
                        color = colors.text_primary,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = TablerIcons.ChevronDown,
                        contentDescription = null,
                        tint = colors.text_muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
                aster_menu(
                    expanded = menu_open,
                    on_dismiss = { menu_open = false },
                ) {
                    aster_menu_item(
                        label = none_label,
                        selected = selected_parent == null,
                        on_click = {
                            selected_parent = null
                            menu_open = false
                        },
                    )
                    options.forEach { option ->
                        aster_menu_item(
                            label = " ".repeat(option.depth) + option.label,
                            icon = TablerIcons.Folder,
                            icon_tint = option.color?.let { parse_hex_color_safe(it) },
                            selected = selected_parent == option,
                            on_click = {
                                selected_parent = option
                                menu_open = false
                            },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun label_move_dialog(
    target: drawer_label_item,
    parent_options: List<folder_parent_option>,
    blocked_parent_tokens: Set<String>,
    on_dismiss: () -> Unit,
    on_confirm: (String?) -> Unit,
) {
    val colors = AsterMaterial.colors
    val none_label = stringResource(R.string.parent_label_none)
    val unreadable_label = stringResource(R.string.label_decrypt_failed)
    val options = remember(parent_options, target.id, blocked_parent_tokens) {
        parent_options.filter { it.token !in blocked_parent_tokens }
    }
    var selected_parent by remember(target.id, options) {
        mutableStateOf(options.firstOrNull { it.token == target.parent_token })
    }
    var keeps_unlisted_parent by remember(target.id, options) {
        mutableStateOf(target.parent_token != null && options.none { it.token == target.parent_token })
    }
    val selected_token = if (keeps_unlisted_parent) target.parent_token else selected_parent?.token
    var menu_open by remember { mutableStateOf(false) }

    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.move_folder_to),
        confirm_label = stringResource(R.string.save),
        cancel_label = stringResource(R.string.cancel),
        confirm_enabled = selected_token != target.parent_token,
        on_confirm = { on_confirm(selected_token) },
        extra_content = {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(AsterRadius.item))
                        .background(island_surface_color(colors))
                        .clickable { menu_open = true }
                        .testTag("label_move_selector")
                        .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (keeps_unlisted_parent) unreadable_label else selected_parent?.label ?: none_label,
                        color = colors.text_primary,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = TablerIcons.ChevronDown,
                        contentDescription = null,
                        tint = colors.text_muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
                aster_menu(
                    expanded = menu_open,
                    on_dismiss = { menu_open = false },
                ) {
                    aster_menu_item(
                        label = none_label,
                        selected = !keeps_unlisted_parent && selected_parent == null,
                        on_click = {
                            selected_parent = null
                            keeps_unlisted_parent = false
                            menu_open = false
                        },
                    )
                    options.forEach { option ->
                        aster_menu_item(
                            label = " ".repeat(option.depth) + option.label,
                            icon = TablerIcons.Tag,
                            icon_tint = option.color?.let { parse_hex_color_safe(it) },
                            selected = !keeps_unlisted_parent && selected_parent == option,
                            on_click = {
                                selected_parent = option
                                keeps_unlisted_parent = false
                                menu_open = false
                            },
                        )
                    }
                }
            }
        },
    )
}

@Composable
internal fun remove_folder_lock_dialog(
    folder_name: String,
    on_dismiss: () -> Unit,
    on_remove: (String, (ok: Boolean, wrong_password: Boolean) -> Unit) -> Unit,
) {
    var busy by remember { mutableStateOf(false) }
    var is_wrong by remember { mutableStateOf(false) }
    folder_password_dialog(
        title = stringResource(R.string.remove_folder_lock),
        message = stringResource(R.string.remove_folder_lock_message, folder_name),
        confirm_label = stringResource(R.string.remove_folder_lock),
        on_dismiss = on_dismiss,
        on_confirm = { password ->
            busy = true
            is_wrong = false
            on_remove(password) { _, wrong_password ->
                busy = false
                if (wrong_password) is_wrong = true else on_dismiss()
            }
        },
        busy = busy,
        error_text = if (is_wrong) stringResource(R.string.folder_unlock_failed) else null,
        on_edit = { is_wrong = false },
        dismiss_on_confirm = false,
    )
}

@Composable
internal fun folder_password_dialog(
    title: String,
    message: String,
    confirm_label: String,
    on_dismiss: () -> Unit,
    on_confirm: (String) -> Unit,
    needs_confirm: Boolean = false,
    busy: Boolean = false,
    error_text: String? = null,
    on_edit: () -> Unit = {},
    dismiss_on_confirm: Boolean = true,
) {
    var password_value by remember { mutableStateOf("") }
    var repeated_value by remember { mutableStateOf("") }
    val can_confirm = password_value.isNotBlank() && (!needs_confirm || repeated_value == password_value)
    val password_keyboard = androidx.compose.foundation.text.KeyboardOptions(
        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
    )
    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = title,
        message = message,
        confirm_label = confirm_label,
        cancel_label = stringResource(R.string.cancel),
        confirm_enabled = can_confirm,
        is_busy = busy,
        dismiss_on_confirm = dismiss_on_confirm,
        on_confirm = { if (can_confirm && !busy) on_confirm(password_value) },
        extra_content = {
            org.astermail.android.design.components.AsterTextField(
                value = password_value,
                onValueChange = {
                    password_value = it
                    on_edit()
                },
                placeholder = stringResource(R.string.password),
                error_text = error_text,
                singleLine = true,
                keyboard_options = password_keyboard,
                visual_transformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().testTag("folder_password_input"),
            )
            if (needs_confirm) {
                Spacer(Modifier.height(12.dp))
                org.astermail.android.design.components.AsterTextField(
                    value = repeated_value,
                    onValueChange = { repeated_value = it },
                    placeholder = stringResource(R.string.confirm_password_label),
                    singleLine = true,
                    keyboard_options = password_keyboard,
                    visual_transformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().testTag("folder_password_confirm_input"),
                )
            }
        },
    )
}

@Composable
internal fun protected_folder_delete_dialog(
    folder_name: String,
    totp_enabled: Boolean,
    purge_default: Boolean,
    on_dismiss: () -> Unit,
    on_confirm: (
        String,
        String?,
        Boolean,
        (org.astermail.android.folders.protected_delete_outcome) -> Unit,
    ) -> Unit,
) {
    val colors = AsterMaterial.colors
    var password_value by remember { mutableStateOf("") }
    var totp_value by remember { mutableStateOf("") }
    var purge_contents by remember { mutableStateOf(purge_default) }
    var acknowledged by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var server_needs_code by remember { mutableStateOf(false) }
    var inline_error by remember { mutableStateOf<Int?>(null) }
    val show_code = org.astermail.android.folders.protected_delete_shows_code(totp_enabled, server_needs_code)
    val can_confirm = !busy && password_value.isNotBlank() &&
        (!show_code || totp_value.trim().length >= 6) &&
        (!purge_contents || acknowledged)

    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.delete_protected_folder_title),
        message = stringResource(R.string.delete_protected_folder_message, folder_name),
        confirm_label = stringResource(R.string.delete),
        cancel_label = stringResource(R.string.cancel),
        confirm_enabled = can_confirm,
        is_busy = busy,
        dismiss_on_confirm = false,
        on_confirm = {
            if (can_confirm) {
                busy = true
                inline_error = null
                on_confirm(
                    password_value,
                    totp_value.trim().ifBlank { null }.takeIf { show_code },
                    purge_contents,
                ) { outcome ->
                    busy = false
                    when (outcome) {
                        org.astermail.android.folders.protected_delete_outcome.needs_code -> {
                            server_needs_code = true
                            inline_error = R.string.error_2fa_code_required
                        }
                        org.astermail.android.folders.protected_delete_outcome.wrong_code -> {
                            totp_value = ""
                            inline_error = R.string.error_invalid_2fa_code
                        }
                        else -> on_dismiss()
                    }
                }
            }
        },
        extra_content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                org.astermail.android.design.components.AsterTextField(
                    value = password_value,
                    onValueChange = { password_value = it },
                    placeholder = stringResource(R.string.enter_account_password),
                    singleLine = true,
                    visual_transformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().testTag("protected_delete_password"),
                )
                if (show_code) {
                    Spacer(modifier = Modifier.height(AsterSpacing.sm))
                    org.astermail.android.design.components.AsterTextField(
                        value = totp_value,
                        onValueChange = { totp_value = it },
                        placeholder = stringResource(R.string.totp_code_required_label),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("protected_delete_totp"),
                    )
                }
                inline_error?.let { message ->
                    Spacer(modifier = Modifier.height(AsterSpacing.xs))
                    Text(
                        text = stringResource(message),
                        color = colors.danger,
                        fontSize = 12.sp,
                        modifier = Modifier.testTag("protected_delete_error"),
                    )
                }
                Spacer(modifier = Modifier.height(AsterSpacing.md))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    androidx.compose.material3.Checkbox(
                        checked = purge_contents,
                        onCheckedChange = {
                            purge_contents = it
                            if (!it) acknowledged = false
                        },
                        modifier = Modifier.testTag("protected_delete_purge"),
                    )
                    Spacer(modifier = Modifier.width(AsterSpacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.delete_protected_folder_purge),
                            color = colors.text_primary,
                            fontSize = 14.sp,
                        )
                        Text(
                            text = stringResource(R.string.delete_protected_folder_purge_subtitle),
                            color = colors.text_tertiary,
                            fontSize = 12.sp,
                        )
                    }
                }
                if (purge_contents) {
                    Spacer(modifier = Modifier.height(AsterSpacing.sm))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        androidx.compose.material3.Checkbox(
                            checked = acknowledged,
                            onCheckedChange = { acknowledged = it },
                            modifier = Modifier.testTag("protected_delete_ack"),
                        )
                        Spacer(modifier = Modifier.width(AsterSpacing.sm))
                        Text(
                            text = stringResource(R.string.delete_protected_folder_acknowledge),
                            color = colors.text_primary,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.height(AsterSpacing.xs))
                    Text(
                        text = stringResource(R.string.delete_protected_folder_keep_note),
                        color = colors.text_tertiary,
                        fontSize = 12.sp,
                    )
                }
            }
        },
    )
}

@Composable
internal fun create_folder_dialog(
    title: String,
    placeholder: String,
    parent_options: List<folder_parent_option>,
    on_dismiss: () -> Unit,
    on_create: (name: String, parent_token: String?) -> Unit,
    initial_parent_token: String? = null,
) {
    val colors = AsterMaterial.colors
    var text_value by remember { mutableStateOf("") }
    var selected_parent by remember {
        mutableStateOf(parent_options.firstOrNull { it.token == initial_parent_token })
    }
    var parent_menu_open by remember { mutableStateOf(false) }
    val none_label = stringResource(R.string.parent_folder_none)
    val name_focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val sibling_names = remember(parent_options, selected_parent) {
        val parent = selected_parent
        if (parent == null) {
            parent_options.filter { it.depth == 0 }.map { it.label }
        } else {
            val target_depth = parent.depth + 1
            val start = parent_options.indexOf(parent)
            val names = mutableListOf<String>()
            var index = start + 1
            while (index < parent_options.size && parent_options[index].depth >= target_depth) {
                if (parent_options[index].depth == target_depth) names.add(parent_options[index].label)
                index += 1
            }
            names
        }
    }
    val trimmed_name = text_value.trim()
    val is_duplicate_name = trimmed_name.isNotEmpty() &&
        sibling_names.any { it.trim().equals(trimmed_name, ignoreCase = true) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(dialog_focus_delay_ms)
        runCatching { name_focus.requestFocus() }
    }

    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = title,
        confirm_label = stringResource(R.string.save),
        cancel_label = stringResource(R.string.cancel),
        on_confirm = {
            if (trimmed_name.isNotEmpty() && !is_duplicate_name) {
                on_create(trimmed_name, selected_parent?.token)
            }
        },
        confirm_enabled = trimmed_name.isNotEmpty() && !is_duplicate_name,
        extra_content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                org.astermail.android.design.components.AsterTextField(
                    value = text_value,
                    onValueChange = { text_value = it },
                    placeholder = placeholder,
                    singleLine = true,
                    error_text = if (is_duplicate_name) stringResource(R.string.folder_name_taken) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(name_focus),
                )
                Spacer(Modifier.height(AsterSpacing.md))
                Text(
                    text = stringResource(R.string.parent_folder),
                    color = colors.text_muted,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(AsterSpacing.xs))
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(AsterRadius.item))
                            .background(island_surface_color(colors))
                            .clickable { parent_menu_open = true }
                            .testTag("parent_folder_selector")
                            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = selected_parent?.label ?: none_label,
                            color = colors.text_primary,
                            fontSize = 15.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = TablerIcons.ChevronDown,
                            contentDescription = null,
                            tint = colors.text_muted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    aster_menu(
                        expanded = parent_menu_open,
                        on_dismiss = { parent_menu_open = false },
                    ) {
                        aster_menu_item(
                            label = none_label,
                            selected = selected_parent == null,
                            on_click = {
                                selected_parent = null
                                parent_menu_open = false
                            },
                        )
                        parent_options.forEach { option ->
                            aster_menu_item(
                                label = " ".repeat(option.depth) + option.label,
                                icon = TablerIcons.Folder,
                                icon_tint = option.color?.let { parse_hex_color_safe(it) },
                                selected = selected_parent == option,
                                on_click = {
                                    selected_parent = option
                                    parent_menu_open = false
                                },
                            )
                        }
                    }
                }
                val path_label = selected_parent?.path_label
                if (!path_label.isNullOrBlank()) {
                    Spacer(Modifier.height(AsterSpacing.xs))
                    Text(
                        text = path_label,
                        color = colors.text_muted,
                        fontSize = 12.sp,
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun create_label_dialog(
    on_dismiss: () -> Unit,
    on_create: (name: String, color: String, icon: String?, parent_token: String?) -> Unit,
    existing_names: List<String> = emptyList(),
    parent_options: List<folder_parent_option> = emptyList(),
) {
    val colors = AsterMaterial.colors
    var name_value by remember { mutableStateOf("") }
    var selected_color by remember { mutableStateOf(default_label_color) }
    var selected_icon by remember { mutableStateOf<String?>(null) }
    var selected_parent by remember { mutableStateOf<folder_parent_option?>(null) }
    var parent_menu_open by remember { mutableStateOf(false) }
    val none_parent_label = stringResource(R.string.parent_label_none)
    val accent = parse_hex_color(selected_color)
    val name_focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val trimmed_name = name_value.trim()
    val is_duplicate_name = trimmed_name.isNotEmpty() &&
        existing_names.any { it.trim().equals(trimmed_name, ignoreCase = true) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(dialog_focus_delay_ms)
        runCatching { name_focus.requestFocus() }
    }

    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.create_label),
        confirm_label = stringResource(R.string.create),
        cancel_label = stringResource(R.string.cancel),
        on_confirm = {
            if (trimmed_name.isNotEmpty() && !is_duplicate_name) {
                on_create(trimmed_name, selected_color, selected_icon, selected_parent?.token)
            }
        },
        confirm_enabled = trimmed_name.isNotEmpty() && !is_duplicate_name,
        extra_content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = AsterSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val icon_vector = selected_icon
                        ?.let { key -> label_icon_presets.firstOrNull { it.first == key }?.second }
                        ?: TablerIcons.Tag
                    Icon(
                        imageVector = icon_vector,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(AsterSpacing.sm))
                    Text(
                        text = name_value.ifBlank { stringResource(R.string.preview) },
                        color = colors.text_primary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                org.astermail.android.design.components.AsterTextField(
                    value = name_value,
                    onValueChange = { name_value = it },
                    placeholder = stringResource(R.string.label_name),
                    singleLine = true,
                    error_text = if (is_duplicate_name) stringResource(R.string.label_name_taken) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(name_focus),
                )

                if (parent_options.isNotEmpty()) {
                    Spacer(Modifier.height(AsterSpacing.md))
                    Text(
                        text = stringResource(R.string.parent_label),
                        color = colors.text_muted,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(AsterSpacing.xs))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(AsterRadius.item))
                                .background(island_surface_color(colors))
                                .clickable { parent_menu_open = true }
                                .testTag("parent_label_selector")
                                .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = selected_parent?.label ?: none_parent_label,
                                color = colors.text_primary,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = TablerIcons.ChevronDown,
                                contentDescription = null,
                                tint = colors.text_muted,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        aster_menu(
                            expanded = parent_menu_open,
                            on_dismiss = { parent_menu_open = false },
                        ) {
                            aster_menu_item(
                                label = none_parent_label,
                                selected = selected_parent == null,
                                on_click = {
                                    selected_parent = null
                                    parent_menu_open = false
                                },
                            )
                            parent_options.forEach { option ->
                                aster_menu_item(
                                    label = " ".repeat(option.depth) + option.label,
                                    icon = TablerIcons.Tag,
                                    icon_tint = option.color?.let { parse_hex_color_safe(it) },
                                    selected = selected_parent == option,
                                    on_click = {
                                        selected_parent = option
                                        parent_menu_open = false
                                    },
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(AsterSpacing.md))
                Text(
                    text = stringResource(R.string.color_label),
                    color = colors.text_muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(AsterSpacing.xs))
                org.astermail.android.ui.common.color_swatch_row(
                    value = selected_color,
                    on_pick = { selected_color = it },
                    test_tag_prefix = "label_color_swatch",
                    custom_test_tag = "label_color_custom",
                )

                Spacer(Modifier.height(AsterSpacing.md))
                Text(
                    text = stringResource(R.string.icon_label),
                    color = colors.text_muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(AsterSpacing.xs))
                org.astermail.android.ui.common.label_icon_grid(
                    selected_icon = selected_icon,
                    accent_color = accent,
                    on_select = { selected_icon = it },
                )
            }
        },
    )
}

private fun profile_menu_greeting_res(hour: Int): Int = when {
    hour < 5 -> R.string.profile_menu_greeting_night
    hour < 12 -> R.string.profile_menu_greeting_morning
    hour < 18 -> R.string.profile_menu_greeting_afternoon
    else -> R.string.profile_menu_greeting_evening
}

private fun plan_badge_res(plan_code: String?): Int? = when (plan_code?.trim()?.lowercase()) {
    "star" -> R.string.plan_badge_star
    "nova" -> R.string.plan_badge_nova
    "supernova" -> R.string.plan_badge_supernova
    else -> null
}

@Composable
private fun profile_menu_plan_badge(plan_code: String?) {
    val res = plan_badge_res(plan_code) ?: return
    val label = stringResource(res)
    val thanks = stringResource(R.string.plan_badge_thanks, label)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press_scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = tween(120),
        label = "plan_badge_press",
    )
    org.astermail.android.design.components.AsterPlanTag(
        text = label,
        plan = org.astermail.android.design.components.aster_plan_kind_of(plan_code),
        modifier = Modifier
            .graphicsLayer {
                scaleX = press_scale
                scaleY = press_scale
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
            ) {
                org.astermail.android.ui.common.app_toast.show(thanks)
            },
    )
}

@Composable
private fun profile_menu_account_badge(text: String, muted: Boolean) {
    val colors = AsterMaterial.colors
    val bg = if (muted) {
        androidx.compose.ui.graphics.lerp(colors.dropdown_bg, colors.text_primary, 0.12f)
    } else {
        androidx.compose.ui.graphics.lerp(colors.dropdown_bg, colors.accent_blue, 0.72f)
    }
    val fg = if (muted) colors.text_secondary else colors.on_accent
    Text(
        text = text,
        color = fg,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun profile_menu_tile(
    icon: ImageVector,
    label: String?,
    content_description: String?,
    tint: Color,
    label_color: Color,
    background: Color,
    modifier: Modifier = Modifier,
    enabled_alpha: Float = 1f,
    meta: String? = null,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = modifier
            .heightIn(min = AsterSpacing.row_min_height)
            .clip(RoundedCornerShape(AsterRadius.island))
            .background(background)
            .clickable(onClick = on_click)
            .alpha(enabled_alpha)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (label == null) Arrangement.Center else Arrangement.Start,
    ) {
        Box(modifier = Modifier.size(30.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = content_description,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
        if (label != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = label,
                color = label_color,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (meta != null) {
                Text(
                    text = meta,
                    color = colors.text_secondary,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
internal fun remember_cached_paid_account_ids(account_ids: List<String>): Set<String> {
    val context = LocalContext.current
    val paid_ids by androidx.compose.runtime.produceState(
        initialValue = emptySet<String>(),
        account_ids,
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            org.astermail.android.accounts.cached_paid_account_ids(context, account_ids)
        }
    }
    return paid_ids
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun workspace_switcher_sheet(
    all_accounts: List<StoredAccount>,
    current_account_id: String?,
    current_email: String,
    current_display_email: String = current_email,
    current_name: String,
    current_picture: String?,
    current_color: String?,
    plan_code: String?,
    storage_used_fraction: Float,
    storage_used_label: String,
    max_accounts: Int,
    is_unlimited_accounts: Boolean,
    can_add: Boolean,
    can_resubscribe: Boolean,
    needs_sign_in: (StoredAccount) -> Boolean,
    on_dismiss: () -> Unit,
    on_resubscribe: () -> Unit,
    on_switch: (StoredAccount) -> Unit,
    on_add: () -> Unit,
    on_manage_account: () -> Unit,
    on_open_storage: () -> Unit,
    on_logout: () -> Unit,
    on_logout_all: () -> Unit,
    preloaded_paid_ids: Set<String>? = null,
) {
    val colors = AsterMaterial.colors
    val sheet_state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val copy_action = org.astermail.android.ui.common.remember_copy_action()
    val copy_toast_context = LocalContext.current
    val email_clip_label = stringResource(R.string.email)
    val surface = androidx.compose.ui.graphics.lerp(colors.dropdown_bg, colors.text_primary, 0.04f)
    val card = androidx.compose.ui.graphics.lerp(colors.dropdown_bg, colors.text_primary, 0.09f)

    val accounts_vm: org.astermail.android.accounts.AccountsViewModel =
        androidx.hilt.navigation.compose.hiltViewModel()
    var pending_remove_account by remember { mutableStateOf<StoredAccount?>(null) }
    var removed_account_ids by remember { mutableStateOf(emptySet<String>()) }
    pending_remove_account?.let { target ->
        org.astermail.android.design.components.AsterAlertDialog(
            on_dismiss = { pending_remove_account = null },
            title = stringResource(R.string.profile_menu_remove_account_title),
            message = stringResource(R.string.profile_menu_remove_account_message, target.email),
            confirm_label = stringResource(R.string.profile_menu_remove_account),
            cancel_label = stringResource(R.string.cancel),
            confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
            on_confirm = {
                accounts_vm.remove_account(target.id)
                removed_account_ids = removed_account_ids + target.id
                pending_remove_account = null
            },
        )
    }

    var confirm_sign_out_all by remember { mutableStateOf(false) }
    if (confirm_sign_out_all) {
        org.astermail.android.design.components.AsterAlertDialog(
            on_dismiss = { confirm_sign_out_all = false },
            title = stringResource(R.string.profile_menu_sign_out_all),
            confirm_label = stringResource(R.string.sign_out),
            cancel_label = stringResource(R.string.cancel),
            confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
            on_confirm = {
                confirm_sign_out_all = false
                on_logout_all()
            },
        )
    }

    val accounts = all_accounts.filter { it.id !in removed_account_ids }
    val other_accounts = accounts.filter { it.id != current_account_id }
    val personal_count = accounts.size.coerceAtLeast(1)
    val display_max = if (max_accounts > 0) maxOf(max_accounts, personal_count) else personal_count
    val default_account_id = org.astermail.android.accounts.default_account_id(accounts) { !needs_sign_in(it) }
    val display_name = current_name.ifBlank { current_email.substringBefore('@') }
    val greeting = stringResource(
        profile_menu_greeting_res(java.time.LocalTime.now().hour),
    ) + stringResource(R.string.profile_menu_greeting_comma)

    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_dismiss,
        sheet_state = sheet_state,
        container_color = surface,
        drag_handle = { AsterDragHandle() },
        animate_height = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .vertical_scroll_with_indicator(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(AsterRadius.island))
                    .background(card)
                    .padding(AsterSpacing.lg)
                    .testTag("profile_menu_card"),
            ) {
                val identity_text = remember(current_name, current_display_email) {
                    val name = current_name.trim()
                    if (name.isBlank() || name.equals(current_display_email, ignoreCase = true)) {
                        current_display_email
                    } else {
                        "$name <$current_display_email>"
                    }
                }
                Row(
                    modifier = Modifier.combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                        onLongClick = {
                            if (current_display_email.isNotBlank()) {
                                copy_action(
                                    email_clip_label,
                                    identity_text,
                                    org.astermail.android.ui.common.copied_toast_text(
                                        copy_toast_context,
                                        identity_text,
                                    ),
                                )
                            }
                        },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    plan_ring(size = 48.dp, enabled = remember_has_paid_plan()) {
                        SenderAvatar(
                            email = current_email,
                            name = current_name,
                            size = 48.dp,
                            profile_picture_url = current_picture,
                            profile_color = current_color,
                            use_contact_photo = false,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = greeting,
                            color = colors.text_secondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = display_name,
                                color = colors.text_primary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (plan_badge_res(plan_code) != null) {
                                Spacer(Modifier.width(6.dp))
                                profile_menu_plan_badge(plan_code)
                            }
                            if (other_accounts.isNotEmpty() && current_account_id == default_account_id) {
                                Spacer(Modifier.width(6.dp))
                                profile_menu_account_badge(
                                    stringResource(R.string.profile_menu_default_account),
                                    muted = false,
                                )
                            }
                        }
                        Text(
                            text = current_display_email,
                            color = colors.text_secondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.copy_address_on_tap(
                                address = current_display_email,
                                click_label = stringResource(
                                    if (org.astermail.android.ui.common.shows_signs_in_line(current_display_email, current_email)) {
                                        R.string.copy_display_address
                                    } else {
                                        R.string.copy_address
                                    },
                                ),
                            ),
                        )
                        org.astermail.android.ui.common.signs_in_as_line(
                            display_email = current_display_email,
                            account_email = current_email,
                            color = colors.text_muted,
                            font_size = 12.sp,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(androidx.compose.ui.graphics.lerp(card, colors.text_primary, 0.10f))
                        .clickable(onClick = on_manage_account)
                        .testTag("profile_menu_manage"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.profile_menu_manage_account),
                        color = colors.text_primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(AsterRadius.field))
                        .clickable(onClick = on_open_storage)
                        .testTag("profile_menu_storage_row"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.profile_menu_storage_used),
                        color = colors.text_primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    if (storage_used_label.isNotBlank()) {
                        Text(
                            text = storage_used_label,
                            color = colors.text_secondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                val bar_fraction by animateFloatAsState(
                    targetValue = storage_used_fraction.coerceIn(0f, 1f),
                    animationSpec = tween(durationMillis = 420),
                    label = "profile_menu_storage",
                )
                androidx.compose.foundation.layout.BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(androidx.compose.ui.graphics.lerp(card, colors.text_primary, 0.18f)),
                ) {
                    if (storage_used_label.isNotBlank()) {
                        val fill_width = maxOf(maxWidth * bar_fraction, 10.dp)
                        Box(
                            modifier = Modifier
                                .width(fill_width)
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (storage_used_fraction >= 0.9f) colors.danger else colors.accent_blue),
                        )
                    }
                }
            }

            val loaded_paid_ids = preloaded_paid_ids
                ?: remember_cached_paid_account_ids(other_accounts.map { it.id })
            val paid_other_ids = loaded_paid_ids.intersect(other_accounts.map { it.id }.toSet())
            other_accounts.forEach { account ->
                val name = account.display_name?.takeIf { it.isNotBlank() }
                    ?: account.email.substringBefore('@')
                val expired = needs_sign_in(account)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .clip(RoundedCornerShape(AsterRadius.island))
                        .background(card)
                        .clickable { on_switch(account) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ringed = account.id in paid_other_ids
                    val avatar_size = account_row_avatar_size(ringed)
                    plan_ring(size = avatar_size, enabled = ringed) {
                        SenderAvatar(
                            email = account.email,
                            name = name,
                            size = avatar_size,
                            profile_picture_url = account.profile_picture,
                            profile_color = account.profile_color,
                            use_contact_photo = false,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = name,
                            color = colors.text_primary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        val account_display_email = org.astermail.android.ui.common.remember_cached_display_email(account.email)
                        Text(
                            text = account_display_email,
                            color = colors.text_secondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.copy_display_address_on_tap(account_display_email, account.email),
                        )
                        org.astermail.android.ui.common.signs_in_as_line(
                            display_email = account_display_email,
                            account_email = account.email,
                            color = colors.text_muted,
                            font_size = 12.sp,
                        )
                    }
                    if (expired) {
                        Spacer(Modifier.width(8.dp))
                        profile_menu_account_badge(stringResource(R.string.profile_menu_session_expired), muted = true)
                        Spacer(Modifier.width(4.dp))
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { pending_remove_account = account }
                                .testTag("profile_menu_remove_account"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = TablerIcons.Trash,
                                contentDescription = stringResource(R.string.profile_menu_remove_account),
                                tint = colors.text_secondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else if (account.id == default_account_id) {
                        Spacer(Modifier.width(8.dp))
                        profile_menu_account_badge(stringResource(R.string.profile_menu_default_account), muted = false)
                    }
                }
            }

            if (can_resubscribe) {
                profile_menu_tile(
                    icon = TablerIcons.Refresh,
                    label = stringResource(R.string.profile_menu_resubscribe),
                    content_description = null,
                    tint = colors.accent_blue,
                    label_color = colors.accent_blue,
                    background = card,
                    modifier = Modifier.fillMaxWidth().testTag("profile_menu_resubscribe"),
                    on_click = on_resubscribe,
                )
            }

            profile_menu_tile(
                icon = TablerIcons.Plus,
                label = stringResource(R.string.profile_menu_add_another_account),
                content_description = null,
                tint = colors.text_primary,
                label_color = colors.text_primary,
                background = card,
                enabled_alpha = if (can_add) 1f else 0.85f,
                meta = if (is_unlimited_accounts) null else "$personal_count/$display_max",
                modifier = Modifier.fillMaxWidth().testTag("profile_menu_add_account"),
                on_click = on_add,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                profile_menu_tile(
                    icon = TablerIcons.Logout.auto_mirrored(),
                    label = stringResource(R.string.sign_out),
                    content_description = null,
                    tint = colors.danger,
                    label_color = colors.danger,
                    background = card,
                    modifier = Modifier.weight(1f).testTag("profile_menu_sign_out"),
                    on_click = on_logout,
                )
                if (other_accounts.isNotEmpty()) {
                    profile_menu_tile(
                        icon = TablerIcons.Power,
                        label = null,
                        content_description = stringResource(R.string.profile_menu_sign_out_all),
                        tint = colors.danger,
                        label_color = colors.danger,
                        background = card,
                        modifier = Modifier.width(54.dp).testTag("profile_menu_sign_out_all"),
                        on_click = { confirm_sign_out_all = true },
                    )
                }
            }
            org.astermail.android.debugtools.debug_build_switcher_card(background = card)
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

@Composable
private fun workspace_header(
    current_address: String,
    account_email: String,
    account_name: String,
    profile_picture: String?,
    profile_color: String? = null,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(AsterRadius.island))
                .clickable(onClick = on_click)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("workspace_switcher"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            plan_ring(size = 40.dp, enabled = remember_has_paid_plan()) {
                SenderAvatar(
                    email = account_email,
                    name = account_name,
                    size = 40.dp,
                    profile_picture_url = profile_picture,
                    profile_color = profile_color,
                    use_contact_photo = false,
                    modifier = Modifier.testTag("account_avatar"),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account_name.ifBlank { account_email.substringBefore('@') },
                    color = colors.text_primary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.1).sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    text = current_address,
                    color = colors.text_muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.copy_display_address_on_tap(current_address, account_email),
                )
                org.astermail.android.ui.common.signs_in_as_line(
                    display_email = current_address,
                    account_email = account_email,
                    color = colors.text_muted,
                    font_size = 11.sp,
                )
            }
            Icon(
                imageVector = TablerIcons.ChevronDown,
                contentDescription = stringResource(R.string.switch_workspace),
                tint = colors.text_muted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun collapsible_section_header(
    text: String,
    expanded: Boolean,
    on_toggle: () -> Unit,
    show_add: Boolean = false,
    on_add: () -> Unit = {},
    add_test_tag: String? = null,
    add_description: String? = null,
    on_sort: (() -> Unit)? = null,
    on_lock_all: (() -> Unit)? = null,
) {
    val colors = AsterMaterial.colors
    val chevron_rotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -90f,
        label = "section_chevron",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = on_toggle)
            .padding(
                start = 24.dp,
                end = 16.dp,
                top = 14.dp,
                bottom = 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = colors.text_muted.copy(alpha = 0.75f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = TablerIcons.ChevronDown,
            contentDescription = null,
            tint = colors.text_muted.copy(alpha = 0.7f),
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer { rotationZ = chevron_rotation },
        )
        Spacer(Modifier.width(if (show_add || on_sort != null || on_lock_all != null) 8.dp else 0.dp))
        if (on_lock_all != null) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = on_lock_all)
                    .testTag("lock_all_folders"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TablerIcons.Lock,
                    contentDescription = stringResource(R.string.lock_all_folders),
                    tint = colors.text_muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (on_sort != null) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = on_sort)
                    .testTag("sort_folders_a_z"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TablerIcons.SortAscending,
                    contentDescription = stringResource(R.string.sort_a_to_z),
                    tint = colors.text_muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (show_add) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = on_add)
                    .then(if (add_test_tag != null) Modifier.testTag(add_test_tag) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TablerIcons.Plus,
                    contentDescription = add_description ?: stringResource(R.string.add),
                    tint = colors.text_muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun tree_indent_guides(
    depth: Int,
    trail: List<Boolean> = emptyList(),
    has_next: Boolean = false,
) {
    if (depth <= 0) return
    val guide_color = AsterMaterial.colors.border_secondary
    androidx.compose.foundation.Canvas(
        modifier = Modifier
            .width((depth * 18).dp)
            .height(46.dp),
    ) {
        val stroke_width = 1.5.dp.toPx()
        val slot = 18.dp.toPx()
        val line_offset = 8.dp.toPx()
        val cy = size.height / 2f
        val curve_start = 10.dp.toPx()
        val curve_reach = 9.dp.toPx()
        val stroke_style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = stroke_width,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
        for (level in 0 until depth - 1) {
            if (trail.getOrNull(level + 1) == true) {
                val x = level * slot + line_offset
                drawLine(
                    color = guide_color,
                    start = androidx.compose.ui.geometry.Offset(x, 0f),
                    end = androidx.compose.ui.geometry.Offset(x, size.height),
                    strokeWidth = stroke_width,
                )
            }
        }
        val branch_x = (depth - 1) * slot + line_offset
        if (has_next) {
            drawLine(
                color = guide_color,
                start = androidx.compose.ui.geometry.Offset(branch_x, 0f),
                end = androidx.compose.ui.geometry.Offset(branch_x, size.height),
                strokeWidth = stroke_width,
            )
            val branch = androidx.compose.ui.graphics.Path().apply {
                moveTo(branch_x, cy - curve_start)
                quadraticTo(branch_x, cy, branch_x + curve_reach, cy)
            }
            drawPath(path = branch, color = guide_color, style = stroke_style)
        } else {
            val elbow = androidx.compose.ui.graphics.Path().apply {
                moveTo(branch_x, 0f)
                lineTo(branch_x, cy - curve_start)
                quadraticTo(branch_x, cy, branch_x + curve_reach, cy)
            }
            drawPath(path = elbow, color = guide_color, style = stroke_style)
        }
    }
}

@Composable
private fun folder_expand_toggle(
    can_expand: Boolean,
    expanded: Boolean,
    tint: Color,
    label: String,
    on_toggle: () -> Unit,
) {
    if (!can_expand) {
        Spacer(Modifier.width(30.dp))
        return
    }
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -90f,
        animationSpec = tween(durationMillis = 240, easing = org.astermail.android.design.AsterEasing.emphasized_decelerate),
        label = "folder_chevron",
    )
    val description = if (expanded) {
        stringResource(R.string.collapse_folder, label)
    } else {
        stringResource(R.string.expand_folder, label)
    }
    Box(
        modifier = Modifier
            .width(30.dp)
            .height(44.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = on_toggle)
            .testTag("folder_expand_$label"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = TablerIcons.ChevronDown,
            contentDescription = description,
            tint = tint,
            modifier = Modifier
                .size(17.dp)
                .graphicsLayer { rotationZ = rotation },
        )
    }
}

@Composable
private fun special_offer_drawer_entry(
    visible: Boolean,
    percent_off: Int,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(OFFER_ENTRY_ENTER_MS, easing = org.astermail.android.design.AsterEasing.emphasized_decelerate)) +
            expandVertically(tween(OFFER_ENTRY_ENTER_MS, easing = org.astermail.android.design.AsterEasing.emphasized_decelerate)),
        exit = org.astermail.android.design.aster_collapse_out(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 2.dp)
                .height(48.dp)
                .clip(RoundedCornerShape(999.dp))
                .clickable(onClick = on_click)
                .testTag("special_offer_entry")
                .padding(start = 15.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = TablerIcons.Discount2,
                contentDescription = null,
                tint = colors.accent_blue,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(16.dp))
            Text(
                text = stringResource(R.string.special_offer_entry),
                color = colors.text_secondary,
                fontSize = 15.5.sp,
                letterSpacing = (-0.15).sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            AsterPlanTag(
                text = stringResource(R.string.save_percent, percent_off),
                font_size = 12.sp,
                horizontal_padding = 9.dp,
                vertical_padding = 3.dp,
            )
        }
    }
}

@Composable
internal fun drawer_row(
    icon: ImageVector,
    label: String,
    count: Int,
    is_unread_count: Boolean,
    selected: Boolean,
    on_click: () -> Unit,
    test_tag: String? = null,
    depth: Int = 0,
    trail: List<Boolean> = emptyList(),
    has_next: Boolean = false,
    show_expand_slot: Boolean = false,
    can_expand: Boolean = false,
    expanded: Boolean = false,
    on_toggle_expand: () -> Unit = {},
    on_long_click: (() -> Unit)? = null,
    icon_tint: Color? = null,
    muted: Boolean = false,
) {
    val colors = AsterMaterial.colors
    val bg by animateColorAsState(
        targetValue = if (selected) colors.accent_blue.copy(alpha = if (colors.is_dark) 0.22f else 0.14f) else Color.Transparent,
        animationSpec = tween(durationMillis = 150),
        label = "row_bg",
    )
    val text_color by animateColorAsState(
        targetValue = if (selected) colors.text_primary else colors.text_secondary,
        animationSpec = tween(durationMillis = 150),
        label = "row_text",
    )
    val icon_color by animateColorAsState(
        targetValue = icon_tint ?: if (selected) colors.text_primary else colors.text_muted,
        animationSpec = tween(durationMillis = 150),
        label = "row_icon",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .height(48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .then(
                if (on_long_click != null) {
                    Modifier.combinedClickable(onClick = on_click, onLongClick = on_long_click, hapticFeedbackEnabled = false)
                } else {
                    Modifier.clickable(onClick = on_click)
                }
            )
            .then(if (test_tag != null) Modifier.testTag(test_tag) else Modifier),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 15.dp)
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tree_indent_guides(depth, trail, has_next)
            if (show_expand_slot) {
                folder_expand_toggle(
                    can_expand = can_expand,
                    expanded = expanded,
                    tint = colors.text_muted,
                    label = label,
                    on_toggle = on_toggle_expand,
                )
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = icon_color,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(16.dp))
            Text(
                text = label,
                color = text_color,
                fontSize = 15.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                letterSpacing = (-0.15).sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (muted) {
                Icon(
                    imageVector = TablerIcons.BellOff,
                    contentDescription = stringResource(R.string.folder_notifications_muted),
                    tint = colors.text_muted,
                    modifier = Modifier
                        .padding(start = 8.dp, end = if (count > 0) 8.dp else 0.dp)
                        .size(16.dp)
                        .testTag("folder_muted_indicator"),
                )
            }
            if (count > 0) {
                count_badge(
                    value = count,
                    emphasized = is_unread_count,
                    selected = selected,
                )
            }
        }
    }
}

@Composable
private fun count_badge(value: Int, emphasized: Boolean, selected: Boolean) {
    val colors = AsterMaterial.colors
    val text_color = when {
        emphasized && selected -> colors.text_primary
        emphasized -> colors.text_secondary
        else -> colors.text_muted
    }
    Text(
        text = value.toString(),
        color = text_color,
        fontSize = 13.sp,
        fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun drawer_label_row(
    color: Color,
    label: String,
    icon: ImageVector,
    selected: Boolean,
    on_click: () -> Unit,
    on_long_click: (() -> Unit)? = null,
    depth: Int = 0,
    trail: List<Boolean> = emptyList(),
    has_next: Boolean = false,
    count: Int = 0,
) {
    val colors = AsterMaterial.colors
    val bg by animateColorAsState(
        targetValue = if (selected) {
            colors.accent_blue.copy(alpha = if (colors.is_dark) 0.22f else 0.14f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 150),
        label = "row_bg",
    )
    val text_color by animateColorAsState(
        targetValue = if (selected) colors.text_primary else colors.text_secondary,
        animationSpec = tween(durationMillis = 150),
        label = "row_text",
    )
    val row_modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 10.dp, vertical = 2.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(bg)
        .combinedClickable(onClick = on_click, onLongClick = on_long_click, hapticFeedbackEnabled = false)
        .padding(horizontal = 15.dp)
        .height(48.dp)
    Row(
        modifier = row_modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tree_indent_guides(depth, trail, has_next)
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            color = text_color,
            fontSize = 15.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            letterSpacing = (-0.15).sp,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (count > 0) {
            count_badge(value = count, emphasized = true, selected = selected)
        }
    }
}

@Composable
private fun drawer_alias_row(
    address: String,
    selected: Boolean,
    on_click: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val colors = AsterMaterial.colors
    val bg by animateColorAsState(
        targetValue = if (selected) {
            colors.accent_blue.copy(alpha = if (colors.is_dark) 0.22f else 0.14f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 150),
        label = "row_bg",
    )
    val icon_color by animateColorAsState(
        targetValue = if (selected) colors.text_primary else colors.text_muted,
        animationSpec = tween(durationMillis = 150),
        label = "row_icon",
    )
    val row_modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 10.dp, vertical = 2.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(bg)
        .combinedClickable(
            onClick = on_click,
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(address, address))
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, context.getString(R.string.copied_value, address), Toast.LENGTH_SHORT).show()
                }
            },
        )
        .padding(horizontal = 15.dp)
        .height(48.dp)
    Row(
        modifier = row_modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = alias_at_icon,
            contentDescription = null,
            tint = icon_color,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = address,
            color = if (selected) colors.text_primary else colors.text_secondary,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            letterSpacing = (-0.15).sp,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

private const val aster_wordmark_ratio = 800f / 199f

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun drawer_footer(
    used_fraction: Float = 0f,
    storage_label: String = "",
    on_feedback: () -> Unit = {},
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .page_surface(colors),
    ) {
        Spacer(Modifier.height(AsterSpacing.sm))
        storage_meter(
            used_percent = used_fraction,
            label = storage_label,
        )
        Spacer(Modifier.height(AsterSpacing.xs))
        val copy_action = org.astermail.android.ui.common.remember_copy_action()
        val version_copied = stringResource(R.string.version_copied)
        val clip_label = stringResource(R.string.app_name)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = org.astermail.android.ui.common.cached_raster_painter(R.drawable.aster_wordmark),
                contentDescription = stringResource(R.string.app_name),
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .height(22.dp)
                    .aspectRatio(aster_wordmark_ratio)
                    .combinedClickable(
                        hapticFeedbackEnabled = false,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                        onLongClick = {
                            copy_action(
                                clip_label,
                                "v${org.astermail.android.BuildConfig.VERSION_NAME}",
                                version_copied,
                            )
                        },
                    ),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.leave_us_feedback),
                color = colors.text_secondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .offset(y = 3.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = on_feedback)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun storage_meter(used_percent: Float, label: String) {
    val colors = AsterMaterial.colors
    val clamped = used_percent.coerceIn(0f, 1f)
    val display_fraction = if (clamped < 0.005f) 0f else clamped
    val pct = clamped * 100
    val pct_label = when {
        clamped <= 0f -> "0%"
        pct < 0.1f -> "<0.1%"
        pct < 1f -> "%.1f%%".format(pct)
        else -> "${pct.toInt()}%"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.storage_used),
                color = colors.text_secondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = pct_label,
                color = colors.text_muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.height(8.dp))
        val animated_fraction by animateFloatAsState(
            targetValue = display_fraction,
            animationSpec = tween(durationMillis = 420),
            label = "storage_bar",
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.bg_hover),
        ) {
            if (animated_fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animated_fraction)
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.accent_blue),
                )
            }
        }
        if (label.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = label,
                color = colors.text_muted,
                fontSize = 12.sp,
            )
        }
    }
}

private fun section_expand_enter(): androidx.compose.animation.EnterTransition =
    org.astermail.android.design.aster_expand_in()

private fun section_expand_exit(): androidx.compose.animation.ExitTransition =
    org.astermail.android.design.aster_collapse_out()

@Composable
private fun show_more_row(text: String, expanded: Boolean, on_click: () -> Unit) {
    val colors = AsterMaterial.colors
    val chevron_rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 240, easing = org.astermail.android.design.AsterEasing.emphasized_decelerate),
        label = "chevron",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = on_click)
            .padding(start = 30.dp, end = AsterSpacing.lg, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = TablerIcons.ChevronDown,
            contentDescription = null,
            tint = colors.text_muted,
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer { rotationZ = chevron_rotation },
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            color = colors.text_muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun empty_section_hint(text: String) {
    val colors = AsterMaterial.colors
    Text(
        text = text,
        color = colors.text_muted,
        fontSize = 13.sp,
        modifier = Modifier.padding(
            start = AsterSpacing.xxl,
            top = AsterSpacing.xs,
            bottom = AsterSpacing.xs,
        ),
    )
}
