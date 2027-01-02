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

import org.astermail.android.ui.common.vertical_scroll_with_indicator
import org.astermail.android.ui.common.scroll_top_fade
import org.astermail.android.ui.common.lazy_top_fade
import kotlinx.coroutines.CancellationException
import org.astermail.android.design.acrylic
import org.astermail.android.ui.mail.format_long_date
import org.astermail.android.ui.common.show_copy_result_toast
import org.astermail.android.ui.common.show_copy_failed_toast
import org.astermail.android.ui.common.write_to_clipboard

import compose.icons.TablerIcons
import compose.icons.tablericons.*

import android.content.ClipData
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RemoveCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import org.astermail.android.ui.common.show_copied_toast
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import org.astermail.android.ui.mail.SenderAvatar
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.design.components.aster_menu
import org.astermail.android.R
import org.astermail.android.api.settings.AliasDirectory
import org.astermail.android.api.settings.CustomDomain
import org.astermail.android.api.settings.DnsRecord
import org.astermail.android.api.settings.DomainHealth
import org.astermail.android.api.settings.UpdateAliasPreferencesRequest
import org.astermail.android.design.AsterDuration
import org.astermail.android.design.AsterEasing
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterRadius
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpring
import org.astermail.android.design.field_surface_color
import org.astermail.android.design.island_surface_color
import org.astermail.android.design.tonal_surface_color
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.aster_shared_axis_slide_px
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterGhostButton
import org.astermail.android.design.components.AsterIconButton
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.components.AsterSwitch
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.design.components.UpgradeGate
import org.astermail.android.settings.alias_local_part_min_length
import org.astermail.android.settings.alias_local_part_error
import org.astermail.android.settings.DecryptedDeletedAlias
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.dns_caveat_res
import org.astermail.android.settings.domain_check_message_res
import org.astermail.android.settings.find_dkim_check
import org.astermail.android.settings.is_dkim_record
import org.astermail.android.settings.replace_dkim_record
import org.astermail.android.settings.should_offer_short_dkim_key
import org.astermail.android.ui.auth.TurnstileWidget
import org.astermail.android.util.generate_random_local_part
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.design.mirror_in_rtl
import org.astermail.android.ui.icons.pin_icon
import org.astermail.android.ui.icons.pin_icon_filled
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.settings.join_launched

@Composable
private fun tab_labels_computed(): List<String> = listOf(
    stringResource(R.string.aliases),
    stringResource(R.string.aliases_tab_directories),
    stringResource(R.string.ghost_aliases),
    stringResource(R.string.aliases_tab_preferences),
    stringResource(R.string.alias_sending_tab),
)

@Composable
fun AliasesScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit,
    open_create: Boolean = false,
    on_open_alias_mail: (id: String, address: String, routing_token: String) -> Unit = { _, _, _ -> },
    on_open_alias_detail: (id: String) -> Unit = {},
    on_compose_from: (address: String) -> Unit = {},
) {
    val vm: SettingsViewModel = shared_settings_view_model()
    val state by vm.state.collectAsStateWithLifecycle()
    val plan_vm: PlanLimitsViewModel = hiltViewModel()
    val plan_state by plan_vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tab_labels = tab_labels_computed()
    val alias_directories_locked = plan_vm.is_feature_locked("max_alias_directories") && !plan_state.is_loading
    val alias_restore_locked = plan_vm.is_feature_locked("has_advanced_aliases") && !plan_state.is_loading
    val alias_export_locked = plan_vm.is_feature_locked("has_advanced_aliases") && !plan_state.is_loading
    val alias_pin_locked = plan_vm.is_feature_locked("has_advanced_aliases") && !plan_state.is_loading
    val instant_alias_delete_locked = plan_vm.is_feature_locked("has_instant_alias_delete") && !plan_state.is_loading
    val alias_avatars_locked = plan_vm.is_feature_locked("has_alias_avatars") && !plan_state.is_loading
    val premium_domains_allowed = org.astermail.android.settings.plan_allows_premium_alias_domains(
        plan_state.limits?.plan_code,
    )

    var selected_tab by remember { mutableStateOf(0) }
    var pending_delete_alias by remember { mutableStateOf<Pair<String, String>?>(null) }
    var show_create_alias by remember { mutableStateOf(false) }
    var create_alias_prefill by remember { mutableStateOf<alias_form_values?>(null) }
    var show_alias_import by remember { mutableStateOf(false) }
    var show_alias_export by remember { mutableStateOf(false) }
    var alias_actions_open by remember { mutableStateOf(false) }
    var show_deleted_aliases by remember { mutableStateOf(false) }

    LaunchedEffect(state.action_result) {
        val msg = state.action_result ?: return@LaunchedEffect
        org.astermail.android.ui.common.app_toast.show(msg.toString())
        vm.clear_action_result()
    }

    LaunchedEffect(Unit) {
        vm.load_aliases()
        vm.load_domains()
        vm.load_custom_domain_addresses()
        vm.load_deleted_aliases()
        vm.load_labels(folder_type = "folder")
        vm.load_alias_preferences()
        vm.load_alias_offered_domains()
        vm.load_mail_rules()
        vm.load_twin_address()
    }

    LaunchedEffect(open_create) {
        if (open_create) show_create_alias = true
    }

    LaunchedEffect(selected_tab) {
        when (selected_tab) {
            1 -> vm.load_directories()
            2 -> vm.load_ghost_aliases()
            3 -> vm.load_alias_preferences()
            4 -> {
                vm.load_profile()
                vm.load_ghost_aliases()
                vm.load_custom_domain_addresses()
                vm.load_sending_blocks()
            }
        }
    }

    val sub_reduce_motion = aster_reduce_motion()
    val sub_slide_px = aster_shared_axis_slide_px()
    AnimatedContent(
        targetState = show_deleted_aliases,
        transitionSpec = { settings_sub_screen_axis_x(forward = targetState, slide_px = sub_slide_px, reduce_motion = sub_reduce_motion) },
        label = "deleted_aliases_screen",
    ) { deleted_open ->
    if (deleted_open) {
        deleted_aliases_screen(
            deleted = state.deleted_aliases,
            restore_locked = alias_restore_locked,
            on_restore = { vm.restore_deleted_alias(it) },
            on_purge = { vm.purge_deleted_alias(it) },
            on_empty = { vm.empty_deleted_aliases() },
            on_upgrade = { on_open("billing") },
            on_back = { show_deleted_aliases = false },
        )
    } else {
    detail_scaffold(
        title = stringResource(R.string.aliases),
        on_back = on_back,
        scrollable = false,
        on_refresh = {
            vm.join_launched {
                vm.load_aliases(force = true)
                vm.load_domains(prefetch_dns = false)
                vm.load_custom_domain_addresses(force = true)
                vm.load_deleted_aliases()
                vm.load_labels(folder_type = "folder", force = true)
                vm.load_alias_preferences()
                vm.load_alias_offered_domains()
                vm.load_mail_rules(force = true)
                vm.load_twin_address()
                when (selected_tab) {
                    1 -> vm.load_directories()
                    2 -> vm.load_ghost_aliases()
                    4 -> vm.load_sending_blocks()
                }
            }
        },
        refresh_enabled = !show_create_alias && !show_alias_import && !show_alias_export,
        trailing = {
            if (selected_tab == 0) {
                Box {
                    AsterIconButton(
                        icon = TablerIcons.DotsVertical,
                        content_description = stringResource(R.string.more_options),
                        onClick = { alias_actions_open = true },
                        modifier = Modifier.testTag("alias_overflow_action"),
                    )
                    aster_menu(
                        expanded = alias_actions_open,
                        on_dismiss = { alias_actions_open = false },
                    ) {
                        aster_menu_item(
                            label = stringResource(R.string.alias_import_action),
                            icon = TablerIcons.Upload,
                            test_tag = "alias_overflow_import",
                            on_click = {
                                alias_actions_open = false
                                show_alias_import = true
                            },
                        )
                        aster_menu_item(
                            label = stringResource(R.string.alias_export_csv),
                            icon = TablerIcons.Download,
                            test_tag = "alias_overflow_export",
                            on_click = {
                                alias_actions_open = false
                                if (alias_export_locked) on_open("billing") else show_alias_export = true
                            },
                        )
                        aster_menu_item(
                            label = stringResource(R.string.recently_deleted_aliases_title),
                            icon = TablerIcons.Trash,
                            test_tag = "alias_overflow_deleted",
                            on_click = {
                                alias_actions_open = false
                                vm.load_deleted_aliases()
                                show_deleted_aliases = true
                            },
                        )
                    }
                }
            }
        },
    ) {
        ScrollableTabRow(
            selectedTabIndex = selected_tab,
            containerColor = if (colors.is_glass) androidx.compose.ui.graphics.Color.Transparent else colors.bg_primary,
            contentColor = colors.accent_blue,
            edgePadding = AsterSpacing.lg,
        ) {
            tab_labels.forEachIndexed { i, label ->
                Tab(
                    selected = selected_tab == i,
                    onClick = { selected_tab = i },
                    text = {
                        Text(
                            text = label,
                            fontSize = 14.sp,
                            fontWeight = if (selected_tab == i) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    selectedContentColor = colors.accent_blue,
                    unselectedContentColor = colors.text_muted,
                )
            }
        }
        v_gap(AsterSpacing.sm)

        AnimatedContent(
            targetState = selected_tab,
            modifier = Modifier.weight(1f).fillMaxSize(),
            transitionSpec = { settings_sub_screen_axis_x(forward = targetState > initialState, slide_px = sub_slide_px, reduce_motion = sub_reduce_motion) },
            label = "aliases_tab",
        ) { shown_tab ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (shown_tab) {
                0 -> aliases_tab(
                    vm = vm,
                    state = state,
                    context = context,
                    scope = scope,
                    on_open_alias_detail = on_open_alias_detail,
                    on_compose_from = on_compose_from,
                    on_view_sent = { alias -> on_open_alias_mail(alias.id, alias.address, alias.alias_address_hash) },
                    show_import = show_alias_import,
                    show_export = show_alias_export,
                    on_dismiss_import = { show_alias_import = false },
                    on_dismiss_export = { show_alias_export = false },
                    on_show_create = {
                        create_alias_prefill = null
                        show_create_alias = true
                    },
                    on_claim_twin = { local_part, domain ->
                        create_alias_prefill = alias_form_values(local_part, domain)
                        show_create_alias = true
                    },
                    restore_locked = alias_restore_locked,
                    export_locked = alias_export_locked,
                    pin_locked = alias_pin_locked,
                    on_open_deleted = {
                        vm.load_deleted_aliases()
                        show_deleted_aliases = true
                    },
                    instant_delete_locked = instant_alias_delete_locked,
                    avatars_locked = alias_avatars_locked,
                    premium_domains_allowed = premium_domains_allowed,
                    alias_limit = plan_state.limits?.limits?.get("max_email_aliases")?.limit,
                    on_upgrade = { on_open("billing") },
                    upgrade_hint = alias_upgrade_hint(
                        plan_state.limits?.plan_code,
                        plan_state.limits?.limits?.get("max_email_aliases")?.limit,
                        plan_state.plans,
                    ),
                )
                1 -> tab_scroll {
                    directories_tab(
                        vm = vm,
                        state = state,
                        scope = scope,
                        locked = alias_directories_locked,
                        premium_domains_allowed = premium_domains_allowed,
                        required_plan_name = org.astermail.android.billing.plan_display_name(plan_state.plans, "star"),
                        on_upgrade = { on_open("billing") },
                    )
                }
                2 -> {
                    val ghost_scroll = rememberScrollState()
                    tab_scroll(scroll_state = ghost_scroll) {
                        ghost_tab(
                            vm = vm,
                            state = state,
                            context = context,
                            scope = scope,
                            scroll_state = ghost_scroll,
                            on_compose_from = on_compose_from,
                            instant_expire_locked = instant_alias_delete_locked,
                            on_upgrade = { on_open("billing") },
                        )
                    }
                }
                3 -> tab_scroll {
                    preferences_tab(
                        vm = vm,
                        state = state,
                        premium_domains_allowed = premium_domains_allowed,
                    )
                }
                4 -> alias_sending_tab(vm = vm, state = state)
            }
        }
        }
    }

    if (show_create_alias) {
        create_alias_dialog(
            on_dismiss = {
                show_create_alias = false
                create_alias_prefill = null
            },
            on_create = { local_part, domain, token, display_name, note, on_failure ->
                scope.launch {
                    val domain_id = domain.domain_id
                    val created = if (domain_id == null) {
                        vm.create_alias_now(local_part, domain.domain_name, token, display_name, note)
                    } else {
                        vm.create_domain_address_now(local_part, domain_id, domain.domain_name, token, display_name)
                    }
                    if (created) {
                        show_create_alias = false
                        create_alias_prefill = null
                        org.astermail.android.ui.common.app_toast.show(context.getString(R.string.alias_created_toast))
                    } else if (vm.alias_blocked_by_plan) {
                        show_create_alias = false
                        create_alias_prefill = null
                    } else {
                        on_failure(vm.take_action_result())
                    }
                    vm.load_twin_address()
                }
            },
            initial_local_part = create_alias_prefill?.local_part.orEmpty(),
            initial_domain = create_alias_prefill?.domain_name,
            vm = vm,
            premium_domains_allowed = premium_domains_allowed,
            display_name_locked = alias_avatars_locked,
            on_upgrade = { on_open("billing") },
        )
    }

    pending_delete_alias?.let { (id, address) ->
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { pending_delete_alias = null },
            title = stringResource(R.string.delete_alias),
            message = address_delete_message(vm, stringResource(alias_delete_message(state.alias_preferences), address), id),
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { pending_delete_alias = null },
                )
                org.astermail.android.design.components.AsterDialogDestructiveButton(
                    label = stringResource(R.string.delete),
                    onClick = { vm.delete_alias(id); pending_delete_alias = null },
                )
            },
        )
    }
    }
    }
}

private data class alias_form_values(
    val local_part: String,
    val domain_name: String,
)

@Composable
private fun tab_scroll(
    scroll_state: androidx.compose.foundation.ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .scroll_top_fade(scroll_state)
            .verticalScroll(scroll_state)
            .padding(horizontal = AsterSpacing.lg)
            .padding(bottom = AsterSpacing.lg),
        content = content,
    )
}

internal fun list_item_shape(idx: Int, last_index: Int): RoundedCornerShape = when {
    last_index == 0 -> RoundedCornerShape(AsterRadius.island)
    idx == 0 -> RoundedCornerShape(
        topStart = AsterRadius.island,
        topEnd = AsterRadius.island,
        bottomStart = AsterRadius.item,
        bottomEnd = AsterRadius.item,
    )
    idx == last_index -> RoundedCornerShape(
        topStart = AsterRadius.item,
        topEnd = AsterRadius.item,
        bottomStart = AsterRadius.island,
        bottomEnd = AsterRadius.island,
    )
    else -> RoundedCornerShape(AsterRadius.item)
}

private const val alias_reorder_window_ms = AsterDuration.long_1.toLong()

@Composable
private fun remember_reorder_placement_spec(order_key: Any): FiniteAnimationSpec<IntOffset>? {
    var settled_key by remember { mutableStateOf(order_key) }
    LaunchedEffect(order_key) {
        delay(alias_reorder_window_ms)
        settled_key = order_key
    }
    if (aster_reduce_motion() || order_key == settled_key) return null
    return AsterSpring.spatial()
}

private fun alias_panel_enter(reduce_motion: Boolean): EnterTransition {
    if (reduce_motion) return EnterTransition.None
    return expandVertically(
        animationSpec = tween(AsterDuration.medium_1, easing = AsterEasing.emphasized_decelerate),
        expandFrom = Alignment.Top,
    ) + fadeIn(
        animationSpec = tween(
            durationMillis = AsterDuration.short_4,
            delayMillis = AsterDuration.short_1,
            easing = AsterEasing.standard_decelerate,
        ),
    )
}

private fun alias_panel_exit(reduce_motion: Boolean): ExitTransition {
    if (reduce_motion) return ExitTransition.None
    return shrinkVertically(
        animationSpec = tween(AsterDuration.short_4, easing = AsterEasing.standard),
        shrinkTowards = Alignment.Top,
    ) + fadeOut(
        animationSpec = tween(AsterDuration.short_2, easing = AsterEasing.standard_accelerate),
    )
}

