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

package org.astermail.android.ui.family

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.api.family.FamilyInvitation
import kotlinx.coroutines.delay
import org.astermail.android.family.FamilyAnswersViewModel
import org.astermail.android.family.FamilyInvitesViewModel

private const val session_settle_checks = 20
private const val session_settle_ms = 250L

internal class family_invite_notice(
    private val invitation: FamilyInvitation?,
    private val is_busy: Boolean,
    private val on_accept: (String) -> Unit,
    private val on_decline: (String) -> Unit,
    private val has_changes: Boolean,
    private val on_review_changes: () -> Unit,
    private val on_dismiss_changes: () -> Unit,
) {
    val is_visible: Boolean = invitation != null || has_changes

    @Composable
    fun banner() {
        if (!is_visible) return
        Column {
            invitation?.let { shown ->
                family_invite_banner(
                    invitation = shown,
                    is_busy = is_busy,
                    on_accept = { shown.id?.let(on_accept) },
                    on_decline = { shown.id?.let(on_decline) },
                )
            }
            if (has_changes) {
                family_changes_banner(on_review = on_review_changes, on_dismiss = on_dismiss_changes)
            }
        }
    }
}

@Composable
internal fun family_invite_notice_host(is_inbox: Boolean, on_review_changes: () -> Unit): family_invite_notice {
    val vm: FamilyInvitesViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val account_id by vm.active_account_id.collectAsStateWithLifecycle()
    val invitation = state.ready_for(account_id).takeIf { is_inbox }
    val answers_vm: FamilyAnswersViewModel = hiltViewModel()
    val answers by answers_vm.state.collectAsStateWithLifecycle()
    val answers_account_id by answers_vm.active_account_id.collectAsStateWithLifecycle()
    val lifecycle_owner = LocalLifecycleOwner.current
    LaunchedEffect(is_inbox, answers_account_id) {
        if (!is_inbox) return@LaunchedEffect
        answers_vm.controller.set_account(answers_account_id)
        lifecycle_owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            repeat(session_settle_checks) {
                answers_vm.controller.refresh_if_stale()
                delay(session_settle_ms)
            }
        }
    }
    return family_invite_notice(
        has_changes = is_inbox && answers_account_id != null &&
            answers.account_id == answers_account_id && answers.has_notice,
        on_review_changes = on_review_changes,
        on_dismiss_changes = answers_vm.controller::dismiss_notice,
        invitation = invitation,
        is_busy = invitation != null && state.busy_id == invitation.id,
        on_accept = vm.controller::accept,
        on_decline = vm.controller::decline,
    )
}

internal fun LazyListScope.family_invite_item(
    notice: family_invite_notice,
    is_selecting: Boolean,
    fade_in_spec: FiniteAnimationSpec<Float>?,
) {
    if (!notice.is_visible || is_selecting) return
    item(key = "_family_invite", contentType = "family_invite") {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fade_in_spec != null) Modifier.animateItem(fadeInSpec = fade_in_spec) else Modifier),
        ) {
            notice.banner()
        }
    }
}

@Composable
internal fun family_invite_above(notice: family_invite_notice, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        notice.banner()
        Box(Modifier.weight(1f)) { content() }
    }
}
