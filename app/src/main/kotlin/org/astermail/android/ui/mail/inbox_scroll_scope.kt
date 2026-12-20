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

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.astermail.android.mail.ListScrollAnchor
import org.astermail.android.mail.MailViewModel

private const val SCROLL_RESTORE_WINDOW_MS = 2_500L

internal class InboxScrollRestore(val anchor: ListScrollAnchor?)

internal class InboxScrollScopeState(
    private val last_reset_key_state: MutableState<String>,
    initial_restore: InboxScrollRestore,
    initial_top_token_seen: Int,
) {
    var last_reset_key: String
        get() = last_reset_key_state.value
        set(value) {
            last_reset_key_state.value = value
        }
    var pending_reset by mutableStateOf(false)
    var restore_active by mutableStateOf(initial_restore.anchor != null)
    var restore by mutableStateOf(initial_restore)
    val top_token_seen = intArrayOf(initial_top_token_seen)
}

@Composable
internal fun remember_inbox_scroll_scope(
    mail_vm: MailViewModel,
    list_state: LazyListState,
    scroll_scope_key: String,
    scroll_top_token: Int,
): InboxScrollScopeState {
    val last_reset_key_state = rememberSaveable { mutableStateOf("") }
    val scope = remember {
        val fresh_top_request = scroll_top_token > 0 && scroll_top_token != mail_vm.consumed_scroll_top_token
        if (fresh_top_request) {
            mail_vm.consumed_scroll_top_token = scroll_top_token
            mail_vm.list_scroll_anchors.remove(scroll_scope_key)
        }
        InboxScrollScopeState(
            last_reset_key_state = last_reset_key_state,
            initial_restore = InboxScrollRestore(if (fresh_top_request) null else mail_vm.list_scroll_anchors[scroll_scope_key]),
            initial_top_token_seen = if (fresh_top_request) 0 else scroll_top_token,
        )
    }
    val latest_scroll_top_token by rememberUpdatedState(scroll_top_token)
    LaunchedEffect(scroll_scope_key) {
        val previous_key = scope.last_reset_key
        scope.last_reset_key = scroll_scope_key
        val category_switch = category_only_scope_change(previous_key, scroll_scope_key)
        if (!category_switch && scope.restore_active) return@LaunchedEffect
        val token = latest_scroll_top_token
        val fresh_top_request = token > 0 && token != mail_vm.consumed_scroll_top_token
        val saved_anchor = mail_vm.list_scroll_anchors[scroll_scope_key]
        when (scope_change_scroll(previous_key, scroll_scope_key, fresh_top_request, saved_anchor)) {
            ScopeChangeScroll.stay -> Unit
            ScopeChangeScroll.restore -> {
                scope.restore_active = true
                scope.restore = InboxScrollRestore(saved_anchor)
            }
            ScopeChangeScroll.top -> {
                if (fresh_top_request) mail_vm.list_scroll_anchors.remove(scroll_scope_key)
                if (category_switch) {
                    scope.restore_active = false
                    scope.restore = InboxScrollRestore(null)
                }
                scope.pending_reset = true
                list_state.scrollToItem(0)
            }
        }
    }
    return scope
}

@Composable
internal fun inbox_scroll_anchor_effects(
    scope: InboxScrollScopeState,
    mail_vm: MailViewModel,
    list_state: LazyListState,
    scroll_scope_key: String,
    visible_thread_ids: List<String>,
    fast_scroll_dragging: () -> Boolean,
) {
    val latest_ids by rememberUpdatedState(visible_thread_ids)
    val id_set = remember(visible_thread_ids) { visible_thread_ids.toHashSet() }
    val latest_id_set by rememberUpdatedState(id_set)
    LaunchedEffect(list_state, scope.restore) {
        val anchor = scope.restore.anchor
        if (anchor == null) {
            scope.restore_active = false
            return@LaunchedEffect
        }
        val drag_watch = launch {
            list_state.interactionSource.interactions.first { it is DragInteraction.Start }
            scope.restore_active = false
        }
        withTimeoutOrNull(SCROLL_RESTORE_WINDOW_MS) {
            snapshotFlow { list_state.layoutInfo }.collect { info ->
                if (fast_scroll_dragging()) scope.restore_active = false
                if (!scope.restore_active) return@collect
                if (info.visibleItemsInfo.isEmpty()) return@collect
                val target = scroll_restore_target(
                    visible = info.visibleItemsInfo.map { it.key to it.index },
                    first_index = list_state.firstVisibleItemIndex,
                    first_offset = list_state.firstVisibleItemScrollOffset,
                    anchor = anchor,
                    rows = latest_ids,
                    in_rows = { it in latest_id_set },
                ) ?: return@collect
                list_state.requestScrollToItem(target.index, target.offset)
            }
        }
        drag_watch.cancel()
        scope.restore_active = false
    }
    LaunchedEffect(list_state, scroll_scope_key) {
        mail_vm.last_list_scope_key = scroll_scope_key
        snapshotFlow {
            val info = list_state.layoutInfo
            list_scroll_anchor_reading(
                first_key = info.visibleItemsInfo.firstOrNull { it.index == list_state.firstVisibleItemIndex }?.key
                    ?: info.visibleItemsInfo.firstOrNull()?.key,
                first_index = list_state.firstVisibleItemIndex,
                first_offset = list_state.firstVisibleItemScrollOffset,
                total_items = info.totalItemsCount,
                in_scope = { it in latest_id_set },
            )
        }.distinctUntilChanged().collect { anchor ->
            if (anchor == null || scope.restore_active) return@collect
            if (anchor.key.isEmpty()) {
                mail_vm.list_scroll_anchors.remove(scroll_scope_key)
            } else {
                mail_vm.list_scroll_anchors[scroll_scope_key] = anchor
            }
        }
    }
}

