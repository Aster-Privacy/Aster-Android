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

import org.astermail.android.ui.family.family_invite_item
import org.astermail.android.ui.common.keeps_toast_above
import org.astermail.android.ui.common.aster_modal_sheet
import org.astermail.android.ui.common.vertical_scroll_with_indicator
import org.astermail.android.ui.common.empty_state_message
import org.astermail.android.ui.common.empty_state_title
import compose.icons.TablerIcons
import compose.icons.tablericons.*

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import kotlin.math.abs
import kotlin.math.sign
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import org.astermail.android.design.auto_mirrored
import org.astermail.android.design.AsterEasing
import org.astermail.android.design.AsterMotionSpec
import org.astermail.android.design.AsterSpring
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.aster_fade_in
import org.astermail.android.design.aster_fade_out
import org.astermail.android.design.aster_fade_through
import org.astermail.android.ui.common.sheet_container_color
import org.astermail.android.ui.theme.draw_theme_background
import org.astermail.android.ui.theme.draw_theme_veil
import org.astermail.android.ui.common.image_theme_panel
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Surface
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.astermail.android.design.components.aster_menu
import org.astermail.android.design.components.aster_show
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.design.components.aster_menu_section_label
import org.astermail.android.R
import org.astermail.android.ui.common.glass_bar
import org.astermail.android.ui.common.glass_chrome
import org.astermail.android.ui.common.bottom_scrim_fade
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.acrylic
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.tonal_surface_color
import org.astermail.android.design.field_surface_color
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterDivider
import org.astermail.android.design.components.AsterIconButton
import org.astermail.android.mail.DEFAULT_SWIPE_LEFT_ACTION
import org.astermail.android.mail.DEFAULT_SWIPE_RIGHT_ACTION
import org.astermail.android.mail.ListScrollAnchor
import org.astermail.android.mail.MailViewModel
import org.astermail.android.mail.all_mail_folder
import org.astermail.android.mail.can_move_to_inbox
import org.astermail.android.mail.is_all_mail_folder
import org.astermail.android.mail.list_count_refreshing
import org.astermail.android.mail.normalize_swipe_action
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.ui.icons.all_mail_icon
import org.astermail.android.ui.icons.mail_unread_icon
import org.astermail.android.ui.icons.mark_read_icon
import org.astermail.android.ui.icons.read_toggle_icon
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.design.mirror_in_rtl
import org.astermail.android.ui.common.page_surface

enum class InboxSortMode { newest, oldest, unread_first, starred_first }

data class ThreadRowResult(
    val rows: List<ThreadRow>,
    val participants: Map<String, List<Pair<String, String>>>,
)

fun build_thread_rows(
    emails: List<Email>,
    categories_enabled: Boolean,
    active_category: String,
    active_tabs: List<String>,
    sort_mode: InboxSortMode,
    sticky_participants: Map<String, List<Pair<String, String>>>,
    grouping_enabled: Boolean = true,
    count_corrections: Map<String, ThreadCountCorrection> = emptyMap(),
): ThreadRowResult {
    val source = if (categories_enabled) {
        emails_in_category_tab(emails, active_category, active_tabs, grouping_enabled)
    } else {
        emails
    }
    val grouped_raw = if (grouping_enabled) {
        group_by_thread(source, count_corrections)
    } else {
        flat_thread_rows(source.distinctBy { it.id })
    }
    val resolved = HashMap<String, List<Pair<String, String>>>(grouped_raw.size)
    val grouped = grouped_raw.map { row ->
        val merged = merge_sticky_participants(sticky_participants[row.thread_id], row.participants)
        resolved[row.thread_id] = merged
        if (merged === row.participants) row else row.copy(participants = merged)
    }
    val sorted = when (sort_mode) {
        InboxSortMode.newest -> grouped.sortedWith(
            compareByDescending<ThreadRow> { it.is_pinned }.thenByDescending { it.newest.received_at }.thenByDescending { it.thread_id },
        )
        InboxSortMode.oldest -> grouped.sortedWith(
            compareByDescending<ThreadRow> { it.is_pinned }.thenBy { it.newest.received_at }.thenBy { it.thread_id },
        )
        InboxSortMode.unread_first -> grouped.sortedWith(
            compareByDescending<ThreadRow> { it.is_pinned }.thenByDescending { it.has_unread }.thenByDescending { it.newest.received_at }.thenByDescending { it.thread_id },
        )
        InboxSortMode.starred_first -> grouped.sortedWith(
            compareByDescending<ThreadRow> { it.is_pinned }.thenByDescending { it.is_starred }.thenByDescending { it.newest.received_at }.thenByDescending { it.thread_id },
        )
    }
    return ThreadRowResult(sorted, resolved)
}

internal fun merge_sticky_participants(
    sticky: List<Pair<String, String>>?,
    fresh: List<Pair<String, String>>,
): List<Pair<String, String>> {
    val known = sticky?.filter { it.second.isNotBlank() }.orEmpty()
    return if (known.size > fresh.size) known else fresh
}

fun emails_in_category_tab(
    emails: List<Email>,
    active_category: String,
    active_tabs: List<String>,
    grouping_enabled: Boolean,
): List<Email> {
    val by_thread = if (grouping_enabled) {
        org.astermail.android.mail.thread_categories(
            emails,
            thread_key = { it.thread_id },
            order = compareBy { it.received_at },
            category = { it.category },
            pinned = { it.category_pinned },
            locked = { is_aster_system_sender(it) },
        )
    } else {
        emptyMap()
    }
    return emails.filter {
        val category = if (grouping_enabled) by_thread[it.thread_id] ?: it.category else it.category
        org.astermail.android.mail.category_for_tab(category, active_tabs) == active_category
    }
}

data class TabThreadRows(
    val by_tab: Map<String, List<ThreadRow>>,
    val participants: Map<String, List<Pair<String, String>>>,
)

fun tab_rows_for(rows: TabThreadRows, categories_enabled: Boolean, active_category: String): List<ThreadRow> =
    rows.by_tab[if (categories_enabled) active_category else ""] ?: emptyList()

fun build_tab_thread_rows(
    emails: List<Email>,
    categories_enabled: Boolean,
    active_tabs: List<String>,
    sort_mode: InboxSortMode,
    sticky_participants: Map<String, List<Pair<String, String>>>,
    grouping_enabled: Boolean = true,
    count_corrections: Map<String, ThreadCountCorrection> = emptyMap(),
): TabThreadRows {
    val partitions = LinkedHashMap<String, MutableList<Email>>()
    if (categories_enabled) {
        active_tabs.forEach { partitions[it] = mutableListOf() }
        val by_thread = if (grouping_enabled) {
            org.astermail.android.mail.thread_categories(
                emails,
                thread_key = { it.thread_id },
                order = compareBy { it.received_at },
                category = { it.category },
                pinned = { it.category_pinned },
                locked = { is_aster_system_sender(it) },
            )
        } else {
            emptyMap()
        }
        emails.forEach {
            val category = if (grouping_enabled) by_thread[it.thread_id] ?: it.category else it.category
            val tab = org.astermail.android.mail.category_for_tab(category, active_tabs)
            partitions.getOrPut(tab) { mutableListOf() }.add(it)
        }
    } else {
        partitions[""] = emails.toMutableList()
    }
    val participants = HashMap<String, List<Pair<String, String>>>()
    val by_tab = partitions.mapValues { (_, source) ->
        val result = build_thread_rows(
            emails = source,
            categories_enabled = false,
            active_category = "",
            active_tabs = active_tabs,
            sort_mode = sort_mode,
            sticky_participants = sticky_participants,
            grouping_enabled = grouping_enabled,
            count_corrections = count_corrections,
        )
        participants.putAll(result.participants)
        result.rows
    }
    return TabThreadRows(by_tab, participants)
}

fun thread_row_covers(email: Email, thread_id: String, grouping_enabled: Boolean): Boolean =
    if (grouping_enabled) email.thread_id == thread_id || email.id == thread_id else email.id == thread_id

fun thread_row_covers(email: Email, thread_ids: Set<String>, grouping_enabled: Boolean): Boolean =
    if (grouping_enabled) email.thread_id in thread_ids || email.id in thread_ids else email.id in thread_ids

fun mark_all_uses_loaded_rows(filter_active: Boolean, categories_enabled: Boolean): Boolean =
    filter_active || categories_enabled

fun mark_all_loaded_ids(emails: List<Email>, shown: Set<String>, grouping_enabled: Boolean, target_read: Boolean): List<String> =
    emails.filter { thread_row_covers(it, shown, grouping_enabled) && it.is_read != target_read }.map { it.id }

fun reconciled_email_rows(current: List<Email>, merged: List<Email>): List<Email> {
    if (current.isEmpty()) return merged
    val by_id = HashMap<String, Email>(current.size)
    current.forEach { by_id.putIfAbsent(it.id, it) }
    var unchanged = current.size == merged.size
    val result = ArrayList<Email>(merged.size)
    merged.forEachIndexed { index, item ->
        val existing = by_id[item.id]
        val kept = if (existing != null && (existing === item || existing == item)) existing else item
        if (unchanged && current[index] !== kept) unchanged = false
        result.add(kept)
    }
    return if (unchanged) current else result
}

fun same_email_rows(a: List<Email>, b: List<Email>): Boolean {
    if (a === b) return true
    if (a.size != b.size) return false
    for (index in a.indices) {
        if (a[index] !== b[index]) return false
    }
    return true
}

fun apply_email_rows(rows: MutableList<Email>, target: List<Email>) {
    if (same_email_rows(rows, target)) return
    val same_order = rows.size == target.size && rows.indices.all { rows[it].id == target[it].id }
    if (same_order) {
        for (index in target.indices) {
            if (rows[index] !== target[index]) rows[index] = target[index]
        }
        return
    }
    rows.clear()
    rows.addAll(target)
}

fun reconcile_email_rows(rows: MutableList<Email>, merged: List<Email>) {
    apply_email_rows(rows, reconciled_email_rows(rows.toList(), merged))
}

internal data class selection_flag_set(
    val starred: Boolean,
    val trashed: Boolean,
    val read: Boolean,
    val system: Boolean = false,
)

internal data class inbox_email_result(val folder: String, val emails: List<Email>, val ids_signature: Int)

private class inbox_built_rows(val rows: TabThreadRows, val ids_signature: Int, val hints_added: Boolean)

private const val INBOX_HINT_PRIME_ROWS = 40

internal class inbox_email_cache {
    private var signature: List<Any?>? = null
    private val entries = HashMap<String, Pair<org.astermail.android.mail.InboxItem, Email>>()
    private var last_result: List<Email> = emptyList()
    private var signed_result: List<Email>? = null
    private var signed_value = 0

    @Synchronized
    fun ids_signature_of(emails: List<Email>): Int {
        if (signed_result === emails) return signed_value
        val value = email_ids_signature(emails)
        signed_result = emails
        signed_value = value
        return value
    }

    @Synchronized
    fun peek(
        items: List<org.astermail.android.mail.InboxItem>,
        next_signature: List<Any?>,
        effective: (org.astermail.android.mail.InboxItem) -> org.astermail.android.mail.InboxItem,
    ): List<Email>? {
        if (next_signature != signature) return null
        val out = ArrayList<Email>(items.size)
        var unchanged = last_result.size == items.size
        items.forEachIndexed { index, raw ->
            val item = effective(raw)
            val cached = entries[item.id] ?: return null
            if (cached.first !== item && cached.first != item) return null
            if (unchanged && last_result[index] !== cached.second) unchanged = false
            out.add(cached.second)
        }
        if (unchanged) return last_result
        last_result = out
        return out
    }

    @Synchronized
    fun convert(
        items: List<org.astermail.android.mail.InboxItem>,
        next_signature: List<Any?>,
        effective: (org.astermail.android.mail.InboxItem) -> org.astermail.android.mail.InboxItem,
        to_email: (org.astermail.android.mail.InboxItem) -> Email,
    ): List<Email> {
        if (next_signature != signature) {
            entries.clear()
            signature = next_signature
        }
        val live = HashSet<String>(items.size)
        val out = ArrayList<Email>(items.size)
        var unchanged = last_result.size == items.size
        items.forEachIndexed { index, raw ->
            val item = effective(raw)
            val cached = entries[item.id]
            val email = if (cached != null && (cached.first === item || cached.first == item)) {
                cached.second
            } else {
                to_email(item).also { entries[item.id] = item to it }
            }
            live.add(item.id)
            if (unchanged && last_result[index] !== email) unchanged = false
            out.add(email)
        }
        if (entries.size > live.size) entries.keys.retainAll(live)
        if (unchanged) return last_result
        last_result = out
        return out
    }
}

private val folders_marking_archived = setOf("sent", "starred", "snoozed")

fun archived_folder_chip(folder: String, is_archived: Boolean, name: String): list_folder_chip? =
    if (is_archived && folder in folders_marking_archived) {
        list_folder_chip(name = name, icon = "archive", color = Color(0xFF64748B))
    } else {
        null
    }

private const val UNREAD_MISMATCH_GRACE_MS = 3000L

private const val MIN_FILLED_ROWS = 15

private const val CATEGORY_DRAIN_MAX_ITEMS = 200
private const val UNREAD_FILTER_DRAIN_MAX_ITEMS = 1000

private const val LOCAL_READ_MUTATION_TTL_MS = 15_000L


private const val EMPTY_STATE_SETTLE_MS = 700L
private const val ROW_REMOVAL_QUIET_MS = 1_500L
private const val CATEGORY_DRAIN_SKELETON_MAX_MS = 2500L

private const val REFRESH_SCROLL_SETTLE_MS = 1500L

private const val DRAG_HAPTIC_MIN_GAP_MS = 55L

private val chrome_reveal_distance = 24.dp