private fun alias_chevron_spec(expanded: Boolean, reduce_motion: Boolean): FiniteAnimationSpec<Float> = when {
    reduce_motion -> snap()
    expanded -> tween(AsterDuration.medium_1, easing = AsterEasing.emphasized_decelerate)
    else -> tween(AsterDuration.short_4, easing = AsterEasing.standard)
}

@Composable
private fun aliases_tab(
    vm: SettingsViewModel,
    state: org.astermail.android.settings.SettingsUiState,
    context: Context,
    scope: kotlinx.coroutines.CoroutineScope,
    on_show_create: () -> Unit,
    on_open_alias_detail: (String) -> Unit = {},
    on_compose_from: (String) -> Unit = {},
    on_view_sent: (org.astermail.android.api.settings.AliasInfo) -> Unit = {},
    show_import: Boolean = false,
    show_export: Boolean = false,
    on_dismiss_import: () -> Unit = {},
    on_dismiss_export: () -> Unit = {},
    on_claim_twin: (String, String) -> Unit = { _, _ -> },
    restore_locked: Boolean = false,
    export_locked: Boolean = false,
    pin_locked: Boolean = false,
    instant_delete_locked: Boolean = false,
    avatars_locked: Boolean = false,
    premium_domains_allowed: Boolean = true,
    alias_limit: Int? = null,
    on_upgrade: () -> Unit = {},
    upgrade_hint: AliasUpgradeHint? = null,
    on_open_deleted: () -> Unit = {},
) {
    var pending_delete by remember { mutableStateOf<Pair<String, String>?>(null) }
    var alias_too_new_date by remember { mutableStateOf<String?>(null) }
    var pending_domain_address_delete by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    val list_search = remember_alias_list_search()
    var alias_query by list_search.query
    var alias_filter by list_search.filter
    var alias_domain_filter by list_search.domain
    val sort_context = androidx.compose.ui.platform.LocalContext.current
    val sort_prefs = remember {
        sort_context.getSharedPreferences(
            org.astermail.android.settings.alias_sort_prefs_name,
            android.content.Context.MODE_PRIVATE,
        )
    }
    var alias_sort by remember {
        mutableStateOf(
            org.astermail.android.settings.AliasSort.from_key(
                sort_prefs.getString(org.astermail.android.settings.alias_sort_pref_key, null),
            ),
        )
    }
    val sort_locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    var note_editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    val alias_load_settled = remember_load_settled(state.aliases_loading)
    val always_expand_aliases = state.alias_preferences?.alias_always_expand == true
    val colors = AsterMaterial.colors
    val query = alias_query.trim()
    val alias_domains = remember(state.aliases, state.custom_domain_addresses) {
        (state.aliases.map { it.domain } + state.custom_domain_addresses.map { it.domain_name })
            .filter { it.isNotBlank() }
            .map { it.lowercase() }
            .distinct()
            .sorted()
    }
    LaunchedEffect(alias_domains) {
        val current = alias_domain_filter
        if (current != null && alias_domains.isNotEmpty() && !alias_domains.contains(current)) {
            alias_domain_filter = null
        }
    }
    val counted_alias_total = remember(state.aliases, state.custom_domain_addresses) {
        org.astermail.android.settings.counted_alias_usage(state.aliases, state.custom_domain_addresses)
    }
    val visible_aliases = remember(state.aliases, query, alias_filter, alias_domain_filter, alias_sort, sort_locale) {
        state.aliases.filter { alias ->
            matches_alias_query(
                query,
                alias.address,
                alias.encrypted_display_name,
                alias.encrypted_note,
            ) &&
                matches_alias_state(alias.can_send, alias_filter) &&
                matches_alias_domain(alias.domain, alias_domain_filter)
        }.let { filtered ->
            org.astermail.android.settings.sort_aliases(
                filtered,
                alias_sort,
                sort_locale,
                address = { it.address },
                created_at = { it.created_at },
                pinned = { it.is_pinned },
                last_received_at = { it.last_received_at },
            )
        }
    }
    val visible_domain_addresses = remember(
        state.custom_domain_addresses,
        query,
        alias_filter,
        alias_domain_filter,
        alias_sort,
        sort_locale,
    ) {
        state.custom_domain_addresses.filter { addr ->
            matches_alias_query(query, addr.address, addr.encrypted_display_name, null) &&
                matches_alias_state(addr.can_send, alias_filter) &&
                matches_alias_domain(addr.domain_name, alias_domain_filter)
        }.let { filtered ->
            org.astermail.android.settings.sort_aliases(
                filtered,
                alias_sort,
                sort_locale,
                address = { it.address },
                created_at = { it.created_at },
            )
        }
    }

    val is_online = remember_is_online()
    val alias_groups = remember(visible_aliases) { group_aliases(visible_aliases) { it.is_pinned } }
    val alias_order_key = remember(alias_groups, visible_domain_addresses) {
        Triple(
            alias_groups.pinned.map { it.id },
            alias_groups.others.map { it.id },
            visible_domain_addresses.map { it.id },
        )
    }
    val alias_placement_spec = remember_reorder_placement_spec(alias_order_key)
    val alias_row_item: @Composable (org.astermail.android.api.settings.AliasInfo, Int, Int) -> Unit =
        { alias, idx, last_index ->
            val expanded = if (always_expand_aliases) {
                !state.collapsed_alias_ids.contains(alias.id)
            } else {
                state.expanded_alias_ids.contains(alias.id)
            }
            alias_list_row(
                alias = alias,
                idx = idx,
                last_index = last_index,
                context = context,
                on_toggle = { vm.toggle_alias(alias.id) },
                on_toggle_pin = {
                    if (pin_locked) on_upgrade() else vm.toggle_alias_pin(alias.id)
                },
                delivery_folder_name = alias_delivery_folder_name(alias, state.labels),
                on_delete = {
                    val eligible_at = alias_delete_eligible_at(alias.created_at)
                    if (instant_delete_locked && eligible_at != null && System.currentTimeMillis() < eligible_at) {
                        alias_too_new_date = format_alias_date(eligible_at)
                    } else {
                        pending_delete = alias.id to alias.address
                    }
                },
                on_edit_note = { note_editing = alias.id to (alias.encrypted_note ?: "") },
                on_restore = { claimed -> vm.restore_orphaned_alias(alias.id, claimed) },
                expanded = expanded,
                on_toggle_expanded = { vm.toggle_alias_expanded(alias.id, always_expand_aliases) },
                on_open_detail = { on_open_alias_detail(alias.id) },
                on_compose_from = { on_compose_from(alias.address) },
                    )
        }

    Box(modifier = Modifier.fillMaxSize()) {
      Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .page_surface(colors)
                .padding(
                    start = AsterSpacing.lg,
                    end = AsterSpacing.lg,
                    top = AsterSpacing.sm,
                    bottom = AsterSpacing.sm,
                ),
        ) {
            if (state.aliases.isNotEmpty() || state.custom_domain_addresses.isNotEmpty()) {
                org.astermail.android.ui.common.list_search_bar(
                    query = alias_query,
                    on_query_change = { alias_query = it },
                    placeholder = stringResource(R.string.search_aliases),
                    test_tag = "alias_search_bar",
                )
                v_gap(AsterSpacing.xs)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("alias_filter_row"),
                    horizontalArrangement = Arrangement.spacedBy(AsterSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    alias_filter_chip(
                        label = stringResource(R.string.alias_filter_all),
                        active = alias_filter == AliasFilter.All,
                        test_tag = "alias_filter_all",
                        on_click = { alias_filter = AliasFilter.All },
                    )
                    alias_filter_chip(
                        label = stringResource(R.string.alias_filter_active),
                        active = alias_filter == AliasFilter.Active,
                        test_tag = "alias_filter_active",
                        on_click = { alias_filter = AliasFilter.Active },
                    )
                    alias_filter_chip(
                        label = stringResource(R.string.alias_filter_disabled),
                        active = alias_filter == AliasFilter.Disabled,
                        test_tag = "alias_filter_disabled",
                        on_click = { alias_filter = AliasFilter.Disabled },
                    )
                    if (alias_domains.size > 1) {
                        var domain_menu_open by remember { mutableStateOf(false) }
                        Box {
                            alias_filter_chip(
                                label = alias_domain_filter?.let { "@$it" }
                                    ?: stringResource(R.string.alias_filter_all_domains),
                                active = alias_domain_filter != null,
                                test_tag = "alias_filter_domain",
                                on_click = { domain_menu_open = true },
                                trailing_icon = TablerIcons.ChevronDown,
                            )
                            aster_menu(
                                expanded = domain_menu_open,
                                on_dismiss = { domain_menu_open = false },
                            ) {
                                aster_menu_item(
                                    label = stringResource(R.string.alias_filter_all_domains),
                                    selected = alias_domain_filter == null,
                                    test_tag = "alias_filter_all_domains",
                                    on_click = {
                                        alias_domain_filter = null
                                        domain_menu_open = false
                                    },
                                )
                                alias_domains.forEach { domain_name ->
                                    aster_menu_item(
                                        label = "@$domain_name",
                                        selected = alias_domain_filter == domain_name,
                                        test_tag = "alias_filter_domain_$domain_name",
                                        on_click = {
                                            alias_domain_filter = domain_name
                                            domain_menu_open = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    var sort_menu_open by remember { mutableStateOf(false) }
                    val sort_labels = listOf(
                        org.astermail.android.settings.AliasSort.Newest to stringResource(R.string.alias_sort_newest),
                        org.astermail.android.settings.AliasSort.Oldest to stringResource(R.string.alias_sort_oldest),
                        org.astermail.android.settings.AliasSort.LastReceived to stringResource(R.string.alias_sort_recent),
                        org.astermail.android.settings.AliasSort.AddressAz to stringResource(R.string.alias_sort_az),
                        org.astermail.android.settings.AliasSort.AddressZa to stringResource(R.string.alias_sort_za),
                    )
                    val sort_description = stringResource(R.string.alias_sort_label)
                    Box(
                        modifier = Modifier.semantics {
                            contentDescription = sort_description
                        },
                    ) {
                        alias_filter_chip(
                            label = sort_labels.first { it.first == alias_sort }.second,
                            active = false,
                            test_tag = "alias_sort",
                            on_click = { sort_menu_open = true },
                            trailing_icon = TablerIcons.ChevronDown,
                        )
                        aster_menu(
                            expanded = sort_menu_open,
                            on_dismiss = { sort_menu_open = false },
                        ) {
                            sort_labels.forEach { (sort, label) ->
                                aster_menu_item(
                                    label = label,
                                    selected = alias_sort == sort,
                                    test_tag = "alias_sort_${sort.key}",
                                    on_click = {
                                        alias_sort = sort
                                        sort_prefs.edit()
                                            .putString(org.astermail.android.settings.alias_sort_pref_key, sort.key)
                                            .apply()
                                        sort_menu_open = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
            val twin = state.twin_address
            val twin_siblings = remember(
                twin,
                state.twin_address_verified,
                state.aliases_loaded,
                state.aliases,
                state.custom_domain_addresses,
            ) {
                org.astermail.android.settings.twin_offer_siblings(
                    twin = twin,
                    owned_addresses = state.aliases.map { it.address } +
                        state.custom_domain_addresses.map { it.address },
                    verified = state.twin_address_verified,
                    owned_loaded = state.aliases_loaded,
                )
            }
            twin_siblings.forEach { sibling ->
                v_gap(AsterSpacing.sm)
                twin_address_card(
                    address = sibling.address,
                    is_reserved = sibling.state == "reserved",
                    on_claim = { on_claim_twin(sibling.local_part, sibling.domain) },
                )
            }
            if (state.deleted_aliases.isNotEmpty()) {
                v_gap(AsterSpacing.sm)
                recently_deleted_entry_row(
                    count = state.deleted_aliases.size,
                    on_click = on_open_deleted,
                )
            }
        }
        settings_row_gap(modifier = Modifier.fillMaxWidth())
        val aliases_list_state = androidx.compose.foundation.lazy.rememberLazyListState()
        LazyColumn(
            state = aliases_list_state,
            modifier = Modifier.fillMaxWidth().weight(1f).lazy_top_fade(aliases_list_state),
            contentPadding = PaddingValues(
                start = AsterSpacing.lg,
                end = AsterSpacing.lg,
                top = AsterSpacing.sm,
                bottom = AsterSpacing.lg,
            ),
        ) {
            if (!is_online) {
                item(key = "alias_offline") {
                    alias_offline_banner()
                    v_gap(AsterSpacing.sm)
                }
            }
            item(key = "alias_plan_usage") {
                alias_plan_usage_card(
                    used = counted_alias_total,
                    limit = alias_limit,
                    on_create = on_show_create,
                    on_upgrade = on_upgrade,
                    upgrade_hint = upgrade_hint,
                )
                v_gap(AsterSpacing.sm)
            }
            if (state.aliases.isEmpty() && (state.aliases_loading || !alias_load_settled)) {
                item(key = "alias_loading") {
                    skeleton_card_list(rows = 5, leading_circle = true, trailing_width = 56.dp)
                }
            } else if (state.aliases.isEmpty()) {
                item(key = "alias_empty") {
                    val load_error = state.error
                    if (load_error != null && is_online) {
                        load_failed_card(message = load_error, on_retry = { vm.load_aliases(force = true) })
                    } else if (load_error != null) {
                        load_failed_card(
                            message = stringResource(R.string.error_no_connection),
                            on_retry = { vm.load_aliases(force = true) },
                        )
                    } else {
                        AsterCard(modifier = Modifier.fillMaxWidth()) {
                            detail_row(
                                title = stringResource(R.string.no_aliases),
                                subtitle = stringResource(R.string.no_aliases_subtitle),
                            )
                        }
                    }
                }
            } else if (visible_aliases.isEmpty() && visible_domain_addresses.isEmpty()) {
                item(key = "alias_no_results") {
                    AsterCard(modifier = Modifier.fillMaxWidth()) {
                        detail_row(title = stringResource(R.string.no_results_found))
                    }
                }
            } else {
                if (alias_groups.pinned.isNotEmpty()) {
                    item(key = "alias_group_pinned") {
                        alias_group_header(
                            title = stringResource(R.string.pinned),
                            count = alias_groups.pinned.size,
                        )
                    }
                    itemsIndexed(
                        items = alias_groups.pinned,
                        key = { _, alias -> "alias_${alias.id}" },
                    ) { idx, alias ->
                        Column(modifier = Modifier.animateItem(placementSpec = alias_placement_spec)) {
                            if (idx > 0) Spacer(Modifier.height(AsterSpacing.row_gap))
                            alias_row_item(alias, idx, alias_groups.pinned.lastIndex)
                        }
                    }
                }
                if (alias_groups.pinned.isNotEmpty() && alias_groups.others.isNotEmpty()) {
                    item(key = "alias_group_all") {
                        alias_group_header(
                            title = stringResource(R.string.aliases),
                            count = alias_groups.others.size,
                        )
                    }
                }
                itemsIndexed(
                    items = alias_groups.others,
                    key = { _, alias -> "alias_${alias.id}" },
                ) { idx, alias ->
                    Column(modifier = Modifier.animateItem(placementSpec = alias_placement_spec)) {
                        if (idx > 0) Spacer(Modifier.height(AsterSpacing.row_gap))
                        alias_row_item(alias, idx, alias_groups.others.lastIndex)
                    }
                }
            }

            if (visible_domain_addresses.isNotEmpty()) {
                item(key = "custom_domain_header") {
                    v_gap(AsterSpacing.sm)
                    alias_group_header(
                        title = stringResource(R.string.custom_domains),
                        count = visible_domain_addresses.size,
                    )
                }
                itemsIndexed(
                    items = visible_domain_addresses,
                    key = { _, addr -> "cda_${addr.id}" },
                ) { idx, addr ->
                    Column(modifier = Modifier.animateItem(placementSpec = alias_placement_spec)) {
                    if (idx > 0) Spacer(Modifier.height(AsterSpacing.row_gap))
                    custom_domain_address_row(
                        addr = addr,
                        idx = idx,
                        last_index = visible_domain_addresses.lastIndex,
                        context = context,
                        avatars_locked = avatars_locked,
                        on_toggle = { vm.toggle_domain_address(addr.id, addr.domain_name) },
                        on_delete = { pending_domain_address_delete = Triple(addr.id, addr.domain_name, addr.address) },
                        on_change_avatar = { vm.update_domain_address_avatar(addr.id, addr.domain_name, it) },
                        on_change_display_name = { vm.update_domain_address_display_name(addr.id, it) },
                        on_add_website = { vm.add_domain_address_website(addr.id, it) },
                        on_remove_website = { vm.remove_domain_address_website(addr.id, it) },
                    )
                    }
                }
            }

        }
      }

        if (show_import) {
            alias_import_dialog(
                vm = vm,
                state = state,
                premium_domains_allowed = premium_domains_allowed,
                on_dismiss = on_dismiss_import,
            )
        }

        if (show_export && !export_locked) {
            alias_export_dialog(
                state = state,
                on_dismiss = on_dismiss_export,
                on_load_directories = { vm.load_directories() },
                on_load_ghost_aliases = { vm.load_ghost_aliases() },
            )
        }

        pending_delete?.let { (id, address) ->
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { pending_delete = null },
                title = stringResource(R.string.delete_alias),
                message = address_delete_message(vm, stringResource(alias_delete_message(state.alias_preferences), address), id),
                footer = {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.cancel),
                        onClick = { pending_delete = null },
                    )
                    org.astermail.android.design.components.AsterDialogDestructiveButton(
                        label = stringResource(R.string.delete),
                        onClick = { vm.delete_alias(id); pending_delete = null },
                    )
                },
            )
        }

        alias_too_new_date?.let { date ->
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { alias_too_new_date = null },
                title = stringResource(R.string.alias_too_new_title),
                message = stringResource(R.string.alias_too_new_message, date),
                footer = {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.close),
                        onClick = { alias_too_new_date = null },
                    )
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.upgrade),
                        onClick = { alias_too_new_date = null; on_upgrade() },
                    )
                },
            )
        }

        pending_domain_address_delete?.let { (address_id, domain_name, address) ->
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { pending_domain_address_delete = null },
                title = stringResource(R.string.delete_alias),
                message = address_delete_message(vm, stringResource(R.string.alias_delete_confirm_message, address), address_id),
                footer = {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.cancel),
                        onClick = { pending_domain_address_delete = null },
                    )
                    org.astermail.android.design.components.AsterDialogDestructiveButton(
                        label = stringResource(R.string.delete),
                        onClick = { vm.delete_domain_address(address_id, domain_name); pending_domain_address_delete = null },
                    )
                },
            )
        }

        note_editing?.let { (alias_id, initial_note) ->
            var note_value by remember(alias_id) { mutableStateOf(initial_note) }
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { note_editing = null },
                title = stringResource(R.string.alias_note_title),
                message = stringResource(R.string.alias_note_hint),
                body = {
                    org.astermail.android.design.components.AsterTextField(
                        value = note_value,
                        onValueChange = { if (it.length <= 500 || it.length < note_value.length) note_value = it },
                        placeholder = stringResource(R.string.alias_note_placeholder_short),
                        singleLine = false,
                        min_lines = 3,
                        max_lines = 5,
                        min_height = 96.dp,
                    )
                },
                footer = {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.cancel),
                        onClick = { note_editing = null },
                    )
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.save),
                        onClick = {
                            vm.update_alias_note(alias_id, note_value)
                            note_editing = null
                        },
                    )
                },
            )
        }
    }
}