@Composable
internal fun inbox_refresh_effects(
    list_state: LazyListState,
    scope: InboxScrollScopeState,
    scroll_scope_key: String,
    top_thread_key: String?,
    dragging: Boolean,
    storage_nudge_in_list: Boolean,
) {
    val refresh_position = remember(list_state, scroll_scope_key) {
        InboxRefreshPosition(list_state.firstVisibleItemIndex, list_state.firstVisibleItemScrollOffset)
    }
    LaunchedEffect(refresh_position) {
        snapshotFlow { list_state.isScrollInProgress to scope.restore_active }.collect { (moving, restoring) ->
            refresh_position.observe_scroll(
                moving || restoring, list_state.firstVisibleItemIndex, list_state.firstVisibleItemScrollOffset,
            )
        }
    }

    SideEffect {
        val busy = dragging || list_state.isScrollInProgress || scope.restore_active
        if (refresh_position.follow_newest(top_thread_key, busy)) list_state.requestScrollToItem(0)
    }

    val storage_nudge_was_in_list = remember { booleanArrayOf(false) }
    SideEffect {
        val appeared = storage_nudge_in_list && !storage_nudge_was_in_list[0]
        storage_nudge_was_in_list[0] = storage_nudge_in_list
        if (!appeared || dragging || list_state.isScrollInProgress || scope.restore_active) return@SideEffect
        if (list_state.firstVisibleItemIndex != 0 || list_state.firstVisibleItemScrollOffset != 0) return@SideEffect
        list_state.requestScrollToItem(0)
    }
}

internal class InboxRefreshPosition(index: Int, offset: Int) {
    private var pinned = index == 0 && offset == 0
    private var previous: String? = null

    fun observe_scroll(busy: Boolean, index: Int, offset: Int) {
        pinned = !busy && index == 0 && offset == 0
    }

    fun follow_newest(first: String?, busy: Boolean): Boolean {
        if (first == null) return false
        val changed = previous != null && previous != first
        previous = first
        return changed && pinned && !busy
    }
}

internal enum class ScopeChangeScroll { stay, restore, top }

internal fun category_only_scope_change(previous_key: String, next_key: String): Boolean {
    if (previous_key.isEmpty() || previous_key == next_key) return false
    val previous_category = previous_key.substringAfterLast('|', "")
    val next_category = next_key.substringAfterLast('|', "")
    if (previous_category.isEmpty() || next_category.isEmpty()) return false
    return previous_key.substringBeforeLast('|') == next_key.substringBeforeLast('|')
}

internal fun scope_change_scroll(
    previous_key: String,
    next_key: String,
    fresh_top_request: Boolean,
    saved_anchor: ListScrollAnchor?,
): ScopeChangeScroll = when {
    previous_key.isEmpty() || previous_key == next_key -> ScopeChangeScroll.stay
    fresh_top_request -> ScopeChangeScroll.top
    category_only_scope_change(previous_key, next_key) && saved_anchor != null && saved_anchor.key.isNotEmpty() ->
        ScopeChangeScroll.restore
    else -> ScopeChangeScroll.top
}

internal fun list_scroll_anchor_reading(
    first_key: Any?,
    first_index: Int,
    first_offset: Int,
    total_items: Int,
    in_scope: (String) -> Boolean,
): ListScrollAnchor? {
    if (total_items == 0) return null
    val row_key = (first_key as? String)?.takeIf { !it.startsWith("_") }
    if (row_key != null && !in_scope(row_key)) return null
    if (first_index == 0 && first_offset == 0) return ListScrollAnchor("", 0)
    return if (row_key != null) ListScrollAnchor(row_key, first_offset) else ListScrollAnchor("", 0)
}

internal data class ListScrollTarget(val index: Int, val offset: Int)

internal fun scroll_restore_target(
    visible: List<Pair<Any?, Int>>,
    first_index: Int,
    first_offset: Int,
    anchor: ListScrollAnchor,
    rows: List<String>,
    in_rows: (String) -> Boolean,
): ListScrollTarget? {
    val hit = visible.firstOrNull { it.first == anchor.key }
    if (hit != null) {
        if (hit.second == first_index && first_offset == anchor.offset) return null
        return ListScrollTarget(hit.second, anchor.offset)
    }
    val row_position = rows.indexOf(anchor.key)
    if (row_position < 0) return null
    val reference = visible
        .filter { (key, _) -> key is String && !key.startsWith("_") && in_rows(key) }
        .minByOrNull { (_, index) -> if (index >= first_index) index - first_index else Int.MAX_VALUE }
    val leading = reference?.let { (key, index) ->
        val position = rows.indexOf(key as String)
        if (position < 0) 0 else index - position
    } ?: 0
    val target = leading.coerceAtLeast(0) + row_position
    if (target == first_index && first_offset == anchor.offset) return null
    return ListScrollTarget(target, anchor.offset)
}
