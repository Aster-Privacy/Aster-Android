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

import androidx.compose.ui.text.style.TextAlign
import compose.icons.TablerIcons
import compose.icons.tablericons.*

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.hilt.navigation.compose.hiltViewModel
import org.astermail.android.mail.MailViewModel
import org.astermail.android.mail.folder_cache_skeleton_allowed
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.astermail.android.R
import org.astermail.android.api.mail.MailUserStatsResponse
import org.astermail.android.ui.settings.detail.compute_distribution
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterDivider
import org.astermail.android.design.components.AsterIconButton
import org.astermail.android.ui.common.page_surface

enum class FilterType { folder, label, alias }

private const val FILTERED_MIN_FILLED_ROWS = 15

@Composable
fun FilteredInboxScreen(
    filter_type: FilterType,
    filter_value: String,
    filter_display_name: String,
    on_open_drawer: () -> Unit,
    on_open_email: (String) -> Unit,
    mail_vm: MailViewModel = hiltViewModel(),
) {
    val colors = AsterMaterial.colors
    val list_state = org.astermail.android.ui.common.remember_session_lazy_list_state()
    val fast_scroll_drag = remember { org.astermail.android.ui.common.fast_scroll_drag_signal() }
    org.astermail.android.ui.common.on_return_to_foreground {
        if (list_state.firstVisibleItemIndex == 0 && !list_state.isScrollInProgress) list_state.scrollToItem(0)
    }
    val inbox_state by mail_vm.inbox_state.collectAsStateWithLifecycle()
    val settings_vm = org.astermail.android.settings.shared_settings_view_model()
    val settings_state by settings_vm.state.collectAsStateWithLifecycle()

    val requested_folder = when (filter_type) {
        FilterType.folder -> filter_value
        FilterType.label -> "label:$filter_value"
        FilterType.alias -> "routing:$filter_value"
    }
    LaunchedEffect(requested_folder) {
        mail_vm.drop_read_filter()
        mail_vm.load_inbox(requested_folder, force = true)
        if (filter_type == FilterType.folder && filter_value in stats_backed_folders) {
            mail_vm.load_stats(force = false)
        }
    }

    val lifecycle_owner = LocalLifecycleOwner.current
    DisposableEffect(lifecycle_owner, requested_folder) {
        var was_backgrounded = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                was_backgrounded = true
                return@LifecycleEventObserver
            }
            if (event == Lifecycle.Event.ON_RESUME) {
                if (!was_backgrounded) return@LifecycleEventObserver
                was_backgrounded = false
                mail_vm.load_inbox(requested_folder, force = true)
            }
        }
        lifecycle_owner.lifecycle.addObserver(observer)
        onDispose { lifecycle_owner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(list_state, requested_folder) {
        snapshotFlow {
            val layout_info = list_state.layoutInfo
            val total = layout_info.totalItemsCount
            val first_visible = layout_info.visibleItemsInfo.firstOrNull()?.index ?: 0
            val last_visible = layout_info.visibleItemsInfo.lastOrNull()?.index ?: 0
            val near_end = is_near_list_end(total, first_visible, last_visible)
            val s = inbox_state
            near_end &&
                !fast_scroll_drag.dragging &&
                s.has_more &&
                !s.is_loading &&
                !s.is_loading_more &&
                !s.initial &&
                s.items.isNotEmpty() &&
                s.next_cursor != null &&
                s.current_folder == requested_folder
        }.distinctUntilChanged().collect { should_load_more ->
            if (should_load_more) mail_vm.load_more()
        }
    }

    val email_label_context = androidx.compose.ui.platform.LocalContext.current
    val requested_items_loaded = inbox_state.current_folder == requested_folder
    val filtered_emails = remember(inbox_state.items, requested_items_loaded, filter_type, filter_value, settings_state.tags) {
        if (!requested_items_loaded) return@remember emptyList()
        inbox_state.items.map { inbox_item_to_email(it, settings_state.tags, context = email_label_context) }
    }
    val grouping_enabled = settings_state.preferences?.conversation_grouping != false
    val filtered_count_corrections by mail_vm.thread_count_corrections.collectAsStateWithLifecycle()
    val threads = remember(filtered_emails, grouping_enabled, filtered_count_corrections) {
        val rows = if (grouping_enabled) {
            group_by_thread(filtered_emails, filtered_count_corrections)
        } else {
            flat_thread_rows(filtered_emails.distinctBy { it.id })
        }
        rows.sortedWith(compareByDescending<ThreadRow> { it.newest.received_at }.thenByDescending { it.thread_id })
    }

    LaunchedEffect(
        threads.size,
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
            s.current_folder == requested_folder &&
            threads.size < FILTERED_MIN_FILLED_ROWS
        ) {
            mail_vm.load_more()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .page_surface(colors)
            .systemBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            filtered_top_bar(
                title = filter_display_name,
                subtitle = subtitle_for(
                    filter_type,
                    filtered_message_count(
                        filter_type = filter_type,
                        filter_value = filter_value,
                        stats = inbox_state.stats,
                        server_total = inbox_state.total.takeIf {
                            inbox_state.current_folder == requested_folder &&
                                !inbox_state.initial &&
                                !inbox_state.is_loading
                        },
                        loaded_rows = threads.size,
                        has_more = inbox_state.has_more,
                    ),
                ),
                on_open_drawer = on_open_drawer,
            )
            AsterDivider(modifier = Modifier.fillMaxWidth())
            val showing_requested = inbox_state.current_folder == requested_folder
            val has_rows = showing_requested && threads.isNotEmpty()
            val refill_pending = showing_requested &&
                threads.isEmpty() &&
                inbox_state.has_more &&
                inbox_state.next_cursor != null &&
                inbox_state.error == null
            val skeleton_now = filtered_inbox_skeleton_wanted(
                cache_skeleton_allowed = folder_cache_skeleton_allowed(inbox_state.cache_pending, threads.size),
                has_rows = has_rows,
                is_loading = inbox_state.is_loading || refill_pending,
                initial = inbox_state.initial,
                has_error = inbox_state.error != null,
                showing_requested = showing_requested,
            )
            val skeleton_phase by remember_skeleton_phase(wanted = skeleton_now)
            val awaiting_disk_rows = showing_requested && inbox_state.cache_pending && threads.isEmpty()
            val handoff = Modifier.skeleton_handoff(skeleton_phase)
            val row_geometry = remember_row_geometry(skeleton_geometry_of(settings_state.preferences))
            val stack_conversations = show_conversation_stack()
            val record_row_height = remember_row_height_recorder()
            Box(modifier = Modifier.fillMaxSize()) {
            if (skeleton_now || skeleton_phase == SkeletonPhase.blank || awaiting_disk_rows) {
                Box(Modifier.fillMaxSize())
            } else if (threads.isEmpty() && inbox_state.error != null) {
                Box(modifier = Modifier.fillMaxSize().then(handoff)) {
                    inbox_error_state(inbox_state.error.orEmpty()) {
                        mail_vm.load_inbox(requested_folder, force = true)
                    }
                }
            } else if (threads.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().then(handoff),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.no_messages_in, filter_display_name),
                        color = colors.text_muted,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = AsterSpacing.xl),
                    )
                }
            } else {
                Box(modifier = Modifier.fillMaxSize().then(handoff)) {
                    LazyColumn(
                        state = list_state,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            top = inbox_group_split,
                            bottom = AsterSpacing.xxl,
                        ),
                    ) {
                        itemsIndexed(
                            items = threads,
                            key = { _, thread -> thread.thread_id },
                            contentType = { _, _ -> "thread_row" },
                        ) { row_index, thread ->
                            val stack_height = conversation_stack_height(thread.message_count, stack_conversations)
                            Box(
                                modifier = Modifier
                                    .animateItem(fadeInSpec = null)
                                    .page_surface(colors)
                                    .onSizeChanged { record_row_height(row_index, it.height, stack_height) },
                            ) {
                                ThreadInboxRow(
                                    thread = thread,
                                    on_click = { on_open_email(thread_open_target_id(thread)) },
                                    on_long_click = { on_open_email(thread_open_target_id(thread)) },
                                    on_toggle_star = {
                                        val star_target = !thread.is_starred
                                        val star_ids = filtered_emails
                                            .filter { thread_row_covers(it, thread.thread_id, grouping_enabled) }
                                            .map { it.id }
                                        mail_vm.toggle_thread_star(
                                            star_ids.ifEmpty { listOf(thread.newest.id) },
                                            star_target,
                                        )
                                    },
                                    is_pinned = thread.is_pinned,
                                    is_first = row_index == 0,
                                    is_last = row_index == threads.lastIndex,
                                    user_prefs = settings_state.preferences,
                                    cached_geometry = row_geometry,
                                )
                            }
                        }
                    }
                    org.astermail.android.ui.common.vertical_scroll_bar(
                        state = list_state,
                        modifier = Modifier.align(Alignment.TopEnd),
                        drag_signal = fast_scroll_drag,
                    )
                }
            }
            inbox_skeleton_layer(
                phase = skeleton_phase,
                modifier = Modifier.padding(top = inbox_group_split),
                live_geometry = skeleton_geometry_of(settings_state.preferences),
            )
            }
        }
    }
}