internal enum class AliasFilter { All, Active, Disabled }

internal class alias_list_search(
    val query: androidx.compose.runtime.MutableState<String>,
    val filter: androidx.compose.runtime.MutableState<AliasFilter>,
    val domain: androidx.compose.runtime.MutableState<String?>,
)

@Composable
internal fun remember_alias_list_search(): alias_list_search = alias_list_search(
    query = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") },
    filter = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(AliasFilter.All) },
    domain = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) },
)

internal fun matches_alias_state(is_enabled: Boolean, filter: AliasFilter): Boolean = when (filter) {
    AliasFilter.All -> true
    AliasFilter.Active -> is_enabled
    AliasFilter.Disabled -> !is_enabled
}

internal fun matches_alias_domain(domain: String, selected: String?): Boolean =
    selected == null || domain.equals(selected, ignoreCase = true)

internal fun matches_alias_query(
    query: String,
    address: String,
    display_name: String?,
    note: String?,
): Boolean = query.isBlank() ||
    address.contains(query, ignoreCase = true) ||
    display_name.orEmpty().contains(query, ignoreCase = true) ||
    note.orEmpty().contains(query, ignoreCase = true)

@Composable
private fun alias_filter_chip(
    label: String,
    active: Boolean,
    test_tag: String,
    on_click: () -> Unit,
    trailing_icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val colors = AsterMaterial.colors
    val content = if (active) colors.on_accent else colors.text_primary
    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(if (active) colors.accent_blue else field_surface_color(colors))
            .clickable(onClick = on_click)
            .padding(start = 14.dp, end = if (trailing_icon != null) 10.dp else 14.dp)
            .testTag(test_tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            color = content,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing_icon != null) {
            Icon(
                imageVector = trailing_icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

internal fun copy_address(context: Context, address: String) {
    val copied = write_to_clipboard(context, ClipData.newPlainText("alias", address))
    show_copy_result_toast(context, address, copied)
}

@Composable
internal fun alias_delivery_folder_name(
    alias: org.astermail.android.api.settings.AliasInfo,
    labels: List<org.astermail.android.api.labels.LabelItem>,
): String? {
    val archive_name = stringResource(R.string.folder_archive)
    val token = alias.delivery_folder_token
    if (token != null) {
        return labels.firstOrNull {
            it.label_token == token && !it.encrypted_name.isNullOrBlank()
        }?.encrypted_name
    }
    return if (alias.never_inbox) archive_name else null
}

@Composable
internal fun alias_rule_delivery_note(
    alias: org.astermail.android.api.settings.AliasInfo,
    rules: List<org.astermail.android.api.mail_rules.MailRule>,
    labels: List<org.astermail.android.api.labels.LabelItem>,
): AliasRuleDeliveryNote? {
    val delivery = org.astermail.android.mail_rules.alias_rule_delivery(rules, alias.address) ?: return null
    val missing_name = stringResource(R.string.alias_delivery_folder_missing)
    val folder_name = org.astermail.android.ui.settings.mail_rules.rule_folder_name(labels, delivery.folder_token)
        ?: missing_name
    return AliasRuleDeliveryNote(
        rule_name = delivery.rule_name,
        folder_name = folder_name,
        matches_alias_delivery = org.astermail.android.mail_rules.rule_target_matches_alias_delivery(
            rule_folder_token = delivery.folder_token,
            rule_folder_type = org.astermail.android.mail_rules.rule_folder_type_of(labels, delivery.folder_token),
            alias_delivery_folder_token = alias.delivery_folder_token,
            alias_never_inbox = alias.never_inbox,
        ),
    )
}

@Composable
internal fun alias_rule_label_note(
    alias: org.astermail.android.api.settings.AliasInfo,
    rules: List<org.astermail.android.api.mail_rules.MailRule>,
    tags: List<org.astermail.android.api.tags.TagItem>,
): AliasRuleLabelNote? {
    val applied = org.astermail.android.mail_rules.alias_rule_label(rules, alias.address) ?: return null
    val missing_name = stringResource(R.string.alias_delivery_label_missing)
    val label_names = applied.label_tokens.joinToString(", ") { token ->
        tags.firstOrNull { it.tag_token == token && it.encrypted_name.isNotBlank() }?.encrypted_name
            ?: missing_name
    }
    return AliasRuleLabelNote(
        rule_name = applied.rule_name,
        label_names = label_names,
        matches_alias_label = alias.delivery_label_token != null &&
            applied.label_tokens.contains(alias.delivery_label_token),
    )
}

@Composable
internal fun alias_last_received_text(received_at: String?): String {
    if (received_at.isNullOrBlank()) return stringResource(R.string.alias_never_received)
    val millis = org.astermail.android.settings.alias_received_millis(received_at)
    if (millis >= 0 && System.currentTimeMillis() - millis < 60_000L) {
        return stringResource(R.string.alias_last_received_just_now)
    }
    return stringResource(R.string.alias_last_received, relative_time_label(received_at))
}

@Composable
internal fun alias_removed_explanation() {
    Spacer(Modifier.height(2.dp))
    Text(
        text = stringResource(R.string.alias_removed_for_safety_description),
        color = AsterMaterial.colors.text_tertiary,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = Modifier.testTag("alias_removed_explanation"),
    )
}

internal enum class alias_status { active, disabled, removed }

internal fun alias_status_of(removed_for_safety: Boolean, is_enabled: Boolean): alias_status = when {
    removed_for_safety -> alias_status.removed
    is_enabled -> alias_status.active
    else -> alias_status.disabled
}

internal fun alias_status_glyph(status: alias_status): ImageVector = when (status) {
    alias_status.active -> Icons.Rounded.CheckCircle
    alias_status.disabled -> Icons.Rounded.RemoveCircle
    alias_status.removed -> Icons.Rounded.Warning
}

@Composable
internal fun alias_status_icon(status: alias_status, test_tag: String) {
    val colors = AsterMaterial.colors
    Icon(
        imageVector = alias_status_glyph(status),
        contentDescription = null,
        tint = when (status) {
            alias_status.active -> colors.success
            alias_status.disabled -> colors.text_tertiary
            alias_status.removed -> colors.danger
        },
        modifier = Modifier
            .size(with(LocalDensity.current) { 15.sp.toDp() })
            .testTag(test_tag),
    )
}

internal enum class alias_menu_action { settings, copy, compose, pin, note, toggle, delete }

internal fun alias_delete_message(preferences: org.astermail.android.api.settings.AliasPreferences?): Int =
    if (preferences == null || preferences.alias_delete_action == "immediate") {
        R.string.alias_delete_confirm_message
    } else {
        R.string.alias_delete_confirm_trash
    }

internal fun alias_can_toggle(alias: org.astermail.android.api.settings.AliasInfo, in_grace: Boolean): Boolean =
    !in_grace && !alias.is_retained_primary && !alias.decryption_failed && !alias.removed_for_safety

internal fun alias_menu_actions(
    alias: org.astermail.android.api.settings.AliasInfo,
    in_grace: Boolean,
): Set<alias_menu_action> = buildSet {
    if (!alias.decryption_failed) add(alias_menu_action.copy)
    if (alias.removed_for_safety) return@buildSet
    if (!alias.decryption_failed) {
        add(alias_menu_action.settings)
        add(alias_menu_action.compose)
        add(alias_menu_action.pin)
        add(alias_menu_action.note)
    }
    if (alias_can_toggle(alias, in_grace)) add(alias_menu_action.toggle)
    if (!alias.is_retained_primary) add(alias_menu_action.delete)
}

@Composable
internal fun alias_list_row(
    alias: org.astermail.android.api.settings.AliasInfo,
    idx: Int,
    last_index: Int,
    context: Context,
    on_toggle: () -> Unit,
    on_delete: () -> Unit,
    on_toggle_pin: (() -> Unit)? = null,
    on_edit_note: (() -> Unit)? = null,
    on_restore: (suspend (String) -> SettingsViewModel.AliasRestoreResult)? = null,
    delivery_folder_name: String? = null,
    expanded: Boolean = false,
    on_toggle_expanded: (() -> Unit)? = null,
    on_open_detail: (() -> Unit)? = null,
    on_compose_from: (() -> Unit)? = null,
) {
    val colors = AsterMaterial.colors
    val haptics = LocalHapticFeedback.current
    val shape = list_item_shape(idx, last_index)
    val note_val = alias.encrypted_note
    var row_menu_open by remember(alias.id) { mutableStateOf(false) }
    val grace_ends = remember(alias.downgrade_grace_expires_at) {
        format_grace_end(alias.downgrade_grace_expires_at)
    }
    val can_toggle = alias_can_toggle(alias, in_grace = grace_ends != null)
    val menu_actions = alias_menu_actions(alias, in_grace = grace_ends != null)
    val receive_label = stringResource(R.string.alias_receive_mail)
    val reduce_motion = aster_reduce_motion()
    val panel_state = remember(alias.id) { MutableTransitionState(expanded) }
    panel_state.targetState = expanded
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .acrylic(colors, shape, island_surface_color(colors))
            .testTag("alias_row_${alias.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .combinedClickable(
                    hapticFeedbackEnabled = false,
                    onClick = {
                        if (alias.decryption_failed || alias.removed_for_safety) return@combinedClickable
                        when {
                            on_open_detail != null -> on_open_detail()
                            on_toggle_expanded != null -> on_toggle_expanded()
                            else -> on_edit_note?.invoke()
                        }
                    },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        copy_address(context, alias.address)
                    },
                )
                .padding(start = AsterSpacing.lg, end = AsterSpacing.xs, top = AsterSpacing.md, bottom = AsterSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (alias.decryption_failed) {
                Box(
                    modifier = Modifier.size(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TablerIcons.Lock,
                        contentDescription = null,
                        tint = colors.danger,
                        modifier = Modifier.size(22.dp),
                    )
                }
            } else {
                SenderAvatar(
                    email = alias.address,
                    name = alias.encrypted_display_name.orEmpty(),
                    size = 40.dp,
                    profile_picture_url = alias.profile_picture,
                    use_contact_photo = false,
                )
            }
            Spacer(Modifier.width(AsterSpacing.md))
            Column(modifier = Modifier.weight(1f)) {
                alias_address_text(
                    address = alias.address,
                    color = if (alias.decryption_failed) colors.text_muted else colors.text_primary,
                    font_size = 15.sp,
                    font_weight = FontWeight.SemiBold,
                    test_tag = "alias_address_${alias.id}",
                )
                if (alias.decryption_failed) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.alias_locked_title),
                        color = colors.danger,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    val status_text = when {
                        alias.removed_for_safety -> stringResource(R.string.alias_removed_for_safety)
                        alias.is_enabled -> stringResource(R.string.alias_filter_active)
                        else -> stringResource(R.string.alias_status_disabled_badge)
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (alias.is_pinned) {
                            Icon(
                                imageVector = pin_icon_filled,
                                contentDescription = stringResource(R.string.pinned),
                                tint = colors.accent_blue,
                                modifier = Modifier
                                    .size(12.dp)
                                    .testTag("alias_pin_indicator_${alias.id}"),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        alias_status_icon(
                            status = alias_status_of(alias.removed_for_safety, alias.is_enabled),
                            test_tag = "alias_status_icon_${alias.id}",
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (alias.removed_for_safety) {
                                status_text
                            } else {
                                status_text + ", " + alias_last_received_text(alias.last_received_at)
                            },
                            color = if (alias.removed_for_safety) colors.danger else colors.text_tertiary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("alias_last_received_${alias.id}"),
                        )
                    }
                    if (alias.is_retained_primary) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.alias_original_address_note),
                            color = colors.text_tertiary,
                            fontSize = 13.sp,
                            modifier = Modifier.testTag("alias_original_address_${alias.id}"),
                        )
                    }
                    val display_name_val = alias.encrypted_display_name
                    val detail_line = when {
                        !note_val.isNullOrBlank() -> note_val
                        !display_name_val.isNullOrBlank() -> display_name_val
                        delivery_folder_name != null -> stringResource(R.string.forwards_to_folder, delivery_folder_name)
                        else -> null
                    }
                    if (detail_line != null && !alias.removed_for_safety) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = detail_line,
                            color = colors.text_tertiary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (alias.removed_for_safety) alias_removed_explanation()
                    if (grace_ends != null && !alias.removed_for_safety) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.alias_grace_upgrade_hint),
                            color = colors.warning,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.width(AsterSpacing.sm))
            if (on_toggle_expanded != null && !alias.decryption_failed && !alias.removed_for_safety) {
                val chevron_turn by animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    animationSpec = alias_chevron_spec(expanded, reduce_motion),
                    label = "alias_chevron",
                )
                AsterIconButton(
                    icon = TablerIcons.ChevronDown,
                    content_description = stringResource(
                        if (expanded) R.string.collapse else R.string.expand,
                    ),
                    onClick = on_toggle_expanded,
                    tint = colors.text_tertiary,
                    modifier = Modifier
                        .graphicsLayer { rotationZ = chevron_turn }
                        .testTag("alias_expand_" + alias.id),
                )
            }
            if (!alias.decryption_failed && !alias.removed_for_safety) {
                Box(
                    modifier = Modifier
                        .size(width = 56.dp, height = 48.dp)
                        .toggleable(
                            value = alias.is_enabled,
                            enabled = can_toggle,
                            role = Role.Switch,
                            onValueChange = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                on_toggle()
                            },
                        )
                        .semantics { contentDescription = receive_label + ", " + alias.address }
                        .testTag("alias_toggle_${alias.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    AsterSwitch(
                        checked = alias.is_enabled,
                        enabled = can_toggle,
                        onCheckedChange = null,
                    )
                }
            }
            if (menu_actions.isNotEmpty()) Box {
                AsterIconButton(
                    icon = TablerIcons.DotsVertical,
                    content_description = stringResource(R.string.more_options),
                    onClick = { row_menu_open = true },
                    tint = colors.text_tertiary,
                    modifier = Modifier.testTag("alias_menu_${alias.id}"),
                )
                aster_menu(
                    expanded = row_menu_open,
                    on_dismiss = { row_menu_open = false },
                ) {
                    if (on_open_detail != null && alias_menu_action.settings in menu_actions) {
                        aster_menu_item(
                            label = stringResource(R.string.alias_open_settings),
                            icon = TablerIcons.Settings,
                            test_tag = "alias_settings_${alias.id}",
                            on_click = {
                                row_menu_open = false
                                on_open_detail()
                            },
                        )
                    }
                    if (alias_menu_action.copy in menu_actions) {
                        aster_menu_item(
                            label = stringResource(R.string.copy_address),
                            icon = TablerIcons.Copy,
                            test_tag = "alias_copy_${alias.id}",
                            on_click = {
                                row_menu_open = false
                                copy_address(context, alias.address)
                            },
                        )
                    }
                    if (on_compose_from != null && alias_menu_action.compose in menu_actions) {
                        aster_menu_item(
                            label = stringResource(R.string.new_message),
                            icon = TablerIcons.Pencil,
                            test_tag = "alias_compose_${alias.id}",
                            on_click = {
                                row_menu_open = false
                                on_compose_from()
                            },
                        )
                    }
                    if (on_toggle_pin != null && alias_menu_action.pin in menu_actions) {
                        aster_menu_item(
                            label = if (alias.is_pinned) {
                                stringResource(R.string.alias_unpin)
                            } else {
                                stringResource(R.string.alias_pin)
                            },
                            icon = if (alias.is_pinned) pin_icon_filled else pin_icon,
                            test_tag = "alias_pin_${alias.id}",
                            on_click = {
                                row_menu_open = false
                                on_toggle_pin()
                            },
                        )
                    }
                    if (on_edit_note != null && alias_menu_action.note in menu_actions) {
                        aster_menu_item(
                            label = stringResource(R.string.alias_note_title),
                            icon = TablerIcons.Notes,
                            test_tag = "alias_note_${alias.id}",
                            on_click = {
                                row_menu_open = false
                                on_edit_note()
                            },
                        )
                    }
                    if (alias_menu_action.toggle in menu_actions) {
                        aster_menu_item(
                            label = if (alias.is_enabled) {
                                stringResource(R.string.alias_menu_pause)
                            } else {
                                stringResource(R.string.alias_menu_resume)
                            },
                            icon = if (alias.is_enabled) TablerIcons.PlayerPause else TablerIcons.PlayerPlay,
                            test_tag = "alias_pause_${alias.id}",
                            on_click = {
                                row_menu_open = false
                                on_toggle()
                            },
                        )
                    }
                    if (alias_menu_action.delete in menu_actions) {
                        aster_menu_item(
                            label = stringResource(R.string.delete),
                            icon = TablerIcons.Trash,
                            destructive = true,
                            test_tag = "alias_delete_${alias.id}",
                            on_click = {
                                row_menu_open = false
                                on_delete()
                            },
                        )
                    }
                }
            }
        }
        if (alias.decryption_failed) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = AsterSpacing.lg, end = AsterSpacing.lg, bottom = AsterSpacing.md),
            ) {
                Text(
                    text = stringResource(R.string.alias_locked_body),
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                if (on_restore != null && alias.routing_address_hash.isNotBlank()) {
                    alias_restore_section(alias = alias, on_restore = on_restore)
                }
            }
        }
        if (on_toggle_expanded != null && !alias.decryption_failed && !alias.removed_for_safety) {
            val panel_interaction = remember { MutableInteractionSource() }
            val delivery_summary = if (delivery_folder_name != null) {
                stringResource(R.string.forwards_to_folder, delivery_folder_name)
            } else {
                stringResource(R.string.forwards_to_inbox)
            }
            AnimatedVisibility(
                visibleState = panel_state,
                enter = alias_panel_enter(reduce_motion),
                exit = alias_panel_exit(reduce_motion),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = AsterSpacing.lg, end = AsterSpacing.lg, bottom = AsterSpacing.md)
                        .clickable(
                            interactionSource = panel_interaction,
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    alias_compact_panel(
                        delivery_summary = delivery_summary,
                        on_compose_from = on_compose_from,
                        on_copy = { copy_address(context, alias.address) },
                        on_open_settings = on_open_detail,
                    )
                }
            }
        }
    }
}

