//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.ui.mail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.ArrowLeft
import compose.icons.tablericons.DotsVertical
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterIconButton
import org.astermail.android.mail.InboxItem
import org.astermail.android.mail.MailViewModel
import org.astermail.android.mail.ScheduledMessageContent
import org.astermail.android.mail.looks_like_html_body
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.compose.plain_lines_html
import org.astermail.android.ui.compose.quoted_html_preview

internal sealed interface ScheduledBodyState {
    data object Loading : ScheduledBodyState
    data object Failed : ScheduledBodyState
    data object Unreadable : ScheduledBodyState
    data class Ready(val content: ScheduledMessageContent) : ScheduledBodyState
}

internal fun scheduled_body_state(result: Result<ScheduledMessageContent?>): ScheduledBodyState = result.fold(
    onSuccess = { content -> content?.let { ScheduledBodyState.Ready(it) } ?: ScheduledBodyState.Unreadable },
    onFailure = { ScheduledBodyState.Failed },
)

internal fun scheduled_body_html(body: String): String =
    if (looks_like_html_body(body)) body else plain_lines_html(body)

@Composable
fun ScheduledMessageScreen(
    message_id: String,
    mail_vm: MailViewModel,
    on_back: () -> Unit,
) {
    val inbox_state by mail_vm.inbox_state.collectAsStateWithLifecycle()
    val listed = inbox_state.items.find { it.id == message_id }
    var item by remember(message_id) { mutableStateOf(listed) }
    if (listed != null && listed != item) item = listed
    var left by remember { mutableStateOf(false) }
    val leave = {
        if (!left) {
            left = true
            on_back()
        }
    }
    val shown = item
    if (shown == null) {
        LaunchedEffect(Unit) { leave() }
        return
    }
    var body_state by remember(message_id) { mutableStateOf<ScheduledBodyState>(ScheduledBodyState.Loading) }
    var attempt by remember(message_id) { mutableIntStateOf(0) }
    LaunchedEffect(message_id, attempt) {
        body_state = ScheduledBodyState.Loading
        body_state = scheduled_body_state(mail_vm.fetch_scheduled_content(message_id))
    }
    var show_menu by rememberSaveable(message_id) { mutableStateOf(false) }
    scheduled_message_page(
        item = shown,
        body_state = body_state,
        on_back = leave,
        on_menu = { show_menu = true },
        on_retry = { attempt += 1 },
    )
    if (show_menu) {
        inbox_scheduled_sheet(
            item = shown,
            mail_vm = mail_vm,
            on_close = { show_menu = false },
            show_message_details = false,
            on_leave = leave,
        )
    }
}

@Composable
internal fun scheduled_message_page(
    item: InboxItem,
    body_state: ScheduledBodyState,
    on_back: () -> Unit,
    on_menu: () -> Unit,
    on_retry: () -> Unit,
    body_view: @Composable (String) -> Unit = { html ->
        quoted_html_preview(
            html = html,
            full_height_limit_dp = body_height_limit_dp(LocalDensity.current.density),
        )
    },
) {
    val colors = AsterMaterial.colors
    val content = (body_state as? ScheduledBodyState.Ready)?.content
    Column(
        modifier = Modifier
            .fillMaxSize()
            .page_surface(colors)
            .statusBarsPadding(),
    ) {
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
                onClick = on_back,
                modifier = Modifier.testTag("scheduled_back"),
            )
            Spacer(Modifier.weight(1f))
            AsterIconButton(
                icon = TablerIcons.DotsVertical,
                content_description = stringResource(R.string.more_options),
                onClick = on_menu,
                modifier = Modifier.testTag("scheduled_menu"),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = AsterSpacing.lg)
                .padding(bottom = AsterSpacing.xxl),
        ) {
            Text(
                text = item.subject.ifBlank { stringResource(R.string.scheduled_no_subject) },
                color = colors.text_primary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(AsterSpacing.md))
            scheduled_detail_row(stringResource(R.string.from), item.sender_email)
            scheduled_detail_row(stringResource(R.string.to), (content?.to ?: item.to_addresses).joinToString(", "))
            scheduled_detail_row(stringResource(R.string.cc), content?.cc.orEmpty().joinToString(", "))
            scheduled_detail_row(stringResource(R.string.bcc), content?.bcc.orEmpty().joinToString(", "))
            Spacer(Modifier.height(AsterSpacing.xs))
            Text(
                text = stringResource(R.string.scheduled_send_time, format_scheduled_time(item.timestamp)),
                color = colors.accent_blue,
                fontSize = 14.sp,
            )
            if (item.raw_item.send_status == "failed") {
                Spacer(Modifier.height(AsterSpacing.sm))
                Text(
                    text = stringResource(org.astermail.android.scheduled_failure_string_res(item.raw_item.send_error)),
                    color = colors.danger,
                    fontSize = 14.sp,
                )
            }
            Spacer(Modifier.height(AsterSpacing.lg))
            when (body_state) {
                ScheduledBodyState.Loading -> email_body_skeleton()
                ScheduledBodyState.Unreadable -> Text(
                    text = stringResource(R.string.decrypt_failed_body),
                    color = colors.text_secondary,
                    fontSize = 15.sp,
                )
                ScheduledBodyState.Failed -> Column {
                    Text(
                        text = stringResource(R.string.error_generic),
                        color = colors.text_secondary,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.height(AsterSpacing.md))
                    AsterButton(label = stringResource(R.string.retry), onClick = on_retry)
                }
                is ScheduledBodyState.Ready -> if (body_state.content.body.isNotBlank()) {
                    body_view(remember(body_state.content.body) { scheduled_body_html(body_state.content.body) })
                }
            }
        }
    }
}

@Composable
private fun scheduled_detail_row(label: String, value: String) {
    if (value.isBlank()) return
    val colors = AsterMaterial.colors
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(text = label, color = colors.text_tertiary, fontSize = 14.sp, modifier = Modifier.widthIn(min = 48.dp))
        Spacer(Modifier.height(1.dp).padding(end = AsterSpacing.sm))
        Text(text = value, color = colors.text_secondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}