private const val ONBOARDING_INSTALL_APP_DONE_KEY = "install_app_done"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    on_open_drawer: () -> Unit,
    on_open_search: () -> Unit,
    on_compose: () -> Unit,
    on_compose_draft: (String) -> Unit = {},
    on_view_pending_send: () -> Unit = {},
    on_open_email: (String) -> Unit,
    on_open_settings: () -> Unit = {},
    on_open_account: () -> Unit = on_open_settings,
    stored_account: org.astermail.android.storage.StoredAccount? = null,
    on_open_low_network: () -> Unit = {},
    on_open_upgrade: () -> Unit = {},
    on_open_recovery_email: () -> Unit = {},
    on_open_import: () -> Unit = {},
    on_open_domains: () -> Unit = {},
    on_open_storage: () -> Unit = {},
    on_open_storage_addons: () -> Unit = {},
    on_open_external_accounts: () -> Unit = {},
    on_open_two_factor: () -> Unit = {},
    current_folder: String = "inbox",
    display_title: String? = null,
    search_scoped_to_title: Boolean = false,
    inbox_category: String = "primary",
    on_folder_change: (String) -> Unit = {},
    custom_folders: List<quick_folder_node> = emptyList(),
    on_custom_folder_change: (String, String) -> Unit = { _, _ -> },
    folder_unread_counts: Map<String, Int> = emptyMap(),
    on_customize_toolbar: () -> Unit = {},
    scroll_top_token: Int = 0,
    all_mail_include_spam: Boolean = false,
    all_mail_include_trash: Boolean = false,
    on_all_mail_scope_change: (Boolean, Boolean) -> Unit = { _, _ -> },
    category_unread: Map<String, Int> = emptyMap(),
    on_select_category: (String) -> Unit = {},
    alias_direction: String? = null,
    on_alias_direction_change: (String) -> Unit = {},
    select_back_enabled: Boolean = true,
    on_select_mode_change: (Boolean) -> Unit = {},
    on_list_settled: (List<String>) -> Unit = {},
) {
    val colors = AsterMaterial.colors
    val haptics = LocalHapticFeedback.current
    val list_state = org.astermail.android.ui.common.remember_session_lazy_list_state()
    val fast_scroll_drag = remember { org.astermail.android.ui.common.fast_scroll_drag_signal() }
    val scope = rememberCoroutineScope()
    val mail_vm: MailViewModel = hiltViewModel()
    val settings_vm: SettingsViewModel = shared_settings_view_model()
    val inbox_state by mail_vm.inbox_state.collectAsStateWithLifecycle()
    val attachment_ids by mail_vm.inbox_attachment_ids.collectAsStateWithLifecycle()
    val settings_state by settings_vm.state.collectAsStateWithLifecycle()
    val top_bar_identity = org.astermail.android.accounts.current_account_identity(settings_state.user, stored_account)
    val locked_data_vm: org.astermail.android.mail.LockedDataViewModel = hiltViewModel()
    val locked_data_state by locked_data_vm.state.collectAsStateWithLifecycle()
    var show_recover_data_dialog by remember { mutableStateOf(false) }
    val vault_notice_vm: org.astermail.android.auth.VaultNoticeViewModel = hiltViewModel()
    val vault_failed_accounts by vault_notice_vm.failed_accounts.collectAsStateWithLifecycle()
    val show_vault_open_banner = settings_state.user?.user_id in vault_failed_accounts
    val locked_data_preferences_loaded = settings_state.preferences != null &&
        (settings_state.preferences_authoritative || settings_state.preferences_locked)
    LaunchedEffect(locked_data_preferences_loaded) {
        if (locked_data_preferences_loaded) locked_data_vm.refresh()
    }
    val show_locked_data_banner = org.astermail.android.mail.should_show_locked_data_banner(
        status = locked_data_state.status,
        vault_unlocked = locked_data_state.vault_unlocked,
        preferences_loaded = locked_data_preferences_loaded,
        dismissed_signature = settings_state.preferences?.locked_data_banner_dismissed.orEmpty(),
    ) && locked_data_state.dismissed_signature != locked_data_state.status?.signature
    val external_accounts_vm: org.astermail.android.imports.ExternalAccountsViewModel = hiltViewModel()
    val external_accounts_state by external_accounts_vm.state.collectAsStateWithLifecycle()
    var external_account_banner_hidden by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(locked_data_preferences_loaded) {
        if (locked_data_preferences_loaded) external_accounts_vm.load()
    }
    val external_account_alerts = remember(
        external_accounts_state.health_loaded,
        external_accounts_state.accounts,
        external_accounts_state.decrypted,
        external_accounts_state.problem_since,
    ) {
        if (!external_accounts_state.health_loaded) {
            emptyList()
        } else {
            org.astermail.android.imports.external_account_alerts(
                records = org.astermail.android.imports.external_account_health_records(
                    accounts = external_accounts_state.accounts,
                    emails = external_accounts_state.decrypted.mapValues { it.value.email },
                    problem_since = external_accounts_state.problem_since,
                ),
                now = System.currentTimeMillis(),
            )
        }
    }
    val external_account_banner_dismissed =
        settings_state.preferences?.external_account_health_banner_dismissed.orEmpty()
    val show_external_account_banner = locked_data_preferences_loaded &&
        org.astermail.android.imports.should_show_external_account_banner(
            alerts = external_account_alerts,
            dismissed_signature = external_account_banner_dismissed,
        ) &&
        external_account_banner_hidden != org.astermail.android.imports.external_account_alert_signature(external_account_alerts)
    val external_account_problems_resolved = external_accounts_state.health_loaded &&
        external_accounts_state.accounts.none { it.id in external_accounts_state.problem_since }
    LaunchedEffect(
        external_account_problems_resolved,
        external_account_banner_dismissed,
        settings_state.preferences_authoritative,
    ) {
        val prefs = settings_state.preferences
        if (
            external_account_problems_resolved &&
            external_account_banner_dismissed.isNotEmpty() &&
            settings_state.preferences_authoritative &&
            prefs != null
        ) {
            settings_vm.save_preferences(prefs.copy(external_account_health_banner_dismissed = ""))
        }
    }
    val sender_alias_backfill_status by mail_vm.sender_alias_backfill_status.collectAsStateWithLifecycle()
    val alias_sent_visible = alias_direction != null &&
        alias_direction != org.astermail.android.mail.alias_direction_received
    LaunchedEffect(alias_sent_visible, settings_state.aliases, settings_state.ghost_aliases) {
        if (!alias_sent_visible) return@LaunchedEffect
        val hash_by_address = buildMap {
            settings_state.aliases
                .filterNot { it.decryption_failed || it.alias_address_hash.isBlank() }
                .forEach { put(it.address.trim().lowercase(), it.alias_address_hash) }
            settings_state.ghost_aliases
                .filterNot { it.decryption_failed || it.decrypted_address.isBlank() || it.alias_address_hash.isBlank() }
                .forEach { put(it.decrypted_address.trim().lowercase(), it.alias_address_hash) }
        }
        mail_vm.start_sender_alias_backfill(hash_by_address)
    }
    var sender_alias_backfill_seen_running by remember { mutableStateOf(false) }
    LaunchedEffect(sender_alias_backfill_status, current_folder) {
        when (sender_alias_backfill_status) {
            org.astermail.android.mail.MailRepository.SenderAliasBackfillStatus.running ->
                sender_alias_backfill_seen_running = true
            org.astermail.android.mail.MailRepository.SenderAliasBackfillStatus.done -> {
                if (sender_alias_backfill_seen_running) {
                    sender_alias_backfill_seen_running = false
                    if (alias_sent_visible) mail_vm.load_inbox(current_folder, force = true)
                }
            }
            else -> sender_alias_backfill_seen_running = false
        }
    }
    val haptic_enabled = settings_state.preferences?.haptic_enabled ?: true
    val tactile = org.astermail.android.design.remember_haptic()
    val action_feedback: (String) -> Unit = remember(tactile, haptic_enabled) {
        { action ->
            if (haptic_enabled) {
                tactile(
                    if (is_removing_swipe_action(action)) {
                        org.astermail.android.design.aster_haptic.confirm
                    } else {
                        org.astermail.android.design.aster_haptic.tick
                    },
                )
            }
        }
    }
    val context_for_prefs = LocalContext.current
    val plan_prefs = remember { context_for_prefs.getSharedPreferences("aster_plan", android.content.Context.MODE_PRIVATE) }
    val initial_paid = remember { plan_prefs.getBoolean("has_paid", false) }
    val initial_plan_known = remember { plan_prefs.getBoolean("plan_known", false) }
    var cached_paid by rememberSaveable { mutableStateOf(initial_paid) }
    var plan_known by rememberSaveable { mutableStateOf(initial_plan_known) }
    var fresh_check_complete by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { settings_vm.load_subscription(force = false) }
    val lock_vm_for_review: org.astermail.android.security.AppLockViewModel = hiltViewModel()
    val is_locked_for_review by lock_vm_for_review.store.is_locked.collectAsStateWithLifecycle()
    val review_prefs = settings_state.preferences
    val review_prompt_done = review_prefs?.review_prompt_android_done ?: true
    LaunchedEffect(is_locked_for_review, settings_state.preferences_authoritative, review_prompt_done) {
        if (is_locked_for_review) return@LaunchedEffect
        if (!settings_state.preferences_authoritative || review_prompt_done) return@LaunchedEffect
        if (review_prefs == null) return@LaunchedEffect
        if (!org.astermail.android.billing.ReviewPrompt.should_request(context_for_prefs)) {
            return@LaunchedEffect
        }

        kotlinx.coroutines.delay(REVIEW_PROMPT_SETTLE_MS)

        val activity = context_for_prefs.review_prompt_activity() ?: return@LaunchedEffect

        org.astermail.android.billing.ReviewPrompt.mark_done(context_for_prefs)
        settings_vm.save_preferences(review_prefs.copy(review_prompt_android_done = true))
        org.astermail.android.billing.PlayReview.request(activity)
    }
    LaunchedEffect(Unit) {
        settings_vm.refresh_cached_preferences()
        settings_vm.load_preferences()
    }
    LaunchedEffect(settings_state.subscription, settings_state.is_loading) {
        val sub = settings_state.subscription
        if (sub != null) {
            val paid = (sub.effective_price_cents) > 0 &&
                sub.status !in setOf("canceled", "cancelled", "incomplete_expired", "unpaid")
            if (paid != cached_paid || !plan_known) {
                cached_paid = paid
                plan_known = true
                plan_prefs.edit().putBoolean("has_paid", paid).putBoolean("plan_known", true).apply()
            }
            fresh_check_complete = true
        } else if (!settings_state.is_loading && plan_known) {
            fresh_check_complete = true
        }
    }
    val has_paid_plan = cached_paid ||
        ((settings_state.subscription?.effective_price_cents ?: 0) > 0 &&
            settings_state.subscription?.status !in setOf("canceled", "cancelled", "incomplete_expired", "unpaid"))
    val show_upgrade_button = plan_known && fresh_check_complete && !has_paid_plan
    val low_network_on = org.astermail.android.network.low_network_active()
    val billing_vm: org.astermail.android.billing.BillingViewModel = org.astermail.android.billing.billing_view_model()
    val billing_state by billing_vm.state.collectAsStateWithLifecycle()
    val banner_context = LocalContext.current
    LaunchedEffect(billing_state.portal_url) {
        val url = billing_state.portal_url ?: return@LaunchedEffect
        org.astermail.android.billing.open_billing_tab(banner_context, url)
        billing_vm.consume_portal_url()
    }
    val payment_failed_due = settings_state.subscription?.let { sub ->
        org.astermail.android.billing.payment_failed_due_date(
            status = sub.status,
            payment_failed_at = sub.payment_failed_at,
            grace_period_end = sub.grace_period_end,
            current_period_end = sub.current_period_end,
            cancel_at_period_end = sub.cancel_at_period_end,
            pay_url = sub.pay_url,
        )
    }
    val show_payment_failed_banner = payment_failed_due != null
    val pay_now_blocked = org.astermail.android.billing.remember_play_install() ||
        org.astermail.android.billing.is_crypto_provider(settings_state.subscription?.payment_provider)
    val pay_now_url = org.astermail.android.billing.overdue_invoice_pay_url(
        payment_failed_due,
        settings_state.subscription?.pay_url,
    )?.takeUnless { pay_now_blocked }
    val open_pay_now = org.astermail.android.ui.common.remember_pay_now_opener {
        settings_vm.load_subscription(force = true)
        billing_vm.load_subscription()
    }
    val renewal_approval_url = org.astermail.android.billing.payment_approval_url(
        settings_state.subscription,
        payment_failed = payment_failed_due != null,
    )
    val storage_nudge_used = settings_state.storage?.used_bytes?.takeIf { it > 0L }
        ?: inbox_state.stats?.storage_used_bytes ?: 0L
    val storage_nudge_total = settings_state.storage?.total_bytes?.takeIf { it > 0L }
        ?: inbox_state.stats?.storage_total_bytes ?: 0L
    val storage_nudge_pct = storage_nudge_percent(storage_nudge_used, storage_nudge_total)
    val storage_nudge_level = storage_nudge_tier(storage_nudge_pct)
    val storage_nudge_account = settings_state.user?.user_id
    val storage_nudge_prefs = remember {
        context_for_prefs.getSharedPreferences(STORAGE_NUDGE_PREFS, android.content.Context.MODE_PRIVATE)
    }
    var storage_nudge_stored by remember(storage_nudge_account) {
        mutableStateOf(storage_nudge_prefs.getString(storage_nudge_dismiss_key(storage_nudge_account), null))
    }
    val show_storage_nudge = storage_nudge_level != null &&
        storage_nudge_account != null &&
        !is_storage_nudge_dismissed(storage_nudge_stored, storage_nudge_level, System.currentTimeMillis())
    val family_invite = org.astermail.android.ui.family.family_invite_notice_host(current_folder == "inbox")
    val found_us = org.astermail.android.ui.survey.found_us_host(
        account_id = settings_state.user?.user_id,
        is_blocked = show_payment_failed_banner || renewal_approval_url != null || show_storage_nudge || show_vault_open_banner || show_locked_data_banner || show_external_account_banner || family_invite.is_visible,
    )
    val two_factor_reminder = org.astermail.android.ui.onboarding.two_factor_banner_host(
        account_id = settings_state.user?.user_id,
        is_blocked = current_folder != "inbox" || found_us.is_banner_visible || show_payment_failed_banner || renewal_approval_url != null || family_invite.is_visible,
        settings_vm = settings_vm,
        on_turn_on = on_open_two_factor,
    )
    val storage_nudge_text = storage_nudge_text_for(
        show_storage_nudge, storage_nudge_used, storage_nudge_total, settings_state, billing_vm, billing_state,
    )
    LaunchedEffect(Unit) { billing_vm.load_onboarding_checklist(force = false) }
    val onboarding = billing_state.onboarding
    val onboarding_prefs = remember {
        context_for_prefs.getSharedPreferences("aster_onboarding", android.content.Context.MODE_PRIVATE)
    }
    var install_app_done by rememberSaveable {
        mutableStateOf(onboarding_prefs.getBoolean(ONBOARDING_INSTALL_APP_DONE_KEY, false))
    }
    val onboarding_tasks = remember(onboarding?.tasks, install_app_done) {
        val raw = onboarding?.tasks.orEmpty()
        if (install_app_done && raw.containsKey("install_app")) {
            raw + ("install_app" to true)
        } else {
            raw
        }
    }
    var tutorial_list_collapsed by rememberSaveable {
        mutableStateOf(
            onboarding_prefs.getBoolean(org.astermail.android.ui.common.tutorial_list_collapsed_key, false),
        )
    }
    val onboarding_progress = remember(onboarding_tasks) {
        org.astermail.android.ui.common.tutorial_list_progress_of(onboarding_tasks)
    }
    val onboarding_active = org.astermail.android.ui.common.tutorial_list_is_active(
        is_loaded = onboarding != null,
        is_dismissed = onboarding?.dismissed_at != null,
        progress = onboarding_progress,
    )
    val show_onboarding_checklist = current_folder == "inbox" &&
        org.astermail.android.ui.common.tutorial_list_visible(
            is_active = onboarding_active,
            progress = onboarding_progress,
        )
    val onboarding_task_context = LocalContext.current
    val on_onboarding_task: (String) -> Unit = { key ->
        when (onboarding_task_destination_for(key)) {
            onboarding_task_destination.recovery_email -> on_open_recovery_email()
            onboarding_task_destination.import_mail -> on_open_import()
            onboarding_task_destination.compose -> on_compose()
            onboarding_task_destination.download_page -> {
                val opened = org.astermail.android.ui.common.open_external_url(
                    onboarding_task_context,
                    onboarding_download_url,
                )
                if (opened) {
                    install_app_done = true
                    onboarding_prefs.edit().putBoolean(ONBOARDING_INSTALL_APP_DONE_KEY, true).apply()
                }
            }
            onboarding_task_destination.settings -> on_open_settings()
        }
    }
    val prefetch_context = LocalContext.current
    val toast_context = LocalContext.current

    failed_send_dialog(mail_vm)

    val locked_data_context = LocalContext.current
    LaunchedEffect(locked_data_vm) {
        locked_data_vm.outcomes.collect { outcome ->
            val unlocked_some = outcome == org.astermail.android.mail.LockedDataRecoveryOutcome.SUCCESS ||
                outcome == org.astermail.android.mail.LockedDataRecoveryOutcome.PARTIAL
            if (unlocked_some) {
                settings_vm.load_aliases(force = true)
                mail_vm.reload_after_key_recovery()
            }
            if (outcome == org.astermail.android.mail.LockedDataRecoveryOutcome.SUCCESS) {
                show_recover_data_dialog = false
                org.astermail.android.ui.common.app_toast.show(
                    locked_data_context.getString(R.string.recover_data_success),
                )
            }
        }
    }
    if (show_recover_data_dialog) {
        recover_data_dialog(
            is_recovering = locked_data_state.recovering,
            outcome = locked_data_state.last_outcome,
            on_recover = { password -> locked_data_vm.recover(password) },
            on_recover_with_code = { code -> locked_data_vm.recover_with_code(code) },
            on_clear_outcome = { locked_data_vm.clear_outcome() },
            on_dismiss = {
                show_recover_data_dialog = false
                locked_data_vm.clear_outcome()
            },
        )
    }
    mail_toast_events(mail_vm)
    batch_action_toast(mail_vm)

    val lifecycle_owner = LocalLifecycleOwner.current
    DisposableEffect(lifecycle_owner) {
        var was_backgrounded = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                was_backgrounded = true
                return@LifecycleEventObserver
            }
            if (event == Lifecycle.Event.ON_RESUME) {
                if (!was_backgrounded) return@LifecycleEventObserver
                was_backgrounded = false
                settings_vm.load_preferences()
                settings_vm.reload_labels_from_sync()
                settings_vm.reload_tags_from_sync()
                settings_vm.load_subscription(force = false)
                mail_vm.refresh_on_resume(current_folder)
                billing_vm.load_onboarding_checklist(force = false)
            }
        }
        lifecycle_owner.lifecycle.addObserver(observer)
        onDispose { lifecycle_owner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(current_folder) {
        mail_vm.load_inbox(current_folder)
        mail_vm.load_stats(force = false)
        settings_vm.load_tags(force = false)
    }

    val attachment_ids_key = remember(inbox_state.items) {
        inbox_state.items.filterNot { it.has_attachments }.map { it.id }
    }
    LaunchedEffect(attachment_ids_key) {
        if (attachment_ids_key.isNotEmpty()) {
            mail_vm.resolve_inbox_attachment_flags(attachment_ids_key)
        }
    }

    val is_all_mail_view = is_all_mail_folder(current_folder)
    val chip_name_inbox = folder_display_name("inbox")
    val chip_name_sent = folder_display_name("sent")
    val chip_name_drafts = folder_display_name("drafts")
    val chip_name_archive = folder_display_name("archive")
    val chip_name_scheduled = folder_display_name("scheduled")
    val chip_name_trash = stringResource(R.string.folder_trash)
    val chip_name_spam = stringResource(R.string.folder_spam)
    val system_folder_chip_names = remember(
        chip_name_inbox,
        chip_name_sent,
        chip_name_drafts,
        chip_name_archive,
        chip_name_scheduled,
        chip_name_trash,
        chip_name_spam,
    ) {
        mapOf(
            "inbox" to chip_name_inbox,
            "sent" to chip_name_sent,
            "drafts" to chip_name_drafts,
            "archive" to chip_name_archive,
            "scheduled" to chip_name_scheduled,
            "trash" to chip_name_trash,
            "spam" to chip_name_spam,
        )
    }
    val all_mail_folder_chip: ((org.astermail.android.mail.InboxItem) -> list_folder_chip?)? =
        if (!is_all_mail_view) null else { item ->
            val neutral = Color(0xFF64748B)
            when {
                item.is_trashed -> list_folder_chip(
                    name = system_folder_chip_names.getValue("trash"),
                    icon = "trash",
                    color = Color(0xFFEF4444),
                )
                item.is_spam -> list_folder_chip(
                    name = system_folder_chip_names.getValue("spam"),
                    icon = "warning",
                    color = Color(0xFFF59E0B),
                )
                else -> {
                    val custom = settings_state.labels.firstOrNull { label ->
                        label.folder_type == "folder" &&
                            label.label_token in item.labels &&
                            !org.astermail.android.folders.requires_unlock(label) &&
                            org.astermail.android.labels.readable_label_name(label) != null
                    }
                    if (custom != null) {
                        list_folder_chip(
                            name = custom.encrypted_name.orEmpty(),
                            icon = if (org.astermail.android.folders.is_folder_protected(custom)) "lock" else "folder",
                            color = custom.encrypted_color
                                ?.takeIf { it.startsWith("#") }
                                ?.let { org.astermail.android.design.parse_hex_color_safe(it) }
                                ?: neutral,
                        )
                    } else {
                        val folder_id = detail_system_folder_id(item)
                        val icon = when (folder_id) {
                            "sent" -> "send"
                            "drafts" -> "draft"
                            "archive" -> "archive"
                            "scheduled" -> "clock"
                            else -> "inbox"
                        }
                        list_folder_chip(
                            name = system_folder_chip_names[folder_id] ?: folder_id,
                            icon = icon,
                            color = neutral,
                        )
                    }
                }
            }
        }
    val archived_chip_name = stringResource(R.string.archived)
    val state_matches_folder = inbox_state.current_folder == current_folder
    val api_cache_key = inbox_memory_key(settings_state.user?.user_id?.toString().orEmpty(), current_folder)
    val api_email_cache = remember(api_cache_key) { inbox_email_cache_store.for_key(api_cache_key) }
    val api_items = inbox_state.items
    val api_tags = settings_state.tags
    val api_labels = settings_state.labels
    val api_attachment_ids = attachment_ids
    val api_hidden_tag_token = current_tag_token(current_folder)
    val api_signature = listOf<Any?>(
        api_tags,
        api_labels,
        current_folder,
        archived_chip_name,
        is_all_mail_view,
        System.identityHashCode(toast_context),
    )
    val api_effective: (org.astermail.android.mail.InboxItem) -> org.astermail.android.mail.InboxItem = {
        if (!it.has_attachments && it.id in api_attachment_ids) it.copy(has_attachments = true) else it
    }
    val api_folder_chip = all_mail_folder_chip
    val api_folder = current_folder
    val api_to_email: (org.astermail.android.mail.InboxItem) -> Email = {
        inbox_item_to_email(
            it,
            api_tags,
            folder_chip = api_folder_chip?.invoke(it)
                ?: archived_folder_chip(api_folder, it.is_archived, archived_chip_name),
            context = toast_context,
            hidden_tag_token = api_hidden_tag_token,
        )
    }
    val api_seed_cold_allowed = remember { booleanArrayOf(true) }
    val api_seed = remember(current_folder, state_matches_folder, api_email_cache) {
        if (!state_matches_folder) {
            null
        } else {
            val seeded = if (api_seed_cold_allowed[0]) {
                api_email_cache.convert(api_items, api_signature, api_effective, api_to_email)
            } else {
                api_email_cache.peek(api_items, api_signature, api_effective)
            }
            seeded?.let { inbox_email_result(current_folder, it, api_email_cache.ids_signature_of(it)) }
        }
    }
    SideEffect { api_seed_cold_allowed[0] = false }
    val api_produced by androidx.compose.runtime.produceState<inbox_email_result?>(
        api_seed,
        api_email_cache,
        api_items,
        api_tags,
        api_attachment_ids,
        api_labels,
        current_folder,
        state_matches_folder,
        archived_chip_name,
    ) {
        if (!state_matches_folder) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            val converted = api_email_cache.convert(api_items, api_signature, api_effective, api_to_email)
            inbox_email_result(api_folder, converted, api_email_cache.ids_signature_of(converted))
        }
    }
    val api_result: inbox_email_result? = when {
        !state_matches_folder -> null
        api_produced?.folder == current_folder -> api_produced
        api_seed?.folder == current_folder -> api_seed
        else -> null
    }
    val api_emails: List<Email>? = api_result?.emails
    val emails = remember {
        mutableStateListOf<Email>().apply { api_emails?.let { cached -> addAll(cached) } }
    }
    val previous_api_emails = remember { mutableMapOf<String, Email>() }
    val local_read_mutations = remember { mutableMapOf<String, Long>() }
    val local_star_mutations = remember { mutableMapOf<String, Long>() }
    fun note_read_mutation(id: String) {
        local_read_mutations[id] = android.os.SystemClock.uptimeMillis()
    }
    fun note_star_mutation(id: String) {
        local_star_mutations[id] = android.os.SystemClock.uptimeMillis()
    }
    var emails_folder by remember { mutableStateOf(current_folder) }
    LaunchedEffect(current_folder) {
        if (emails_folder != current_folder) {
            emails.clear()
            previous_api_emails.clear()
            local_read_mutations.clear()
            local_star_mutations.clear()
            emails_folder = current_folder
        }
    }
    LaunchedEffect(api_emails) {
        if (api_emails == null) return@LaunchedEffect
        val current = emails.toList()
        val now_ms = android.os.SystemClock.uptimeMillis()
        local_read_mutations.entries.removeAll { now_ms - it.value > LOCAL_READ_MUTATION_TTL_MS }
        local_star_mutations.entries.removeAll { now_ms - it.value > LOCAL_READ_MUTATION_TTL_MS }
        val sticky_read_ids = local_read_mutations.keys.toSet()
        val sticky_star_ids = local_star_mutations.keys.toSet()
        val previous_snapshot = HashMap(previous_api_emails)
        val target = withContext(Dispatchers.Default) {
            val by_id = HashMap<String, Email>(current.size)
            current.forEach { by_id.putIfAbsent(it.id, it) }
            val merged = api_emails.map { server ->
                val local = by_id[server.id] ?: return@map server
                val previous = previous_snapshot[server.id] ?: return@map server
                val is_read = if (previous.is_read == server.is_read && server.id in sticky_read_ids) local.is_read else server.is_read
                val is_starred = if (previous.is_starred == server.is_starred && server.id in sticky_star_ids) {
                    local.is_starred
                } else {
                    server.is_starred
                }
                if (is_read == server.is_read && is_starred == server.is_starred) {
                    server
                } else {
                    server.copy(is_read = is_read, is_starred = is_starred)
                }
            }
            reconciled_email_rows(current, merged)
        }
        previous_api_emails.clear()
        api_emails.forEach { previous_api_emails[it.id] = it }
        if (same_email_rows(emails, current)) {
            apply_email_rows(emails, target)
        } else {
            reconcile_email_rows(emails, target)
        }
    }
    val is_refreshing = inbox_state.is_refreshing
    var sort_mode_user_set by rememberSaveable { mutableStateOf(false) }
    var sort_mode by rememberSaveable { mutableStateOf(InboxSortMode.newest) }
    var select_mode by remember { mutableStateOf(false) }
    var select_all_active by remember { mutableStateOf(false) }
    var select_all_loading by remember { mutableStateOf(false) }
    var scope_selection_confirmed by remember { mutableStateOf(false) }
    val selected_ids = remember { mutableStateListOf<String>() }
    var empty_folder_pending by remember { mutableStateOf<empty_folder_action?>(null) }
    var show_discard_drafts_dialog by remember { mutableStateOf(false) }
    var selection_confirm_pending by remember { mutableStateOf<String?>(null) }
    var quick_delete_old_pending by remember { mutableStateOf<quick_delete_target?>(null) }
    var show_bulk_delete_permanent_dialog by remember { mutableStateOf(false) }
    var bulk_delete_permanent_is_scope by remember { mutableStateOf(false) }
    var show_selection_overflow by remember { mutableStateOf(false) }
    var pending_inbox_block_sender by remember { mutableStateOf<String?>(null) }
    var scheduled_sheet_item by remember { mutableStateOf<org.astermail.android.mail.InboxItem?>(null) }
    var show_bulk_folder_sheet by remember { mutableStateOf(false) }
    var show_bulk_label_sheet by remember { mutableStateOf(false) }
    var show_bulk_category_sheet by remember { mutableStateOf(false) }
    var show_bulk_snooze_sheet by remember { mutableStateOf(false) }
    var swipe_snooze_ids by remember { mutableStateOf<List<String>>(emptyList()) }
    var swipe_folder_ids by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(settings_state.preferences?.selection_toolbar_actions) {
        val raw = settings_state.preferences?.selection_toolbar_actions
        if (raw != null) {
            cache_selection_toolbar_actions(context_for_prefs, parse_selection_toolbar_actions(raw))
        }
    }
    val selection_toolbar_slots = remember(select_mode, settings_state.preferences?.selection_toolbar_actions) {
        load_selection_toolbar_actions(context_for_prefs)
    }
    var confirm_action_pending by remember { mutableStateOf<String?>(null) }
    var confirm_item_ids_pending by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirm_thread_id_pending by remember { mutableStateOf<String?>(null) }
    var swipe_reset_thread_id by remember { mutableStateOf<String?>(null) }
    var swipe_reset_nonce by remember { mutableIntStateOf(0) }

    val scrolled_elevation by remember(list_state) {
        derivedStateOf {
            list_state.firstVisibleItemScrollOffset > 0 || list_state.firstVisibleItemIndex > 0
        }
    }

    val sticky_participants = remember(current_folder) { mutableMapOf<String, List<Pair<String, String>>>() }
    val count_corrections by mail_vm.thread_count_corrections.collectAsStateWithLifecycle()

    val categories_enabled = current_folder == "inbox" &&
        (settings_state.preferences?.inbox_categories_enabled ?: true)
    val active_category = inbox_category
    val emails_fingerprint_state = remember { mutableIntStateOf(0) }
    val emails_fingerprint_baseline = remember { arrayOf(email_rows_snapshot(emails.toList())) }
    LaunchedEffect(emails) {
        snapshotFlow { email_rows_snapshot(emails.toList()) }
            .collect { snapshot ->
                if (snapshot != emails_fingerprint_baseline[0]) {
                    emails_fingerprint_baseline[0] = snapshot
                    emails_fingerprint_state.intValue += 1
                }
            }
    }
    val emails_fingerprint = emails_fingerprint_state.intValue
    val plan_vm_categories: org.astermail.android.billing.PlanLimitsViewModel = hiltViewModel()
    val plan_state_categories by plan_vm_categories.state.collectAsStateWithLifecycle()
    val custom_category_limit =
        plan_state_categories.limits?.limits?.get("max_custom_categories")?.limit ?: -1
    val active_tabs = remember(
        settings_state.preferences?.enabled_categories,
        settings_state.preferences?.custom_categories,
        custom_category_limit,
    ) {
        val prefs = settings_state.preferences
        if (prefs == null) {
            org.astermail.android.mail.CATEGORY_TABS
        } else {
            org.astermail.android.mail.active_category_tabs(
                prefs.enabled_categories,
                org.astermail.android.mail.sanitize_custom_categories(prefs.custom_categories),
                custom_category_limit,
            )
        }
    }
    val label_custom_categories = settings_state.preferences?.custom_categories
    val label_customs = remember(label_custom_categories) {
        org.astermail.android.mail.sanitize_custom_categories(label_custom_categories.orEmpty())
    }
    val active_category_label = if (categories_enabled) {
        org.astermail.android.mail.category_entries(active_tabs, label_customs)
            .firstOrNull { it.id == active_category }
            ?.label
    } else {
        null
    }
    var active_filter by rememberSaveable { mutableStateOf(inbox_filter_all) }
    val filter_active = active_filter != inbox_filter_all
    val tools_visible = show_inbox_tools()
    LaunchedEffect(tools_visible) {
        if (!tools_visible) active_filter = inbox_filter_all
    }
    val wanted_read_filter = org.astermail.android.mail.effective_read_filter(
        current_folder,
        read_filter_for_inbox_filter(active_filter),
    )
    val server_filtered = inbox_state.read_filter != org.astermail.android.mail.ListReadFilter.all
    LaunchedEffect(wanted_read_filter, current_folder, inbox_state.current_folder, inbox_state.read_filter) {
        if (inbox_state.current_folder == current_folder && inbox_state.read_filter != wanted_read_filter) {
            mail_vm.set_read_filter(wanted_read_filter)
        }
    }
    val grouping_enabled = settings_state.preferences?.conversation_grouping != false
    val initial_tab_rows = remember {
        if (emails.isEmpty()) {
            TabThreadRows(emptyMap(), emptyMap())
        } else {
            val source = emails.toList()
            inbox_tab_rows_store.matching(
                key = api_cache_key,
                source = source,
                categories_enabled = categories_enabled,
                active_tabs = active_tabs,
                sort_mode = sort_mode,
                grouping_enabled = grouping_enabled,
                count_corrections = count_corrections,
            ) ?: build_tab_thread_rows(
                emails = source,
                categories_enabled = categories_enabled,
                active_tabs = active_tabs,
                sort_mode = sort_mode,
                sticky_participants = HashMap(sticky_participants),
                grouping_enabled = grouping_enabled,
                count_corrections = count_corrections,
            ).also { built ->
                inbox_tab_rows_store.put(
                    api_cache_key,
                    inbox_tab_rows_snapshot(
                        source = source,
                        categories_enabled = categories_enabled,
                        active_tabs = active_tabs,
                        sort_mode = sort_mode,
                        grouping_enabled = grouping_enabled,
                        count_corrections = count_corrections,
                        rows = built,
                    ),
                )
            }
        }
    }
    var tab_rows by remember { mutableStateOf(initial_tab_rows) }
    val threads = tab_rows_for(tab_rows, categories_enabled, active_category)
    val current_tab_filter by rememberUpdatedState(
        inbox_tab_filter(categories_enabled, active_category, active_tabs),
    )
    var threads_pending by remember {
        mutableStateOf(tab_rows_for(initial_tab_rows, categories_enabled, active_category).isEmpty())
    }
    var threads_folder by remember { mutableStateOf(current_folder) }
    var threads_source_ids by remember {
        mutableStateOf(api_result?.ids_signature ?: email_ids_signature(emails))
    }
    val loaded_ids_signature = api_result?.ids_signature
    val thread_gate = remember { InboxThreadGate() }
    val category_only = thread_gate.observe(current_folder, active_category, emails_fingerprint)
    LaunchedEffect(
        current_folder,
        api_cache_key,
        emails_fingerprint,
        categories_enabled,
        active_tabs,
        sort_mode,
        count_corrections,
        grouping_enabled,
    ) {
        threads_pending = true
        if (threads_folder != current_folder) {
            tab_rows = TabThreadRows(emptyMap(), emptyMap())
            threads_folder = current_folder
        }
        val snapshot = emails.toList()
        val sticky_snapshot = HashMap(sticky_participants)
        val rows_key = api_cache_key
        val hint_category = active_category
        val built = withContext(Dispatchers.Default) {
            val rows = build_tab_thread_rows(
                emails = snapshot,
                categories_enabled = categories_enabled,
                active_tabs = active_tabs,
                sort_mode = sort_mode,
                sticky_participants = sticky_snapshot,
                grouping_enabled = grouping_enabled,
                count_corrections = count_corrections,
            )
            inbox_tab_rows_store.put(
                rows_key,
                inbox_tab_rows_snapshot(
                    source = snapshot,
                    categories_enabled = categories_enabled,
                    active_tabs = active_tabs,
                    sort_mode = sort_mode,
                    grouping_enabled = grouping_enabled,
                    count_corrections = count_corrections,
                    rows = rows,
                ),
            )
            val hints_added = inbox_order_patterns_ready && prime_inbox_order_hints(
                tab_rows_for(rows, categories_enabled, hint_category).map { it.newest },
                INBOX_HINT_PRIME_ROWS,
            )
            inbox_built_rows(rows, email_ids_signature(snapshot), hints_added)
        }
        val computed = built.rows
        sticky_participants.keys.retainAll(computed.participants.keys)
        sticky_participants.putAll(computed.participants)
        tab_rows = computed
        threads_source_ids = built.ids_signature
        threads_pending = false
        if (built.hints_added) inbox_order_hint_version.intValue += 1
    }

    val prefs_sort_oldest_first = settings_state.preferences
        ?.takeIf { settings_state.preferences_authoritative || settings_state.preferences_cached }
        ?.let { org.astermail.android.api.preferences.resolve_inbox_sort_oldest_first(it) }

    LaunchedEffect(sort_mode, sort_mode_user_set, prefs_sort_oldest_first) {
        if (!sort_mode_user_set && prefs_sort_oldest_first == null) return@LaunchedEffect
        val oldest = if (sort_mode_user_set) {
            sort_mode == InboxSortMode.oldest
        } else {
            prefs_sort_oldest_first == true
        }
        mail_vm.set_list_order(if (oldest) "asc" else null)
    }

    LaunchedEffect(settings_state.preferences?.inbox_page_size) {
        val prefs_page_size = settings_state.preferences?.inbox_page_size ?: return@LaunchedEffect
        mail_vm.set_page_size(prefs_page_size)
    }

    val scroll_scope_key = "$sort_mode|$current_folder|${if (categories_enabled) active_category else ""}"
    val scroll_scope = remember_inbox_scroll_scope(mail_vm, list_state, scroll_scope_key, scroll_top_token)
    var pending_scroll_reset by scroll_scope::pending_reset
    var scroll_restore_active by scroll_scope::restore_active
    var animated_scope_key by remember { mutableStateOf(scroll_scope_key) }
    val list_items_animate = inbox_list_items_animate(scroll_scope_key, animated_scope_key, pending_scroll_reset)
    LaunchedEffect(scroll_scope_key, pending_scroll_reset) {
        if (pending_scroll_reset) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        animated_scope_key = scroll_scope_key
    }
    LaunchedEffect(pending_scroll_reset, threads.firstOrNull()?.thread_id, threads.size) {
        if (pending_scroll_reset && threads.isNotEmpty() && !scroll_restore_active) {
            list_state.scrollToItem(0)
            pending_scroll_reset = false
        }
    }

    val loaded_unread_threads = remember(threads) { threads.count { it.has_unread } }

    LaunchedEffect(prefs_sort_oldest_first) {
        if (!sort_mode_user_set) {
            sort_mode = if (prefs_sort_oldest_first == true) {
                InboxSortMode.oldest
            } else {
                InboxSortMode.newest
            }
        }
    }

    val folder_count = when (current_folder) {
        "inbox" -> if (categories_enabled && category_unread.isNotEmpty()) {
            category_unread[active_category] ?: 0
        } else {
            inbox_state.stats?.unread ?: 0
        }
        "drafts" -> inbox_state.stats?.drafts ?: 0
        "scheduled" -> inbox_state.stats?.scheduled ?: 0
        else -> folder_badge_count(
            server_count = folder_unread_counts[current_folder]?.takeUnless {
                current_folder == "spam" || current_folder == "trash"
            },
            loaded_unread = loaded_unread_threads,
            current_rows = inbox_state.current_folder == current_folder && threads_folder == current_folder &&
                !threads_pending && !filter_active && !server_filtered && !inbox_state.has_more &&
                !inbox_state.is_loading && !inbox_state.initial && !inbox_state.cache_pending &&
                inbox_state.error == null && threads_source_ids == loaded_ids_signature,
        )
    }
    val folder_total = when (current_folder) {
        "inbox" -> inbox_state.stats?.inbox ?: 0
        "sent" -> inbox_state.stats?.sent ?: 0
        "drafts" -> inbox_state.stats?.drafts ?: 0
        "starred" -> inbox_state.stats?.starred ?: 0
        "archive" -> inbox_state.stats?.archived ?: 0
        "scheduled" -> inbox_state.stats?.scheduled ?: 0
        "spam" -> inbox_state.stats?.spam ?: 0
        "trash" -> inbox_state.stats?.trash ?: 0
        else -> if (mail_vm.folder_supports_scope_selection(current_folder)) {
            inbox_state.total
        } else {
            0
        }
    }
    val listed_threads = remember(threads, filter_active, active_filter) {
        if (filter_active) {
            threads.filter { thread_matches_inbox_filter(it, active_filter) }
        } else {
            threads
        }
    }
    val date_state = remember_inbox_date_state(
        listed = listed_threads,
        enabled = settings_state.preferences?.show_date_headers == true,
        folder = current_folder,
        sort_mode = sort_mode,
        scope = "$current_folder|${if (categories_enabled) active_category else ""}",
    )
    val visible_threads = date_state.visible
    val list_entries = date_state.entries
    LaunchedEffect(listed_threads) {
        val hints_added = withContext(Dispatchers.Default) {
            precompute_inbox_order_hints(listed_threads.map { it.newest })
        }
        if (hints_added) inbox_order_hint_version.intValue += 1
    }
    val visible_has_unread = remember(listed_threads) { listed_threads.any { it.has_unread } }
    val folder_has_unread = org.astermail.android.mail.mark_all_has_unread(
        filter_active = mark_all_uses_loaded_rows(filter_active, categories_enabled),
        loaded_has_unread = visible_has_unread,
        server_unread_count = mark_all_unread_count(current_folder, inbox_state.stats?.unread, folder_unread_counts),
    )
    val top_thread_key = visible_threads.firstOrNull()?.thread_id
    val latest_visible_threads by rememberUpdatedState(visible_threads)
    inbox_scroll_anchor_effects(
        scope = scroll_scope,
        mail_vm = mail_vm,
        list_state = list_state,
        scroll_scope_key = scroll_scope_key,
        visible_thread_ids = remember(visible_threads) { visible_threads.map { it.thread_id } },
        fast_scroll_dragging = { fast_scroll_drag.dragging },
    )
    val visible_order_ids = remember(visible_threads) { visible_threads.map { it.newest.id } }
    LaunchedEffect(visible_order_ids) {
        mail_vm.set_visible_order(visible_order_ids)
    }

    val latest_on_list_settled by rememberUpdatedState(on_list_settled)
    LaunchedEffect(list_state) {
        snapshotFlow {
            list_settle_key(
                scrolling = list_state.isScrollInProgress,
                fast_scroll_dragging = fast_scroll_drag.dragging,
                first_visible_index = list_state.firstVisibleItemIndex,
                row_count = latest_visible_threads.size,
            )
        }.distinctUntilChanged().collectLatest { settle_key ->
            if (settle_key == null) return@collectLatest
            kotlinx.coroutines.delay(LIST_SETTLE_DELAY_MS)
            val rows = latest_visible_threads
            val by_key = HashMap<Any, String>(rows.size)
            val visible = list_state.layoutInfo.visibleItemsInfo
            val wanted = HashSet<Any>(visible.size)
            for (item in visible) wanted.add(item.key)
            for (row in rows) if (row.thread_id in wanted) by_key[row.thread_id] = row.newest.id
            val ids = visible.mapNotNull { by_key[it.key] }
            mail_vm.note_visible_rows(ids)
            if (ids.isNotEmpty()) latest_on_list_settled(ids)
        }
    }

    LaunchedEffect(select_all_active, scope_selection_confirmed, visible_order_ids) {
        if (select_all_active && scope_selection_confirmed) {
            selected_ids.clear()
            selected_ids.addAll(listed_threads.map { it.thread_id })
        }
    }

    val scope_selection = scope_selection_allowed(select_all_active, filter_active) &&
        scope_selection_confirmed &&
        mail_vm.folder_supports_scope_selection(current_folder)
    val selection_count = scope_selection_count(scope_selection, folder_total, selected_ids.size)
    val selection_flags by remember {
        derivedStateOf {
            if (selected_ids.isEmpty()) {
                selection_flag_set(starred = false, trashed = false, read = false)
            } else {
                val ids = HashSet<String>(selected_ids)
                var picked_any = false
                var all_starred = true
                var all_trashed = true
                var all_read = true
                var all_system = true
                for (email in emails) {
                    if (email.thread_id !in ids && email.id !in ids) continue
                    picked_any = true
                    if (!org.astermail.android.mail.is_report_exempt(
                            email.system_origin,
                            email.is_external,
                            email.sender_email,
                            email.trust_message?.sender_verification,
                        )
                    ) {
                        all_system = false
                    }
                    if (!email.is_starred) all_starred = false
                    if (!email.is_trashed) all_trashed = false
                    if (!email.is_read) all_read = false
                    if (!all_starred && !all_trashed && !all_read && !all_system) break
                }
                selection_flag_set(
                    starred = picked_any && all_starred,
                    trashed = picked_any && all_trashed,
                    read = picked_any && all_read,
                    system = picked_any && all_system,
                )
            }
        }
    }
    val selection_all_starred = selected_ids.isNotEmpty() && selection_flags.starred
    val selection_all_trashed = selected_ids.isNotEmpty() && !scope_selection &&
        current_folder != "trash" && current_folder != "scheduled" &&
        selection_flags.trashed
    val selection_folder = if (selection_all_trashed) "trash" else current_folder
    val selection_all_read = selected_ids.isNotEmpty() && selection_flags.read
    val selection_all_system = selected_ids.isNotEmpty() && !scope_selection && selection_flags.system
    val can_offer_scope_selection = select_mode &&
        scope_selection_allowed(select_all_active, filter_active) &&
        !scope_selection_confirmed &&
        folder_total > selected_ids.size &&
        mail_vm.folder_supports_scope_selection(current_folder)

    val list_at_end by remember(list_state) {
        derivedStateOf {
            val layout_info = list_state.layoutInfo
            list_scrolled_to_end(
                has_scrolled = list_state.canScrollBackward,
                last_visible_index = layout_info.visibleItemsInfo.lastOrNull()?.index ?: -1,
                total_items = layout_info.totalItemsCount,
                footer_rows_visible = layout_info.visibleItemsInfo.any { it.contentType == "skeleton_row" },
            )
        }
    }

    LaunchedEffect(list_state, current_folder) {
        snapshotFlow {
            val layout_info = list_state.layoutInfo
            val total = layout_info.totalItemsCount
            val first_visible = layout_info.visibleItemsInfo.firstOrNull()?.index ?: 0
            val last_visible = layout_info.visibleItemsInfo.lastOrNull()?.index ?: 0
            val near_end = is_near_list_end(total, first_visible, last_visible)
            val s = inbox_state
            near_end &&
                !fast_scroll_drag.dragging &&
                scroll_paging_allowed(active_filter, list_state.canScrollBackward, s.items.size) &&
                s.has_more &&
                !s.is_loading &&
                !s.is_loading_more &&
                !s.initial &&
                s.items.isNotEmpty() &&
                s.next_cursor != null &&
                s.current_folder == current_folder
        }.distinctUntilChanged().collect { should_load_more ->
            if (should_load_more) mail_vm.load_more(current_tab_filter)
        }
    }

    LaunchedEffect(
        categories_enabled,
        active_category,
        active_tabs,
        emails_fingerprint,
        threads.size,
        active_filter,
        listed_threads.size,
        folder_count,
        inbox_state.has_more,
        inbox_state.is_loading,
        inbox_state.is_loading_more,
        inbox_state.initial,
    ) {
        val s = inbox_state
        if (s.has_more &&
            !s.is_loading &&
            !s.is_loading_more &&
            !s.initial &&
            s.next_cursor != null &&
            s.current_folder == current_folder
        ) {
            val visible_rows = if (filter_active && threads.isNotEmpty()) {
                listed_threads.size
            } else if (categories_enabled) {
                val category_snapshot = emails.toList()
                withContext(Dispatchers.Default) {
                    emails_in_category_tab(category_snapshot, active_category, active_tabs, grouping_enabled).size
                }
            } else if (emails.isNotEmpty() && threads.isEmpty()) {
                MIN_FILLED_ROWS
            } else {
                threads.size
            }
            if (inbox_auto_fill_wanted(
                    active_filter,
                    visible_rows,
                    listed_threads.size,
                    folder_count,
                    s.items.size,
                )
            ) {
                mail_vm.load_more(current_tab_filter)
            }
        }
    }

    val refresh_top_key_before = remember { arrayOfNulls<String>(1) }
    var refresh_scroll_pending by remember { mutableStateOf(false) }

    fun do_refresh() {
        refresh_top_key_before[0] = top_thread_key
        refresh_scroll_pending = list_near_top(list_state.firstVisibleItemIndex)
        mail_vm.refresh()
    }

    fun mark_all_read(target_read: Boolean) {
        if (mark_all_uses_loaded_rows(filter_active, categories_enabled)) {
            val shown = listed_threads.map { it.thread_id }.toSet()
            val ids = mark_all_loaded_ids(emails, shown, grouping_enabled, target_read)
            if (ids.isEmpty()) return
            if (target_read) mail_vm.mark_read_bulk(ids) else mail_vm.mark_unread_bulk(ids)
            val id_set = ids.toSet()
            for (i in emails.indices) {
                if (emails[i].id in id_set) {
                    note_read_mutation(emails[i].id)
                    emails[i] = emails[i].copy(is_read = target_read)
                }
            }
            return
        }
        if (target_read) {
            mail_vm.mark_all_read_scope(current_folder)
            for (i in emails.indices) {
                if (!emails[i].is_read) {
                    note_read_mutation(emails[i].id)
                    emails[i] = emails[i].copy(is_read = true)
                }
            }
        } else {
            mail_vm.mark_all_unread_scope(current_folder)
            for (i in emails.indices) {
                note_read_mutation(emails[i].id)
                emails[i] = emails[i].copy(is_read = false)
            }
        }
    }

    val quick_action_unavailable_text = stringResource(R.string.quick_action_unavailable)
    val quick_action_no_unread_text = stringResource(R.string.quick_action_no_unread)
    val quick_action_no_read_text = stringResource(R.string.quick_action_no_read)
    val quick_action_no_old_text = stringResource(R.string.quick_action_no_old)

    fun quick_action_notice(message: String) {
        org.astermail.android.ui.common.app_toast.show(message)
    }

    fun run_quick_action(action: String) {
        when (action) {
            inbox_quick_action_mark_all_read -> {
                if (current_folder == "drafts" || current_folder == "scheduled") {
                    quick_action_notice(quick_action_unavailable_text)
                    return
                }
                if (!folder_has_unread) {
                    quick_action_notice(quick_action_no_unread_text)
                    return
                }
                mark_all_read(true)
            }
            inbox_quick_action_archive_read -> {
                if (current_folder == "scheduled" || current_folder == "drafts" || current_folder == "archive") {
                    quick_action_notice(quick_action_unavailable_text)
                    return
                }
                val read_threads = listed_threads.filter { !it.has_unread }.map { it.thread_id }.toSet()
                val ids = if (read_threads.isEmpty()) {
                    emptyList()
                } else {
                    emails.filter { thread_row_covers(it, read_threads, grouping_enabled) }.map { it.id }
                }
                if (ids.isEmpty()) {
                    quick_action_notice(quick_action_no_read_text)
                    return
                }
                mail_vm.archive(ids, read_threads.size)
                if (archive_removes_row(current_folder)) {
                    emails.removeAll { thread_row_covers(it, read_threads, grouping_enabled) }
                }
            }
            inbox_quick_action_delete_old -> {
                if (current_folder == "scheduled" || current_folder == "trash") {
                    quick_action_notice(quick_action_unavailable_text)
                    return
                }
                val cutoff = System.currentTimeMillis() -
                    inbox_quick_action_age_days.toLong() * 24L * 60L * 60L * 1000L
                val old_threads = listed_threads
                    .filter { it.newest.received_at < cutoff }
                    .map { it.thread_id }
                    .toSet()
                val ids = if (old_threads.isEmpty()) {
                    emptyList()
                } else {
                    emails.filter { thread_row_covers(it, old_threads, grouping_enabled) }.map { it.id }
                }
                if (ids.isEmpty()) {
                    quick_action_notice(quick_action_no_old_text)
                    return
                }
                quick_delete_old_pending = quick_delete_target(ids, old_threads)
            }
        }
    }

    fun select_all() {
        select_mode = true
        selected_ids.clear()
        selected_ids.addAll(visible_threads.map { it.thread_id })
        select_all_active = true
        scope_selection_confirmed = false
        select_all_loading = false
        mail_vm.cancel_load_all_remaining()
    }

    fun toggle_select_all() {
        if (date_state.select_all_engaged(select_all_active, selected_ids.size)) {
            select_mode = false
            select_all_active = false
            select_all_loading = false
            scope_selection_confirmed = false
            selected_ids.clear()
            mail_vm.cancel_load_all_remaining()
        } else {
            select_all()
        }
    }

    fun exit_select_mode() {
        select_mode = false
        select_all_active = false
        select_all_loading = false
        scope_selection_confirmed = false
        selected_ids.clear()
        mail_vm.cancel_load_all_remaining()
    }

    val latest_select_mode_change by rememberUpdatedState(on_select_mode_change)
    LaunchedEffect(select_mode) { latest_select_mode_change(select_mode) }
    DisposableEffect(Unit) { onDispose { latest_select_mode_change(false) } }
    key(select_mode) {
        if (select_mode) {
            androidx.activity.compose.BackHandler(enabled = select_back_enabled) { exit_select_mode() }
        }
    }

    fun toggle_selection(id: String) {
        select_all_active = false
        scope_selection_confirmed = false
        if (selected_ids.contains(id)) selected_ids.remove(id) else selected_ids.add(id)
        if (selected_ids.isEmpty()) select_mode = false
    }

    fun thread_id_at_offset(y: Float): String? {
        val info = list_state.layoutInfo
        val item_y = y + info.viewportStartOffset
        val item = info.visibleItemsInfo.firstOrNull { item ->
            item_y >= item.offset && item_y < item.offset + item.size
        } ?: return null
        val key = item.key as? String ?: return null
        if (key.startsWith("_")) return null
        return key
    }

    var rows_settled by remember(current_folder) { mutableStateOf(false) }
    LaunchedEffect(current_folder, visible_threads.isEmpty()) {
        if (visible_threads.isEmpty()) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        rows_settled = true
    }
    val row_fade_in_spec = remember(rows_settled) {
        if (rows_settled) {
            androidx.compose.animation.core.spring<Float>(
                stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow,
            )
        } else {
            null
        }
    }

    val drag_anchor_id = remember { mutableStateOf<String?>(null) }
    val drag_last_id = remember { mutableStateOf<String?>(null) }
    val drag_last_rows = remember { mutableStateOf<List<ThreadRow>?>(null) }
    val drag_pre_selected = remember { mutableStateListOf<String>() }
    val drag_pointer_y = remember { androidx.compose.runtime.mutableFloatStateOf(-1f) }
    val drag_viewport_height = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var drag_selecting by remember { mutableStateOf(false) }
    val drag_last_haptic_ms = remember { androidx.compose.runtime.mutableLongStateOf(0L) }

    fun drag_haptic() {
        if (!haptic_enabled) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - drag_last_haptic_ms.longValue < DRAG_HAPTIC_MIN_GAP_MS) return
        drag_last_haptic_ms.longValue = now
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun apply_drag_selection(y: Float) {
        val anchor_id = drag_anchor_id.value ?: return
        val current_id = thread_id_at_offset(y) ?: return
        val rows = visible_threads
        if (current_id == drag_last_id.value && rows === drag_last_rows.value) return
        val anchor = rows.indexOfFirst { it.thread_id == anchor_id }
        val idx = rows.indexOfFirst { it.thread_id == current_id }
        if (anchor < 0 || idx < 0) return
        drag_last_id.value = current_id
        drag_last_rows.value = rows
        val lo = minOf(anchor, idx)
        val hi = maxOf(anchor, idx)
        val target = LinkedHashSet(drag_pre_selected)
        for (i in lo..hi) target.add(rows[i].thread_id)
        if (target.size != selected_ids.size || !target.containsAll(selected_ids)) {
            drag_haptic()
            selected_ids.clear()
            selected_ids.addAll(target)
            select_all_active = false
            scope_selection_confirmed = false
        }
    }

    val drag_edge_px = with(LocalDensity.current) { 72.dp.toPx() }
    LaunchedEffect(drag_selecting) {
        if (!drag_selecting) return@LaunchedEffect
        while (true) {
            androidx.compose.runtime.withFrameNanos { }
            val y = drag_pointer_y.floatValue
            val viewport = drag_viewport_height.floatValue
            if (y < 0f || viewport <= 0f) continue
            val info = list_state.layoutInfo
            val content_top = info.beforeContentPadding.toFloat()
            val content_bottom = viewport - info.afterContentPadding.toFloat()
            val usable = content_bottom - content_top
            if (usable <= 0f) continue
            val edge = minOf(drag_edge_px, usable / 3f)
            if (edge <= 0f) continue
            val top_bound = content_top + edge
            val bottom_bound = content_bottom - edge
            val ratio = when {
                y < top_bound -> -((top_bound - y) / edge)
                y > bottom_bound -> (y - bottom_bound) / edge
                else -> 0f
            }.coerceIn(-1f, 1f)
            if (ratio != 0f) {
                val step = ratio * 26f
                list_state.scrollBy(step)
                apply_drag_selection(y.coerceIn(content_top, content_bottom - 1f))
            }
        }
    }

    fun selected_email_ids(): List<String> {
        val thread_ids = selected_ids.toSet()
        return emails.filter { (thread_row_covers(it, thread_ids, grouping_enabled)) }.map { it.id }
    }

    fun with_selection_ids(on_ready: (List<String>) -> Unit) {
        org.astermail.android.mail.gather_selection_ids(
            loaded = selected_email_ids(),
            scope_selection = scope_selection,
            collect_scope = { deliver -> mail_vm.collect_scope_selection_ids(current_folder, folder_total, deliver) },
            on_ready = on_ready,
        )
    }

    fun notify_if_scope_incomplete(applied: Int) {
        if (scope_selection && folder_total > applied) {
            mail_vm.notify_partial_scope_selection(applied, folder_total)
        }
    }

    fun archive_selected() {
        if (org.astermail.android.mail.is_unmovable_mail_folder(current_folder)) {
            exit_select_mode()
            return
        }
        if (current_folder == "scheduled") return
        val thread_count = selected_ids.size
        val to_remove = selected_ids.toSet()
        val removes_row = archive_removes_row(current_folder)
        with_selection_ids { ids ->
            mail_vm.archive(ids, maxOf(thread_count, ids.size))
            if (removes_row) {
                emails.removeAll { (thread_row_covers(it, to_remove, grouping_enabled)) }
            }
            notify_if_scope_incomplete(ids.size)
        }
        exit_select_mode()
    }

    fun delete_selected() {
        val ids = selected_email_ids()
        val thread_count = selected_ids.size
        val to_remove = selected_ids.toSet()
        if (current_folder == "scheduled") {
            ids.forEach { mail_vm.cancel_scheduled(it) }
            emails.removeAll { (thread_row_covers(it, to_remove, grouping_enabled)) }
            exit_select_mode()
            return
        }
        val trashed_ids = emails.filter { it.is_trashed }.map { it.id }.toSet()
        with_selection_ids { scope_ids ->
            val live_ids = if (current_folder == "trash") {
                scope_ids
            } else {
                org.astermail.android.mail.untrashed_ids(scope_ids, trashed_ids)
            }
            if (live_ids.isNotEmpty()) {
                val all_live = live_ids.size == scope_ids.size
                mail_vm.trash(live_ids, if (all_live) maxOf(thread_count, scope_ids.size) else live_ids.size)
                if (all_live) {
                    emails.removeAll { (thread_row_covers(it, to_remove, grouping_enabled)) }
                } else {
                    emails.removeAll { it.id in live_ids }
                }
            }
            notify_if_scope_incomplete(scope_ids.size)
        }
        exit_select_mode()
    }

    fun restore_selected() {
        val ids = selected_email_ids()
        val to_remove = selected_ids.toSet()
        mail_vm.restore_trash(ids)
        emails.removeAll { (thread_row_covers(it, to_remove, grouping_enabled)) }
        exit_select_mode()
    }

    fun unarchive_selected() {
        val ids = selected_email_ids()
        val to_remove = selected_ids.toSet()
        mail_vm.unarchive(ids)
        emails.removeAll { (thread_row_covers(it, to_remove, grouping_enabled)) }
        exit_select_mode()
    }

    fun unmark_spam_selected() {
        val to_remove = selected_ids.toSet()
        with_selection_ids { ids ->
            val picked = org.astermail.android.mail.unmark_spam_selection_of(ids, mail_vm.known_selection_items(ids))
            mail_vm.unmark_spam(picked.ids, picked.sender_emails)
            emails.removeAll { (thread_row_covers(it, to_remove, grouping_enabled)) }
            notify_if_scope_incomplete(picked.ids.size)
        }
        exit_select_mode()
    }

    fun mark_spam_selected() {
        if (!org.astermail.android.mail.folder_offers_report_actions(current_folder)) {
            exit_select_mode()
            return
        }
        with_selection_ids { ids ->
            val picked = org.astermail.android.mail.report_selection_of(ids, mail_vm.known_selection_items(ids))
            if (picked.ids.isEmpty()) return@with_selection_ids
            val reported = picked.ids.toSet()
            mail_vm.mark_spam(
                picked.ids,
                picked.ids.size,
                sender_emails_hint = picked.sender_emails,
                reported_count = picked.ids.size,
            )
            emails.removeAll { it.id in reported }
            notify_if_scope_incomplete(ids.size)
        }
        exit_select_mode()
    }

    fun report_phishing_selected() {
        if (!org.astermail.android.mail.folder_offers_report_actions(current_folder)) {
            exit_select_mode()
            return
        }
        val in_spam = current_folder == "spam"
        with_selection_ids { ids ->
            val picked = org.astermail.android.mail.report_selection_of(ids, mail_vm.known_selection_items(ids))
            if (picked.ids.isEmpty()) return@with_selection_ids
            val reported = picked.ids.toSet()
            mail_vm.report_phishing(
                picked.ids,
                picked.ids.size,
                sender_emails_hint = picked.sender_emails,
                in_spam = in_spam,
                reported_count = picked.ids.size,
            )
            if (!in_spam) emails.removeAll { it.id in reported }
            notify_if_scope_incomplete(ids.size)
        }
        exit_select_mode()
    }

    fun delete_permanent_selected() {
        val ids = selected_email_ids()
        val to_remove = selected_ids.toSet()
        mail_vm.delete_permanent_bulk(ids)
        emails.removeAll { (thread_row_covers(it, to_remove, grouping_enabled)) }
        exit_select_mode()
    }

    fun mark_read_selected() {
        val thread_ids = selected_ids.toSet()
        if (scope_selection) {
            with_selection_ids { ids -> mail_vm.mark_read_bulk(ids) }
        } else {
            val email_ids = emails
                .filter { (thread_row_covers(it, thread_ids, grouping_enabled)) && !it.is_read }
                .map { it.id }
            if (email_ids.isNotEmpty()) {
                mail_vm.mark_read_bulk(email_ids)
            }
        }
        for (i in emails.indices) {
            if ((thread_row_covers(emails[i], thread_ids, grouping_enabled)) && !emails[i].is_read) {
                note_read_mutation(emails[i].id)
                emails[i] = emails[i].copy(is_read = true)
            }
        }
        exit_select_mode()
    }

    fun mark_unread_selected() {
        val thread_ids = selected_ids.toSet()
        if (scope_selection) {
            with_selection_ids { ids -> mail_vm.mark_unread_bulk(ids) }
        } else {
            val email_ids = emails
                .filter { (thread_row_covers(it, thread_ids, grouping_enabled)) && it.is_read }
                .map { it.id }
            if (email_ids.isNotEmpty()) {
                mail_vm.mark_unread_bulk(email_ids)
            }
        }
        for (i in emails.indices) {
            if ((thread_row_covers(emails[i], thread_ids, grouping_enabled)) && emails[i].is_read) {
                note_read_mutation(emails[i].id)
                emails[i] = emails[i].copy(is_read = false)
            }
        }
        exit_select_mode()
    }

    fun star_selected() {
        val thread_ids = selected_ids.toSet()
        val new_starred = emails.any { (thread_row_covers(it, thread_ids, grouping_enabled)) && !it.is_starred }
        with_selection_ids { ids -> mail_vm.star_bulk(ids) }
        for (i in emails.indices) {
            if ((thread_row_covers(emails[i], thread_ids, grouping_enabled)) && emails[i].is_starred != new_starred) {
                emails[i] = emails[i].copy(is_starred = new_starred)
                note_star_mutation(emails[i].id)
            }
        }
        exit_select_mode()
    }

    fun apply_thread_star(thread: ThreadRow) {
        val target = !thread.is_starred
        val ids = emails.filter { thread_row_covers(it, thread.thread_id, grouping_enabled) }.map { it.id }
        mail_vm.toggle_thread_star(ids.ifEmpty { listOf(thread.newest.id) }, target)
        for (i in emails.indices) {
            if ((thread_row_covers(emails[i], thread.thread_id, grouping_enabled)) && emails[i].is_starred != target) {
                emails[i] = emails[i].copy(is_starred = target)
                note_star_mutation(emails[i].id)
            }
        }
    }

    fun snooze_selected(iso: String, label: String) {
        val to_remove = selected_ids.toSet()
        with_selection_ids { ids ->
            mail_vm.snooze_bulk(ids, iso, label)
            emails.removeAll { (thread_row_covers(it, to_remove, grouping_enabled)) }
        }
        exit_select_mode()
    }

    fun move_selected_to_folder(label_token: String, display_name: String) {
        with_selection_ids { ids -> mail_vm.move_to_folder_bulk(ids, label_token, display_name) }
        exit_select_mode()
    }

    fun move_selected_to_inbox() {
        val from_folder = current_folder
        with_selection_ids { ids -> mail_vm.move_to_inbox(ids, from_folder) }
        exit_select_mode()
    }

    fun move_selected_to_category(category: String) {
        val ids = selected_email_ids()
        mail_vm.move_to_category_bulk(ids, category)
        notify_if_scope_incomplete(ids.size)
        exit_select_mode()
    }

    fun unsnooze_selected() {
        with_selection_ids { ids -> mail_vm.unsnooze_bulk(ids) }
        exit_select_mode()
    }

    fun scope_action_name(action_id: String): String? = when (action_id) {
        "read" -> "mark_read"
        "unread" -> "mark_unread"
        "trash" -> "trash"
        "archive" -> "archive"
        "spam" -> "mark_spam"
        "not_spam" -> "unmark_spam"
        "restore" -> "restore_trash"
        "unarchive" -> "unarchive"
        else -> null
    }

    fun apply_selection_action(action_id: String) {
        when (action_id) {
            "read" -> mark_read_selected()
            "unread" -> mark_unread_selected()
            "trash" -> delete_selected()
            "archive" -> archive_selected()
            "not_spam" -> unmark_spam_selected()
            "restore" -> restore_selected()
            "unarchive" -> unarchive_selected()
            "delete_permanent" -> delete_permanent_selected()
            "folder" -> {
                if (settings_state.labels.isEmpty()) settings_vm.load_labels()
                show_bulk_folder_sheet = true
            }
            "label" -> show_bulk_label_sheet = true
            "category" -> if (categories_enabled) show_bulk_category_sheet = true
            "star" -> star_selected()
            "snooze" -> show_bulk_snooze_sheet = true
            "unsnooze" -> unsnooze_selected()
            "spam" -> mark_spam_selected()
            "phishing" -> report_phishing_selected()
        }
    }

    fun perform_selection_action(action_id: String) {
        if (action_id == "delete_permanent") {
            bulk_delete_permanent_is_scope = scope_selection && current_folder == "trash"
            show_bulk_delete_permanent_dialog = true
            return
        }
        val server_scope = scope_selection && mail_vm.folder_uses_server_scope(current_folder)
        if (server_scope && action_id == "star") {
            val thread_ids = selected_ids.toSet()
            mail_vm.star_scope(current_folder, emails.any { (thread_row_covers(it, thread_ids, grouping_enabled)) && !it.is_starred })
            exit_select_mode()
            return
        }
        val scope_action = scope_action_name(action_id)
            ?.takeUnless { org.astermail.android.mail.selection_action_needs_ids(action_id) }
        if (server_scope && scope_action != null && mail_vm.action_supports_scope_selection(scope_action)) {
            mail_vm.bulk_scope_action(current_folder, scope_action, null)
            exit_select_mode()
            return
        }
        apply_selection_action(action_id)
    }

    fun run_selection_action(action_id: String) {
        val resolved_action = org.astermail.android.mail.list_destructive_action(action_id, selection_all_trashed)
        if (current_folder == "drafts" && resolved_action == "trash") {
            show_discard_drafts_dialog = true
            return
        }
        if (selection_action_needs_confirm(settings_state.preferences, resolved_action)) {
            selection_confirm_pending = resolved_action
            return
        }
        perform_selection_action(resolved_action)
    }

    LaunchedEffect(current_folder) {
        select_all_loading = false
        scope_selection_confirmed = false
    }

    LaunchedEffect(listed_threads) {
        if (!select_mode || selected_ids.isEmpty() || listed_threads.isEmpty()) return@LaunchedEffect
        val listed_ids = listed_threads.mapTo(HashSet()) { it.thread_id }
        selected_ids.retainAll { it in listed_ids }
    }

    fun toggle_date_group(group: MailDateGroup) {
        val dropped = date_state.toggle(group, listed_threads, select_all_active && scope_selection_confirmed)
        if (dropped.isNotEmpty()) selected_ids.removeAll { it in dropped }
    }

    val density = LocalDensity.current
    val nav_bar_bottom = androidx.compose.foundation.layout.WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    val list_bottom_pad = 76.dp + nav_bar_bottom
    val status_bar_top = androidx.compose.foundation.layout.WindowInsets.statusBars
        .asPaddingValues()
        .calculateTopPadding()
    val window_config = androidx.compose.ui.platform.LocalConfiguration.current
    val header_cache_width = window_config.screenWidthDp
    val header_cache_orientation = window_config.orientation
    var header_height_px by remember(header_cache_width, header_cache_orientation) {
        mutableIntStateOf(
            org.astermail.android.ui.common.cached_header_height_px(
                context_for_prefs,
                "inbox",
                header_cache_width,
                header_cache_orientation,
            ),
        )
    }
    val header_offset_px = remember { mutableFloatStateOf(0f) }
    var header_hidden by remember { mutableStateOf(false) }
    val header_reveal_job = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    val header_reveal_reduce = aster_reduce_motion()
    fun reveal_header() {
        header_hidden = false
        header_reveal_job[0]?.cancel()
        val from = header_offset_px.floatValue
        if (from == 0f) return
        if (header_reveal_reduce) {
            header_offset_px.floatValue = 0f
            return
        }
        header_reveal_job[0] = scope.launch {
            androidx.compose.animation.core.animate(
                initialValue = from,
                targetValue = 0f,
                animationSpec = AsterSpring.spatial(),
            ) { value, _ -> header_offset_px.floatValue = value }
        }
    }
    val header_height_dp = with(density) { header_height_px.toDp() }
    val pull_select_mode = rememberUpdatedState(select_mode)
    val pull_state = org.astermail.android.ui.common.remember_aster_pull_refresh_state(
        refreshing = is_refreshing,
        enabled = !select_mode,
        on_refresh = { do_refresh() },
    )
    val header_nested_scroll = remember(header_offset_px, pull_state, pull_select_mode) {
        inbox_header_scroll(
            offset = header_offset_px,
            limit_px = { header_height_px.toFloat() },
            held = { pull_select_mode.value || pull_state.distance_fraction > 0f },
            on_scrolled = { next, limit ->
                header_reveal_job[0]?.cancel()
                val hidden = if (header_hidden) next <= -limit * 0.15f else next <= -limit * 0.6f
                if (hidden != header_hidden) header_hidden = hidden
            },
        )
    }
    inbox_header_reveal_effects(list_state, header_offset_px, select_mode) { reveal_header() }

    org.astermail.android.ui.common.on_return_to_foreground {
        if (list_state.firstVisibleItemIndex == 0 && !list_state.isScrollInProgress) {
            list_state.scrollToItem(0)
        }
        header_offset_px.floatValue = 0f
        header_hidden = false
    }
    LaunchedEffect(scroll_top_token) {
        if (scroll_top_token <= 0 || scroll_top_token == scroll_scope.top_token_seen[0]) return@LaunchedEffect
        scroll_scope.top_token_seen[0] = scroll_top_token
        mail_vm.consumed_scroll_top_token = scroll_top_token
        list_state.scrollToItem(0)
        header_offset_px.floatValue = 0f
        header_hidden = false
    }
    fun settle_clipped_top() {
        header_offset_px.floatValue = 0f
        header_hidden = false
    }

    LaunchedEffect(list_state) {
        snapshotFlow {
            list_state.firstVisibleItemIndex == 0 &&
                list_state.firstVisibleItemScrollOffset > 0 &&
                !list_state.canScrollForward &&
                !list_state.isScrollInProgress
        }.distinctUntilChanged().collect { stranded_top ->
            if (stranded_top && !drag_selecting && !select_mode && header_offset_px.floatValue != 0f) {
                list_state.scrollToItem(0)
                settle_clipped_top()
            }
        }
    }

    inbox_refresh_effects(
        list_state, scroll_scope, scroll_scope_key, top_thread_key,
        drag_selecting || fast_scroll_drag.dragging, (show_storage_nudge || family_invite.is_visible) && !select_mode,
    )

    val latest_top_thread_key by rememberUpdatedState(top_thread_key)
    LaunchedEffect(refresh_scroll_pending, is_refreshing) {
        if (!refresh_scroll_pending || is_refreshing) return@LaunchedEffect
        val before = refresh_top_key_before[0]
        val changed = withTimeoutOrNull(REFRESH_SCROLL_SETTLE_MS) {
            snapshotFlow { latest_top_thread_key }.first { it != null && it != before }
        }
        refresh_scroll_pending = false
        if (changed == null || drag_selecting || list_state.isScrollInProgress) return@LaunchedEffect
        if (!list_near_top(list_state.firstVisibleItemIndex)) return@LaunchedEffect
        if (list_state.firstVisibleItemIndex == 0 && list_state.firstVisibleItemScrollOffset == 0) return@LaunchedEffect
        list_state.scrollToItem(0)
        settle_clipped_top()
    }

    val last_visible_thread_count = remember { intArrayOf(-1) }
    LaunchedEffect(visible_threads.size, top_thread_key) {
        val previous_count = last_visible_thread_count[0]
        last_visible_thread_count[0] = visible_threads.size
        if (previous_count < 0 || visible_threads.size >= previous_count) return@LaunchedEffect
        if (drag_selecting || scroll_restore_active) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        if (list_state.isScrollInProgress || drag_selecting) return@LaunchedEffect
        if (list_state.firstVisibleItemIndex != 0) return@LaunchedEffect
        if (list_state.firstVisibleItemScrollOffset > 0) list_state.scrollToItem(0)
        settle_clipped_top()
    }

    val select_mode_gate = remember { org.astermail.android.ui.common.ChangeGate(select_mode) }
    LaunchedEffect(select_mode, list_state) {
        if (!select_mode_gate.passes(select_mode) || select_mode) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        if (list_state.isScrollInProgress || drag_selecting) return@LaunchedEffect
        if (list_state.firstVisibleItemScrollOffset > 0) {
            list_state.scrollToItem(list_state.firstVisibleItemIndex)
        }
    }

    val has_backdrop = colors.is_translucent
    Box(
        modifier = Modifier
            .fillMaxSize()
            .page_surface(colors)
            .nestedScroll(header_nested_scroll),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(pull_state),
            ) {
                val pull_indicator: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
                    org.astermail.android.ui.common.aster_pull_refresh_indicator(
                        state = pull_state,
                        refreshing = is_refreshing,
                        enabled = !select_mode,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = header_height_dp),
                    )
                }
                val folder_items_loaded = state_matches_folder && inbox_state.items.isNotEmpty()
                val rows_deriving = inbox_rows_deriving(
                    has_rows = threads.isNotEmpty(),
                    folder_items_loaded = folder_items_loaded,
                    derivation_pending = threads_pending,
                    derived_from_loaded_items = threads_source_ids == loaded_ids_signature,
                )
                val hidden_by_category = inbox_hidden_by_category(
                    has_rows = threads.isNotEmpty(),
                    folder_items_loaded = folder_items_loaded,
                    rows_deriving = rows_deriving,
                )
                val category_drain_active = categories_enabled &&
                    inbox_state.has_more &&
                    (inbox_state.is_loading_more || inbox_state.items.size < CATEGORY_DRAIN_MAX_ITEMS)
                val unread_mismatch = threads.isEmpty() &&
                    inbox_state.items.isEmpty() &&
                    !inbox_state.is_loading &&
                    !inbox_state.initial &&
                    current_folder == "inbox" &&
                    !server_filtered &&
                    inbox_state.error == null &&
                    inbox_state.list_loaded_at > 0L &&
                    inbox_state.stats_loaded_at > inbox_state.list_loaded_at &&
                    (inbox_state.stats?.unread ?: 0) > 0
                var contradicts_unread by remember { mutableStateOf(false) }
                LaunchedEffect(unread_mismatch) {
                    if (!unread_mismatch) {
                        contradicts_unread = false
                    } else {
                        kotlinx.coroutines.delay(UNREAD_MISMATCH_GRACE_MS)
                        contradicts_unread = true
                    }
                }
                val cache_pending = inbox_state.cache_pending &&
                    threads.isEmpty() &&
                    (inbox_state.is_loading || inbox_state.initial)
                val skeleton_target = (inbox_state.initial && threads.isEmpty()) ||
                    (
                        !category_only &&
                            (inbox_state.is_loading || threads_pending) &&
                            threads.isEmpty()
                        )
                val empty_target = threads.isEmpty() &&
                    !threads_pending &&
                    !rows_deriving &&
                    !inbox_state.is_loading &&
                    !inbox_state.initial
                var empty_settled by remember { mutableStateOf(false) }
                LaunchedEffect(empty_target, current_folder, active_category_label) {
                    if (!empty_target) {
                        empty_settled = false
                    } else {
                        kotlinx.coroutines.delay(EMPTY_STATE_SETTLE_MS)
                        empty_settled = true
                    }
                }
                val inbox_error_now = threads.isEmpty() &&
                    inbox_state.error != null &&
                    !cache_pending &&
                    !inbox_state.is_loading
                var category_drain_expired by remember(current_folder, active_category_label) {
                    mutableStateOf(false)
                }
                LaunchedEffect(hidden_by_category, current_folder, active_category_label) {
                    if (!hidden_by_category) {
                        category_drain_expired = false
                    } else {
                        kotlinx.coroutines.delay(CATEGORY_DRAIN_SKELETON_MAX_MS)
                        category_drain_expired = true
                    }
                }
                val category_skeleton = hidden_by_category &&
                    (
                        (category_drain_active && inbox_state.is_loading_more && !category_drain_expired) ||
                            (!category_only && !empty_settled)
                        )
                val empty_skeleton = !hidden_by_category &&
                    threads.isEmpty() &&
                    !empty_settled &&
                    !category_only
                var empty_state_seen by remember(current_folder, active_category_label) {
                    mutableStateOf(false)
                }
                LaunchedEffect(threads.isEmpty()) {
                    if (!threads.isEmpty()) empty_state_seen = false
                }
                val had_rows = remember(current_folder, active_category_label) { booleanArrayOf(false) }
                if (inbox_state.initial) {
                    had_rows[0] = false
                } else if (threads.isNotEmpty()) {
                    had_rows[0] = true
                }
                val emptied_by_action = inbox_emptied_by_action(
                    had_rows = had_rows[0],
                    is_empty = threads.isEmpty(),
                    initial = inbox_state.initial,
                )
                val refill_pending = emptied_by_action &&
                    (inbox_state.is_loading || inbox_state.is_loading_more || threads_pending || inbox_state.has_more)
                LaunchedEffect(emptied_by_action, inbox_state.has_more, inbox_state.is_loading_more) {
                    if (emptied_by_action && inbox_state.has_more && !inbox_state.is_loading_more) mail_vm.load_more(current_tab_filter)
                }
                var removal_quiet by remember(current_folder, active_category_label) { mutableStateOf(false) }
                val shown_count = threads.size
                val last_shown_count = remember(current_folder, active_category_label) { intArrayOf(shown_count) }
                LaunchedEffect(shown_count, current_folder, active_category_label) {
                    val removed = shown_count < last_shown_count[0]
                    last_shown_count[0] = shown_count
                    if (removed) {
                        removal_quiet = true
                        kotlinx.coroutines.delay(ROW_REMOVAL_QUIET_MS)
                    }
                    removal_quiet = false
                }
                val footer_skeleton_shown = org.astermail.android.design.remember_steady_flag(
                    footer_skeleton_wanted(
                        is_loading_more = inbox_state.is_loading_more,
                        has_more = inbox_state.has_more,
                        at_list_end = list_at_end,
                        removal_quiet = removal_quiet,
                    ),
                    min_visible_ms = 0L,
                    hide_grace_ms = 0L,
                )
                val skeleton_showing = remember { booleanArrayOf(false) }
                val skeleton_now = inbox_skeleton_wanted(
                    rows_deriving = rows_deriving,
                    skeleton_showing = skeleton_showing[0],
                    cache_pending = cache_pending,
                    loading_without_rows = skeleton_target,
                    waiting_for_rows = category_skeleton || empty_skeleton,
                    showing_error = inbox_error_now || contradicts_unread,
                    refreshing_known_empty = is_refreshing && empty_state_seen,
                    emptied_by_action = emptied_by_action,
                    refill_pending = refill_pending,
                )
                val skeleton_phase by remember_skeleton_phase(wanted = skeleton_now)
                skeleton_showing[0] = skeleton_phase == SkeletonPhase.skeleton
                warm_body_web_view(ready = !skeleton_now && !rows_deriving && threads.isNotEmpty()) {
                    list_state.isScrollInProgress
                }
                val first_frame_ready = org.astermail.android.ui.common.inbox_first_frame_ready(
                    state_matches_folder = state_matches_folder,
                    has_rows = threads.isNotEmpty(),
                    cache_pending = cache_pending,
                    rows_deriving = rows_deriving,
                )
                androidx.compose.runtime.SideEffect {
                    if (first_frame_ready) org.astermail.android.ui.common.first_frame_gate.mark_ready()
                }
                androidx.activity.compose.ReportDrawnWhen {
                    !cache_pending && !skeleton_now && !rows_deriving && skeleton_phase == SkeletonPhase.content &&
                        state_matches_folder && (threads.isNotEmpty() || !inbox_state.is_loading)
                }
                val handoff = Modifier.skeleton_handoff(skeleton_phase)
                val row_geometry = remember_row_geometry(skeleton_geometry_of(settings_state.preferences))
                val record_row_height = remember_row_height_recorder()
                if (cache_pending || skeleton_now || rows_deriving || skeleton_phase == SkeletonPhase.blank) {
                    Box(Modifier.padding(top = header_height_dp))
                } else if (inbox_error_now) {
                    Box(Modifier.padding(top = header_height_dp).then(handoff)) {
                        inbox_error_state(inbox_state.error.orEmpty()) {
                            mail_vm.load_inbox(current_folder, force = true)
                        }
                    }
                } else if (contradicts_unread) {
                    Box(Modifier.padding(top = header_height_dp).then(handoff)) {
                        inbox_error_state(stringResource(R.string.error_generic)) {
                            mail_vm.load_inbox(current_folder, force = true)
                        }
                    }
                } else if (hidden_by_category) {
                    org.astermail.android.ui.common.overscroll_stretch(
                        modifier = Modifier.padding(top = header_height_dp).then(handoff),
                    ) {
                        empty_category_state(
                            category_label = active_category_label,
                            on_load_more = if (inbox_state.has_more) {
                                { mail_vm.load_more(current_tab_filter) }
                            } else {
                                null
                            },
                        )
                    }
                } else if (threads.isEmpty() &&
                    !filter_empty_state_wanted(filter_active, server_filtered, true, listed_threads.isEmpty())
                ) {
                    LaunchedEffect(Unit) { empty_state_seen = true }
                    org.astermail.android.ui.common.overscroll_stretch(
                        modifier = Modifier.padding(top = header_height_dp).then(handoff),
                    ) {
                        org.astermail.android.ui.family.family_invite_above(family_invite) { empty_inbox_state(current_folder) }
                    }
                } else if (filter_empty_state_wanted(filter_active, server_filtered, threads.isEmpty(), listed_threads.isEmpty())) {
                    if (threads.isEmpty()) LaunchedEffect(Unit) { empty_state_seen = true }
                    org.astermail.android.ui.common.overscroll_stretch(
                        modifier = Modifier.padding(top = header_height_dp).then(handoff),
                    ) {
                        empty_filter_state(
                            on_clear = { active_filter = inbox_filter_all },
                            on_load_more = if (inbox_filter_can_load_more(inbox_state.has_more, inbox_state.is_loading, inbox_state.is_loading_more)) {
                                { mail_vm.load_more(current_tab_filter) }
                            } else {
                                null
                            },
                        )
                    }
                } else {
                    val user_prefs_outer = settings_state.preferences
                    val right_action_outer = normalize_swipe_action(
                        user_prefs_outer?.swipe_right_action,
                        DEFAULT_SWIPE_RIGHT_ACTION,
                    )
                    val left_action_outer = normalize_swipe_action(
                        user_prefs_outer?.swipe_left_action,
                        DEFAULT_SWIPE_LEFT_ACTION,
                    )
                    val right_label_outer = swipe_action_label(right_action_outer)
                    val left_label_outer = swipe_action_label(left_action_outer)
                    val restore_label_outer = stringResource(R.string.swipe_restore)
                    val delete_label_outer = stringResource(R.string.swipe_delete)
                    val delete_forever_label_outer = stringResource(R.string.swipe_delete_forever)
                    val not_spam_label_outer = stringResource(R.string.swipe_not_spam)
                    val discard_draft_label_outer = stringResource(R.string.discard_draft)
                    val unread_label_outer = stringResource(R.string.swipe_unread)
                    val read_toggle_unread_keys by remember(grouping_enabled) {
                        derivedStateOf { read_toggle_row_keys(emails, grouping_enabled) }
                    }
                    val hoisted_swipe_config = remember(
                        current_folder, right_action_outer, left_action_outer,
                        right_label_outer, left_label_outer, restore_label_outer,
                        delete_label_outer, delete_forever_label_outer, not_spam_label_outer,
                        discard_draft_label_outer,
                    ) {
                        when (current_folder) {
                            "archive" -> SwipeConfig(
                                start_label = restore_label_outer, end_label = delete_label_outer,
                                start_icon = TablerIcons.Inbox, end_icon = TablerIcons.Trash,
                                start_action = "unarchive", end_action = "delete",
                            )
                            "trash" -> SwipeConfig(
                                start_label = restore_label_outer, end_label = delete_forever_label_outer,
                                start_icon = TablerIcons.Inbox, end_icon = TablerIcons.Trash,
                                start_action = "restore_trash", end_action = "delete_permanent",
                            )
                            "scheduled" -> SwipeConfig(
                                start_label = "", end_label = "",
                                start_icon = TablerIcons.Clock, end_icon = TablerIcons.Clock,
                                start_action = "none", end_action = "none",
                            )
                            "spam" -> SwipeConfig(
                                start_label = not_spam_label_outer, end_label = delete_label_outer,
                                start_icon = spam_action_icon(is_spam = true), end_icon = TablerIcons.Trash,
                                start_action = "unmark_spam", end_action = "delete",
                            )
                            else -> {
                                val start_action = folder_swipe_action(current_folder, right_action_outer)
                                val end_action = folder_swipe_action(current_folder, left_action_outer)
                                SwipeConfig(
                                    start_label = drafts_swipe_label(current_folder, start_action, if (start_action == "none") "" else right_label_outer, discard_draft_label_outer),
                                    end_label = drafts_swipe_label(current_folder, end_action, if (end_action == "none") "" else left_label_outer, discard_draft_label_outer),
                                    start_icon = swipe_action_icon(start_action),
                                    end_icon = swipe_action_icon(end_action),
                                    start_action = start_action,
                                    end_action = end_action,
                                )
                            }
                        }
                    }
                    val trashed_swipe_config = remember(hoisted_swipe_config, delete_forever_label_outer) {
                        val start = org.astermail.android.mail.list_destructive_action(hoisted_swipe_config.start_action, true)
                        val end = org.astermail.android.mail.list_destructive_action(hoisted_swipe_config.end_action, true)
                        hoisted_swipe_config.copy(
                            start_action = start,
                            start_label = if (start != hoisted_swipe_config.start_action) delete_forever_label_outer else hoisted_swipe_config.start_label,
                            end_action = end,
                            end_label = if (end != hoisted_swipe_config.end_action) delete_forever_label_outer else hoisted_swipe_config.end_label,
                        )
                    }
                    val system_keys by remember(grouping_enabled) {
                        derivedStateOf { system_row_keys(emails, grouping_enabled) }
                    }
                    val trashed_swipe_applies = current_folder != "trash" && current_folder != "scheduled"
                    val row_avatar_enabled = !select_mode && current_folder != "scheduled"
                    val row_list_scrolling = remember(list_state) { { list_state.isScrollInProgress } }
                    val row_refresh_engaged = remember(pull_state) { { pull_state.distance_fraction > 0f } }
                    val row_swipe_removes = remember(current_folder) {
                        { action: String -> swipe_action_removes_row(action, current_folder) }
                    }
                    val row_click_handler = rememberUpdatedState<(ThreadRow) -> Unit>({ thread ->
                        if (select_mode) {
                            toggle_selection(thread.thread_id)
                        } else if (current_folder == "scheduled") {
                            scheduled_sheet_item = inbox_state.items.find { it.id == thread.newest.id }
                        } else {
                            on_open_email(thread_open_target_id(thread))
                        }
                    })
                    val row_long_click_handler = rememberUpdatedState<(ThreadRow) -> Unit>({ thread ->
                        if (select_mode) {
                            toggle_selection(thread.thread_id)
                        } else if (current_folder != "scheduled") {
                            select_mode = true
                            selected_ids.clear()
                            selected_ids.add(thread.thread_id)
                        }
                    })
                    val row_avatar_handler = rememberUpdatedState<(ThreadRow) -> Unit>({ thread ->
                        select_mode = true
                        selected_ids.clear()
                        selected_ids.add(thread.thread_id)
                    })
                    val row_star_handler = rememberUpdatedState<(ThreadRow) -> Unit>({ thread -> apply_thread_star(thread) })
                    val row_swipe_handler = rememberUpdatedState<(ThreadRow, String) -> Unit>({ thread, action ->
                        val ids = emails.filter { (thread_row_covers(it, thread.thread_id, grouping_enabled)) }.map { it.id }
                        val prefs = settings_state.preferences
                        val needs_confirm = (action == "archive" && prefs?.confirm_archive == true) ||
                            (action == "delete" && prefs?.confirm_delete == true) ||
                            (action == "spam" && prefs?.confirm_spam == true) ||
                            action == "delete_permanent"
                        if (needs_confirm) {
                            confirm_action_pending = action
                            confirm_item_ids_pending = ids
                            confirm_thread_id_pending = thread.thread_id
                        } else {
                            action_feedback(action)
                            execute_swipe_action(
                                action, ids, mail_vm, emails, thread.thread_id, current_folder, grouping_enabled,
                                on_read_mutation = { mutated -> mutated.forEach { note_read_mutation(it) } },
                                on_star_mutation = { mutated -> mutated.forEach { note_star_mutation(it) } },
                                on_snooze = { snooze_ids -> swipe_snooze_ids = snooze_ids },
                                on_move_to_folder = { folder_ids -> swipe_folder_ids = folder_ids },
                            )
                        }
                    })
                    inbox_header_list_binding(header_nested_scroll) { reveal_header() }
                    LazyColumn(
                        state = list_state,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(handoff)
                            .pointerInput(Unit) {
                                val press_slop = viewConfiguration.touchSlop
                                val long_press_ms = viewConfiguration.longPressTimeoutMillis
                                val drag_start_slop = 24.dp.toPx()
                                awaitEachGesture {
                                    val down = awaitFirstDown(
                                        requireUnconsumed = false,
                                        pass = PointerEventPass.Initial,
                                    )
                                    val anchor_id = thread_id_at_offset(down.position.y)
                                    var aborted = anchor_id == null
                                    var long_pressed = false
                                    if (!aborted) {
                                        try {
                                            withTimeout(long_press_ms) {
                                                while (true) {
                                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                                    val change = event.changes.firstOrNull()
                                                    if (change == null || !change.pressed) {
                                                        aborted = true
                                                        break
                                                    }
                                                    if ((change.position - down.position).getDistance() > press_slop) {
                                                        aborted = true
                                                        break
                                                    }
                                                }
                                            }
                                        } catch (_: PointerEventTimeoutCancellationException) {
                                            long_pressed = true
                                        }
                                    }
                                    if (!long_pressed || aborted) return@awaitEachGesture
                                    var drag_travel = 0f
                                    var drag_started = false
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull() ?: break
                                            if (drag_started || select_mode) change.consume()
                                            if (!change.pressed) break
                                            if (!select_mode) continue
                                            drag_travel = (change.position - down.position).getDistance()
                                            if (drag_travel < drag_start_slop) continue
                                            if (!drag_started) {
                                                if (visible_threads.none { it.thread_id == anchor_id }) continue
                                                drag_anchor_id.value = anchor_id
                                                drag_last_id.value = anchor_id
                                                drag_last_rows.value = visible_threads
                                                drag_pre_selected.clear()
                                                drag_pre_selected.addAll(selected_ids)
                                                drag_viewport_height.floatValue = size.height.toFloat()
                                                drag_started = true
                                                drag_selecting = true
                                                change.consume()
                                            }
                                            drag_pointer_y.floatValue = change.position.y
                                            apply_drag_selection(change.position.y)
                                        }
                                    } finally {
                                        drag_selecting = false
                                        drag_pointer_y.floatValue = -1f
                                        drag_anchor_id.value = null
                                        drag_last_id.value = null
                                        drag_last_rows.value = null
                                        drag_pre_selected.clear()
                                    }
                                }
                            },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            top = header_height_dp + AsterSpacing.sm,
                            bottom = list_bottom_pad,
                        ),
                    ) {
                        family_invite_item(family_invite, select_mode, row_fade_in_spec.takeIf { list_items_animate })
                        if (show_storage_nudge && storage_nudge_level != null && !select_mode) {
                            item(key = "_storage_nudge", contentType = "storage_nudge") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    storage_nudge_banner(
                                        tier = storage_nudge_level,
                                        percent = storage_nudge_pct,
                                        usage_text = storage_nudge_text.usage,
                                        offer_text = storage_nudge_text.offer,
                                        on_free_up = on_open_storage,
                                        on_get_storage = on_open_storage_addons,
                                        on_dismiss = {
                                            val value = storage_nudge_dismiss_value(storage_nudge_level, System.currentTimeMillis())
                                            storage_nudge_prefs.edit()
                                                .putString(storage_nudge_dismiss_key(storage_nudge_account), value)
                                                .apply()
                                            storage_nudge_stored = value
                                        },
                                    )
                                }
                            }
                        }
                        if (show_vault_open_banner && !select_mode) {
                            item(key = "_vault_open_banner", contentType = "vault_open_banner") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    vault_open_failed_banner(on_dismiss = vault_notice_vm::dismiss)
                                }
                            }
                        }
                        if (show_locked_data_banner && !select_mode) {
                            item(key = "_locked_data_banner", contentType = "locked_data_banner") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    locked_data_banner(
                                        on_recover = { show_recover_data_dialog = true },
                                        on_dismiss = {
                                            val signature = locked_data_state.status?.signature
                                            val prefs = settings_state.preferences
                                            if (signature != null) {
                                                locked_data_vm.mark_dismissed(signature)
                                                if (prefs != null) {
                                                    settings_vm.save_preferences(prefs.copy(locked_data_banner_dismissed = signature))
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (show_external_account_banner && !select_mode) {
                            item(key = "_external_account_banner", contentType = "external_account_banner") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    external_account_health_banner(
                                        alerts = external_account_alerts,
                                        on_review = on_open_external_accounts,
                                        on_dismiss = {
                                            val signature = org.astermail.android.imports
                                                .external_account_alert_signature(external_account_alerts)
                                            external_account_banner_hidden = signature
                                            settings_state.preferences?.let { prefs ->
                                                settings_vm.save_preferences(
                                                    prefs.copy(external_account_health_banner_dismissed = signature),
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (show_onboarding_checklist && !select_mode) {
                            item(key = "_onboarding_checklist", contentType = "onboarding_checklist") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    org.astermail.android.ui.common.onboarding_checklist_card(
                                        tasks = onboarding_tasks,
                                        on_task = on_onboarding_task,
                                        on_dismiss = { billing_vm.dismiss_onboarding_checklist() },
                                        is_open = !tutorial_list_collapsed,
                                        on_toggle = {
                                            val collapsed = !tutorial_list_collapsed
                                            tutorial_list_collapsed = collapsed
                                            onboarding_prefs.edit()
                                                .putBoolean(
                                                    org.astermail.android.ui.common.tutorial_list_collapsed_key,
                                                    collapsed,
                                                )
                                                .apply()
                                        },
                                        on_domain = on_open_domains,
                                        modifier = Modifier.padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs),
                                    )
                                }
                            }
                        }
                        if (show_payment_failed_banner && !select_mode) {
                            item(key = "_payment_failed_banner", contentType = "payment_failed_banner") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    org.astermail.android.ui.common.payment_failed_banner(
                                        plan_name = settings_state.subscription?.effective_plan_name.orEmpty(),
                                        due_date = payment_failed_due.orEmpty(),
                                        is_loading = billing_state.is_acting && billing_state.acting_action == "portal",
                                        on_update_card = if (
                                            org.astermail.android.billing.remember_play_install() &&
                                            !org.astermail.android.billing.is_google_play_provider(settings_state.subscription?.payment_provider)
                                        ) {
                                            null
                                        } else {
                                            {
                                                if (org.astermail.android.billing.is_crypto_provider(settings_state.subscription?.payment_provider)) {
                                                    org.astermail.android.billing.open_billing_in_app(banner_context)
                                                } else if (!billing_state.is_acting) {
                                                    billing_vm.open_portal()
                                                }
                                            }
                                        },
                                        modifier = Modifier.padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs),
                                        days_left = org.astermail.android.billing.payment_failed_days_left(
                                            payment_failed_due,
                                            java.time.LocalDate.now().toString(),
                                        ),
                                        on_pay_now = pay_now_url?.let { url -> { open_pay_now(url) } },
                                    )
                                }
                            }
                        }
                        if (renewal_approval_url != null && !select_mode) {
                            item(key = "_renewal_approval_banner", contentType = "renewal_approval_banner") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    org.astermail.android.ui.common.renewal_approval_banner(
                                        on_approve = { org.astermail.android.billing.open_billing_tab(banner_context, renewal_approval_url) },
                                        modifier = Modifier.padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs),
                                    )
                                }
                            }
                        }
                        if (found_us.is_banner_visible && !select_mode) {
                            item(key = "_found_us_banner", contentType = "found_us_banner") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    org.astermail.android.ui.survey.found_us_banner(
                                        host = found_us,
                                        modifier = Modifier.padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs),
                                    )
                                }
                            }
                        }
                        if (two_factor_reminder.is_banner_visible && !select_mode) {
                            item(key = "_two_factor_banner", contentType = "two_factor_banner") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    org.astermail.android.ui.onboarding.two_factor_banner(
                                        host = two_factor_reminder,
                                        modifier = Modifier.padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs),
                                    )
                                }
                            }
                        }
                        if (!select_mode && low_network_on) {
                            item(key = "_low_network_notice", contentType = "low_network_notice") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    low_network_banner(on_open_settings = on_open_low_network)
                                }
                            }
                        }
                        val spam_retention_days = settings_state.preferences?.auto_delete_spam_days
                            ?: default_trash_retention_days
                        val trash_retention_days = settings_state.preferences?.auto_delete_trash_days
                            ?: default_trash_retention_days
                        val retention_notice_days = when {
                            current_folder == "trash" -> trash_retention_days
                            current_folder == "spam" -> spam_retention_days
                            else -> 0
                        }
                        if (!select_mode && retention_notice_days > 0) {
                            item(key = "_retention_notice", contentType = "retention_notice") {
                                Box(modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec) else Modifier)) {
                                    folder_retention_banner(
                                        days = retention_notice_days,
                                        trash = current_folder == "trash",
                                    )
                                }
                            }
                        }
                        val list_tail = list_entries.lastOrNull()
                        items(
                            items = list_entries,
                            key = { entry -> entry.key },
                            contentType = { entry ->
                                if (entry is InboxListEntry.Header) "date_group_header" else "thread_row"
                            },
                        ) { entry ->
                            if (entry is InboxListEntry.Header) {
                                inbox_date_group_header(
                                    entry = entry,
                                    prefs = settings_state.preferences,
                                    geometry = row_geometry,
                                    on_toggle = { toggle_date_group(entry.group) },
                                    modifier = if (list_items_animate) {
                                        Modifier.animateItem(fadeInSpec = row_fade_in_spec, fadeOutSpec = null)
                                    } else {
                                        Modifier
                                    },
                                )
                                return@items
                            }
                            val row_entry = entry as InboxListEntry.Row
                            val thread = row_entry.thread
                            val row_index = row_entry.row_index
                            val is_selected by remember(thread.thread_id) {
                                derivedStateOf { select_mode && selected_ids.contains(thread.thread_id) }
                            }
                            run {
                                val folder_swipe_config = if (thread.newest.is_trashed && trashed_swipe_applies) {
                                    trashed_swipe_config
                                } else {
                                    hoisted_swipe_config
                                }
                                val swipe_config = folder_swipe_config.for_row(thread.thread_id in system_keys)
                                val swipe_marks_read = thread.thread_id in read_toggle_unread_keys
                                val start_action = swipe_config.start_action
                                val end_action = swipe_config.end_action
                                val row_on_click = remember(thread) { { row_click_handler.value(thread) } }
                                val row_on_long_click = remember(thread) { { row_long_click_handler.value(thread) } }
                                val row_on_avatar_click = remember(thread) { { row_avatar_handler.value(thread) } }
                                val row_on_toggle_star = remember(thread) { { row_star_handler.value(thread) } }
                                val row_on_swipe_start = remember(thread, start_action) { { row_swipe_handler.value(thread, start_action) } }
                                val row_on_swipe_end = remember(thread, end_action) { { row_swipe_handler.value(thread, end_action) } }
                                swipeable_thread_row(
                                    modifier = Modifier
                                        .then(if (list_items_animate) Modifier.animateItem(fadeInSpec = row_fade_in_spec, fadeOutSpec = null) else Modifier)
                                        .onSizeChanged { record_row_height(row_index, it.height) },
                                    list_scrolling = row_list_scrolling,
                                    refresh_engaged = row_refresh_engaged,
                                    thread = thread,
                                    is_first = row_entry.is_first,
                                    is_last = row_entry.is_last && !(footer_skeleton_shown && row_entry === list_tail),
                                    is_pinned = thread.is_pinned,
                                    is_selected = is_selected,
                                    select_mode = select_mode,
                                    on_click = row_on_click,
                                    on_long_click = row_on_long_click,
                                    on_avatar_click = if (row_avatar_enabled) row_on_avatar_click else null,
                                    on_toggle_star = row_on_toggle_star,
                                    swipe_start_action = if (select_mode) "none" else start_action,
                                    swipe_end_action = if (select_mode) "none" else end_action,
                                    swipe_start_label = read_toggle_swipe_label(start_action, swipe_config.start_label, swipe_marks_read, unread_label_outer),
                                    swipe_end_label = read_toggle_swipe_label(end_action, swipe_config.end_label, swipe_marks_read, unread_label_outer),
                                    swipe_start_icon = read_toggle_swipe_icon(start_action, swipe_config.start_icon, swipe_marks_read),
                                    swipe_end_icon = read_toggle_swipe_icon(end_action, swipe_config.end_icon, swipe_marks_read),
                                    swipe_start_color = swipe_action_color(start_action, colors),
                                    swipe_end_color = swipe_action_color(end_action, colors),
                                    on_swipe_start = row_on_swipe_start,
                                    on_swipe_end = row_on_swipe_end,
                                    haptic_enabled = haptic_enabled,
                                    user_prefs = settings_state.preferences,
                                    cached_geometry = row_geometry,
                                    swipe_reset_token = if (swipe_reset_thread_id == thread.thread_id) swipe_reset_nonce else 0,
                                    swipe_removes_row = row_swipe_removes,
                                )
                            }
                        }

                        if (
                            alias_sent_visible &&
                            sender_alias_backfill_status == org.astermail.android.mail.MailRepository.SenderAliasBackfillStatus.running
                        ) {
                            item(key = "_alias_sent_indexing", contentType = "alias_sent_indexing") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (list_items_animate) Modifier.animateItem() else Modifier)
                                        .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = stringResource(R.string.alias_sent_indexing),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.text_muted,
                                        modifier = Modifier.image_theme_panel(colors, 14.dp, 8.dp, 12.dp),
                                    )
                                }
                            }
                        }
                        if (footer_skeleton_shown) {
                            items(
                                count = 3,
                                key = { "_loading_more_$it" },
                                contentType = { "skeleton_row" },
                            ) { skeleton_index ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (list_items_animate) Modifier.animateItem() else Modifier),
                                ) {
                                    inbox_skeleton_row(
                                        list_density = settings_state.preferences?.mail_list_density,
                                        is_first = false,
                                        is_last = skeleton_index == 2,
                                        show_avatar = settings_state.preferences?.show_profile_pictures != false,
                                        show_preview = settings_state.preferences?.show_email_preview != false,
                                    )
                                }
                            }
                        } else if (
                            filtered_load_more_wanted(
                                active_filter = active_filter,
                                has_more = inbox_state.has_more,
                                is_busy = inbox_state.is_loading || inbox_state.is_loading_more || inbox_state.initial,
                                loaded_items = inbox_state.items.size,
                            )
                        ) {
                            item(key = "_filtered_load_more", contentType = "filtered_load_more") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem() else Modifier),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Spacer(Modifier.height(AsterSpacing.sm))
                                    TextButton(
                                        onClick = { mail_vm.load_more(current_tab_filter) },
                                        modifier = Modifier.testTag("filtered_load_more"),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.check_for_older_messages),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.accent_blue,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                    Spacer(Modifier.height(AsterSpacing.sm))
                                }
                            }
                        } else if (
                            !inbox_state.has_more &&
                            !inbox_state.is_loading &&
                            !inbox_state.initial &&
                            listed_threads.isNotEmpty()
                        ) {
                            item(key = "_no_more", contentType = "no_more") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().then(if (list_items_animate) Modifier.animateItem() else Modifier),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Spacer(Modifier.height(AsterSpacing.md))
                                    Text(
                                        text = stringResource(R.string.no_more_messages),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.text_muted,
                                        modifier = Modifier.image_theme_panel(colors, 14.dp, 8.dp, 12.dp),
                                    )
                                    Spacer(Modifier.height(AsterSpacing.sm))
                                }
                            }
                        }
                    }
                    org.astermail.android.ui.common.vertical_scroll_bar(
                        state = list_state,
                        modifier = Modifier.align(Alignment.TopEnd),
                        top_inset = header_height_dp,
                        bottom_inset = list_bottom_pad,
                        drag_signal = fast_scroll_drag,
                    )
                }
                inbox_skeleton_layer(
                    phase = skeleton_phase,
                    modifier = Modifier.padding(top = header_height_dp + AsterSpacing.sm),
                    live_geometry = skeleton_geometry_of(settings_state.preferences),
                )
                pull_indicator()
            }
        }

        val header_bg = colors.bg_primary
        val chrome_ramp_px = with(density) { chrome_reveal_distance.toPx() }
        val chrome_reveal by remember(list_state, chrome_ramp_px) {
            derivedStateOf {
                if (list_state.firstVisibleItemIndex > 0) {
                    1f
                } else {
                    (list_state.firstVisibleItemScrollOffset / chrome_ramp_px).coerceIn(0f, 1f)
                }
            }
        }
        val chrome_alpha = { if (colors.is_translucent) chrome_reveal else 1f }
        val header_fade_alpha by animateFloatAsState(
            targetValue = if (scrolled_elevation && !colors.is_glass) 1f else 0f,
            animationSpec = AsterSpring.effects(),
            label = "header_fade_alpha",
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .offset { IntOffset(0, header_offset_px.floatValue.roundToInt()) }
                .graphicsLayer()
                .onSizeChanged {
                    if (it.height <= 0) return@onSizeChanged
                    header_height_px = it.height
                    if (!select_mode) {
                        org.astermail.android.ui.common.store_header_height_px(
                            context_for_prefs,
                            "inbox",
                            header_cache_width,
                            header_cache_orientation,
                            it.height,
                        )
                    }
                }
                .bottom_scrim_fade(color = header_bg) {
                    val limit = header_height_px.toFloat()
                    val slide = if (limit == 0f) {
                        1f
                    } else {
                        1f - (-header_offset_px.floatValue / limit).coerceIn(0f, 1f)
                    }
                    header_fade_alpha * slide * chrome_alpha()
                }
                .glass_chrome(
                    colors = colors,
                    alpha = {
                        val limit = header_height_px.toFloat()
                        val slide = if (limit == 0f) {
                            1f
                        } else {
                            1f - (-header_offset_px.floatValue / limit).coerceIn(0f, 1f)
                        }
                        slide * chrome_alpha()
                    },
                    solid = header_bg,
                ),
        ) {
          Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(status_bar_top))
                    inbox_top_bar(
                        folder_title = display_title ?: folder_display_name(current_folder),
                        search_scoped = search_scoped_to_title || org.astermail.android.mail.search_scope_query(current_folder) != null,
                        unread_count = folder_count,
                        unread_count_refreshing = unread_count_refreshing(
                            folder = current_folder,
                            category_counts = categories_enabled && category_unread.isNotEmpty(),
                            stats_refreshing = inbox_state.stats_refreshing,
                            list_refreshing = state_matches_folder && list_count_refreshing(inbox_state),
                        ),
                        on_open_drawer = on_open_drawer,
                        on_open_search = on_open_search,
                        on_enter_select_mode = {
                            select_mode = true
                            selected_ids.clear()
                        },
                        on_refresh = { do_refresh() },
                        on_mark_all_read = { target_read -> mark_all_read(target_read) },
                        has_unread = folder_has_unread,
                        on_select_all = { select_all() },
                        on_open_settings = on_open_settings,
                        on_open_upgrade = on_open_upgrade,
                        show_upgrade = show_upgrade_button,
                        on_empty_trash = { empty_folder_pending = empty_folder_action.trash },
                        on_empty_spam = { empty_folder_pending = empty_folder_action.spam },
                        sort_mode = sort_mode,
                        on_sort_change = { sort_mode = it; sort_mode_user_set = true },
                        show_divider = scrolled_elevation && !colors.is_glass,
                        current_folder = current_folder,
                        on_folder_change = on_folder_change,
                        custom_folders = custom_folders,
                        on_custom_folder_change = on_custom_folder_change,
                        folder_unread_counts = folder_unread_counts,
                        all_mail_include_spam = all_mail_include_spam,
                        all_mail_include_trash = all_mail_include_trash,
                        on_all_mail_scope_change = on_all_mail_scope_change,
                        show_tools = tools_visible,
                        active_filter = active_filter,
                        on_filter_change = {
                            if (it != active_filter) exit_select_mode()
                            active_filter = it
                        },
                        on_quick_action = { run_quick_action(it) },
                        selection_content = if (select_mode) {
                            {
                                select_mode_top_bar(
                                    selected_count = selection_count,
                                    on_close = { exit_select_mode() },
                                    on_select_all = { toggle_select_all() },
                                    counting = select_all_loading,
                                    all_selected = date_state.select_all_engaged(select_all_active, selected_ids.size),
                                )
                            }
                        } else {
                            null
                        },
                        alias_direction = alias_direction,
                        on_alias_direction_change = on_alias_direction_change,
                        on_open_account = on_open_account,
                        account_email = top_bar_identity.email,
                        account_name = top_bar_identity.display_name,
                        account_profile_picture = top_bar_identity.profile_picture,
                        account_profile_color = top_bar_identity.profile_color,
                    )
            scope_selection_banner(
                offered = can_offer_scope_selection,
                confirmed = scope_selection,
                folder_total = folder_total,
                folder_name = display_title ?: folder_display_name(current_folder),
                crosses_categories = categories_enabled,
                on_confirm = { scope_selection_confirmed = true },
            )
          }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(status_bar_top)
                .glass_chrome(
                    colors = colors,
                    alpha = chrome_alpha,
                    solid = colors.bg_primary,
                ),
        )

        val chrome_reduce_motion = aster_reduce_motion()
        androidx.compose.animation.AnimatedVisibility(
            visible = select_mode,
            enter = if (chrome_reduce_motion) {
                aster_fade_in(true)
            } else {
                androidx.compose.animation.slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = tween(AsterMotionSpec.fade_enter_ms, easing = AsterEasing.emphasized_decelerate),
                ) + aster_fade_in()
            },
            exit = if (chrome_reduce_motion) {
                aster_fade_out(true)
            } else {
                androidx.compose.animation.slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(AsterMotionSpec.icon_ms, easing = AsterEasing.emphasized_accelerate),
                ) + aster_fade_out()
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            select_mode_bottom_bar(
                selected_count = selection_count,
                custom_actions = selection_toolbar_slots,
                on_action = { run_selection_action(it) },
                on_more = { show_selection_overflow = true },
                current_folder = selection_folder,
                selection_all_starred = selection_all_starred,
                selection_all_read = selection_all_read,
                show_category = categories_enabled,
                report_blocked = selection_all_system,
            )
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = !select_mode,
            enter = if (chrome_reduce_motion) {
                aster_fade_in(true)
            } else {
                androidx.compose.animation.slideInHorizontally(
                    animationSpec = tween(AsterMotionSpec.fade_enter_ms, easing = AsterEasing.emphasized_decelerate),
                    initialOffsetX = { it },
                ) + aster_fade_in()
            },
            exit = if (chrome_reduce_motion) {
                aster_fade_out(true)
            } else {
                androidx.compose.animation.slideOutHorizontally(
                    animationSpec = tween(AsterMotionSpec.icon_ms, easing = AsterEasing.emphasized_accelerate),
                    targetOffsetX = { it },
                ) + aster_fade_out()
            },
            modifier = Modifier.align(Alignment.BottomEnd),
        ) {
            compose_fab(
                expanded = !header_hidden,
                on_click = {
                    if (haptic_enabled) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    on_compose()
                },
            )
        }

        if (show_selection_overflow) {
            val single_block_sender = if (selection_all_system || scope_selection) {
                null
            } else {
                selection_block_sender(emails, selected_ids)
            }
            selection_overflow_sheet(
                on_close = { show_selection_overflow = false },
                on_action = { id ->
                    show_selection_overflow = false
                    if (id == "block") {
                        pending_inbox_block_sender = single_block_sender
                    } else {
                        run_selection_action(id)
                    }
                },
                show_block = single_block_sender != null,
                show_unsnooze = current_folder == "snoozed",
                current_folder = selection_folder,
                selection_all_starred = selection_all_starred,
                show_category = categories_enabled,
                report_blocked = selection_all_system,
                on_customize = {
                    show_selection_overflow = false
                    on_customize_toolbar()
                },
            )
        }

        pending_inbox_block_sender?.let { block_raw ->
            block_sender_flow(
                raw_sender = block_raw,
                settings_vm = settings_vm,
                mail_vm = mail_vm,
                on_dismiss = { pending_inbox_block_sender = null },
                on_result = { ok, target ->
                    org.astermail.android.ui.common.app_toast.show(
                        if (ok) {
                            toast_context.getString(R.string.sender_blocked_named, target.value)
                        } else {
                            toast_context.getString(R.string.failed_block_sender)
                        },
                    )
                    if (ok) exit_select_mode()
                },
            )
        }

        scheduled_sheet_item?.let { scheduled_item ->
            val picker_context = LocalContext.current
            val picker_theme = org.astermail.android.ui.common.picker_theme_res()
            scheduled_actions_sheet(
                item = scheduled_item,
                on_close = { scheduled_sheet_item = null },
                on_send_now = {
                    scheduled_sheet_item = null
                    mail_vm.send_scheduled_now(scheduled_item.id)
                },
                on_reschedule = {
                    scheduled_sheet_item = null
                    show_reschedule_picker(
                        context = picker_context,
                        theme_res = picker_theme,
                        initial_iso = scheduled_item.timestamp,
                        on_picked = { iso -> mail_vm.reschedule_scheduled(scheduled_item.id, iso) },
                        on_cancel = {},
                        on_invalid = {
                            org.astermail.android.ui.common.app_toast.show(picker_context.getString(R.string.schedule_time_in_past).toString())
                        },
                        on_too_far_ahead = {
                            org.astermail.android.ui.common.app_toast.show(picker_context.getString(R.string.scheduled_too_far_ahead).toString())
                        },
                    )
                },
                on_delete = {
                    scheduled_sheet_item = null
                    mail_vm.delete_scheduled(scheduled_item.id)
                },
            )
        }

        if (show_bulk_folder_sheet) {
            val unnamed_folder_label = stringResource(R.string.unnamed_folder)
            val folder_decrypt_failed_label = stringResource(R.string.folder_decrypt_failed)
            val folder_nodes = org.astermail.android.folders.flatten_folder_tree(settings_state.labels)
            val folder_items = folder_nodes
                .map { node ->
                    val label = node.label
                    val readable = org.astermail.android.labels.readable_label_name(label)
                    label.copy(encrypted_name = readable ?: folder_decrypt_failed_label)
                }
            label_picker_sheet(
                title = stringResource(R.string.move_to_folder),
                empty_message = stringResource(R.string.no_folders_yet_create),
                items = folder_items,
                depths = folder_nodes.associate { it.label.label_token to it.depth },
                on_close = { show_bulk_folder_sheet = false },
                on_pick = { picked ->
                    val display = picked.encrypted_name?.takeIf { it.isNotBlank() }
                        ?: unnamed_folder_label
                    show_bulk_folder_sheet = false
                    move_selected_to_folder(picked.label_token, display)
                },
                on_move_to_inbox = if (can_move_to_inbox(current_folder)) {
                    {
                        show_bulk_folder_sheet = false
                        move_selected_to_inbox()
                    }
                } else {
                    null
                },
                system_targets = org.astermail.android.mail.system_move_targets(
                    selection_folder,
                    selection_all_starred,
                    report_blocked = selection_all_system,
                ),
                on_system_target = { target ->
                    show_bulk_folder_sheet = false
                    run_selection_action(target)
                },
            )
        }

        if (show_bulk_label_sheet) {
            bulk_label_sheet(
                tags = settings_state.tags,
                selected_ids = selected_email_ids(),
                tag_tokens_of = { ids -> inbox_state.items.filter { it.id in ids }.map { it.tag_tokens } },
                gather = { deliver -> with_selection_ids(deliver) },
                on_apply = { ids, tag_token, display -> mail_vm.apply_tag_bulk(ids, tag_token, display) },
                on_remove = { ids, tag_token, display -> mail_vm.remove_tag_bulk(ids, tag_token, display) },
                create_tag = { name, color, icon, parent_token, on_created ->
                    settings_vm.create_tag(
                        name = name,
                        color = color,
                        icon = icon,
                        parent_token = parent_token,
                        on_created = on_created,
                    )
                },
                on_close = { changed ->
                    show_bulk_label_sheet = false
                    if (changed) exit_select_mode()
                },
            )
        }

        if (show_bulk_category_sheet && categories_enabled) {
            move_to_category_sheet(
                current_category = active_category,
                active_tabs = active_tabs,
                custom_categories = settings_state.preferences?.custom_categories.orEmpty(),
                on_pick = { picked -> move_selected_to_category(picked) },
                on_close = { show_bulk_category_sheet = false },
            )
        }

        if (show_bulk_snooze_sheet) {
            snooze_sheet(
                on_close = { show_bulk_snooze_sheet = false },
                on_pick = { iso, label ->
                    show_bulk_snooze_sheet = false
                    snooze_selected(iso, label)
                },
            )
        }

        if (swipe_folder_ids.isNotEmpty()) {
            val pending_folder_ids = swipe_folder_ids
            val unnamed_folder_label = stringResource(R.string.unnamed_folder)
            val folder_decrypt_failed_label = stringResource(R.string.folder_decrypt_failed)
            val folder_nodes = org.astermail.android.folders.flatten_folder_tree(settings_state.labels)
            val folder_items = folder_nodes
                .map { node ->
                    val label = node.label
                    val readable = org.astermail.android.labels.readable_label_name(label)
                    label.copy(encrypted_name = readable ?: folder_decrypt_failed_label)
                }
            label_picker_sheet(
                title = stringResource(R.string.move_to_folder),
                empty_message = stringResource(R.string.no_folders_yet_create),
                items = folder_items,
                depths = folder_nodes.associate { it.label.label_token to it.depth },
                on_close = { swipe_folder_ids = emptyList() },
                on_pick = { picked ->
                    val display = picked.encrypted_name?.takeIf { it.isNotBlank() }
                        ?: unnamed_folder_label
                    swipe_folder_ids = emptyList()
                    mail_vm.move_to_folder_bulk(pending_folder_ids, picked.label_token, display, with_undo = true)
                },
                on_move_to_inbox = null,
            )
        }

        if (swipe_snooze_ids.isNotEmpty()) {
            val pending_snooze_ids = swipe_snooze_ids
            snooze_sheet(
                on_close = { swipe_snooze_ids = emptyList() },
                on_pick = { iso, label ->
                    swipe_snooze_ids = emptyList()
                    mail_vm.snooze_bulk(pending_snooze_ids, iso, label)
                    emails.removeAll { pending_snooze_ids.contains(it.id) }
                },
            )
        }

        if (show_bulk_delete_permanent_dialog) {
            org.astermail.android.design.components.AsterAlertDialog(
                on_dismiss = { show_bulk_delete_permanent_dialog = false },
                title = stringResource(R.string.confirm_delete_permanent_title),
                message = if (bulk_delete_permanent_is_scope) {
                    stringResource(R.string.empty_trash_confirm)
                } else {
                    stringResource(
                        R.string.confirm_delete_permanent_message_count,
                        pluralStringResource(
                            R.plurals.common_messages_count,
                            selection_count,
                            selection_count,
                        ),
                    )
                },
                confirm_label = stringResource(R.string.swipe_delete_forever),
                cancel_label = stringResource(R.string.cancel),
                confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
                on_confirm = {
                    show_bulk_delete_permanent_dialog = false
                    if (bulk_delete_permanent_is_scope) {
                        mail_vm.empty_trash()
                        exit_select_mode()
                    } else {
                        apply_selection_action("delete_permanent")
                    }
                },
            )
        }

        val pending_delete_old = quick_delete_old_pending
        if (pending_delete_old != null) {
            org.astermail.android.design.components.AsterAlertDialog(
                on_dismiss = { quick_delete_old_pending = null },
                title = stringResource(R.string.delete_emails_older_than_30_days),
                message = pluralStringResource(
                    R.plurals.quick_action_delete_old_confirm,
                    pending_delete_old.thread_ids.size,
                    pending_delete_old.thread_ids.size,
                ),
                confirm_label = stringResource(R.string.delete),
                cancel_label = stringResource(R.string.cancel),
                confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
                on_confirm = {
                    quick_delete_old_pending = null
                    mail_vm.trash(pending_delete_old.ids, pending_delete_old.thread_ids.size)
                    emails.removeAll {
                        thread_row_covers(it, pending_delete_old.thread_ids, grouping_enabled)
                    }
                },
            )
        }

        if (show_discard_drafts_dialog) {
            org.astermail.android.design.components.AsterAlertDialog(
                on_dismiss = { show_discard_drafts_dialog = false },
                title = pluralStringResource(
                    R.plurals.discard_drafts_confirm_title,
                    selection_count,
                    selection_count,
                ),
                message = stringResource(R.string.discard_drafts_confirm_message),
                confirm_label = stringResource(R.string.discard),
                cancel_label = stringResource(R.string.cancel),
                confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
                on_confirm = {
                    show_discard_drafts_dialog = false
                    if (select_mode && current_folder == "drafts") perform_selection_action("trash")
                },
            )
        }

        if (selection_confirm_pending != null) confirm_action_dialog(
            action = selection_confirm_pending!!,
            on_dismiss = { selection_confirm_pending = null },
            on_confirm = {
                val action = selection_confirm_pending
                selection_confirm_pending = null
                if (select_mode && action != null) perform_selection_action(action)
            },
        )

        empty_folder_pending?.let { action ->
            org.astermail.android.design.components.AsterAlertDialog(
                on_dismiss = { empty_folder_pending = null },
                title = stringResource(action.label),
                message = stringResource(action.confirm_message),
                confirm_label = stringResource(R.string.delete_all),
                cancel_label = stringResource(R.string.cancel),
                confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
                on_confirm = {
                    empty_folder_pending = null
                    when (action) {
                        empty_folder_action.trash -> mail_vm.empty_trash()
                        empty_folder_action.spam -> mail_vm.empty_spam()
                    }
                },
            )
        }

        if (confirm_action_pending != null) {
            val pending_action = confirm_action_pending!!
            val pending_ids = confirm_item_ids_pending
            val pending_thread = confirm_thread_id_pending
            fun dismiss_confirm() {
                if (pending_thread != null) {
                    swipe_reset_thread_id = pending_thread
                    swipe_reset_nonce += 1
                }
                confirm_action_pending = null
                confirm_item_ids_pending = emptyList()
                confirm_thread_id_pending = null
            }
            confirm_action_dialog(
                action = pending_action,
                on_dismiss = { dismiss_confirm() },
                on_confirm = {
                    if (pending_thread != null) {
                        action_feedback(pending_action)
                        execute_swipe_action(
                            pending_action, pending_ids, mail_vm, emails, pending_thread, current_folder, grouping_enabled,
                            on_read_mutation = { mutated -> mutated.forEach { note_read_mutation(it) } },
                            on_star_mutation = { mutated -> mutated.forEach { note_star_mutation(it) } },
                        )
                    }
                    dismiss_confirm()
                },
            )
        }
    }
}