@Composable
private fun alias_restore_section(
    alias: org.astermail.android.api.settings.AliasInfo,
    on_restore: suspend (String) -> SettingsViewModel.AliasRestoreResult,
) {
    val colors = AsterMaterial.colors
    val scope = rememberCoroutineScope()
    var open by remember(alias.id) { mutableStateOf(false) }
    var claimed_local_part by remember(alias.id) { mutableStateOf("") }
    var restoring by remember(alias.id) { mutableStateOf(false) }
    var restore_error by remember(alias.id) { mutableStateOf<String?>(null) }
    val mismatch_text = stringResource(R.string.alias_restore_mismatch)
    val failed_text = stringResource(R.string.alias_restore_failed)

    Spacer(Modifier.height(AsterSpacing.sm))
    if (!open) {
        AsterGhostButton(
            label = stringResource(R.string.alias_restore_action),
            onClick = { open = true },
            modifier = Modifier.testTag("alias_restore_open_${alias.id}"),
        )
        return
    }
    Text(
        text = stringResource(R.string.alias_restore_prompt),
        color = colors.text_tertiary,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    )
    Spacer(Modifier.height(AsterSpacing.sm))
    AsterTextField(
        value = claimed_local_part,
        onValueChange = {
            claimed_local_part = it.substringBefore("@").trim().lowercase()
            restore_error = null
        },
        label = stringResource(R.string.alias_restore_placeholder),
        placeholder = "name@${alias.domain}",
        singleLine = true,
        keyboard_options = alias_address_keyboard,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("alias_restore_input_${alias.id}"),
    )
    Spacer(Modifier.height(AsterSpacing.sm))
    AsterButton(
        label = stringResource(R.string.alias_restore_confirm),
        onClick = {
            if (restoring || claimed_local_part.isBlank()) return@AsterButton
            scope.launch {
                restoring = true
                restore_error = null
                when (val outcome = on_restore(claimed_local_part)) {
                    is SettingsViewModel.AliasRestoreResult.Restored -> open = false
                    is SettingsViewModel.AliasRestoreResult.AddressMismatch ->
                        restore_error = mismatch_text
                    is SettingsViewModel.AliasRestoreResult.Unverifiable ->
                        restore_error = failed_text
                    is SettingsViewModel.AliasRestoreResult.Failed ->
                        restore_error = outcome.message.ifBlank { failed_text }
                }
                restoring = false
            }
        },
        enabled = !restoring && claimed_local_part.isNotBlank(),
        is_loading = restoring,
        modifier = Modifier.testTag("alias_restore_confirm_${alias.id}"),
    )
    restore_error?.let { message ->
        Spacer(Modifier.height(AsterSpacing.xs))
        Text(
            text = message,
            color = colors.danger,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
internal fun custom_domain_address_row(
    addr: org.astermail.android.api.settings.CustomDomainAddressInfo,
    idx: Int,
    last_index: Int,
    context: Context,
    avatars_locked: Boolean,
    on_toggle: () -> Unit,
    on_delete: () -> Unit,
    on_change_avatar: (String?) -> Unit,
    on_change_display_name: (String) -> Unit,
    on_add_website: (String) -> Unit,
    on_remove_website: (String) -> Unit,
) {
    val colors = AsterMaterial.colors
    val haptics = LocalHapticFeedback.current
    val shape = list_item_shape(idx, last_index)
    val receive_label = stringResource(R.string.alias_receive_mail)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .acrylic(colors, shape, island_surface_color(colors))
            .padding(start = AsterSpacing.lg, end = AsterSpacing.xs, top = AsterSpacing.md, bottom = AsterSpacing.md),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .combinedClickable(
                    hapticFeedbackEnabled = false,
                    onClick = { copy_address(context, addr.address) },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        copy_address(context, addr.address)
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                alias_address_text(
                    address = addr.address,
                    color = if (addr.decryption_failed) colors.text_muted else colors.text_primary,
                    font_size = 15.sp,
                    font_weight = FontWeight.SemiBold,
                    test_tag = "cda_address_${addr.id}",
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    alias_status_icon(
                        status = alias_status_of(addr.removed_for_safety, addr.is_enabled),
                        test_tag = "cda_status_icon_${addr.id}",
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            addr.removed_for_safety -> stringResource(R.string.alias_removed_for_safety)
                            addr.is_enabled -> stringResource(R.string.alias_filter_active)
                            else -> stringResource(R.string.alias_status_disabled_badge)
                        },
                        color = if (addr.removed_for_safety) colors.danger else colors.text_tertiary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (addr.removed_for_safety) alias_removed_explanation()
            }
            if (!addr.removed_for_safety) {
                Spacer(Modifier.width(AsterSpacing.sm))
                Box(
                    modifier = Modifier
                        .size(width = 56.dp, height = 48.dp)
                        .toggleable(
                            value = addr.is_enabled,
                            role = Role.Switch,
                            onValueChange = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                on_toggle()
                            },
                        )
                        .semantics { contentDescription = receive_label + ", " + addr.address }
                        .testTag("cda_toggle_${addr.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    AsterSwitch(
                        checked = addr.is_enabled,
                        onCheckedChange = null,
                    )
                }
                AsterIconButton(
                    icon = TablerIcons.Trash,
                    content_description = stringResource(R.string.alias_remove_entry_a11y, addr.address),
                    onClick = on_delete,
                    tint = colors.danger,
                )
            }
        }
        if (!addr.decryption_failed && !addr.removed_for_safety) {
            if (addr.websites_loaded && !addr.display_name_failed) {
                Spacer(Modifier.height(AsterSpacing.sm))
                Box(modifier = Modifier.padding(end = AsterSpacing.md)) {
                    alias_inline_field(
                        label = stringResource(R.string.alias_panel_display_name),
                        placeholder = stringResource(R.string.alias_panel_display_name_placeholder),
                        value = addr.encrypted_display_name.orEmpty(),
                        test_tag = "cda_field_display_name_${addr.id}",
                        on_save = on_change_display_name,
                    )
                }
            }
            Spacer(Modifier.height(AsterSpacing.sm))
            Box(modifier = Modifier.padding(end = AsterSpacing.md)) {
                alias_avatar_field(
                    address = addr.address,
                    profile_picture = addr.profile_picture,
                    locked = avatars_locked,
                    on_change = on_change_avatar,
                )
            }
            if (addr.websites_loaded) {
                Spacer(Modifier.height(AsterSpacing.sm))
                alias_websites_field(
                    websites = addr.websites,
                    on_add = on_add_website,
                    on_remove = on_remove_website,
                )
            }
        }
    }
}

@Composable
internal fun recently_deleted_entry_row(count: Int, on_click: () -> Unit) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SquircleShape(10.dp))
            .clickable(onClick = on_click)
            .testTag("alias_recently_deleted_entry")
            .padding(vertical = AsterSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = TablerIcons.Trash,
            contentDescription = null,
            tint = colors.text_tertiary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(AsterSpacing.sm))
        Text(
            text = stringResource(R.string.recently_deleted_aliases_title),
            color = colors.text_tertiary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "($count)",
            color = colors.text_muted,
            fontSize = 13.sp,
        )
        Spacer(Modifier.weight(1f))
        Icon(
            imageVector = TablerIcons.ChevronRight,
            contentDescription = null,
            tint = colors.text_muted,
            modifier = Modifier.size(20.dp).mirror_in_rtl(),
        )
    }
}

@Composable
internal fun deleted_aliases_screen(
    deleted: List<DecryptedDeletedAlias>,
    restore_locked: Boolean,
    on_restore: (String) -> Unit,
    on_purge: (String) -> Unit,
    on_empty: () -> Unit,
    on_upgrade: () -> Unit,
    on_back: () -> Unit,
) {
    val colors = AsterMaterial.colors
    var pending_purge by remember { mutableStateOf<DecryptedDeletedAlias?>(null) }
    var confirm_empty by remember { mutableStateOf(false) }

    androidx.activity.compose.BackHandler(onBack = on_back)

    detail_scaffold(
        title = stringResource(R.string.recently_deleted_aliases_title),
        on_back = on_back,
        scrollable = false,
        trailing = {
            if (deleted.isNotEmpty() && !restore_locked) {
                AsterIconButton(
                    icon = TablerIcons.Trash,
                    content_description = stringResource(R.string.delete_all),
                    onClick = { confirm_empty = true },
                    tint = colors.danger,
                    modifier = Modifier.testTag("alias_deleted_empty_all"),
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = AsterSpacing.lg),
        ) {
            v_gap(AsterSpacing.sm)
            Text(
                text = stringResource(R.string.recently_deleted_aliases_description),
                color = colors.text_tertiary,
                fontSize = 12.sp,
            )
            v_gap(AsterSpacing.sm)
            if (deleted.isEmpty()) {
                AsterCard(modifier = Modifier.fillMaxWidth()) {
                    detail_row(title = stringResource(R.string.recently_deleted_aliases_empty))
                }
            } else {
                val deleted_list_state = androidx.compose.foundation.lazy.rememberLazyListState()
                LazyColumn(
                    state = deleted_list_state,
                    modifier = Modifier.fillMaxWidth().weight(1f).lazy_top_fade(deleted_list_state),
                    contentPadding = PaddingValues(bottom = AsterSpacing.lg),
                ) {
                    itemsIndexed(
                        items = deleted,
                        key = { _, alias -> "deleted_" + alias.id },
                    ) { _, alias ->
                        AsterCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    alias_address_text(
                                        address = alias.address,
                                        font_size = 14.sp,
                                        font_weight = FontWeight.Medium,
                                    )
                                    if (alias.address.startsWith("@") && !alias.display_name.isNullOrBlank()) {
                                        Text(
                                            text = alias.display_name,
                                            color = colors.text_secondary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        text = stringResource(
                                            R.string.alias_deleted_at,
                                            format_deleted_date(alias.deleted_at),
                                        ),
                                        color = colors.text_tertiary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (restore_locked) {
                                    org.astermail.android.design.components.AsterCompactButton(
                                        label = stringResource(R.string.upgrade),
                                        onClick = on_upgrade,
                                    )
                                } else {
                                    AsterGhostButton(
                                        label = stringResource(R.string.alias_restore),
                                        onClick = { on_restore(alias.id) },
                                    )
                                    AsterIconButton(
                                        icon = TablerIcons.Trash,
                                        content_description = stringResource(R.string.alias_delete_permanently),
                                        onClick = { pending_purge = alias },
                                        tint = colors.danger,
                                    )
                                }
                            }
                        }
                        v_gap(AsterSpacing.xs)
                    }
                }
            }
        }
    }

    pending_purge?.let { alias ->
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { pending_purge = null },
            title = stringResource(R.string.purge_alias_confirm_title),
            message = stringResource(R.string.purge_alias_confirm_message, alias.address),
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { pending_purge = null },
                )
                org.astermail.android.design.components.AsterDialogDestructiveButton(
                    label = stringResource(R.string.alias_delete_permanently),
                    onClick = { on_purge(alias.id); pending_purge = null },
                )
            },
        )
    }

    if (confirm_empty) {
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { confirm_empty = false },
            title = stringResource(R.string.purge_all_aliases_title),
            message = stringResource(R.string.purge_all_aliases_message),
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { confirm_empty = false },
                )
                org.astermail.android.design.components.AsterDialogDestructiveButton(
                    label = stringResource(R.string.delete_all),
                    onClick = { on_empty(); confirm_empty = false },
                )
            },
        )
    }
}

