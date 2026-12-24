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

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.astermail.android.MainActivity
import org.astermail.android.R
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.family.parse_family_invite
import org.astermail.android.security.LockdownStore
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.common.show_copy_failed_toast
import org.astermail.android.ui.common.write_to_clipboard

internal enum class MailLinkAction { open_in_app, open, confirm, copy_only, refuse }

internal enum class MailLinkResult { opened, failed, closed }

internal class MailLinkRequest(
    val link: String,
    val on_result: ((MailLinkResult) -> Unit)?,
) {
    val key: Long = next_request_key.incrementAndGet()

    private companion object {
        val next_request_key = AtomicLong(0L)
    }
}

private val web_link_schemes = setOf("http", "https")
private val safe_mail_link_schemes = web_link_schemes + setOf("mailto", "tel")

private fun mail_link_scheme(link: String): String =
    link.trim().substringBefore(':', "").lowercase(Locale.ROOT)

internal fun mail_link_action_for(link: String, lockdown: Boolean, warn: Boolean): MailLinkAction {
    val scheme = mail_link_scheme(link)
    return when {
        parse_family_invite(link.trim()) != null -> MailLinkAction.open_in_app
        scheme !in safe_mail_link_schemes -> MailLinkAction.refuse
        lockdown && scheme in web_link_schemes -> MailLinkAction.copy_only
        warn -> MailLinkAction.confirm
        else -> MailLinkAction.open
    }
}

internal object mail_link_requests {
    private val _current = MutableStateFlow<MailLinkRequest?>(null)
    val current: StateFlow<MailLinkRequest?> = _current.asStateFlow()

    fun open(link: String, on_result: ((MailLinkResult) -> Unit)? = null) {
        val replaced = _current.value
        _current.value = MailLinkRequest(link.trim(), on_result)
        replaced?.on_result?.invoke(MailLinkResult.closed)
    }

    fun finish(request: MailLinkRequest, result: MailLinkResult) {
        if (!_current.compareAndSet(request, null)) return
        request.on_result?.invoke(result)
    }

    fun close_all() {
        _current.value?.let { finish(it, MailLinkResult.closed) }
    }
}

internal fun open_mail_link(link: String, on_result: ((MailLinkResult) -> Unit)? = null) {
    mail_link_requests.open(link, on_result)
}

internal fun keep_web_link_closed(context: Context, link: String): Boolean {
    if (mail_link_scheme(link) !in web_link_schemes || !LockdownStore.is_enabled(context)) return false
    open_mail_link(link)
    return true
}

internal fun launch_mail_link(context: Context, link: String): Boolean {
    val action = mail_link_action_for(link, LockdownStore.is_enabled(context), warn = false)
    if (action == MailLinkAction.open_in_app) {
        val in_app = Intent(Intent.ACTION_VIEW, Uri.parse(link), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return runCatching { context.startActivity(in_app) }.isSuccess
    }
    if (action != MailLinkAction.open) return false
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (mail_link_scheme(link) in web_link_schemes) intent.addCategory(Intent.CATEGORY_BROWSABLE)
    return runCatching { context.startActivity(intent) }.isSuccess
}

private fun copy_mail_link(context: Context, link: String): Boolean {
    var copied = false
    copy_external_link(
        link = link,
        write_clip = { label, text -> write_to_clipboard(context, ClipData.newPlainText(label, text)) },
        on_copied = {
            copied = true
            app_toast.show(context.getString(R.string.link_copied))
        },
        on_failed = { show_copy_failed_toast(context) },
    )
    return copied
}

private fun finish_mail_link(context: Context, request: MailLinkRequest, opened: Boolean) {
    if (!opened && request.on_result == null) {
        app_toast.show(context.getString(R.string.could_not_open_link))
    }
    mail_link_requests.finish(request, if (opened) MailLinkResult.opened else MailLinkResult.failed)
}

@Composable
internal fun mail_link_host(warn: Boolean) {
    val context = LocalContext.current
    var lockdown by remember(context) { mutableStateOf(LockdownStore.is_enabled(context)) }
    DisposableEffect(context) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            lockdown = LockdownStore.is_enabled(context)
        }
        LockdownStore.register_listener(context, listener)
        lockdown = LockdownStore.is_enabled(context)
        onDispose {
            LockdownStore.unregister_listener(context, listener)
            mail_link_requests.close_all()
        }
    }
    val request = mail_link_requests.current.collectAsState().value ?: return
    key(request.key) {
        when (mail_link_action_for(request.link, lockdown, warn)) {
            MailLinkAction.refuse -> LaunchedEffect(Unit) {
                finish_mail_link(context, request, opened = false)
            }
            MailLinkAction.open_in_app -> LaunchedEffect(Unit) {
                finish_mail_link(context, request, launch_mail_link(context, request.link))
            }
            MailLinkAction.open -> LaunchedEffect(Unit) {
                if (!LockdownStore.is_enabled(context)) {
                    finish_mail_link(context, request, launch_mail_link(context, request.link))
                }
            }
            MailLinkAction.confirm -> AsterAlertDialog(
                on_dismiss = { mail_link_requests.finish(request, MailLinkResult.closed) },
                title = stringResource(R.string.open_external_link),
                message = stringResource(R.string.leaving_aster_warning),
                confirm_label = stringResource(R.string.open),
                cancel_label = stringResource(R.string.cancel),
                on_confirm = { finish_mail_link(context, request, launch_mail_link(context, request.link)) },
                extra_content = {
                    external_link_destination_card(
                        link = request.link,
                        on_copy = { copy_mail_link(context, request.link) },
                    )
                },
            )
            MailLinkAction.copy_only -> AsterAlertDialog(
                on_dismiss = { mail_link_requests.finish(request, MailLinkResult.closed) },
                title = stringResource(R.string.mail_link_lockdown_title),
                message = stringResource(R.string.mail_link_lockdown_body),
                confirm_label = stringResource(R.string.copy_link),
                cancel_label = stringResource(R.string.cancel),
                on_confirm = {
                    copy_mail_link(context, request.link)
                    mail_link_requests.finish(request, MailLinkResult.closed)
                },
                extra_content = {
                    external_link_destination_card(
                        link = request.link,
                        on_copy = { copy_mail_link(context, request.link) },
                        selectable = true,
                    )
                },
            )
        }
    }
}