private class storage_nudge_text(val usage: String, val offer: String)

@Composable
private fun storage_nudge_text_for(
    show_storage_nudge: Boolean,
    storage_nudge_used: Long,
    storage_nudge_total: Long,
    settings_state: org.astermail.android.settings.SettingsUiState,
    billing_vm: org.astermail.android.billing.BillingViewModel,
    billing_state: org.astermail.android.billing.BillingUiState,
): storage_nudge_text {
    val storage_nudge_play = org.astermail.android.billing.remember_play_install()
    LaunchedEffect(show_storage_nudge) {
        if (!show_storage_nudge) return@LaunchedEffect
        if (billing_state.storage_addons == null) billing_vm.load_storage_addons()
        if (storage_nudge_play) billing_vm.load_play_offers()
    }
    val storage_nudge_quotes = if (storage_nudge_play) {
        org.astermail.android.billing.play_storage_addon_quotes(
            billing_state.storage_addons?.available_addons.orEmpty(),
            billing_state.play_offers,
            billing_state.play_addon_products,
        )
    } else {
        org.astermail.android.billing.card_storage_addon_quotes(billing_state.storage_addons?.available_addons.orEmpty())
    }
    val storage_nudge_offer = pick_storage_nudge_offer(storage_nudge_quotes, storage_nudge_used, storage_nudge_total)
    val storage_nudge_currency = billing_state.play_currency?.takeIf { storage_nudge_play && billing_state.play_enabled }
        ?: settings_state.subscription?.currency?.takeIf { it.isNotBlank() }
        ?: billing_state.subscription?.currency?.takeIf { it.isNotBlank() }
        ?: "usd"
    val storage_nudge_offer_text = storage_nudge_offer?.let { quote ->
        val price = quote.monthly_label
            ?: org.astermail.android.billing.format_money((quote.monthly_cents ?: 0).toLong(), storage_nudge_currency)
        stringResource(R.string.storage_nudge_offer, quote.name, price)
    } ?: stringResource(R.string.storage_nudge_offer_generic)
    val storage_nudge_usage_text = stringResource(
        R.string.storage_used_of_total,
        org.astermail.android.ui.settings.detail.format_storage_short(storage_nudge_used),
        org.astermail.android.ui.settings.detail.format_storage_short(storage_nudge_total),
    )
    return storage_nudge_text(usage = storage_nudge_usage_text, offer = storage_nudge_offer_text)
}