private fun format_deleted_date(iso: String): String {
    return try {
        val date_part = iso.substringBefore('T')
        val parsed = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(date_part)
        if (parsed != null) {
            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(parsed)
        } else {
            date_part
        }
    } catch (_: Throwable) {
        iso
    }
}

@Composable
internal fun domains_tab(
    vm: SettingsViewModel,
    state: org.astermail.android.settings.SettingsUiState,
    scope: kotlinx.coroutines.CoroutineScope,
    expanded_domain_id: String?,
    domain_dns: Map<String, List<DnsRecord>>,
    verifying_domain_id: String?,
    verify_results: Map<String, SettingsViewModel.DomainVerifyOutcome>,
    on_expanded_change: (String?) -> Unit,
    on_dns_loaded: (String, List<DnsRecord>) -> Unit,
    on_verifying_change: (String?) -> Unit,
    on_verify_result: (String, SettingsViewModel.DomainVerifyOutcome) -> Unit,
    on_show_add: () -> Unit,
    catch_all_locked: Boolean = false,
    on_open_bimi: (String) -> Unit = {},
) {
    val colors = AsterMaterial.colors

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = pluralStringResource(R.plurals.domains_count_plural, state.domains.size, state.domains.size),
            color = colors.text_tertiary,
            fontSize = 13.sp,
        )
        TextButton(onClick = on_show_add) {
            Text(stringResource(R.string.alias_action_add), color = colors.accent_blue, fontSize = 14.sp)
        }
    }
    v_gap(AsterSpacing.sm)

    val domains_settled = remember_load_settled(state.domains_loading)
    if (state.domains.isEmpty() && (state.domains_loading || !domains_settled)) {
        domain_cards_pulse_skeleton(rows = 2)
    } else if (state.domains.isEmpty()) {
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            detail_row(
                title = stringResource(R.string.no_custom_domains),
                subtitle = stringResource(R.string.no_custom_domains_subtitle),
            )
        }
    } else {
        LaunchedEffect(expanded_domain_id) {
            val id = expanded_domain_id ?: return@LaunchedEffect
            val target = state.domains.firstOrNull { it.id == id } ?: return@LaunchedEffect
            if (!target.is_shared) vm.get_domain_health_now(id)
        }
        state.domains.forEach { domain ->
            domain_card(
                domain = domain,
                is_expanded = expanded_domain_id == domain.id,
                dns_records = domain_dns[domain.id] ?: emptyList(),
                health = state.domain_health[domain.id],
                is_verifying = verifying_domain_id == domain.id,
                on_expand = {
                    if (expanded_domain_id == domain.id) {
                        on_expanded_change(null)
                    } else {
                        on_expanded_change(domain.id)
                        if (!domain_dns.containsKey(domain.id)) {
                            scope.launch {
                                val records = vm.get_dns_records_now(domain.id)
                                if (records != null) on_dns_loaded(domain.id, records)
                            }
                        }
                    }
                },
                on_toggle_catch_all = { vm.toggle_domain_catch_all(domain.id) },
                catch_all_locked = catch_all_locked,
                verify_message = verify_results[domain.id]?.message,
                verify_failed = verify_results[domain.id]?.verified == false,
                on_verify = {
                    on_verifying_change(domain.id)
                    scope.launch {
                        try {
                            val outcome = vm.trigger_domain_verification_now(domain.id)
                            on_verify_result(domain.id, outcome)
                            if (!outcome.rate_limited) {
                                val records = vm.get_dns_records_now(domain.id)
                                if (!records.isNullOrEmpty()) on_dns_loaded(domain.id, records)
                                if (!domain.is_shared) vm.get_domain_health_now(domain.id)
                            }
                        } finally {
                            on_verifying_change(null)
                        }
                    }
                },
                on_delete = { vm.delete_domain(domain.id) },
                on_open_bimi = { on_open_bimi(domain.id) },
                on_rotate_dkim = {
                    val outcome = vm.rotate_dkim_now(domain.id)
                    if (outcome != null) {
                        val records = vm.get_dns_records_now(domain.id)
                        if (!records.isNullOrEmpty()) on_dns_loaded(domain.id, records)
                    }
                    outcome
                },
                on_shorten_dkim = {
                    val outcome = vm.shorten_dkim_key_now(domain.id)
                    if (outcome is SettingsViewModel.DkimShortKeyOutcome.Replaced && outcome.record != null) {
                        val current = domain_dns[domain.id].orEmpty()
                        on_dns_loaded(domain.id, replace_dkim_record(current, outcome.record))
                    }
                    outcome
                },
            )
            v_gap(AsterSpacing.md)
        }
    }
}

@Composable
private fun directories_tab(
    vm: SettingsViewModel,
    state: org.astermail.android.settings.SettingsUiState,
    scope: kotlinx.coroutines.CoroutineScope,
    locked: Boolean = false,
    premium_domains_allowed: Boolean = true,
    on_upgrade: () -> Unit = {},
    required_plan_name: String? = null,
) {
    if (locked) {
        val gate_plan = org.astermail.android.billing.required_plan_name(
            required_plan_name,
            stringResource(R.string.plan_name_star),
        )
        UpgradeGate(
            title = stringResource(R.string.alias_directories),
            description = stringResource(R.string.alias_directories_description),
            plan_name = gate_plan,
            on_upgrade = on_upgrade,
            requires_label = stringResource(R.string.requires_plan, gate_plan),
            button_label = stringResource(R.string.upgrade),
        )
        return
    }
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val domain_options = remember(state.domains, state.alias_offered_domains, premium_domains_allowed) {
        alias_domain_options(state.domains.filter { !it.is_shared }, state.alias_offered_domains, include_premium = premium_domains_allowed)
    }
    var dir_key by remember { mutableStateOf("") }
    var chosen_dir_domain by remember { mutableStateOf<String?>(null) }
    val dir_domain = domain_options.firstOrNull { it.domain_name == chosen_dir_domain }?.domain_name
        ?: domain_options.first().domain_name
    var captcha_token by remember { mutableStateOf<String?>(null) }
    var captcha_reset by remember { mutableStateOf(0) }
    var domain_menu_open by remember { mutableStateOf(false) }
    var is_creating by remember { mutableStateOf(false) }
    var dir_availability by remember { mutableStateOf<Boolean?>(null) }
    var dir_checking by remember { mutableStateOf(false) }
    val key_valid = dir_key.matches(Regex("[a-z0-9-]{2,}"))

    LaunchedEffect(dir_key, dir_domain) {
        if (!key_valid) {
            dir_availability = null
            dir_checking = false
            return@LaunchedEffect
        }
        dir_checking = true
        dir_availability = null
        delay(500)
        dir_availability = vm.check_directory_availability(dir_key, dir_domain)
        dir_checking = false
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
        verticalAlignment = Alignment.Bottom,
    ) {
        AsterTextField(
            value = dir_key,
            onValueChange = { dir_key = it.trim().lowercase().filter { c -> c.isLetterOrDigit() || c == '-' } },
            label = stringResource(R.string.alias_directory_key_label),
            placeholder = stringResource(R.string.alias_directory_key_placeholder),
            keyboard_options = alias_address_keyboard,
            modifier = Modifier.weight(1f),
        )
        Box {
            Row(
                modifier = Modifier
                    .height(52.dp)
                    .clip(AsterShapes.control)
                    .background(field_surface_color(colors), AsterShapes.control)
                    .clickable { domain_menu_open = true }
                    .padding(horizontal = AsterSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "@$dir_domain",
                    color = colors.text_primary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 140.dp),
                )
                Icon(
                    imageVector = TablerIcons.ChevronDown,
                    contentDescription = null,
                    tint = colors.text_tertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            aster_menu(
                expanded = domain_menu_open,
                on_dismiss = { domain_menu_open = false },
                min_width = 180.dp,
            ) {
                domain_options.forEach { option ->
                    aster_menu_item(
                        label = "@${option.domain_name}",
                        selected = option.domain_name == dir_domain,
                        on_click = { chosen_dir_domain = option.domain_name; domain_menu_open = false },
                    )
                }
            }
        }
    }
    v_gap(AsterSpacing.sm)

    if (dir_key.isNotBlank()) {
        Text(
            text = directory_address(dir_key, dir_domain),
            color = colors.text_tertiary,
            fontSize = 12.sp,
        )
        v_gap(AsterSpacing.xs)
        Text(
            text = stringResource(R.string.alias_directory_separator_hint),
            color = colors.text_muted,
            fontSize = 12.sp,
        )
        when {
            dir_checking -> {
                v_gap(AsterSpacing.xs)
                Text(
                    text = stringResource(R.string.checking_availability),
                    color = colors.text_muted,
                    fontSize = 12.sp,
                )
            }
            dir_availability == true -> {
                v_gap(AsterSpacing.xs)
                Text(
                    text = stringResource(R.string.alias_directory_available),
                    color = colors.success,
                    fontSize = 12.sp,
                )
            }
            dir_availability == false -> {
                v_gap(AsterSpacing.xs)
                Text(
                    text = stringResource(R.string.alias_directory_not_available),
                    color = colors.danger,
                    fontSize = 12.sp,
                )
            }
        }
        v_gap(AsterSpacing.sm)
        TurnstileWidget(
            on_token = { token -> captcha_token = token },
            on_error = { captcha_token = null; captcha_reset++ },
            on_expired = { captcha_token = null; captcha_reset++ },
            reset_trigger = captcha_reset,
            modifier = Modifier.height(65.dp).fillMaxWidth(),
        )
        v_gap(AsterSpacing.sm)
    }

    AsterButton(
        label = if (is_creating) stringResource(R.string.alias_creating) else stringResource(R.string.create_directory),
        enabled = key_valid && captcha_token != null && !is_creating && dir_availability != false,
        onClick = {
            is_creating = true
            scope.launch {
                val ok = vm.create_directory_now(dir_key, dir_domain, captcha_token)
                is_creating = false
                if (ok) {
                    dir_key = ""
                    captcha_token = null
                    captcha_reset++
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    v_gap(AsterSpacing.lg)

    var confirm_delete_directory by remember { mutableStateOf<String?>(null) }

    confirm_delete_directory?.let { pending_directory_id ->
        val pending_directory = state.directories.firstOrNull { it.id == pending_directory_id }
        val pending_directory_address = pending_directory?.let { entry ->
            directory_address(entry.decrypted_label.ifBlank { "\u2026" }, entry.domain)
        } ?: ""
        org.astermail.android.design.components.AsterAlertDialog(
            on_dismiss = { confirm_delete_directory = null },
            title = stringResource(R.string.alias_delete_directory),
            message = stringResource(
                R.string.alias_delete_directory_confirm,
                pending_directory_address,
            ),
            confirm_label = stringResource(R.string.delete),
            cancel_label = stringResource(R.string.cancel),
            confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
            on_confirm = {
                confirm_delete_directory = null
                vm.delete_directory(pending_directory_id)
            },
        )
    }

    val directories_settled = remember_load_settled(state.directories_loading)
    if (state.directories.isEmpty() && (state.directories_loading || !directories_settled)) {
        skeleton_card_list(rows = 3)
    } else if (state.directories.isEmpty()) {
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            detail_row(
                title = stringResource(R.string.no_directories_yet),
                subtitle = stringResource(R.string.no_directories_subtitle),
            )
        }
    } else {
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            state.directories.forEachIndexed { idx, dir ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val label = dir.decrypted_label.ifBlank { "…" }
                    val dir_address = directory_address(label, dir.domain)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .combinedClickable(
                                hapticFeedbackEnabled = false,
                                onClick = {
                                    val copied = write_to_clipboard(context, ClipData.newPlainText("directory", dir_address))
                                    show_copy_result_toast(context, dir_address, copied)
                                },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val copied = write_to_clipboard(context, ClipData.newPlainText("directory", dir_address))
                                    show_copy_result_toast(context, dir_address, copied)
                                },
                            ),
                    ) {
                        alias_address_text(
                            address = dir_address,
                            font_size = 14.sp,
                            font_weight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.alias_separator_hint),
                            color = colors.text_tertiary,
                            fontSize = 12.sp,
                        )
                    }
                    val auto_create_label = stringResource(R.string.alias_directory_auto_create_a11y, dir_address)
                    Box(
                        modifier = Modifier
                            .size(width = 56.dp, height = 48.dp)
                            .toggleable(
                                value = dir.auto_create_enabled,
                                role = Role.Switch,
                                onValueChange = { vm.toggle_directory_auto_create(dir.id) },
                            )
                            .semantics { contentDescription = auto_create_label }
                            .testTag("directory_auto_create_${dir.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        AsterSwitch(
                            checked = dir.auto_create_enabled,
                            onCheckedChange = null,
                        )
                    }
                    AsterIconButton(
                        icon = TablerIcons.Trash,
                        content_description = stringResource(R.string.alias_delete_directory),
                        onClick = { confirm_delete_directory = dir.id },
                        tint = colors.danger,
                    )
                }
                if (idx < state.directories.lastIndex) settings_row_gap(modifier = Modifier)
            }
        }
    }
}

internal fun directory_address(label: String, domain: String): String = "anything.$label@$domain"

private const val ALIAS_DELETE_COOLDOWN_MILLIS = 30L * 24L * 60L * 60L * 1000L

internal fun alias_delete_eligible_at(created_at: String): Long? {
    val created = parse_iso_millis(created_at) ?: return null
    return created + ALIAS_DELETE_COOLDOWN_MILLIS
}

private const val GHOST_MAX_LIFETIME_MILLIS = 90L * 24L * 60L * 60L * 1000L
private const val GHOST_MAX_LIFETIME_SLACK_MILLIS = 60L * 1000L

internal fun ghost_expire_eligible_at(created_at: String): Long? = alias_delete_eligible_at(created_at)

internal fun ghost_at_max_lifetime(created_at: String?, expires_at: String?): Boolean {
    val created = created_at?.let { parse_iso_millis(it) } ?: return false
    val expires = expires_at?.let { parse_iso_millis(it) } ?: return false
    return expires >= created + GHOST_MAX_LIFETIME_MILLIS - GHOST_MAX_LIFETIME_SLACK_MILLIS
}

internal fun format_alias_date(millis: Long): String =
    millis.format_long_date()