internal val stats_backed_folders = setOf("inbox", "archive", "sent", "drafts", "spam", "trash")

internal fun stats_folder_count(folder_id: String, stats: MailUserStatsResponse): Int? {
    val distribution = compute_distribution(stats)
    return when (folder_id) {
        "inbox" -> distribution.inbox
        "archive" -> distribution.archived
        "sent" -> stats.sent_not_moved ?: distribution.sent
        "drafts" -> distribution.drafts
        "spam" -> distribution.spam
        "trash" -> distribution.trash
        else -> null
    }
}

internal fun filtered_message_count(
    filter_type: FilterType,
    filter_value: String,
    stats: MailUserStatsResponse?,
    server_total: Int?,
    loaded_rows: Int,
    has_more: Boolean,
): Int? {
    if (filter_type == FilterType.folder && stats != null) {
        stats_folder_count(filter_value, stats)?.let { return it }
    }
    if (server_total != null && server_total >= 0 && (server_total > 0 || (!has_more && loaded_rows == 0))) {
        return server_total
    }
    if (!has_more) return loaded_rows
    return null
}

@Composable
private fun subtitle_for(filter_type: FilterType, count: Int?): String? {
    if (count == null) return null
    val type_label = when (filter_type) {
        FilterType.folder -> stringResource(R.string.type_folder)
        FilterType.label -> stringResource(R.string.type_label)
        FilterType.alias -> stringResource(R.string.type_alias)
    }
    return pluralStringResource(R.plurals.messages_in_type, count, count, type_label)
}


@Composable
private fun filtered_top_bar(
    title: String,
    subtitle: String?,
    on_open_drawer: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Column(modifier = Modifier.fillMaxWidth().page_surface(colors)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = AsterSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsterIconButton(
                icon = TablerIcons.ArrowLeft,
                auto_mirror = true,
                content_description = stringResource(R.string.back),
                onClick = on_open_drawer,
            )
            Spacer(Modifier.width(AsterSpacing.xs))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = colors.text_primary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                )
                Text(
                    text = subtitle.orEmpty(),
                    color = colors.text_muted,
                    fontSize = 12.sp,
                )
            }
        }
    }
}