internal data class quick_switch_folder(
    val id: String,
    val label_res: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

internal val quick_switch_folders = listOf(
    quick_switch_folder("inbox", R.string.folder_inbox, TablerIcons.Inbox),
    quick_switch_folder("sent", R.string.folder_sent, TablerIcons.Send.auto_mirrored()),
    quick_switch_folder("drafts", R.string.folder_drafts, TablerIcons.FileText),
    quick_switch_folder("archive", R.string.folder_archive, TablerIcons.Archive),
    quick_switch_folder("starred", R.string.folder_starred, TablerIcons.Star),
    quick_switch_folder("scheduled", R.string.folder_scheduled, TablerIcons.Clock),
    quick_switch_folder("snoozed", R.string.folder_snoozed, TablerIcons.BellMinus),
    quick_switch_folder("spam", R.string.folder_spam, TablerIcons.AlertTriangle),
    quick_switch_folder("trash", R.string.folder_trash, TablerIcons.Trash),
    quick_switch_folder("all", R.string.folder_all_mail, all_mail_icon),
)

data class quick_folder_node(
    val id: String,
    val name: String,
    val depth: Int,
    val has_children: Boolean,
    val parent_id: String?,
    val color: String? = null,
)

private fun folder_ancestor_ids(nodes: List<quick_folder_node>, id: String?): Set<String> {
    if (id == null) return emptySet()
    val by_id = nodes.associateBy { it.id }
    val result = mutableSetOf<String>()
    var current = by_id[id]?.parent_id
    while (current != null && result.add(current)) {
        current = by_id[current]?.parent_id
    }
    return result
}

@Composable
private fun folder_tree_dropdown_items(
    nodes: List<quick_folder_node>,
    current_folder: String,
    folder_unread_counts: Map<String, Int>,
    on_select: (String, String) -> Unit,
) {
    val colors = AsterMaterial.colors
    val expanded = remember(nodes, current_folder) {
        mutableStateListOf<String>().apply { addAll(folder_ancestor_ids(nodes, current_folder)) }
    }
    val by_id = remember(nodes) { nodes.associateBy { it.id } }
    val visible = nodes.filter { node ->
        var parent = node.parent_id
        var shown = true
        while (parent != null) {
            if (parent !in expanded) {
                shown = false
                break
            }
            parent = by_id[parent]?.parent_id
        }
        shown
    }
    val has_nesting = visible.any { it.has_children }
    visible.forEach { node ->
        val is_expanded = node.id in expanded
        aster_menu_item(
            label = node.name,
            icon = TablerIcons.Folder,
            icon_tint = node.color
                ?.takeIf { it.startsWith("#") }
                ?.let { org.astermail.android.design.parse_hex_color_safe(it) },
            selected = node.id == current_folder,
            count = folder_unread_counts[node.id] ?: 0,
            indent = (node.depth * 14).dp,
            leading = if (!has_nesting) null else ({
                if (node.has_children) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(SquircleShape(8.dp))
                            .clickable {
                                if (is_expanded) expanded.remove(node.id) else expanded.add(node.id)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (is_expanded) TablerIcons.ChevronDown else TablerIcons.ChevronRight,
                            contentDescription = stringResource(
                                if (is_expanded) R.string.collapse_folder else R.string.expand_folder,
                                node.name,
                            ),
                            tint = colors.text_muted,
                            modifier = Modifier.size(16.dp).mirror_in_rtl(),
                        )
                    }
                } else {
                    Spacer(Modifier.width(22.dp))
                }
            }),
            on_click = { on_select(node.id, node.name) },
        )
    }
}