private fun parse_iso_millis(iso: String): Long? = try {
    java.time.Instant.parse(iso).toEpochMilli()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Throwable) {
    try {
        java.time.LocalDateTime.parse(iso.take(19)).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

@Composable
private fun ghost_expiry_label(iso: String?, enabled: Boolean): String? {
    if (!enabled) return stringResource(R.string.expired)
    if (iso.isNullOrBlank()) return null
    val millis = parse_iso_millis(iso) ?: return iso.take(10)
    val remaining = millis - System.currentTimeMillis()
    if (remaining <= 0) return stringResource(R.string.expired)
    val minutes = remaining / 60_000L
    return when {
        minutes >= 1440 -> stringResource(R.string.ghost_expires_in_days, (minutes / 1440).toInt())
        minutes >= 60 -> stringResource(R.string.ghost_expires_in_hours, (minutes / 60).toInt())
        else -> stringResource(R.string.ghost_expires_in_minutes, minutes.coerceAtLeast(1L).toInt())
    }
}

@Composable
internal fun ghost_tab(
    vm: SettingsViewModel,
    state: org.astermail.android.settings.SettingsUiState,
    context: Context,
    scope: kotlinx.coroutines.CoroutineScope,
    scroll_state: androidx.compose.foundation.ScrollState,
    on_compose_from: (String) -> Unit = {},
    instant_expire_locked: Boolean = false,
    on_upgrade: () -> Unit = {},
) {
    val colors = AsterMaterial.colors
    val haptics = LocalHapticFeedback.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus_manager = androidx.compose.ui.platform.LocalFocusManager.current
    var show_create_dialog by remember { mutableStateOf(false) }
    var is_creating by remember { mutableStateOf(false) }
    var measured_list_height by remember { mutableStateOf(0) }
    var measured_ghost_count by remember { mutableStateOf(state.ghost_aliases.size) }
    var pending_extend by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pending_expire by remember { mutableStateOf<Pair<String, String>?>(null) }
    var ghost_too_new_date by remember { mutableStateOf<String?>(null) }
    var ghost_notice by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var list_top_px by remember { mutableStateOf(0) }
    var scroll_to_new_ghost by remember { mutableStateOf(false) }

    val report_action = { error: String?, title: Int, success_message: Int ->
        if (error != null) {
            ghost_notice = title to error
        } else {
            org.astermail.android.ui.common.app_toast.show(context.getString(success_message).toString())
        }
    }

    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AsterSpacing.lg)) {
            Text(
                text = stringResource(R.string.ghost_aliases_description),
                color = colors.text_secondary,
                fontSize = 14.sp,
            )
        }
    }
    v_gap(AsterSpacing.lg)

    AsterButton(
        label = if (is_creating) stringResource(R.string.ghost_alias_creating) else stringResource(R.string.generate_ghost_alias),
        onClick = { show_create_dialog = true },
        modifier = Modifier.fillMaxWidth(),
    )
    v_gap(AsterSpacing.lg)

    val ghosts_settled = remember_load_settled(state.is_loading)
    if (state.ghost_aliases.isEmpty() && (state.is_loading || !ghosts_settled)) {
        skeleton_card_list(rows = 3, leading_circle = true, trailing_width = 44.dp)
    } else if (state.ghost_aliases.isEmpty()) {
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            detail_row(
                title = stringResource(R.string.no_ghost_aliases),
                subtitle = state.error ?: stringResource(R.string.no_ghost_aliases_subtitle),
            )
        }
    } else {
        section_label(pluralStringResource(R.plurals.ghosts_count, state.ghost_aliases.size, state.ghost_aliases.size))
        AsterCard(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    list_top_px = coords.positionInParent().y.toInt()
                }
                .onSizeChanged { size ->
                    val grew = state.ghost_aliases.size > measured_ghost_count
                    val delta = size.height - measured_list_height
                    if (grew && scroll_to_new_ghost) {
                        scroll_to_new_ghost = false
                        scope.launch {
                            scroll_state.animateScrollTo((list_top_px - 48).coerceAtLeast(0))
                        }
                    } else if (grew && delta > 0 && measured_list_height > 0 && scroll_state.value > 0) {
                        scope.launch { scroll_state.scrollBy(delta.toFloat()) }
                    }
                    measured_ghost_count = state.ghost_aliases.size
                    measured_list_height = size.height
                },
        ) {
            state.ghost_aliases.forEachIndexed { idx, g ->
                val ghost_address = g.address.ifBlank { stringResource(R.string.ghost_unnamed, g.id.take(8)) }
                val expiry_label = ghost_expiry_label(g.expires_at, g.enabled)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            hapticFeedbackEnabled = false,
                            onClick = {
                                val copied = write_to_clipboard(context, ClipData.newPlainText("ghost", ghost_address))
                                show_copy_result_toast(context, ghost_address, copied)
                            },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val copied = write_to_clipboard(context, ClipData.newPlainText("ghost", ghost_address))
                                show_copy_result_toast(context, ghost_address, copied)
                            },
                        )
                        .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md)
                        .testTag("ghost_row_${g.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        alias_address_text(
                            address = ghost_address,
                            color = if (g.enabled) colors.text_primary else colors.text_muted,
                            font_size = 14.sp,
                            font_weight = FontWeight.Medium,
                            test_tag = "ghost_address_${g.id}",
                        )
                        if (expiry_label != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = expiry_label,
                                color = if (g.enabled) colors.text_tertiary else colors.text_muted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    if (g.enabled) {
                        AsterIconButton(
                            icon = TablerIcons.Pencil,
                            content_description = stringResource(R.string.new_message),
                            onClick = { on_compose_from(ghost_address) },
                            modifier = Modifier.testTag("ghost_compose_${g.id}"),
                        )
                        AsterIconButton(
                            icon = TablerIcons.Refresh,
                            content_description = stringResource(R.string.ghost_extend),
                            onClick = {
                                if (ghost_at_max_lifetime(g.created_at, g.expires_at)) {
                                    ghost_notice = R.string.ghost_extend to context.getString(R.string.ghost_alias_max_extension_toast)
                                } else {
                                    pending_extend = g.id to ghost_address
                                }
                            },
                        )
                        AsterIconButton(
                            icon = TablerIcons.Ban,
                            content_description = stringResource(R.string.ghost_expire_now),
                            onClick = {
                                val eligible_at = g.created_at?.let { ghost_expire_eligible_at(it) }
                                if (instant_expire_locked && g.decrypted_address.isNotBlank() && eligible_at != null && System.currentTimeMillis() < eligible_at) {
                                    ghost_too_new_date = format_alias_date(eligible_at)
                                } else {
                                    pending_expire = g.id to ghost_address
                                }
                            },
                            tint = colors.danger,
                        )
                    }
                }
                if (idx < state.ghost_aliases.lastIndex) settings_row_gap(modifier = Modifier)
            }
        }
    }

    pending_extend?.let { (id, address) ->
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { pending_extend = null },
            title = stringResource(R.string.ghost_extend),
            message = stringResource(R.string.ghost_extend_confirm_message, address),
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { pending_extend = null },
                )
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = stringResource(R.string.ghost_extend),
                    onClick = {
                        pending_extend = null
                        scope.launch {
                            report_action(vm.extend_ghost_alias_now(id), R.string.ghost_extend, R.string.ghost_extended)
                        }
                    },
                )
            },
        )
    }

    ghost_too_new_date?.let { date ->
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { ghost_too_new_date = null },
            title = stringResource(R.string.ghost_alias_too_new_title),
            message = stringResource(R.string.ghost_alias_too_new_message, date),
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.close),
                    onClick = { ghost_too_new_date = null },
                )
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = stringResource(R.string.upgrade),
                    onClick = { ghost_too_new_date = null; on_upgrade() },
                )
            },
        )
    }

    ghost_notice?.let { (title, message) ->
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { ghost_notice = null },
            title = stringResource(title),
            message = message,
            footer = {
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = stringResource(R.string.close),
                    onClick = { ghost_notice = null },
                )
            },
        )
    }

    pending_expire?.let { (id, address) ->
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { pending_expire = null },
            title = stringResource(R.string.ghost_expire_now),
            message = address_delete_message(vm, stringResource(R.string.ghost_expire_confirm_message, address), id),
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { pending_expire = null },
                )
                org.astermail.android.design.components.AsterDialogDestructiveButton(
                    label = stringResource(R.string.ghost_expire_now),
                    onClick = {
                        pending_expire = null
                        val eligible_at = state.ghost_aliases.firstOrNull { it.id == id }?.created_at?.let { ghost_expire_eligible_at(it) }
                        scope.launch {
                            when (val outcome = vm.expire_ghost_alias_now(id)) {
                                SettingsViewModel.GhostExpireOutcome.Expired ->
                                    report_action(null, R.string.ghost_expire_now, R.string.ghost_expired_toast)
                                is SettingsViewModel.GhostExpireOutcome.Cooldown ->
                                    if (eligible_at != null) {
                                        ghost_too_new_date = format_alias_date(eligible_at)
                                    } else {
                                        report_action(outcome.message, R.string.ghost_expire_now, R.string.ghost_expired_toast)
                                    }
                                is SettingsViewModel.GhostExpireOutcome.Failed ->
                                    report_action(outcome.message, R.string.ghost_expire_now, R.string.ghost_expired_toast)
                            }
                        }
                    },
                )
            },
        )
    }

    if (show_create_dialog) {
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { if (!is_creating) show_create_dialog = false },
            title = stringResource(R.string.generate_ghost_alias),
            message = stringResource(R.string.generate_ghost_alias_message),
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    enabled = !is_creating,
                    onClick = { show_create_dialog = false },
                )
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = if (is_creating) stringResource(R.string.ghost_alias_creating) else stringResource(R.string.create),
                    enabled = !is_creating,
                    is_loading = is_creating,
                    onClick = {
                        is_creating = true
                        focus_manager.clearFocus(force = true)
                        keyboard?.hide()
                        scope.launch {
                            val result = vm.create_ghost_alias_now()
                            is_creating = false
                            show_create_dialog = false
                            when (result) {
                                is SettingsViewModel.GhostAliasResult.Success -> {
                                    scroll_to_new_ghost = true
                                    org.astermail.android.ui.common.app_toast.show(org.astermail.android.ui.common.TopToastState(message = (context.getString(R.string.ghost_alias_created, result.address)).toString(), duration_ms = org.astermail.android.ui.common.toast_action_duration_ms))
                                    if (result.address.isNotBlank()) on_compose_from(result.address)
                                }
                                is SettingsViewModel.GhostAliasResult.Failure ->
                                    org.astermail.android.ui.common.app_toast.show(result.message.toString())
                            }
                        }
                    },
                )
            },
        )
    }
}

@Composable
private fun preferences_tab(
    vm: SettingsViewModel,
    state: org.astermail.android.settings.SettingsUiState,
    premium_domains_allowed: Boolean = true,
) {
    val colors = AsterMaterial.colors
    val prefs = state.alias_preferences

    var show_unsubscribe_dialog by remember { mutableStateOf(false) }
    var show_default_domain_dialog by remember { mutableStateOf(false) }

    if (prefs == null && state.alias_preferences_load_failed) {
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            detail_row(
                title = stringResource(R.string.failed_to_load),
                subtitle = stringResource(R.string.retry),
                on_click = { vm.load_alias_preferences() },
            )
        }
        return
    }
    if (prefs == null) {
        skeleton_section_label()
        skeleton_hero_card(lines = 3)
        v_gap(AsterSpacing.lg)
        skeleton_card_list(rows = 4, trailing_width = 48.dp)
        return
    }

    val available_domains = remember(state.domains, state.alias_offered_domains, premium_domains_allowed) {
        alias_domain_options(state.domains, state.alias_offered_domains, include_premium = premium_domains_allowed)
    }
    val default_domain = resolve_default_alias_domain(prefs.alias_default_domain, available_domains)

    section_label(stringResource(R.string.alias_domains_section))
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        detail_row(
            title = stringResource(R.string.alias_default_domain),
            subtitle = stringResource(R.string.alias_default_domain_subtitle),
            info_title = stringResource(R.string.alias_default_domain),
            info_description = stringResource(R.string.alias_default_domain_info_desc),
            on_click = { show_default_domain_dialog = true },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(default_domain, color = colors.text_secondary, fontSize = 14.sp)
                    Spacer(Modifier.width(AsterSpacing.xs))
                    Icon(imageVector = TablerIcons.ChevronRight, contentDescription = null, tint = colors.text_muted, modifier = Modifier.size(20.dp).mirror_in_rtl())
                }
            },
        )
    }

    v_gap(AsterSpacing.md)
    section_label(stringResource(R.string.alias_forwarding))
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(AsterSpacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.alias_sender_format), color = colors.text_primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(5.dp))
                info_dialog_button(stringResource(R.string.alias_sender_format_info_title), stringResource(R.string.alias_sender_format_info_desc))
            }
            Text(stringResource(R.string.alias_sender_format_subtitle), color = colors.text_tertiary, fontSize = 12.sp)
            v_gap(AsterSpacing.sm)
            pref_segment_toggle(
                options = listOf("via" to stringResource(R.string.alias_sender_format_via), "at" to stringResource(R.string.alias_sender_format_at)),
                selected = prefs?.alias_sender_format ?: "via",
                on_select = { vm.update_alias_preference(UpdateAliasPreferencesRequest(alias_sender_format = it)) },
            )
        }
        settings_row_gap()
        detail_row(
            title = stringResource(R.string.alias_unsubscribe_action),
            subtitle = when (prefs?.alias_unsubscribe_action) {
                "disable_alias" -> stringResource(R.string.alias_unsubscribe_subtitle)
                "block_contact" -> stringResource(R.string.alias_unsubscribe_block_desc)
                else -> stringResource(R.string.alias_unsubscribe_preserve_desc)
            },
            trailing = {
                Icon(imageVector = TablerIcons.ChevronRight, contentDescription = null, tint = colors.text_muted, modifier = Modifier.size(20.dp).mirror_in_rtl())
            },
            on_click = { show_unsubscribe_dialog = true },
            info_title = stringResource(R.string.alias_unsubscribe_action),
            info_description = stringResource(R.string.alias_unsubscribe_preserve_desc),
        )
    }

    v_gap(AsterSpacing.md)
    section_label(stringResource(R.string.alias_behavior))
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(AsterSpacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.alias_disabled_response), color = colors.text_primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(5.dp))
                info_dialog_button(stringResource(R.string.alias_disabled_response_info_title), stringResource(R.string.alias_disabled_response_info_desc))
            }
            Text(stringResource(R.string.alias_disabled_response_subtitle), color = colors.text_tertiary, fontSize = 12.sp)
            v_gap(AsterSpacing.sm)
            pref_segment_toggle(
                options = listOf("ignore" to stringResource(R.string.alias_disabled_response_ignore), "reject" to stringResource(R.string.alias_disabled_response_reject)),
                selected = prefs?.alias_disabled_response ?: "ignore",
                on_select = { vm.update_alias_preference(UpdateAliasPreferencesRequest(alias_disabled_response = it)) },
            )
        }
        settings_row_gap()
        Column(modifier = Modifier.padding(AsterSpacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.alias_delete_behavior), color = colors.text_primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(5.dp))
                info_dialog_button(stringResource(R.string.alias_delete_behavior_info_title), stringResource(R.string.alias_delete_behavior_info_desc))
            }
            Text(stringResource(R.string.alias_delete_behavior_subtitle), color = colors.text_tertiary, fontSize = 12.sp)
            v_gap(AsterSpacing.sm)
            pref_segment_toggle(
                options = listOf("trash" to stringResource(R.string.alias_delete_behavior_trash), "immediate" to stringResource(R.string.alias_delete_behavior_immediate)),
                selected = prefs?.alias_delete_action ?: "trash",
                on_select = { vm.update_alias_preference(UpdateAliasPreferencesRequest(alias_delete_action = it)) },
            )
        }
        settings_row_gap()
        settings_toggle_row(
            title = stringResource(R.string.alias_always_expand),
            subtitle = stringResource(R.string.alias_always_expand_subtitle),
            info_title = stringResource(R.string.alias_always_expand_info_title),
            info_description = stringResource(R.string.alias_always_expand_info_desc),
            checked = prefs.alias_always_expand == true,
            test_tag = "alias_pref_always_expand",
            on_change = { v -> vm.update_alias_preference(UpdateAliasPreferencesRequest(alias_always_expand = v)) },
        )
        settings_row_gap()
        settings_toggle_row(
            title = stringResource(R.string.alias_readable_reverse),
            subtitle = stringResource(R.string.alias_readable_reverse_subtitle),
            info_title = stringResource(R.string.alias_readable_reverse_info_title),
            info_description = stringResource(R.string.alias_readable_reverse_info_desc),
            checked = prefs.readable_reverse_aliases == true,
            test_tag = "alias_pref_readable_reverse",
            on_change = { v -> vm.update_alias_preference(UpdateAliasPreferencesRequest(readable_reverse_aliases = v)) },
        )
    }

    if (show_default_domain_dialog) {
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { show_default_domain_dialog = false },
            title = stringResource(R.string.alias_default_domain),
            body = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .vertical_scroll_with_indicator(),
                    verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
                ) {
                    available_domains.forEach { option ->
                        preference_option(
                            label = "@${option.domain_name}",
                            description = if (option.is_platform) {
                                stringResource(R.string.alias_default_domain_platform)
                            } else {
                                stringResource(R.string.alias_default_domain_custom)
                            },
                            selected = option.domain_name == default_domain,
                            onClick = {
                                vm.update_alias_preference(UpdateAliasPreferencesRequest(alias_default_domain = option.domain_name))
                                show_default_domain_dialog = false
                            },
                        )
                    }
                }
            },
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { show_default_domain_dialog = false },
                )
            },
        )
    }

    if (show_unsubscribe_dialog) {
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { show_unsubscribe_dialog = false },
            title = stringResource(R.string.alias_unsubscribe_action),
            body = {
                Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                    preference_option(
                        label = stringResource(R.string.alias_unsubscribe_preserve),
                        description = stringResource(R.string.alias_unsubscribe_preserve_desc),
                        selected = prefs?.alias_unsubscribe_action.let { it == null || it == "preserve" },
                        onClick = { vm.update_alias_preference(UpdateAliasPreferencesRequest(alias_unsubscribe_action = "preserve")); show_unsubscribe_dialog = false },
                    )
                    preference_option(
                        label = stringResource(R.string.alias_unsubscribe_disable),
                        description = stringResource(R.string.alias_unsubscribe_disable_desc),
                        selected = prefs?.alias_unsubscribe_action == "disable_alias",
                        onClick = { vm.update_alias_preference(UpdateAliasPreferencesRequest(alias_unsubscribe_action = "disable_alias")); show_unsubscribe_dialog = false },
                    )
                    preference_option(
                        label = stringResource(R.string.alias_unsubscribe_block),
                        description = stringResource(R.string.alias_unsubscribe_block_desc),
                        selected = prefs?.alias_unsubscribe_action == "block_contact",
                        onClick = { vm.update_alias_preference(UpdateAliasPreferencesRequest(alias_unsubscribe_action = "block_contact")); show_unsubscribe_dialog = false },
                    )
                }
            },
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { show_unsubscribe_dialog = false },
                )
            },
        )
    }

}


@Composable
private fun pref_segment_toggle(
    options: List<Pair<String, String>>,
    selected: String,
    on_select: (String) -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(field_surface_color(colors), AsterShapes.control)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (value, label) ->
            val active = selected == value
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(AsterShapes.item)
                    .background(if (active) colors.accent_blue else Color.Transparent)
                    .clickable { on_select(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (active) colors.on_accent else colors.text_muted,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun preference_chip(label: String) {
    val colors = AsterMaterial.colors
    Box(
        modifier = Modifier
            .clip(AsterShapes.pill)
            .background(field_surface_color(colors), AsterShapes.pill)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(label, color = colors.text_primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun preference_option(
    label: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val shape = AsterShapes.control
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) tonal_surface_color(colors, colors.accent_blue) else field_surface_color(colors))
            .clickable(onClick = onClick)
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = colors.text_primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                color = colors.text_tertiary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        Spacer(Modifier.width(AsterSpacing.md))
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(if (selected) colors.accent_blue else Color.Transparent)
                .border(
                    1.5.dp,
                    if (selected) colors.accent_blue else colors.text_tertiary,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = TablerIcons.Check,
                    contentDescription = null,
                    tint = colors.on_accent,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
internal fun domain_status_badge(text: String, tint: Color) {
    val colors = AsterMaterial.colors
    val background = org.astermail.android.ui.mail.chip_background(tint, colors.bg_card, colors.is_dark)
    Box(
        modifier = Modifier
            .background(background, SquircleShape(8.dp))
            .padding(horizontal = AsterSpacing.sm, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = org.astermail.android.ui.mail.chip_content(tint, background, colors.is_dark),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun domain_setup_progress(done: Int, total: Int) {
    val colors = AsterMaterial.colors
    val complete = total > 0 && done >= total
    val fraction = if (total <= 0) 0f else (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    val fill_tint = if (complete) colors.success else colors.accent_blue
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(6.dp)
                .background(colors.bg_tertiary, SquircleShape(999.dp)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(6.dp)
                    .background(fill_tint, SquircleShape(999.dp)),
            )
        }
        Spacer(Modifier.width(AsterSpacing.sm))
        Text(
            text = pluralStringResource(R.plurals.domain_records_verified, total, done, total),
            color = if (complete) colors.success else colors.text_tertiary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun domain_card(
    domain: CustomDomain,
    is_expanded: Boolean,
    dns_records: List<DnsRecord>,
    is_verifying: Boolean,
    verify_message: String?,
    verify_failed: Boolean,
    on_expand: () -> Unit,
    on_toggle_catch_all: () -> Unit,
    on_verify: () -> Unit,
    on_delete: () -> Unit,
    catch_all_locked: Boolean = false,
    on_open_bimi: () -> Unit = {},
    on_rotate_dkim: suspend () -> SettingsViewModel.DkimRotateOutcome? = { null },
    health: DomainHealth? = null,
    on_shorten_dkim: suspend () -> SettingsViewModel.DkimShortKeyOutcome = { SettingsViewModel.DkimShortKeyOutcome.Failed },
) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val card_scope = rememberCoroutineScope()
    var confirm_short_key by remember(domain.id) { mutableStateOf(false) }
    var is_shortening_key by remember(domain.id) { mutableStateOf(false) }
    val dkim_check_message = health?.let { find_dkim_check(it.checks) }?.let { domain_check_message_res(it) }
    val is_active = domain.status.equals("active", ignoreCase = true) ||
        (domain.status.isBlank() && domain.txt_verified && domain.mx_verified && domain.spf_verified && domain.dkim_verified)
    val status_label = when (domain.status.lowercase()) {
        "active" -> stringResource(R.string.domain_status_active)
        "verifying" -> stringResource(R.string.domain_status_verifying)
        "dns_pending" -> stringResource(R.string.domain_status_dns_pending)
        "suspended" -> stringResource(R.string.domain_status_suspended)
        "failed" -> stringResource(R.string.domain_status_failed)
        else -> stringResource(if (is_active) R.string.domain_status_active else R.string.domain_status_setup_required)
    }
    val is_blocked = domain.status.equals("suspended", ignoreCase = true) ||
        domain.status.equals("failed", ignoreCase = true)
    val grace_ends = remember(domain.downgrade_grace_expires_at) {
        format_grace_end(domain.downgrade_grace_expires_at)
    }
    var confirm_delete by remember(domain.id) { mutableStateOf(false) }
    var confirm_rotate_dkim by remember(domain.id) { mutableStateOf(false) }
    var is_rotating_dkim by remember(domain.id) { mutableStateOf(false) }
    var rotated_dkim_record by remember(domain.id) { mutableStateOf<DnsRecord?>(null) }
    val shared_label = domain.shared_from?.let { stringResource(R.string.domain_shared_by, it) }
        ?: stringResource(R.string.domain_shared_label)

    if (confirm_delete) {
        org.astermail.android.design.components.AsterAlertDialog(
            on_dismiss = { confirm_delete = false },
            title = stringResource(R.string.domain_delete_confirm_title),
            message = stringResource(R.string.domain_delete_confirm_message, domain.domain_name),
            confirm_label = stringResource(R.string.domain_delete_domain),
            cancel_label = stringResource(R.string.cancel),
            confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
            on_confirm = {
                confirm_delete = false
                on_delete()
            },
        )
    }

    if (confirm_rotate_dkim) {
        dkim_rotate_confirm_dialog(
            domain_name = domain.domain_name,
            is_aster_managed = domain.is_aster_managed,
            on_dismiss = { confirm_rotate_dkim = false },
            on_confirm = {
                confirm_rotate_dkim = false
                is_rotating_dkim = true
                card_scope.launch {
                    try {
                        val outcome = on_rotate_dkim()
                        if (outcome != null) rotated_dkim_record = outcome.manual_record
                    } finally {
                        is_rotating_dkim = false
                    }
                }
            },
        )
    }

    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(AsterSpacing.lg)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = TablerIcons.Building,
                    contentDescription = null,
                    tint = colors.text_tertiary,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(20.dp),
                )
                Spacer(Modifier.width(AsterSpacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = domain.domain_name,
                        color = colors.text_primary,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.combinedClickable(
                            hapticFeedbackEnabled = false,
                            onClick = on_expand,
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                copy_dns_value(context, "domain", domain.domain_name)
                            },
                        ),
                    )
                    v_gap(AsterSpacing.sm)
                    Row(horizontalArrangement = Arrangement.spacedBy(AsterSpacing.xs)) {
                        domain_status_badge(
                            text = status_label,
                            tint = if (is_active) colors.success else if (is_blocked) colors.danger else colors.warning,
                        )
                        if (domain.is_shared) {
                            domain_status_badge(text = shared_label, tint = colors.accent_blue)
                        }
                    }
                    if (grace_ends != null) {
                        v_gap(AsterSpacing.xs)
                        Text(
                            text = stringResource(R.string.domain_grace_ends, grace_ends),
                            color = colors.warning,
                            fontSize = 12.sp,
                        )
                        Text(
                            text = stringResource(R.string.domain_grace_upgrade_hint),
                            color = colors.warning,
                            fontSize = 11.sp,
                        )
                    }
                }
                AsterIconButton(
                    icon = if (is_expanded) TablerIcons.ChevronUp else TablerIcons.ChevronDown,
                    content_description = if (is_expanded) stringResource(R.string.domain_collapse) else stringResource(R.string.domain_expand),
                    onClick = on_expand,
                )
                if (!domain.is_shared) {
                    AsterIconButton(
                        icon = TablerIcons.Trash,
                        content_description = stringResource(R.string.domain_delete_domain),
                        onClick = { confirm_delete = true },
                        tint = colors.danger,
                    )
                }
            }

            if (is_expanded) {
                v_gap(AsterSpacing.md)
                settings_row_gap()
                v_gap(AsterSpacing.md)

                if (domain.is_shared) {
                    Text(
                        text = stringResource(R.string.domain_shared_hint),
                        color = colors.text_tertiary,
                        fontSize = 12.sp,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.catch_all),
                                color = colors.text_primary.copy(alpha = if (catch_all_locked) 0.4f else 1f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = stringResource(R.string.domain_catch_all_hint),
                                color = colors.text_tertiary,
                                fontSize = 12.sp,
                            )
                        }
                        Spacer(Modifier.width(AsterSpacing.sm))
                        AsterSwitch(
                            checked = domain.catch_all_enabled && !catch_all_locked,
                            onCheckedChange = { if (!catch_all_locked) on_toggle_catch_all() },
                            enabled = !catch_all_locked,
                        )
                    }
                }

                v_gap(AsterSpacing.md)

                val flag_states = listOf(
                    "TXT" to domain.txt_verified,
                    "MX" to domain.mx_verified,
                    "SPF" to domain.spf_verified,
                    "DKIM" to domain.dkim_verified,
                    "DMARC" to domain.dmarc_configured,
                )
                val total_records = if (dns_records.isNotEmpty()) dns_records.size else flag_states.size
                val done_records = if (dns_records.isNotEmpty()) {
                    dns_records.count { it.verified }
                } else {
                    flag_states.count { it.second }
                }

                Text(
                    text = stringResource(R.string.domain_dns_records),
                    color = colors.text_primary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                v_gap(2.dp)
                Text(
                    text = stringResource(R.string.domain_dns_instructions),
                    color = colors.text_tertiary,
                    fontSize = 12.sp,
                )
                v_gap(AsterSpacing.sm)
                domain_setup_progress(done = done_records, total = total_records)
                v_gap(AsterSpacing.sm)

                if (dns_records.isEmpty()) {
                    flag_states.forEach { (label, verified) -> dns_record_row(label, verified) }
                } else {
                    dns_records.forEachIndexed { index, record ->
                        if (index > 0) v_gap(AsterSpacing.sm)
                        dns_record_detail(
                            record = record,
                            on_copy = { label, value -> copy_dns_value(context, label, value) },
                        )
                        if (is_dkim_record(record)) {
                            dkim_record_notes(
                                record = record,
                                check_message_res = dkim_check_message,
                                show_short_key = should_offer_short_dkim_key(
                                    record = record,
                                    can_shorten = health?.dkim_can_shorten == true,
                                    can_manage = !domain.is_shared,
                                ),
                                confirm_open = confirm_short_key,
                                is_working = is_shortening_key,
                                on_open_confirm = { if (!is_shortening_key) confirm_short_key = true },
                                on_cancel = { if (!is_shortening_key) confirm_short_key = false },
                                on_replace = {
                                    if (!is_shortening_key) {
                                        is_shortening_key = true
                                        card_scope.launch {
                                            try {
                                                val outcome = on_shorten_dkim()
                                                if (outcome is SettingsViewModel.DkimShortKeyOutcome.Replaced) {
                                                    confirm_short_key = false
                                                }
                                            } finally {
                                                is_shortening_key = false
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }

                if (!verify_message.isNullOrBlank()) {
                    v_gap(AsterSpacing.md)
                    Text(
                        text = verify_message,
                        color = if (verify_failed) colors.warning else colors.success,
                        fontSize = 12.sp,
                    )
                }

                if (!domain.is_shared) {
                    v_gap(AsterSpacing.md)
                    AsterSecondaryButton(
                        label = if (is_verifying) stringResource(R.string.domain_verifying) else stringResource(R.string.verify_dns_records),
                        onClick = { if (!is_verifying) on_verify() },
                        enabled = !is_verifying,
                    )

                    v_gap(AsterSpacing.md)
                    settings_row_gap()
                    v_gap(AsterSpacing.md)
                    Text(
                        text = stringResource(R.string.domain_dkim_rotate_title),
                        color = colors.text_primary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.domain_dkim_rotate_hint),
                        color = colors.text_tertiary,
                        fontSize = 12.sp,
                    )
                    v_gap(AsterSpacing.sm)
                    AsterSecondaryButton(
                        label = stringResource(R.string.domain_dkim_rotate_action),
                        onClick = { if (!is_rotating_dkim) confirm_rotate_dkim = true },
                        enabled = !is_rotating_dkim,
                        is_loading = is_rotating_dkim,
                    )
                    rotated_dkim_record?.let { record ->
                        v_gap(AsterSpacing.md)
                        dkim_rotation_notice(
                            record = record,
                            on_copy = { label, value -> copy_dns_value(context, label, value) },
                            on_dismiss = { rotated_dkim_record = null },
                        )
                    }
                }

                if (domain.bimi_available) {
                    v_gap(AsterSpacing.md)
                    org.astermail.android.ui.settings.detail.bimi.bimi_row(
                        domain = domain,
                        is_active = is_active,
                        on_open = on_open_bimi,
                    )
                }
            }
        }
    }
}

@Composable
private fun dkim_record_notes(
    record: DnsRecord,
    check_message_res: Int?,
    show_short_key: Boolean,
    confirm_open: Boolean,
    is_working: Boolean,
    on_open_confirm: () -> Unit,
    on_cancel: () -> Unit,
    on_replace: () -> Unit,
) {
    val colors = AsterMaterial.colors
    if (check_message_res != null) {
        v_gap(4.dp)
        Text(
            text = stringResource(check_message_res),
            color = colors.warning,
            fontSize = 12.sp,
        )
    }
    dns_caveat_res(record.caveat_key)?.let { res ->
        v_gap(4.dp)
        Text(
            text = stringResource(res),
            color = colors.text_tertiary,
            fontSize = 12.sp,
        )
    }
    if (!show_short_key) return
    v_gap(AsterSpacing.sm)
    if (!confirm_open) {
        AsterSecondaryButton(
            label = stringResource(R.string.dkim_short_key_button),
            onClick = on_open_confirm,
            enabled = !is_working,
        )
        return
    }
    Text(
        text = stringResource(R.string.dkim_short_key_confirm),
        color = colors.text_secondary,
        fontSize = 12.sp,
    )
    v_gap(AsterSpacing.sm)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
    ) {
        AsterButton(
            label = if (is_working) {
                stringResource(R.string.dkim_short_key_working)
            } else {
                stringResource(R.string.dkim_short_key_confirm_button)
            },
            onClick = on_replace,
            enabled = !is_working,
            is_loading = is_working,
            modifier = Modifier.weight(1f),
        )
        AsterGhostButton(
            label = stringResource(R.string.cancel),
            onClick = on_cancel,
            enabled = !is_working,
            modifier = Modifier.weight(1f),
        )
    }
}

internal fun copy_dns_value(context: Context, label: String, value: String) {
    if (write_to_clipboard(context, ClipData.newPlainText(label, value))) {
        org.astermail.android.ui.common.app_toast.show(context.getString(R.string.copied_to_clipboard).toString())
    } else {
        show_copy_failed_toast(context)
    }
}

@Composable
private fun dns_record_detail(record: DnsRecord, on_copy: (String, String) -> Unit) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(field_surface_color(colors), AsterShapes.control)
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = record.type.uppercase(),
                color = colors.text_primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            domain_status_badge(
                text = if (record.verified) {
                    stringResource(R.string.domain_record_found)
                } else if (record.required) {
                    stringResource(R.string.domain_record_required)
                } else {
                    stringResource(R.string.domain_record_recommended)
                },
                tint = if (record.verified) colors.success else if (record.required) colors.warning else colors.text_tertiary,
            )
        }
        v_gap(4.dp)
        dns_record_field(
            label = stringResource(R.string.domain_record_host),
            value = record.name,
            on_copy = { on_copy(record.type, record.name) },
        )
        dns_record_field(
            label = stringResource(R.string.domain_record_value),
            value = if (record.priority != null) "${record.priority} ${record.value}" else record.value,
            on_copy = { on_copy(record.type, record.value) },
        )
    }
}

@Composable
internal fun dns_record_field(label: String, value: String, on_copy: () -> Unit) {
    val colors = AsterMaterial.colors
    var value_expanded by remember(value) { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            color = colors.text_tertiary,
            fontSize = 11.sp,
            modifier = Modifier.width(48.dp),
        )
        Text(
            text = value,
            color = colors.text_secondary,
            fontSize = 12.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            maxLines = if (value_expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .clickable { value_expanded = !value_expanded },
        )
        AsterIconButton(
            icon = TablerIcons.Copy,
            content_description = stringResource(R.string.copy_to_clipboard),
            onClick = on_copy,
        )
    }
}

@Composable
private fun dns_record_row(label: String, verified: Boolean) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (verified) TablerIcons.Check else TablerIcons.Clock,
            contentDescription = stringResource(
                if (verified) R.string.domain_record_found else R.string.domain_record_pending,
            ),
            tint = if (verified) colors.success else colors.text_muted,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(AsterSpacing.sm))
        Text(text = label, color = if (verified) colors.text_primary else colors.text_muted, fontSize = 13.sp)
    }
}

internal data class AliasDomainOption(
    val domain_name: String,
    val domain_id: String? = null,
    val is_premium: Boolean = false,
) {
    val is_platform: Boolean get() = domain_id == null
}

internal fun alias_domain_options(
    domains: List<CustomDomain>,
    offered_domains: List<String>?,
    include_premium: Boolean = true,
): List<AliasDomainOption> =
    org.astermail.android.settings.offered_alias_domains(offered_domains)
        .map { AliasDomainOption(it, is_premium = org.astermail.android.settings.is_premium_alias_domain(it)) }
        .filter { include_premium || !it.is_premium } +
        domains
            .filter { it.status == "active" && it.can_create_aliases }
            .map { AliasDomainOption(it.domain_name, it.id) }

private fun resolve_default_alias_domain(
    preferred: String?,
    options: List<AliasDomainOption>,
): String =
    options.firstOrNull { it.domain_name == preferred }?.domain_name
        ?: options.firstOrNull()?.domain_name
        ?: "astermail.org"

@Composable
private fun twin_address_card(
    address: String,
    is_reserved: Boolean,
    on_claim: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AsterShapes.island)
            .background(island_surface_color(colors), AsterShapes.island)
            .padding(AsterSpacing.md)
            .testTag("twin_address_card"),
    ) {
        Text(
            text = stringResource(R.string.twin_address_title),
            color = colors.text_primary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
        v_gap(AsterSpacing.xs)
        Text(
            text = stringResource(
                if (is_reserved) R.string.twin_address_reserved_description
                else R.string.twin_address_available_description,
                address,
            ),
            color = colors.text_secondary,
            fontSize = 13.sp,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = on_claim, modifier = Modifier.testTag("twin_address_create")) {
                Text(
                    stringResource(R.string.twin_address_create),
                    color = colors.accent_blue,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun create_alias_dialog(
    on_dismiss: () -> Unit,
    on_create: (String, AliasDomainOption, String, String?, String?, (String) -> Unit) -> Unit,
    vm: SettingsViewModel,
    initial_local_part: String = "",
    initial_domain: String? = null,
    premium_domains_allowed: Boolean = true,
    display_name_locked: Boolean = false,
    on_upgrade: () -> Unit = {},
) {
    var local_part by remember { mutableStateOf(initial_local_part) }
    var display_name by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var error_message by remember { mutableStateOf<String?>(null) }
    var selected_domain by remember { mutableStateOf<AliasDomainOption?>(null) }
    var captcha_token by remember { mutableStateOf<String?>(null) }
    var captcha_reset by remember { mutableStateOf(0) }
    var availability by remember { mutableStateOf<SettingsViewModel.AliasAvailability?>(null) }
    var checking by remember { mutableStateOf(false) }
    var domain_menu_open by remember { mutableStateOf(false) }
    val colors = AsterMaterial.colors
    val scope = rememberCoroutineScope()
    val settings_state by vm.state.collectAsStateWithLifecycle()
    val available_domains = remember(settings_state.domains, settings_state.alias_offered_domains) {
        alias_domain_options(settings_state.domains, settings_state.alias_offered_domains)
    }
    val selectable_domains = remember(available_domains, premium_domains_allowed) {
        available_domains.filter { premium_domains_allowed || !it.is_premium }
    }
    val preferred_domain = initial_domain ?: resolve_default_alias_domain(
        settings_state.alias_preferences?.alias_default_domain,
        selectable_domains,
    )
    val active_domain = selected_domain
        ?: selectable_domains.firstOrNull { it.domain_name == preferred_domain }
        ?: selectable_domains.firstOrNull()
        ?: AliasDomainOption(preferred_domain)

    val local_part_error = alias_local_part_error(
        local_part,
        alias_local_part_min_length(
            is_custom_domain = active_domain.domain_id != null,
            short_aliases_allowed = settings_state.short_aliases_allowed,
        ),
    )
    val local_part_valid = local_part_error == null

    LaunchedEffect(local_part, active_domain, local_part_valid) {
        if (!local_part_valid) {
            availability = null
            checking = false
            return@LaunchedEffect
        }
        if (active_domain.is_platform) {
            checking = true
            availability = null
            delay(500)
            availability = vm.check_alias_availability(local_part, active_domain.domain_name)
            checking = false
        } else {
            checking = false
            availability = vm.domain_address_availability(local_part, active_domain.domain_name)
        }
    }

    org.astermail.android.design.components.AsterDialog(
        on_dismiss = on_dismiss,
        is_busy = submitting,
        title = stringResource(R.string.create_alias_dialog_title),
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.md)) {
                AsterTextField(
                    value = local_part,
                    onValueChange = {
                        local_part = it.trim().lowercase()
                        error_message = null
                    },
                    label = stringResource(R.string.create_alias_username_label),
                    placeholder = stringResource(R.string.create_alias_placeholder),
                    keyboard_options = alias_address_keyboard,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    error_text = local_part_error
                        ?.takeIf { local_part.isNotEmpty() }
                        ?.let { stringResource(it.message_res) },
                    trailing_icon = when {
                        checking -> {
                            { org.astermail.android.design.components.aster_spinner(modifier = Modifier.size(16.dp), color = colors.text_muted, stroke_width = 2.dp) }
                        }
                        availability is SettingsViewModel.AliasAvailability.Available -> {
                            { Icon(TablerIcons.CircleCheck, contentDescription = null, tint = colors.success, modifier = Modifier.size(20.dp)) }
                        }
                        availability is SettingsViewModel.AliasAvailability.Taken -> {
                            { Icon(TablerIcons.X, contentDescription = null, tint = colors.danger, modifier = Modifier.size(20.dp)) }
                        }
                        availability is SettingsViewModel.AliasAvailability.CheckFailed -> {
                            { Icon(TablerIcons.AlertCircle, contentDescription = null, tint = colors.warning, modifier = Modifier.size(20.dp)) }
                        }
                        else -> null
                    },
                )
                val availability_hint: Pair<String, Color>? = when {
                    checking -> stringResource(R.string.checking_availability) to colors.text_muted
                    availability is SettingsViewModel.AliasAvailability.Available ->
                        stringResource(R.string.alias_available) to colors.success
                    availability is SettingsViewModel.AliasAvailability.Taken ->
                        stringResource(R.string.alias_not_available) to colors.danger
                    availability is SettingsViewModel.AliasAvailability.CheckFailed ->
                        stringResource(R.string.alias_check_failed) to colors.warning
                    else -> null
                }
                availability_hint?.let { (text, color) ->
                    Text(text = text, color = color, fontSize = 12.sp)
                }
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clip(AsterShapes.control)
                            .background(field_surface_color(colors), AsterShapes.control)
                            .clickable { domain_menu_open = true }
                            .padding(horizontal = AsterSpacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "@${active_domain.domain_name}",
                            color = colors.text_primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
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
                        expanded = domain_menu_open,
                        on_dismiss = { domain_menu_open = false },
                    ) {
                        available_domains.forEach { domain ->
                            val domain_locked = domain.is_premium && !premium_domains_allowed
                            aster_menu_item(
                                label = "@${domain.domain_name}",
                                icon = if (domain_locked) TablerIcons.Lock else null,
                                selected = domain.domain_name == active_domain.domain_name,
                                on_click = {
                                    domain_menu_open = false
                                    if (domain_locked) {
                                        on_upgrade()
                                    } else {
                                        selected_domain = domain
                                    }
                                },
                            )
                        }
                    }
                }
                if (local_part.isNotBlank()) {
                    Text(
                        text = "$local_part@${active_domain.domain_name}",
                        color = colors.text_secondary,
                        fontSize = 12.sp,
                    )
                }
                AsterTextField(
                    value = display_name,
                    onValueChange = { display_name = it },
                    label = stringResource(R.string.display_name_optional),
                    helper_text = if (display_name_locked) stringResource(R.string.alias_feature_locked) else null,
                    enabled = !display_name_locked,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (active_domain.is_platform) {
                    AsterTextField(
                        value = note,
                        onValueChange = { if (it.length <= 500) note = it },
                        label = stringResource(R.string.create_alias_note_label),
                        placeholder = stringResource(R.string.create_alias_note_placeholder),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(AsterShapes.control)
                        .background(field_surface_color(colors), AsterShapes.control)
                        .clickable {
                            local_part = generate_random_local_part()
                        }
                        .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
                ) {
                    Text(stringResource(R.string.create_alias_generate_random), color = colors.text_secondary, fontSize = 13.sp)
                }
                error_message?.let { message ->
                    Text(text = message, color = colors.danger, fontSize = 12.sp)
                }
                TurnstileWidget(
                    on_token = { token -> captcha_token = token },
                    on_error = { captcha_token = null; captcha_reset++ },
                    on_expired = { captcha_token = null; captcha_reset++ },
                    reset_trigger = captcha_reset,
                    modifier = Modifier.height(65.dp).fillMaxWidth(),
                )
            }
        },
        footer = {
            val can_create = local_part_valid &&
                captcha_token != null &&
                !checking &&
                availability !is SettingsViewModel.AliasAvailability.Taken
            org.astermail.android.design.components.AsterDialogOutlineButton(
                label = stringResource(R.string.cancel),
                onClick = { if (!submitting) on_dismiss() },
            )
            org.astermail.android.design.components.AsterDialogPrimaryButton(
                label = stringResource(R.string.create),
                enabled = can_create || submitting,
                is_loading = submitting,
                onClick = {
                    val t = captcha_token
                    if (can_create && t != null && !submitting) {
                        submitting = true
                        error_message = null
                        on_create(
                            local_part,
                            active_domain,
                            t,
                            display_name.trim().takeUnless { display_name_locked || it.isBlank() },
                            note.replace(Regex("[\\x00-\\x08\\x0B-\\x1F\\x7F]"), "").trim().ifBlank { null },
                        ) { failure ->
                            submitting = false
                            error_message = failure
                            captcha_token = null
                            captcha_reset++
                        }
                    }
                },
            )
        },
    )
}

@Composable
internal fun add_domain_dialog(
    on_dismiss: () -> Unit,
    on_add: (String, String, (String?) -> Unit) -> Unit,
) {
    var domain_name by remember { mutableStateOf("") }
    var captcha_token by remember { mutableStateOf<String?>(null) }
    var captcha_reset by remember { mutableStateOf(0) }
    var submitting by remember { mutableStateOf(false) }
    var error_message by remember { mutableStateOf<String?>(null) }
    val colors = AsterMaterial.colors
    val has_www_prefix = remember(domain_name) { domain_has_www_prefix(domain_name) }
    val name_valid = remember(domain_name) {
        is_valid_domain_name(domain_name) && !domain_has_www_prefix(domain_name)
    }

    org.astermail.android.design.components.AsterDialog(
        on_dismiss = { if (!submitting) on_dismiss() },
        title = stringResource(R.string.add_custom_domain_dialog_title),
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.md)) {
                AsterTextField(
                    value = domain_name,
                    onValueChange = {
                        domain_name = it.trim().lowercase()
                        error_message = null
                    },
                    label = stringResource(R.string.domain_name_label),
                    placeholder = stringResource(R.string.domain_placeholder),
                    keyboard_options = alias_address_keyboard.copy(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (domain_name.isNotBlank() && !name_valid) {
                    Text(
                        text = stringResource(
                            if (has_www_prefix) R.string.domain_add_www_prefix else R.string.domain_add_invalid,
                        ),
                        color = colors.warning,
                        fontSize = 12.sp,
                    )
                }
                error_message?.let { message ->
                    Text(text = message, color = colors.danger, fontSize = 12.sp)
                }
                TurnstileWidget(
                    on_token = { token -> captcha_token = token },
                    on_error = { captcha_token = null; captcha_reset++ },
                    on_expired = { captcha_token = null; captcha_reset++ },
                    reset_trigger = captcha_reset,
                    modifier = Modifier.height(65.dp).fillMaxWidth(),
                )
            }
        },
        footer = {
            org.astermail.android.design.components.AsterDialogOutlineButton(
                label = stringResource(R.string.cancel),
                onClick = { if (!submitting) on_dismiss() },
            )
            org.astermail.android.design.components.AsterDialogPrimaryButton(
                label = if (submitting) stringResource(R.string.domain_adding) else stringResource(R.string.alias_action_add),
                enabled = name_valid && captcha_token != null && !submitting,
                onClick = {
                    val token = captcha_token
                    if (name_valid && token != null && !submitting) {
                        submitting = true
                        error_message = null
                        on_add(domain_name, token) { failure ->
                            submitting = false
                            if (failure != null) {
                                error_message = failure
                                captcha_token = null
                                captcha_reset++
                            }
                        }
                    }
                },
            )
        },
    )
}

internal fun domain_has_www_prefix(value: String): Boolean {
    val labels = value.trim().lowercase().removeSuffix(".").split('.')
    return labels.size >= 3 && labels.first() == "www"
}

internal fun is_valid_domain_name(value: String): Boolean {
    val name = value.trim().lowercase().removeSuffix(".")
    if (name.length !in 4..253) return false
    val labels = name.split('.')
    if (labels.size < 2) return false
    val tld = labels.last()
    if (tld.length < 2 || !tld.all { it.isLetter() }) return false
    return labels.all { label ->
        label.isNotEmpty() &&
            label.length <= 63 &&
            !label.startsWith('-') &&
            !label.endsWith('-') &&
            label.all { it.isLetterOrDigit() || it == '-' }
    }
}

private fun format_grace_end(value: String?): String? {
    if (value.isNullOrBlank()) return null

    val millis = runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }
        .getOrNull()
        ?: runCatching { java.time.Instant.parse(value).toEpochMilli() }.getOrNull()
        ?: return null

    return java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
        .format(java.util.Date(millis))
}