@Composable
private fun all_mail_scope_chip(
    label: String,
    active: Boolean,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .clip(AsterShapes.control)
            .background(if (active) tonal_surface_color(colors, colors.accent_blue) else field_surface_color(colors))
            .clickable(onClick = on_click)
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .testTag("all_mail_chip_$label"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (active) {
            Icon(
                imageVector = TablerIcons.Check,
                contentDescription = null,
                tint = colors.accent_blue,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = label,
            color = if (active) colors.accent_blue else colors.text_secondary,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun inbox_top_bar(
    folder_title: String,
    search_scoped: Boolean = false,
    unread_count: Int,
    unread_count_refreshing: Boolean = false,
    on_open_drawer: () -> Unit,
    on_open_search: () -> Unit,
    on_enter_select_mode: () -> Unit,
    on_refresh: () -> Unit,
    on_mark_all_read: (Boolean) -> Unit,
    has_unread: Boolean,
    on_select_all: () -> Unit,
    on_open_settings: () -> Unit,
    on_open_account: () -> Unit = on_open_settings,
    on_open_upgrade: () -> Unit = {},
    show_upgrade: Boolean = true,
    on_empty_trash: () -> Unit = {},
    on_empty_spam: () -> Unit = {},
    sort_mode: InboxSortMode,
    on_sort_change: (InboxSortMode) -> Unit,
    show_divider: Boolean,
    current_folder: String = "inbox",
    on_folder_change: (String) -> Unit = {},
    custom_folders: List<quick_folder_node> = emptyList(),
    on_custom_folder_change: (String, String) -> Unit = { _, _ -> },
    folder_unread_counts: Map<String, Int> = emptyMap(),
    all_mail_include_spam: Boolean = false,
    all_mail_include_trash: Boolean = false,
    on_all_mail_scope_change: (Boolean, Boolean) -> Unit = { _, _ -> },
    show_tools: Boolean = true,
    active_filter: String = inbox_filter_all,
    on_filter_change: (String) -> Unit = {},
    on_quick_action: (String) -> Unit = {},
    selection_content: (@Composable () -> Unit)? = null,
    alias_direction: String? = null,
    on_alias_direction_change: (String) -> Unit = {},
    account_email: String = "",
    account_name: String = "",
    account_profile_picture: String? = null,
    account_profile_color: String? = null,
) {
    val colors = AsterMaterial.colors
    val header_reduce_motion = aster_reduce_motion()
    val last_selection_content = remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    if (selection_content != null) last_selection_content.value = selection_content
    var folder_menu_open by remember { mutableStateOf(false) }
    var overflow_menu_open by remember { mutableStateOf(false) }

    val folder_switcher: @Composable (Modifier) -> Unit = { switcher_modifier ->
            Box(modifier = switcher_modifier) {
                Row(
                    modifier = Modifier
                        .clip(SquircleShape(12.dp))
                        .clickable { folder_menu_open = true }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = folder_title,
                        color = colors.text_secondary,
                        fontWeight = FontWeight.Medium,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .widthIn(max = 180.dp),
                    )
                    if (unread_count > 0) {
                        val count_alpha by animateFloatAsState(
                            targetValue = if (unread_count_refreshing) STALE_COUNT_ALPHA else 1f,
                            animationSpec = tween(180),
                            label = "unread_count_alpha",
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = unread_count.toString(),
                            color = colors.accent_blue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            modifier = Modifier.graphicsLayer { alpha = count_alpha },
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = TablerIcons.ChevronDown,
                        contentDescription = stringResource(R.string.switch_folder),
                        tint = colors.text_muted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                aster_menu(
                    expanded = folder_menu_open,
                    on_dismiss = { folder_menu_open = false },
                ) {
                    quick_switch_folders.forEach { entry ->
                        val entry_selected = if (entry.id == all_mail_folder) {
                            is_all_mail_folder(current_folder)
                        } else {
                            entry.id == current_folder
                        }
                        aster_menu_item(
                            label = stringResource(entry.label_res),
                            icon = entry.icon,
                            selected = entry_selected,
                            count = folder_unread_counts[entry.id] ?: 0,
                            on_click = {
                                folder_menu_open = false
                                if (!entry_selected) on_folder_change(entry.id)
                            },
                        )
                    }
                    if (custom_folders.isNotEmpty()) {
                        folder_tree_dropdown_items(
                            nodes = custom_folders,
                            current_folder = current_folder,
                            folder_unread_counts = folder_unread_counts,
                            on_select = { id, name ->
                                folder_menu_open = false
                                if (id != current_folder) on_custom_folder_change(id, name)
                            },
                        )
                    }
                }
            }
    }

    var filter_menu_open by remember { mutableStateOf(false) }
    var quick_menu_open by remember { mutableStateOf(false) }

    val filter_button: @Composable () -> Unit = {
        Box {
            AsterIconButton(
                icon = TablerIcons.Filter,
                content_description = stringResource(R.string.filters),
                onClick = { filter_menu_open = true },
                tint = if (active_filter != inbox_filter_all) colors.accent_blue else Color.Unspecified,
                modifier = Modifier.testTag("inbox_filters"),
            )
            aster_menu(
                expanded = filter_menu_open,
                on_dismiss = { filter_menu_open = false },
            ) {
                if (alias_direction != null) {
                    aster_menu_section_label(stringResource(R.string.alias_direction_label))
                    listOf(
                        org.astermail.android.mail.alias_direction_all to R.string.alias_direction_all,
                        org.astermail.android.mail.alias_direction_received to R.string.alias_direction_received,
                        org.astermail.android.mail.alias_direction_sent to R.string.alias_direction_sent,
                    ).forEach { (id, label) ->
                        sort_menu_item(stringResource(label), alias_direction == id) {
                            filter_menu_open = false
                            if (alias_direction != id) on_alias_direction_change(id)
                        }
                    }
                }
                aster_menu_section_label(stringResource(R.string.filters))
                listOf(
                    inbox_filter_all to R.string.all_emails,
                    inbox_filter_unread to R.string.filter_unread_only,
                    inbox_filter_read to R.string.read_only,
                    inbox_filter_attachments to R.string.with_attachments,
                ).forEach { (id, label) ->
                    sort_menu_item(stringResource(label), active_filter == id) {
                        filter_menu_open = false
                        if (active_filter != id) on_filter_change(id)
                    }
                }
                aster_menu_section_label(stringResource(R.string.sort_by))
                listOf(
                    InboxSortMode.newest to R.string.sort_newest,
                    InboxSortMode.oldest to R.string.sort_oldest,
                    InboxSortMode.unread_first to R.string.sort_unread,
                    InboxSortMode.starred_first to R.string.sort_starred,
                ).forEach { (mode, label) ->
                    sort_menu_item(stringResource(label), sort_mode == mode) {
                        filter_menu_open = false
                        on_sort_change(mode)
                    }
                }
            }
        }
    }

    val quick_actions_button: @Composable () -> Unit = {
        Box {
            AsterIconButton(
                icon = TablerIcons.Bolt,
                content_description = stringResource(R.string.quick_actions),
                onClick = { quick_menu_open = true },
                modifier = Modifier.testTag("inbox_quick_actions"),
            )
            aster_menu(
                expanded = quick_menu_open,
                on_dismiss = { quick_menu_open = false },
            ) {
                overflow_menu_item(
                    label = stringResource(R.string.mark_all_read),
                    icon = mark_read_icon,
                ) {
                    quick_menu_open = false
                    on_quick_action(inbox_quick_action_mark_all_read)
                }
                overflow_menu_item(
                    label = stringResource(R.string.archive_all_read_emails),
                    icon = TablerIcons.Archive,
                ) {
                    quick_menu_open = false
                    on_quick_action(inbox_quick_action_archive_read)
                }
                overflow_menu_item(
                    label = stringResource(R.string.delete_emails_older_than_30_days),
                    icon = TablerIcons.Trash,
                ) {
                    quick_menu_open = false
                    on_quick_action(inbox_quick_action_delete_old)
                }
            }
        }
    }

    val overflow_button: @Composable () -> Unit = {
            Box {
                AsterIconButton(
                    icon = TablerIcons.DotsVertical,
                    content_description = stringResource(R.string.more_options),
                    onClick = { overflow_menu_open = true },
                    modifier = Modifier.testTag("inbox_overflow"),
                )
                aster_menu(
                    expanded = overflow_menu_open,
                    on_dismiss = { overflow_menu_open = false },
                ) {
                    if (alias_direction != null && !show_tools) {
                        aster_menu_section_label(stringResource(R.string.alias_direction_label))
                        listOf(
                            org.astermail.android.mail.alias_direction_all to R.string.alias_direction_all,
                            org.astermail.android.mail.alias_direction_received to R.string.alias_direction_received,
                            org.astermail.android.mail.alias_direction_sent to R.string.alias_direction_sent,
                        ).forEach { (id, label) ->
                            sort_menu_item(stringResource(label), alias_direction == id) {
                                overflow_menu_open = false
                                if (alias_direction != id) on_alias_direction_change(id)
                            }
                        }
                    }
                    overflow_menu_item(
                        label = stringResource(if (has_unread) R.string.mark_all_read else R.string.mark_all_unread),
                        icon = read_toggle_icon(is_read = !has_unread),
                    ) {
                        overflow_menu_open = false
                        on_mark_all_read(has_unread)
                    }
                    overflow_menu_item(
                        label = stringResource(R.string.select),
                        icon = TablerIcons.SquareCheck,
                    ) {
                        overflow_menu_open = false
                        on_enter_select_mode()
                    }
                    overflow_menu_item(
                        label = stringResource(R.string.refresh),
                        icon = TablerIcons.Refresh,
                    ) {
                        overflow_menu_open = false
                        on_refresh()
                    }
                    empty_folder_action_for(current_folder)?.let { action ->
                        overflow_menu_item(
                            label = stringResource(action.label),
                            icon = TablerIcons.Trash,
                        ) {
                            overflow_menu_open = false
                            when (action) {
                                empty_folder_action.trash -> on_empty_trash()
                                empty_folder_action.spam -> on_empty_spam()
                            }
                        }
                    }
                    if (!show_tools) {
                        aster_menu_section_label(stringResource(R.string.sort_by))
                        sort_menu_item(stringResource(R.string.sort_newest), sort_mode == InboxSortMode.newest) {
                            overflow_menu_open = false
                            on_sort_change(InboxSortMode.newest)
                        }
                        sort_menu_item(stringResource(R.string.sort_oldest), sort_mode == InboxSortMode.oldest) {
                            overflow_menu_open = false
                            on_sort_change(InboxSortMode.oldest)
                        }
                        sort_menu_item(stringResource(R.string.sort_unread), sort_mode == InboxSortMode.unread_first) {
                            overflow_menu_open = false
                            on_sort_change(InboxSortMode.unread_first)
                        }
                        sort_menu_item(stringResource(R.string.sort_starred), sort_mode == InboxSortMode.starred_first) {
                            overflow_menu_open = false
                            on_sort_change(InboxSortMode.starred_first)
                        }
                    }
                }
            }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.xs)
                .padding(top = AsterSpacing.sm, bottom = AsterSpacing.xs)
                .height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            org.astermail.android.design.components.AsterIconSlotButton(
                content_description = stringResource(R.string.open_drawer),
                onClick = on_open_drawer,
                modifier = Modifier.testTag("open_drawer"),
            ) { tint, icon_modifier ->
                org.astermail.android.design.components.menu_back_return_morph_icon(
                    tint = tint,
                    modifier = icon_modifier.mirror_in_rtl(),
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
                    .padding(horizontal = AsterSpacing.sm)
                    .acrylic(colors, SquircleShape(26.dp), search_field_bg_color(colors))
                    .clickable { on_open_search() }
                    .padding(horizontal = AsterSpacing.lg)
                    .testTag("search"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                val fallback_label = stringResource(R.string.search_mail)
                val full_label = if (search_scoped) {
                    stringResource(R.string.inbox_search_in_folder, folder_title.lowercase(java.util.Locale.getDefault()))
                } else {
                    fallback_label
                }
                val candidates = remember(full_label, fallback_label) {
                    listOf(full_label, fallback_label).distinct()
                }
                var candidate_index by remember(candidates) { mutableStateOf(0) }
                Text(
                    text = candidates[candidate_index],
                    color = colors.text_secondary,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    onTextLayout = { layout ->
                        if (layout.hasVisualOverflow && candidate_index < candidates.lastIndex) candidate_index++
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            inbox_account_button(
                email = account_email,
                name = account_name,
                profile_picture = account_profile_picture,
                profile_color = account_profile_color,
                on_click = on_open_account,
            )
        }
        androidx.compose.animation.AnimatedContent(
            targetState = selection_content != null,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = { aster_fade_through(header_reduce_motion) },
            label = "inbox_contextual_bar",
        ) { in_selection ->
            if (in_selection) {
                (selection_content ?: last_selection_content.value)?.invoke()
            } else Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = AsterSpacing.lg, end = AsterSpacing.sm)
                    .padding(top = AsterSpacing.sm, bottom = AsterSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val show_scope_chips = is_all_mail_folder(current_folder)
                    folder_switcher(if (show_scope_chips) Modifier else Modifier.weight(1f, fill = false))
                    if (show_scope_chips) {
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Spacer(Modifier.width(AsterSpacing.sm))
                            all_mail_scope_chip(
                                label = stringResource(R.string.include_spam),
                                active = all_mail_include_spam,
                                on_click = { on_all_mail_scope_change(!all_mail_include_spam, all_mail_include_trash) },
                            )
                            Spacer(Modifier.width(6.dp))
                            all_mail_scope_chip(
                                label = stringResource(R.string.include_trash),
                                active = all_mail_include_trash,
                                on_click = { on_all_mail_scope_change(all_mail_include_spam, !all_mail_include_trash) },
                            )
                            Spacer(Modifier.width(AsterSpacing.sm))
                        }
                    }
                }
                org.astermail.android.ui.upgrade.special_offer_header_button()
                if (show_tools) {
                    filter_button()
                    quick_actions_button()
                }
                overflow_button()
            }
        }
    }
}

internal fun scope_selection_count(
    scope_selection: Boolean,
    folder_total: Int,
    selected_count: Int,
): Int = if (scope_selection) maxOf(folder_total, selected_count) else selected_count

@Composable
private fun overflow_menu_item(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    on_click: () -> Unit,
) {
    aster_menu_item(
        label = label,
        icon = icon,
        on_click = on_click,
    )
}

@Composable
private fun sort_menu_item(label: String, is_selected: Boolean, on_click: () -> Unit) {
    aster_menu_item(
        label = label,
        selected = is_selected,
        reserve_check = true,
        on_click = on_click,
    )
}

@Composable
private fun select_mode_top_bar(
    selected_count: Int,
    on_close: () -> Unit,
    on_select_all: () -> Unit,
    counting: Boolean = false,
    all_selected: Boolean = false,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = AsterSpacing.xs, end = AsterSpacing.sm)
            .padding(top = AsterSpacing.xs, bottom = AsterSpacing.xs)
            .height(48.dp)
            .testTag("select_mode_bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsterIconButton(
            icon = TablerIcons.X,
            content_description = stringResource(R.string.exit_selection),
            onClick = on_close,
            modifier = Modifier.testTag("exit_select"),
        )
        Spacer(Modifier.width(AsterSpacing.xs))
        Text(
            text = if (selected_count == 0) stringResource(R.string.select) else pluralStringResource(R.plurals.inbox_selected_count, selected_count, selected_count),
            style = MaterialTheme.typography.titleMedium,
            color = colors.text_primary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (counting) {
            org.astermail.android.design.components.aster_spinner(
                modifier = Modifier.size(16.dp).testTag("select_all_progress"),
                stroke_width = 2.dp,
                color = colors.accent_blue,
            )
            Spacer(Modifier.width(AsterSpacing.xs))
        }
        org.astermail.android.ui.common.select_all_button(
            on_click = on_select_all,
            modifier = Modifier.testTag("select_all"),
            all_selected = all_selected,
        )
    }
}

@Composable
internal fun scope_selection_banner(
    offered: Boolean,
    confirmed: Boolean,
    folder_total: Int,
    folder_name: String,
    crosses_categories: Boolean,
    on_confirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AsterMaterial.colors
    org.astermail.android.design.AsterExpandVisibility(
        visible = offered || confirmed,
        modifier = modifier.fillMaxWidth(),
    ) {
    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (offered) Modifier.clickable(onClick = on_confirm) else Modifier)
                .padding(horizontal = AsterSpacing.md)
                .padding(top = AsterSpacing.sm, bottom = AsterSpacing.md)
                .testTag(if (confirmed) "scope_selection_confirmed" else "scope_selection_offer"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = when {
                    confirmed -> stringResource(R.string.selection_scope_confirmed, folder_total, folder_name)
                    crosses_categories -> stringResource(R.string.selection_scope_offer_categories, folder_total, folder_name)
                    else -> stringResource(R.string.selection_scope_offer, folder_total, folder_name)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (confirmed) colors.text_secondary else colors.accent_blue,
                fontWeight = if (confirmed) FontWeight.Normal else FontWeight.SemiBold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    }
}

@Composable
internal fun select_mode_bottom_bar(
    selected_count: Int,
    custom_actions: List<String>,
    on_action: (String) -> Unit,
    on_more: () -> Unit,
    current_folder: String,
    selection_all_starred: Boolean = false,
    selection_all_read: Boolean = false,
    show_category: Boolean = false,
    modifier: Modifier = Modifier,
    report_blocked: Boolean = false,
) {
    val colors = AsterMaterial.colors
    val enabled = selected_count > 0
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = colors.solid_bg,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Column {
            AsterDivider(modifier = Modifier.fillMaxWidth())
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .keeps_toast_above()
                    .padding(horizontal = AsterSpacing.sm, vertical = AsterSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                val shared_label_size = remember(current_folder, custom_actions) { androidx.compose.runtime.mutableFloatStateOf(11f) }
                androidx.compose.runtime.CompositionLocalProvider(local_select_label_size provides shared_label_size) {
                when (current_folder) {
                    "trash" -> {
                        val read_action = selection_read_toolbar_action(selection_all_read)
                        bottom_select_action(
                            icon = read_action.icon,
                            label = stringResource(read_action.label_res),
                            enabled = enabled,
                            onClick = { on_action(read_action.id) },
                            test_tag = "mark_read",
                        )
                        bottom_select_action(
                            icon = TablerIcons.Inbox,
                            label = stringResource(R.string.swipe_restore),
                            enabled = enabled,
                            onClick = { on_action("restore") },
                            test_tag = "sel_action_restore",
                        )
                        bottom_select_action(
                            icon = TablerIcons.TrashOff,
                            label = stringResource(R.string.swipe_delete_forever),
                            enabled = enabled,
                            onClick = { on_action("delete_permanent") },
                            tint = colors.danger,
                            test_tag = "sel_action_delete_permanent",
                        )
                        bottom_select_action(
                            icon = TablerIcons.Dots,
                            label = stringResource(R.string.more_actions),
                            enabled = enabled,
                            onClick = on_more,
                            test_tag = "sel_action_more",
                        )
                    }
                    "archive" -> {
                        val read_action = selection_read_toolbar_action(selection_all_read)
                        bottom_select_action(
                            icon = read_action.icon,
                            label = stringResource(read_action.label_res),
                            enabled = enabled,
                            onClick = { on_action(read_action.id) },
                            test_tag = "mark_read",
                        )
                        bottom_select_action(
                            icon = TablerIcons.Inbox,
                            label = stringResource(R.string.swipe_restore),
                            enabled = enabled,
                            onClick = { on_action("unarchive") },
                            test_tag = "sel_action_unarchive",
                        )
                        if (!report_blocked) {
                            bottom_select_action(
                                icon = spam_action_icon(is_spam = false),
                                label = stringResource(R.string.report_spam),
                                enabled = enabled,
                                onClick = { on_action("spam") },
                                tint = colors.danger,
                                test_tag = "sel_action_spam",
                            )
                        }
                        bottom_select_action(
                            icon = TablerIcons.Trash,
                            label = stringResource(if (current_folder == "drafts") R.string.discard_draft else R.string.delete_action),
                            enabled = enabled,
                            onClick = { on_action("trash") },
                            tint = colors.danger,
                            test_tag = "sel_action_trash",
                        )
                        bottom_select_action(
                            icon = TablerIcons.Dots,
                            label = stringResource(R.string.more_actions),
                            enabled = enabled,
                            onClick = on_more,
                            test_tag = "sel_action_more",
                        )
                    }
                    "spam" -> {
                        val read_action = selection_read_toolbar_action(selection_all_read)
                        bottom_select_action(
                            icon = read_action.icon,
                            label = stringResource(read_action.label_res),
                            enabled = enabled,
                            onClick = { on_action(read_action.id) },
                            test_tag = "mark_read",
                        )
                        bottom_select_action(
                            icon = spam_action_icon(is_spam = true),
                            label = stringResource(R.string.swipe_not_spam),
                            enabled = enabled,
                            onClick = { on_action("not_spam") },
                            test_tag = "sel_action_not_spam",
                        )
                        bottom_select_action(
                            icon = TablerIcons.Trash,
                            label = stringResource(R.string.delete_action),
                            enabled = enabled,
                            onClick = { on_action("trash") },
                            tint = colors.danger,
                            test_tag = "sel_action_trash",
                        )
                        bottom_select_action(
                            icon = TablerIcons.Dots,
                            label = stringResource(R.string.more_actions),
                            enabled = enabled,
                            onClick = on_more,
                            test_tag = "sel_action_more",
                        )
                    }
                    else -> {
                        val folder_unmovable = org.astermail.android.mail.is_unmovable_mail_folder(current_folder)
                        val folder_reportable = org.astermail.android.mail.folder_offers_report_actions(current_folder)
                        resolve_selection_toolbar(
                            custom_actions,
                            selection_all_starred,
                            selection_all_read,
                            is_available = { id ->
                                (id != "category" || show_category) &&
                                    !(id == "archive" && folder_unmovable) &&
                                    !((id == "spam" || id == "phishing") && (!folder_reportable || report_blocked))
                            },
                        ).forEach { action ->
                            val action_id = action.id
                            val discards_draft = current_folder == "drafts" && action.id == "trash"
                            bottom_select_action(
                                icon = action.icon,
                                label = stringResource(if (discards_draft) R.string.discard else action.label_res),
                                enabled = enabled,
                                onClick = { on_action(action.id) },
                                tint = if (action_id == "trash" || action_id == "spam") colors.danger else colors.text_primary,
                                test_tag = "sel_action_$action_id",
                            )
                        }
                        bottom_select_action(
                            icon = TablerIcons.Dots,
                            label = stringResource(R.string.more_actions),
                            enabled = enabled,
                            onClick = on_more,
                            test_tag = "sel_action_more",
                        )
                    }
                }
                }
            }
        }
    }
}

private val local_select_label_size = androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.MutableFloatState?> { null }

@Composable
private fun androidx.compose.foundation.layout.RowScope.bottom_select_action(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = AsterMaterial.colors.text_primary,
    test_tag: String? = null,
) {
    val colors = AsterMaterial.colors
    val resolved_tint = if (enabled) tint else colors.text_muted
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(SquircleShape(18.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 8.dp)
            .then(if (test_tag != null) Modifier.testTag(test_tag) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = resolved_tint,
            modifier = Modifier.size(22.dp),
        )
        val shared_size = local_select_label_size.current
        var own_size by remember(label) { mutableStateOf(11f) }
        val label_size = shared_size?.floatValue ?: own_size
        Text(
            text = label,
            color = resolved_tint,
            fontSize = label_size.sp,
            lineHeight = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            onTextLayout = { result ->
                if (result.hasVisualOverflow && label_size > 8f) {
                    if (shared_size != null) shared_size.floatValue = label_size - 0.5f else own_size = label_size - 0.5f
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun selection_overflow_sheet(
    on_close: () -> Unit,
    on_action: (String) -> Unit,
    on_customize: (() -> Unit)? = null,
    show_unsnooze: Boolean = false,
    current_folder: String = "inbox",
    selection_all_starred: Boolean = false,
    show_category: Boolean = false,
    delete_is_permanent: Boolean = current_folder == "trash",
    report_blocked: Boolean = false,
    show_block: Boolean = false,
) {
    val colors = AsterMaterial.colors
    val state = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { org.astermail.android.design.components.AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = AsterSpacing.xs),
        ) {
            val in_trash = current_folder == "trash"
            val in_spam = current_folder == "spam"
            val in_archive = current_folder == "archive"
            overflow_sheet_row(
                "star",
                if (selection_all_starred) TablerIcons.StarOff else TablerIcons.Star,
                if (selection_all_starred) stringResource(R.string.unstar) else stringResource(R.string.star),
                colors.text_primary,
            ) { on_action("star") }
            overflow_sheet_row("read", mark_read_icon, stringResource(R.string.mark_as_read), colors.text_primary) { on_action("read") }
            overflow_sheet_row("unread", mail_unread_icon, stringResource(R.string.mark_as_unread), colors.text_primary) { on_action("unread") }
            if (in_trash) {
                overflow_sheet_row("restore", TablerIcons.Inbox, stringResource(R.string.swipe_restore), colors.text_primary) { on_action("restore") }
            }
            if (in_spam) {
                overflow_sheet_row("not_spam", spam_action_icon(is_spam = true), stringResource(R.string.swipe_not_spam), colors.text_primary) { on_action("not_spam") }
            }
            if (in_archive) {
                overflow_sheet_row("unarchive", TablerIcons.Inbox, stringResource(R.string.swipe_restore), colors.text_primary) { on_action("unarchive") }
            }
            val unmovable = org.astermail.android.mail.is_unmovable_mail_folder(current_folder)
            if (!in_trash && !in_spam && !in_archive && !unmovable) {
                overflow_sheet_row("archive", TablerIcons.Archive, stringResource(R.string.archive_action), colors.text_primary) { on_action("archive") }
            }
            if (!in_trash && !in_spam) {
                overflow_sheet_row("snooze", TablerIcons.Clock, stringResource(R.string.snooze), colors.text_primary) { on_action("snooze") }
            }
            if (show_unsnooze) {
                overflow_sheet_row("unsnooze", TablerIcons.BellOff, stringResource(R.string.unsnooze), colors.text_primary) { on_action("unsnooze") }
            }
            overflow_sheet_row("folder", TablerIcons.Folder, stringResource(R.string.move_to_folder), colors.text_primary) { on_action("folder") }
            overflow_sheet_row("label", TablerIcons.Tag, stringResource(R.string.add_label), colors.text_primary) { on_action("label") }
            if (show_category) {
                overflow_sheet_row("category", TablerIcons.LayoutGrid, stringResource(R.string.move_to_category), colors.text_primary) { on_action("category") }
            }
            AsterDivider()
            if (delete_is_permanent) {
                overflow_sheet_row("delete_permanent", TablerIcons.TrashOff, stringResource(R.string.swipe_delete_forever), colors.danger) { on_action("delete_permanent") }
            } else {
                overflow_sheet_row(
                    "trash",
                    TablerIcons.Trash,
                    stringResource(if (current_folder == "drafts") R.string.discard else R.string.delete_action),
                    colors.danger,
                ) { on_action("trash") }
            }
            val reportable = !report_blocked &&
                org.astermail.android.mail.folder_offers_report_actions(current_folder)
            if (!in_spam && reportable) {
                overflow_sheet_row("spam", spam_action_icon(is_spam = false), stringResource(R.string.report_spam), colors.danger) { on_action("spam") }
            }
            if (reportable) {
                overflow_sheet_row("phishing", TablerIcons.ShieldX, stringResource(R.string.report_phishing), colors.danger) { on_action("phishing") }
            }
            if (show_block && reportable) {
                overflow_sheet_row("block", TablerIcons.Ban, stringResource(R.string.block_sender), colors.danger) { on_action("block") }
            }
            if (on_customize != null) {
                AsterDivider()
                overflow_sheet_row("customize", TablerIcons.Settings, stringResource(R.string.customize_toolbar), colors.text_secondary, on_customize)
            }
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

@Composable
private fun overflow_sheet_row(
    action_id: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    on_click: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = on_click)
            .padding(horizontal = AsterSpacing.xl, vertical = 14.dp)
            .testTag("sel_overflow_$action_id"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(AsterSpacing.md))
        Text(
            text = label,
            color = tint,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun scheduled_actions_sheet(
    item: org.astermail.android.mail.InboxItem,
    on_close: () -> Unit,
    on_send_now: () -> Unit,
    on_reschedule: () -> Unit,
    on_delete: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val state = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { org.astermail.android.design.components.AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = AsterSpacing.xs),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AsterSpacing.xl, vertical = AsterSpacing.sm),
            ) {
                Text(
                    text = item.subject.ifBlank { stringResource(R.string.scheduled_no_subject) },
                    color = colors.text_primary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.to_addresses.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.scheduled_to, item.to_addresses.joinToString(", ")),
                        color = colors.text_secondary,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.scheduled_send_time, format_scheduled_time(item.timestamp)),
                    color = colors.text_secondary,
                    fontSize = 13.sp,
                )
                if (item.raw_item.send_status == "failed") {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(org.astermail.android.scheduled_failure_string_res(item.raw_item.send_error)),
                        color = colors.danger,
                        fontSize = 13.sp,
                    )
                }
            }
            AsterDivider()
            overflow_sheet_row("scheduled_send_now", TablerIcons.Send.auto_mirrored(), stringResource(R.string.scheduled_send_now), colors.text_primary, on_send_now)
            overflow_sheet_row("scheduled_reschedule", TablerIcons.Clock, stringResource(R.string.scheduled_reschedule), colors.text_primary, on_reschedule)
            AsterDivider()
            overflow_sheet_row("scheduled_delete", TablerIcons.Trash, stringResource(R.string.scheduled_delete), colors.danger, on_delete)
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

internal fun format_scheduled_time(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val instant = runCatching { java.time.OffsetDateTime.parse(trimmed).toInstant() }
        .recoverCatching { java.time.Instant.parse(trimmed) }
        .getOrNull() ?: return trimmed
    return runCatching {
        java.time.format.DateTimeFormatter
            .ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
            .withZone(AsterTimePreferences.account_zone_id())
            .format(instant)
    }.getOrDefault(trimmed)
}

internal fun show_reschedule_picker(
    context: android.content.Context,
    theme_res: Int,
    initial_iso: String,
    on_picked: (String) -> Unit,
    on_cancel: () -> Unit,
    on_invalid: () -> Unit = on_cancel,
    on_too_far_ahead: () -> Unit = on_invalid,
    latest_ms: (Long) -> Long = { org.astermail.android.mail.latest_sealed_schedule_ms(it) },
) {
    val initial = runCatching { java.time.OffsetDateTime.parse(initial_iso).toInstant() }
        .recoverCatching { java.time.Instant.parse(initial_iso) }
        .getOrNull()
    val calendar = AsterTimePreferences.account_calendar()
    if (initial != null) calendar.timeInMillis = initial.toEpochMilli()
    val date_picker = android.app.DatePickerDialog(
        context,
        theme_res,
        { _, year, month, day ->
            val time_picker = android.app.TimePickerDialog(
                context,
                theme_res,
                { _, hour, minute ->
                    val cal = AsterTimePreferences.account_calendar()
                    cal.set(year, month, day, hour, minute, 0)
                    cal.set(java.util.Calendar.MILLISECOND, 0)
                    if (cal.timeInMillis <= System.currentTimeMillis()) {
                        on_invalid()
                    } else if (cal.timeInMillis > latest_ms(System.currentTimeMillis())) {
                        on_too_far_ahead()
                    } else {
                        on_picked(java.time.Instant.ofEpochMilli(cal.timeInMillis).toString())
                    }
                },
                calendar.get(java.util.Calendar.HOUR_OF_DAY),
                calendar.get(java.util.Calendar.MINUTE),
                AsterTimePreferences.use_24h,
            )
            time_picker.setOnCancelListener { on_cancel() }
            time_picker.aster_show()
        },
        calendar.get(java.util.Calendar.YEAR),
        calendar.get(java.util.Calendar.MONTH),
        calendar.get(java.util.Calendar.DAY_OF_MONTH),
    )
    date_picker.datePicker.minDate = System.currentTimeMillis()
    date_picker.datePicker.maxDate = latest_ms(System.currentTimeMillis())
    date_picker.with_account_week_start()
    date_picker.setOnCancelListener { on_cancel() }
    date_picker.aster_show()
}

@Composable
private fun swipeable_thread_row(
    thread: ThreadRow,
    on_click: () -> Unit,
    on_long_click: () -> Unit,
    on_toggle_star: () -> Unit,
    on_swipe_start: () -> Unit,
    on_swipe_end: () -> Unit,
    swipe_start_action: String = "archive",
    swipe_end_action: String = "trash",
    is_pinned: Boolean = false,
    swipe_start_label: String = stringResource(R.string.swipe_archive),
    swipe_end_label: String = stringResource(R.string.swipe_delete),
    swipe_start_icon: androidx.compose.ui.graphics.vector.ImageVector = TablerIcons.Archive,
    swipe_end_icon: androidx.compose.ui.graphics.vector.ImageVector = TablerIcons.Trash,
    swipe_start_color: Color = AsterMaterial.colors.accent_blue,
    swipe_end_color: Color = AsterMaterial.colors.danger,
    modifier: Modifier = Modifier,
    haptic_enabled: Boolean = true,
    is_first: Boolean = true,
    is_last: Boolean = true,
    user_prefs: org.astermail.android.api.preferences.UserPreferences? = null,
    cached_geometry: SkeletonGeometry? = null,
    list_scrolling: () -> Boolean = { false },
    swipe_reset_token: Int = 0,
    swipe_removes_row: (String) -> Boolean = ::is_removing_swipe_action,
    refresh_engaged: () -> Boolean = { false },
    on_avatar_click: (() -> Unit)? = null,
    is_selected: Boolean = false,
    select_mode: Boolean = false,
) {
    val latest_on_swipe_start by rememberUpdatedState(on_swipe_start)
    val latest_on_swipe_end by rememberUpdatedState(on_swipe_end)
    val row_accessibility_actions = remember(swipe_start_action, swipe_end_action, swipe_start_label, swipe_end_label) {
        swipe_accessibility_actions(
            start_action = swipe_start_action,
            end_action = swipe_end_action,
            start_label = swipe_start_label,
            end_label = swipe_end_label,
            on_swipe_start = { latest_on_swipe_start() },
            on_swipe_end = { latest_on_swipe_end() },
        )
    }
    swipe_action_row(
        start_action = swipe_start_action,
        end_action = swipe_end_action,
        start_label = swipe_start_label,
        end_label = swipe_end_label,
        start_icon = swipe_start_icon,
        end_icon = swipe_end_icon,
        start_color = swipe_start_color,
        end_color = swipe_end_color,
        on_swipe_start = on_swipe_start,
        on_swipe_end = on_swipe_end,
        modifier = modifier,
        background_shape = remember(is_first, is_last) { inbox_group_shape(is_first, is_last) },
        background_padding = remember(is_last) {
            PaddingValues(
                start = inbox_card_horizontal_margin,
                end = inbox_card_horizontal_margin,
                bottom = if (is_last) 0.dp else inbox_group_split,
            )
        },
        haptic_enabled = haptic_enabled,
        list_scrolling = list_scrolling,
        reset_token = swipe_reset_token,
        removes_row = swipe_removes_row,
    ) {
        ThreadInboxRow(
            thread = thread,
            on_click = on_click,
            on_long_click = on_long_click,
            on_toggle_star = on_toggle_star,
            is_pinned = is_pinned,
            haptic_enabled = haptic_enabled,
            is_first = is_first,
            is_last = is_last,
            user_prefs = user_prefs,
            cached_geometry = cached_geometry,
            refresh_engaged = refresh_engaged,
            on_avatar_click = on_avatar_click,
            is_selected = is_selected,
            select_mode = select_mode,
            accessibility_actions = row_accessibility_actions,
        )
    }
}

private fun swipe_action_color(action: String, colors: org.astermail.android.design.AsterSemanticColors): Color = when (action) {
    "archive", "move_to_inbox", "unarchive", "restore_trash", "unmark_spam" -> colors.accent_blue
    "delete", "trash", "delete_permanent", "spam" -> colors.danger
    "toggle_read" -> colors.success
    "snooze" -> colors.warning
    "star" -> colors.warning
    "move_to_folder" -> colors.accent_blue
    else -> colors.accent_blue
}

internal fun folder_swipe_action(folder: String, action: String): String =
    if (action == "spam" && !org.astermail.android.mail.folder_offers_report_actions(folder)) "none" else action

private fun drafts_swipe_label(folder: String, action: String, label: String, discard_label: String): String =
    if (folder == "drafts" && (action == "delete" || action == "trash")) discard_label else label

internal const val LIST_NEAR_TOP_ROWS = 2

internal const val LIST_SETTLE_DELAY_MS = 180L

internal fun list_settle_key(
    scrolling: Boolean,
    fast_scroll_dragging: Boolean,
    first_visible_index: Int,
    row_count: Int,
): Long? {
    if (scrolling || fast_scroll_dragging || row_count <= 0) return null
    return (first_visible_index.toLong() shl 32) or (row_count.toLong() and 0xffffffffL)
}

internal fun list_near_top(first_visible_index: Int): Boolean =
    first_visible_index in 0..LIST_NEAR_TOP_ROWS

internal fun read_toggle_row_keys(emails: List<Email>, grouping_enabled: Boolean): Set<String> {
    val keys = HashSet<String>()
    for (email in emails) {
        if (email.is_read) continue
        keys.add(email.id)
        if (grouping_enabled) keys.add(email.thread_id)
    }
    return keys
}

internal fun read_toggle_marks_read(emails: List<Email>, thread_id: String, grouping_enabled: Boolean): Boolean =
    emails.any { thread_row_covers(it, thread_id, grouping_enabled) && !it.is_read }

internal fun read_toggle_swipe_label(action: String, label: String, marks_read: Boolean, unread_label: String): String =
    if (action == "toggle_read" && !marks_read) unread_label else label

internal fun read_toggle_swipe_icon(
    action: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    marks_read: Boolean,
): androidx.compose.ui.graphics.vector.ImageVector =
    if (action == "toggle_read" && !marks_read) mail_unread_icon else icon

@Composable
private fun swipe_action_label(action: String): String = when (action) {
    "archive" -> stringResource(R.string.swipe_archive)
    "delete", "trash" -> stringResource(R.string.swipe_delete)
    "toggle_read" -> stringResource(R.string.swipe_read)
    "snooze" -> stringResource(R.string.snooze)
    "star" -> stringResource(R.string.swipe_star)
    "spam" -> stringResource(R.string.swipe_spam)
    "move_to_folder" -> stringResource(R.string.swipe_move)
    "move_to_inbox" -> stringResource(R.string.swipe_inbox)
    "unarchive" -> stringResource(R.string.swipe_restore)
    "restore_trash" -> stringResource(R.string.swipe_restore)
    "unmark_spam" -> stringResource(R.string.swipe_not_spam)
    "delete_permanent" -> stringResource(R.string.swipe_delete_forever)
    "none" -> ""
    else -> stringResource(R.string.swipe_archive)
}

internal fun swipe_action_icon(action: String): androidx.compose.ui.graphics.vector.ImageVector = when (action) {
    "archive" -> TablerIcons.Archive
    "delete", "trash" -> TablerIcons.Trash
    "toggle_read" -> mark_read_icon
    "snooze" -> TablerIcons.Clock
    "star" -> TablerIcons.Star
    "spam" -> spam_action_icon(is_spam = false)
    "move_to_folder" -> TablerIcons.Folder
    "move_to_inbox" -> TablerIcons.Inbox
    "unarchive" -> TablerIcons.Inbox
    "restore_trash" -> TablerIcons.Inbox
    "unmark_spam" -> spam_action_icon(is_spam = true)
    "delete_permanent" -> TablerIcons.Trash
    else -> TablerIcons.Archive
}

private fun execute_swipe_action(
    action: String,
    ids: List<String>,
    mail_vm: MailViewModel,
    emails: MutableList<Email>,
    thread_id: String,
    current_folder: String,
    grouping_enabled: Boolean,
    on_read_mutation: (List<String>) -> Unit = {},
    on_star_mutation: (List<String>) -> Unit = {},
    on_snooze: (List<String>) -> Unit = {},
    on_move_to_folder: (List<String>) -> Unit = {},
) {
    if (current_folder == "scheduled") {
        if (action == "delete" || action == "trash" || action == "delete_permanent") {
            ids.forEach { mail_vm.cancel_scheduled(it) }
            emails.removeAll { (thread_row_covers(it, thread_id, grouping_enabled)) }
        }
        return
    }
    when (action) {
        "archive" -> {
            if (current_folder == "archive") return
            mail_vm.archive(ids, 1)
            if (archive_removes_row(current_folder)) {
                emails.removeAll { (thread_row_covers(it, thread_id, grouping_enabled)) }
            }
        }
        "delete", "trash" -> {
            if (current_folder == "trash") return
            val trashed_ids = emails.filter { it.is_trashed }.map { it.id }.toSet()
            val live_ids = org.astermail.android.mail.untrashed_ids(ids, trashed_ids)
            if (live_ids.isEmpty()) return
            mail_vm.trash(live_ids, 1)
            if (live_ids.size == ids.size) {
                emails.removeAll { (thread_row_covers(it, thread_id, grouping_enabled)) }
            } else {
                emails.removeAll { it.id in live_ids }
            }
        }
        "toggle_read" -> {
            val was_read = !read_toggle_marks_read(emails, thread_id, grouping_enabled)
            if (was_read) {
                mail_vm.mark_unread_bulk(ids)
            } else {
                mail_vm.mark_read_bulk(ids)
            }
            val mutated = ArrayList<String>()
            for (i in emails.indices) {
                if ((thread_row_covers(emails[i], thread_id, grouping_enabled))) {
                    mutated.add(emails[i].id)
                    emails[i] = emails[i].copy(is_read = !was_read)
                }
            }
            on_read_mutation(mutated)
        }
        "snooze" -> on_snooze(ids)
        "move_to_folder" -> if (current_folder != "drafts") on_move_to_folder(ids)
        "star" -> {
            val target = !emails.filter { (thread_row_covers(it, thread_id, grouping_enabled)) }.all { it.is_starred }
            mail_vm.toggle_thread_star(ids, target)
            val mutated = ArrayList<String>()
            for (i in emails.indices) {
                if ((thread_row_covers(emails[i], thread_id, grouping_enabled)) && emails[i].is_starred != target) {
                    emails[i] = emails[i].copy(is_starred = target)
                    mutated.add(emails[i].id)
                }
            }
            on_star_mutation(mutated)
        }
        "spam" -> {
            if (current_folder == "spam" || !org.astermail.android.mail.folder_offers_report_actions(current_folder)) return
            val system_ids = emails
                .filter {
                    it.id in ids && org.astermail.android.mail.is_report_exempt(
                        it.system_origin,
                        it.is_external,
                        it.sender_email,
                        it.trust_message?.sender_verification,
                    )
                }
                .mapTo(HashSet()) { it.id }
            val reported = org.astermail.android.mail.without_system_ids(ids, system_ids)
            if (reported.isEmpty()) return
            mail_vm.mark_spam(reported, 1)
            if (system_ids.isEmpty()) {
                emails.removeAll { (thread_row_covers(it, thread_id, grouping_enabled)) }
            } else {
                emails.removeAll { it.id in reported }
            }
        }
        "move_to_inbox" -> {
            if (current_folder == "inbox") return
            mail_vm.unarchive(ids)
            emails.removeAll { (thread_row_covers(it, thread_id, grouping_enabled)) }
        }
        "unarchive" -> {
            mail_vm.unarchive(ids)
            emails.removeAll { (thread_row_covers(it, thread_id, grouping_enabled)) }
        }
        "restore_trash" -> {
            mail_vm.restore_trash(ids)
            emails.removeAll { (thread_row_covers(it, thread_id, grouping_enabled)) }
        }
        "unmark_spam" -> {
            mail_vm.unmark_spam(ids)
            emails.removeAll { (thread_row_covers(it, thread_id, grouping_enabled)) }
        }
        "delete_permanent" -> {
            val targets = if (current_folder == "trash") {
                ids
            } else {
                val trashed_ids = emails.filter { it.is_trashed }.map { it.id }.toSet()
                ids.filter { it in trashed_ids }
            }
            if (targets.isEmpty()) return
            mail_vm.delete_permanent_bulk(targets)
            if (targets.size == ids.size) {
                emails.removeAll { (thread_row_covers(it, thread_id, grouping_enabled)) }
            } else {
                emails.removeAll { it.id in targets }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

private data class SwipeConfig(
    val start_label: String,
    val end_label: String,
    val start_icon: androidx.compose.ui.graphics.vector.ImageVector,
    val end_icon: androidx.compose.ui.graphics.vector.ImageVector,
    val start_action: String,
    val end_action: String,
) {
    fun for_row(all_system: Boolean): SwipeConfig {
        val start = org.astermail.android.mail.row_swipe_action(start_action, all_system)
        val end = org.astermail.android.mail.row_swipe_action(end_action, all_system)
        if (start == start_action && end == end_action) return this
        return SwipeConfig(
            start_label = if (start == start_action) start_label else "",
            end_label = if (end == end_action) end_label else "",
            start_icon = if (start == start_action) start_icon else swipe_action_icon(start),
            end_icon = if (end == end_action) end_icon else swipe_action_icon(end),
            start_action = start,
            end_action = end,
        )
    }
}

@Composable
internal fun inbox_error_state(message: String, on_retry: () -> Unit) {
    val colors = AsterMaterial.colors
    Box(
        modifier = Modifier.fillMaxSize().padding(AsterSpacing.lg),
        contentAlignment = Alignment.Center,
    ) {
    Column(
        modifier = Modifier.image_theme_panel(colors, 24.dp, 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.something_went_wrong),
            color = colors.text_primary,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(AsterSpacing.sm))
        Text(
            text = message,
            color = colors.text_muted,
            fontSize = 14.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(AsterSpacing.lg))
        Box(
            modifier = Modifier
                .clip(SquircleShape(18.dp))
                .background(colors.accent_blue)
                .clickable(onClick = on_retry)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Text(text = stringResource(R.string.retry), color = colors.on_accent, fontWeight = FontWeight.SemiBold)
        }
    }
    }
}

private const val default_trash_retention_days = 30

@Composable
private fun folder_retention_banner(days: Int, trash: Boolean) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs)
            .acrylic(colors, SquircleShape(14.dp), colors.bg_secondary)
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .testTag(if (trash) "trash_retention_notice" else "spam_retention_notice"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = TablerIcons.InfoCircle,
            contentDescription = null,
            tint = colors.text_muted,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = pluralStringResource(
                if (trash) R.plurals.trash_auto_delete_notice else R.plurals.spam_auto_delete_notice,
                days,
                days,
            ),
            color = colors.text_muted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
internal fun empty_category_state(
    category_label: String? = null,
    on_load_more: (() -> Unit)? = null,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .vertical_scroll_with_indicator(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = AsterSpacing.lg).image_theme_panel(colors, 24.dp, 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
        ) {
            Icon(
                imageVector = TablerIcons.Inbox,
                contentDescription = null,
                tint = colors.text_muted,
                modifier = Modifier.size(48.dp),
            )
            empty_state_title(
                text = if (category_label != null) {
                    stringResource(R.string.nothing_in_category, category_label)
                } else {
                    stringResource(R.string.nothing_in_this_tab)
                },
                color = colors.text_primary,
            )
            empty_state_message(
                text = if (category_label != null) {
                    stringResource(R.string.other_categories_have_mail)
                } else {
                    stringResource(R.string.other_tabs_have_mail)
                },
                color = colors.text_muted,
            )
            if (on_load_more != null) {
                TextButton(
                    onClick = on_load_more,
                    modifier = Modifier.testTag("category_load_more"),
                ) {
                    Text(
                        text = stringResource(R.string.check_for_older_messages),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.accent_blue,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

internal fun inbox_filter_can_load_more(has_more: Boolean, is_loading: Boolean, is_loading_more: Boolean): Boolean =
    has_more && !is_loading && !is_loading_more

@Composable
private fun empty_filter_state(
    on_clear: () -> Unit,
    on_load_more: (() -> Unit)?,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .vertical_scroll_with_indicator(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = AsterSpacing.lg).image_theme_panel(colors, 24.dp, 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
        ) {
            Icon(
                imageVector = TablerIcons.Filter,
                contentDescription = null,
                tint = colors.text_muted,
                modifier = Modifier.size(48.dp),
            )
            empty_state_title(text = stringResource(R.string.inbox_filter_no_matches), color = colors.text_primary)
            TextButton(
                onClick = on_clear,
                modifier = Modifier.testTag("filter_clear"),
            ) {
                Text(
                    text = stringResource(R.string.inbox_filter_clear),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.accent_blue,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (on_load_more != null) {
                TextButton(
                    onClick = on_load_more,
                    modifier = Modifier.testTag("filter_load_more"),
                ) {
                    Text(
                        text = stringResource(R.string.check_for_older_messages),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.accent_blue,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
internal fun empty_inbox_state(folder: String = "inbox") {
    val colors = AsterMaterial.colors
    val icon = remember(folder) {
        when (folder) {
            "inbox" -> TablerIcons.Inbox
            "sent" -> TablerIcons.Send.auto_mirrored()
            "drafts" -> TablerIcons.Edit
            "starred" -> TablerIcons.Star
            "trash" -> TablerIcons.Trash
            "spam" -> TablerIcons.Ban
            "archive" -> TablerIcons.Archive
            "scheduled" -> TablerIcons.Clock
            "snoozed" -> TablerIcons.BellOff
            else -> TablerIcons.Inbox
        }
    }
    val title = when (folder) {
        "inbox" -> stringResource(R.string.all_caught_up)
        "sent" -> stringResource(R.string.nothing_sent_yet)
        "drafts" -> stringResource(R.string.no_drafts)
        "starred" -> stringResource(R.string.nothing_starred)
        "trash" -> stringResource(R.string.nothing_here_clear)
        "spam" -> stringResource(R.string.no_spam)
        "archive" -> stringResource(R.string.nothing_archived)
        "scheduled" -> stringResource(R.string.no_scheduled)
        "snoozed" -> stringResource(R.string.nothing_snoozed)
        else -> stringResource(R.string.no_messages)
    }
    val subtitle = when (folder) {
        "inbox" -> stringResource(R.string.new_messages_here)
        "sent" -> stringResource(R.string.sent_messages_here)
        "drafts" -> stringResource(R.string.drafts_working_here)
        "starred" -> stringResource(R.string.star_important)
        "trash" -> stringResource(R.string.deleted_emails_here)
        "spam" -> stringResource(R.string.suspicious_caught_here)
        "archive" -> stringResource(R.string.archive_to_clean)
        "scheduled" -> stringResource(R.string.scheduled_messages_here)
        "snoozed" -> stringResource(R.string.snoozed_wake_here)
        else -> stringResource(R.string.nothing_here_yet)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .vertical_scroll_with_indicator(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = AsterSpacing.lg).image_theme_panel(colors, 24.dp, 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.text_muted,
                modifier = Modifier.size(48.dp),
            )
            empty_state_title(text = title, color = colors.text_primary)
            empty_state_message(text = subtitle, color = colors.text_muted)
        }
    }
}


@Composable
private fun compose_fab(expanded: Boolean, on_click: () -> Unit) {
    val colors = AsterMaterial.colors
    val density = LocalDensity.current
    val progress = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(expanded) {
        progress.animateTo(
            targetValue = if (expanded) 1f else 0f,
            animationSpec = if (expanded) AsterSpring.fast_spatial() else AsterSpring.spatial(),
        )
    }
    val collapsed_px = with(density) { 56.dp.roundToPx() }
    Surface(
        onClick = on_click,
        shape = SquircleShape(20.dp),
        color = colors.accent_blue,
        contentColor = colors.on_accent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier
            .navigationBarsPadding()
            .padding(AsterSpacing.lg)
            .height(56.dp)
            .layout { measurable, constraints ->
                val height = constraints.maxHeight
                val expanded_px = measurable
                    .maxIntrinsicWidth(height)
                    .coerceAtLeast(collapsed_px)
                    .coerceAtMost(constraints.maxWidth)
                val width = (collapsed_px + (expanded_px - collapsed_px) * progress.value.coerceIn(0f, 1f)).roundToInt()
                val placeable = measurable.measure(
                    androidx.compose.ui.unit.Constraints.fixed(width, height),
                )
                layout(width, placeable.height) { placeable.place(0, 0) }
            }
            .testTag("compose"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .wrapContentSize(align = Alignment.CenterStart, unbounded = true)
                .padding(start = 16.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = TablerIcons.Edit,
                contentDescription = stringResource(R.string.compose),
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.compose),
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    alpha = (progress.value * 1.6f - 0.6f).coerceIn(0f, 1f)
                },
            )
        }
    }
}

fun emails_fingerprint_of(emails: List<Email>): Int {
    var hash = emails.size
    emails.forEach { e ->
        hash = 31 * hash + e.id.hashCode()
        hash = 31 * hash + (if (e.is_starred) 1 else 0)
        hash = 31 * hash + (if (e.is_read) 2 else 0)
        hash = 31 * hash + (if (e.is_pinned) 4 else 0)
        hash = 31 * hash + (if (e.has_unseen_reaction) 8 else 0)
        hash = 31 * hash + e.label_names.hashCode()
        hash = 31 * hash + e.label_colors.hashCode()
        hash = 31 * hash + e.label_icons.hashCode()
        hash = 31 * hash + e.category.hashCode()
        hash = 31 * hash + e.thread_id.hashCode()
        hash = 31 * hash + e.subject.hashCode()
        hash = 31 * hash + e.preview.hashCode()
        hash = 31 * hash + e.sender_name.hashCode()
        hash = 31 * hash + e.sender_email.hashCode()
        hash = 31 * hash + e.display_sender_name.hashCode()
        hash = 31 * hash + e.display_sender_email.hashCode()
        hash = 31 * hash + e.received_at.hashCode()
        hash = 31 * hash + (if (e.has_attachment) 16 else 0)
        hash = 31 * hash + e.thread_message_count
        hash = 31 * hash + e.send_status.hashCode()
        hash = 31 * hash + e.folder_chip.hashCode()
    }
    return hash
}

@Composable
private fun low_network_banner(on_open_settings: () -> Unit) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs)
            .acrylic(colors, SquircleShape(12.dp))
            .clickable(onClick = on_open_settings)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = TablerIcons.InfoCircle,
            contentDescription = null,
            tint = colors.text_muted,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(R.string.low_network_mode_active_banner),
            color = colors.text_muted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.low_network_mode_banner_action),
            color = colors.accent_blue,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}

private const val REVIEW_PROMPT_SETTLE_MS = 2000L

private fun android.content.Context.review_prompt_activity(): android.app.Activity? {
    var current = this
    while (current is android.content.ContextWrapper) {
        if (current is android.app.Activity) return current
        current = current.baseContext
    }
    return null
}

internal fun inbox_emptied_by_action(had_rows: Boolean, is_empty: Boolean, initial: Boolean): Boolean =
    had_rows && is_empty && !initial

internal fun unread_filter_rows_missing(
    active_filter: String,
    visible_rows: Int,
    unread_count: Int,
    loaded_items: Int,
): Boolean =
    active_filter == inbox_filter_unread &&
        visible_rows < unread_count &&
        loaded_items < UNREAD_FILTER_DRAIN_MAX_ITEMS

internal fun scope_selection_allowed(select_all_active: Boolean, filter_active: Boolean): Boolean =
    select_all_active && !filter_active

internal fun inbox_tab_filter(
    categories_enabled: Boolean,
    active_category: String,
    active_tabs: List<String>,
): ((org.astermail.android.mail.InboxItem) -> Boolean)? =
    if (!categories_enabled) {
        null
    } else {
        { item -> org.astermail.android.mail.category_for_tab(item.category, active_tabs) == active_category }
    }

internal fun inbox_auto_fill_wanted(
    active_filter: String,
    visible_rows: Int,
    filtered_rows: Int,
    unread_count: Int,
    loaded_items: Int,
): Boolean =
    unread_filter_rows_missing(active_filter, filtered_rows, unread_count, loaded_items) ||
        (visible_rows < MIN_FILLED_ROWS && loaded_items < CATEGORY_DRAIN_MAX_ITEMS)

internal fun scroll_paging_allowed(active_filter: String, has_scrolled: Boolean, loaded_items: Int): Boolean =
    active_filter == inbox_filter_all || has_scrolled || loaded_items < UNREAD_FILTER_DRAIN_MAX_ITEMS

internal fun filtered_load_more_wanted(
    active_filter: String,
    has_more: Boolean,
    is_busy: Boolean,
    loaded_items: Int,
): Boolean =
    active_filter != inbox_filter_all &&
        has_more &&
        !is_busy &&
        loaded_items >= UNREAD_FILTER_DRAIN_MAX_ITEMS

@Composable
private fun inbox_account_button(
    email: String,
    name: String,
    profile_picture: String?,
    profile_color: String?,
    on_click: () -> Unit,
) {
    val description = stringResource(R.string.account)
    val avatar_size = 34.dp
    val ring_enabled = org.astermail.android.ui.common.remember_has_paid_plan()
    Box(
        modifier = Modifier
            .padding(end = org.astermail.android.ui.common.top_bar_account_end_inset(ring_enabled))
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = on_click)
            .semantics { contentDescription = description }
            .testTag("open_account"),
        contentAlignment = Alignment.Center,
    ) {
        org.astermail.android.ui.common.plan_ring(size = avatar_size, enabled = ring_enabled) {
            if (email.isBlank() && name.isBlank()) {
                Box(
                    modifier = Modifier
                        .size(avatar_size)
                        .clip(CircleShape)
                        .background(AsterMaterial.colors.text_muted.copy(alpha = 0.18f)),
                )
            } else {
                SenderAvatar(
                    email = email,
                    name = name,
                    size = avatar_size,
                    profile_picture_url = profile_picture,
                    profile_color = profile_color,
                    use_contact_photo = false,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
    }
}

private const val STALE_COUNT_ALPHA = 0.35f

internal fun unread_count_refreshing(
    folder: String,
    category_counts: Boolean,
    stats_refreshing: Boolean,
    list_refreshing: Boolean,
): Boolean = when {
    folder_count_from_stats(folder, category_counts) -> stats_refreshing
    folder == "inbox" -> list_refreshing
    else -> false
}

internal fun folder_count_from_stats(folder: String, category_counts: Boolean): Boolean = when (folder) {
    "inbox" -> !category_counts
    "drafts", "scheduled" -> true
    else -> false
}

private fun selection_action_needs_confirm(
    prefs: org.astermail.android.api.preferences.UserPreferences?,
    action: String,
): Boolean = when (action) {
    "archive" -> prefs?.confirm_archive == true
    "trash" -> prefs?.confirm_delete == true
    "spam" -> prefs?.confirm_spam == true
    else -> false
}

@Composable
private fun confirm_action_dialog(
    action: String,
    on_dismiss: () -> Unit,
    on_confirm: () -> Unit,
) {
    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(when (action) {
            "archive" -> R.string.confirm_archive_title
            "delete", "trash" -> R.string.confirm_trash_title
            "spam" -> R.string.confirm_spam_title
            "delete_permanent" -> R.string.confirm_delete_permanent_title
            else -> R.string.confirm
        }),
        message = stringResource(when (action) {
            "archive" -> R.string.confirm_archive_message
            "delete", "trash" -> R.string.confirm_trash_message
            "spam" -> R.string.confirm_spam_message
            "delete_permanent" -> R.string.confirm_delete_permanent_message
            else -> R.string.confirm
        }),
        confirm_label = stringResource(R.string.confirm),
        cancel_label = stringResource(R.string.cancel),
        confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
        on_confirm = on_confirm,
    )
}

internal fun selection_block_sender(emails: List<Email>, selected_ids: Collection<String>): String? {
    if (selected_ids.isEmpty()) return null
    val ids = selected_ids.toHashSet()
    val picked = emails.filter { it.id in ids || it.thread_id in ids }
    if (picked.isEmpty()) return null
    if (picked.any { org.astermail.android.mail.is_report_exempt(it.system_origin, it.is_external, it.sender_email, it.trust_message?.sender_verification) }) return null
    val senders = picked.mapNotNull { org.astermail.android.settings.normalize_block_sender(it.sender_email)?.value }.distinct()
    val only = senders.singleOrNull() ?: return null
    if (org.astermail.android.settings.is_aster_system_sender(only)) return null
    return only
}
