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

package org.astermail.android.ui.safety

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.ChevronRight
import compose.icons.tablericons.Copy
import compose.icons.tablericons.InfoCircle
import compose.icons.tablericons.Lock
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterRadius
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.acrylic
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogOutlineButton
import org.astermail.android.design.components.AsterDialogPrimaryButton
import org.astermail.android.design.components.aster_menu
import org.astermail.android.mail.HostedRecipientDirectory
import org.astermail.android.mail.MailRepository
import org.astermail.android.mail.is_aster_domain_recipient
import org.astermail.android.mail.is_internal_recipient
import org.astermail.android.mail.ratchet.trim_lookup_address
import org.astermail.android.mail.safety.SafetyNumberAction
import org.astermail.android.mail.safety.SafetyNumberComparison
import org.astermail.android.mail.safety.SafetyNumberRepository
import org.astermail.android.mail.safety.SafetyNumberState
import org.astermail.android.mail.safety.SafetyNumberView
import org.astermail.android.mail.safety.safety_number_actions
import org.astermail.android.ui.common.show_copy_failed_toast
import org.astermail.android.ui.contacts.ContactAvatar

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SafetyNumberDeps {
    fun safety_number_repository(): SafetyNumberRepository
    fun mail_repository(): MailRepository
}

@Composable
fun remember_safety_number_repository(): SafetyNumberRepository {
    val context = LocalContext.current
    return remember(context) {
        EntryPointAccessors.fromApplication(context.applicationContext, SafetyNumberDeps::class.java)
            .safety_number_repository()
    }
}

fun safety_number_target(emails: List<String>): String? = safety_number_targets(emails).firstOrNull()

fun safety_number_targets(emails: List<String>): List<String> {
    val addresses = emails.map { trim_lookup_address(it) }.filter { it.isNotEmpty() }
    return (
        addresses.filter { is_aster_domain_recipient(it) } +
            addresses.filter { HostedRecipientDirectory.is_hosted(it) } +
            addresses.filter { awaits_classification(it) }
        ).distinctBy { it.lowercase() }
}

fun safety_number_notice_target(email: String?): String? =
    email?.let { trim_lookup_address(it) }
        ?.takeIf { it.isNotEmpty() && !HostedRecipientDirectory.is_recorded_external(it) }

fun safety_number_row_visible(email: String, state: SafetyNumberState): Boolean =
    state != SafetyNumberState.UNVERIFIED || is_internal_recipient(email)

private fun awaits_classification(address: String): Boolean =
    address.none { it.isISOControl() } && HostedRecipientDirectory.needs_lookup(address)

@Composable
private fun remember_section_targets(emails: List<String>): List<String> {
    val context = LocalContext.current
    var targets by remember(emails) { mutableStateOf(safety_number_targets(emails)) }
    LaunchedEffect(emails) {
        val addresses = emails.map { trim_lookup_address(it) }
        if (addresses.any { is_aster_domain_recipient(it) } || addresses.none { awaits_classification(it) }) {
            return@LaunchedEffect
        }
        withContext(Dispatchers.IO) {
            EntryPointAccessors.fromApplication(context.applicationContext, SafetyNumberDeps::class.java)
                .mail_repository()
                .classify_recipients(addresses)
        }
        targets = safety_number_targets(emails)
    }
    return targets
}

@Composable
fun remember_safety_number_state(email: String?): SafetyNumberState? {
    val repository = remember_safety_number_repository()
    val revision by repository.revision.collectAsStateWithLifecycle()
    val identity_changes by repository.identity_changes.collectAsStateWithLifecycle()
    var state by remember(email) { mutableStateOf<SafetyNumberState?>(null) }
    LaunchedEffect(email, revision, identity_changes) {
        val target = email?.let { trim_lookup_address(it).lowercase() }?.takeIf { it.isNotEmpty() }
        state = if (target == null) {
            null
        } else {
            repository.check_state(target)
        }
    }
    return state
}

private sealed interface SafetyNumberLoad {
    data object Loading : SafetyNumberLoad
    data object Unavailable : SafetyNumberLoad
    data class Ready(val view: SafetyNumberView) : SafetyNumberLoad
}

@Composable
fun SafetyNumberDialog(email: String, name: String, on_dismiss: () -> Unit, on_settled: (() -> Unit)? = null) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val repository = remember_safety_number_repository()
    val scope = rememberCoroutineScope()
    var loaded by remember(email) { mutableStateOf<SafetyNumberLoad>(SafetyNumberLoad.Loading) }
    var is_saving by remember { mutableStateOf(false) }
    var can_remove by remember(email) { mutableStateOf(false) }
    var is_held by remember(email) { mutableStateOf(false) }
    val label = name.trim().ifEmpty { email }
    val copied_message = stringResource(R.string.copied)
    val save_failed_message = stringResource(R.string.safety_number_save_failed)
    val unconfirmed_message = stringResource(R.string.safety_number_key_unconfirmed)
    val number_label = stringResource(R.string.safety_number)

    LaunchedEffect(email) {
        loaded = SafetyNumberLoad.Loading
        can_remove = repository.is_record_unreadable(email)
        val first = repository.load(email)
        is_held = repository.is_held(email)
        loaded = first?.let { SafetyNumberLoad.Ready(it) } ?: SafetyNumberLoad.Unavailable
    }

    val view = (loaded as? SafetyNumberLoad.Ready)?.view
    val actions = if (loaded == SafetyNumberLoad.Loading) {
        emptyList()
    } else {
        safety_number_actions(view, is_held, can_remove, from_send = on_settled != null)
    }
    val removes_only = actions.firstOrNull() == SafetyNumberAction.REMOVE
    val explains_removal = SafetyNumberAction.REMOVE in actions && view?.state != SafetyNumberState.VERIFIED
    val remove_verification: () -> Unit = {
        if (!is_saving) {
            is_saving = true
            scope.launch {
                val removed = repository.clear(email)
                is_saving = false
                if (removed) {
                    on_dismiss()
                    on_settled?.invoke()
                } else {
                    Toast.makeText(context, save_failed_message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    AsterDialog(
        on_dismiss = on_dismiss,
        title = number_label,
        is_busy = is_saving,
        body = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.safety_number_description, label),
                    color = colors.text_secondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(AsterSpacing.lg))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ContactAvatar(avatar_url = "", email = email, name = name, size = 40.dp)
                    Spacer(Modifier.width(AsterSpacing.md))
                    Column {
                        Text(
                            text = label,
                            color = colors.text_primary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        when (view?.state) {
                            SafetyNumberState.VERIFIED -> Text(
                                text = stringResource(R.string.safety_number_verified),
                                color = colors.text_muted,
                                fontSize = 13.sp,
                            )
                            SafetyNumberState.CHANGED -> Text(
                                text = stringResource(R.string.safety_number_changed),
                                color = colors.text_muted,
                                fontSize = 13.sp,
                            )
                            else -> Unit
                        }
                    }
                }
                when (val current = loaded) {
                    SafetyNumberLoad.Loading -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = AsterSpacing.xl),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = colors.accent_blue,
                            strokeWidth = 2.dp,
                        )
                    }
                    SafetyNumberLoad.Unavailable -> {
                        Spacer(Modifier.height(AsterSpacing.lg))
                        Text(
                            text = stringResource(R.string.safety_number_unavailable),
                            color = colors.text_secondary,
                            fontSize = 14.sp,
                            modifier = Modifier.testTag("safety_number_unavailable"),
                        )
                    }
                    is SafetyNumberLoad.Ready -> {
                        Spacer(Modifier.height(AsterSpacing.lg))
                        safety_number_grid(current.view.groups, number_label)
                        Spacer(Modifier.height(AsterSpacing.sm))
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val copied = runCatching {
                                        clipboard.setClipEntry(
                                            ClipEntry(ClipData.newPlainText("", current.view.groups.joinToString(" "))),
                                        )
                                    }.isSuccess
                                    if (copied) {
                                        Toast.makeText(context, copied_message, Toast.LENGTH_SHORT).show()
                                    } else {
                                        show_copy_failed_toast(context)
                                    }
                                }
                            },
                        ) {
                            Icon(
                                imageVector = TablerIcons.Copy,
                                contentDescription = null,
                                tint = colors.text_secondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.safety_number_copy),
                                color = colors.text_secondary,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
                if (explains_removal) {
                    Spacer(Modifier.height(AsterSpacing.sm))
                    Text(
                        text = stringResource(
                            if (view?.can_compare == false) {
                                R.string.safety_number_unbound_remove
                            } else {
                                R.string.safety_number_clear_detail
                            },
                            label,
                        ),
                        color = colors.text_secondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                    if (!removes_only) {
                        TextButton(
                            enabled = !is_saving,
                            onClick = remove_verification,
                            modifier = Modifier.testTag("safety_number_remove"),
                        ) {
                            Text(
                                text = stringResource(R.string.safety_number_clear),
                                color = colors.danger,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
            }
        },
        footer = {
            AsterDialogOutlineButton(
                label = stringResource(R.string.cancel),
                onClick = on_dismiss,
                modifier = Modifier.weight(1f),
            )
            if (actions.isNotEmpty()) {
                AsterDialogPrimaryButton(
                    label = stringResource(
                        when (actions.first()) {
                            SafetyNumberAction.SEND_AGAIN -> R.string.retry
                            SafetyNumberAction.REMOVE -> R.string.safety_number_clear
                            SafetyNumberAction.COMPARE -> R.string.safety_number_mark_verified
                        },
                    ),
                    onClick = {
                        if (is_saving) return@AsterDialogPrimaryButton
                        if (actions.first() == SafetyNumberAction.SEND_AGAIN) {
                            on_dismiss()
                            on_settled?.invoke()
                            return@AsterDialogPrimaryButton
                        }
                        if (view == null || removes_only) {
                            remove_verification()
                            return@AsterDialogPrimaryButton
                        }
                        is_saving = true
                        scope.launch {
                            val comparison = repository.compare(view)
                            can_remove = can_remove || (
                                view.state == SafetyNumberState.CHANGED &&
                                    comparison == SafetyNumberComparison.UNCONFIRMABLE
                                )
                            is_saving = false
                            if (comparison == SafetyNumberComparison.SAVED) {
                                on_dismiss()
                                on_settled?.invoke()
                            } else {
                                loaded = SafetyNumberLoad.Loading
                                val reloaded = repository.load(email)
                                is_held = repository.is_held(email)
                                loaded = reloaded?.let { SafetyNumberLoad.Ready(it) }
                                    ?: SafetyNumberLoad.Unavailable
                                val unconfirmed = reloaded == null || reloaded.state == SafetyNumberState.CHANGED
                                Toast.makeText(
                                    context,
                                    if (unconfirmed) unconfirmed_message else save_failed_message,
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("safety_number_confirm"),
                    is_loading = is_saving,
                )
            }
        },
    )
}

@Composable
private fun safety_number_grid(groups: List<String>, label: String) {
    val colors = AsterMaterial.colors
    val shape = SquircleShape(AsterRadius.xl)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        SelectionContainer {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.bg_secondary)
                    .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md)
                    .semantics { contentDescription = label }
                    .testTag("safety_number_groups"),
                verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
            ) {
                groups.chunked(4).forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        row.forEach { group ->
                            Text(
                                text = group,
                                color = colors.text_primary,
                                fontSize = 17.sp,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 0.5.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SafetyNumberChangedInfo(
    name: String,
    on_compare: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = AsterMaterial.colors
    var expanded by remember { mutableStateOf(false) }
    val title = stringResource(R.string.safety_number_changed)
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .clickable(onClickLabel = title) { expanded = true }
                .semantics { contentDescription = title }
                .testTag("safety_number_notice"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = TablerIcons.InfoCircle,
                contentDescription = null,
                tint = colors.text_muted,
                modifier = Modifier.size(16.dp),
            )
        }
        aster_menu(
            expanded = expanded,
            on_dismiss = { expanded = false },
            min_width = 240.dp,
            max_width = 300.dp,
        ) {
            Column(modifier = Modifier.padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = TablerIcons.InfoCircle,
                        contentDescription = null,
                        tint = colors.text_primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = title,
                        color = colors.text_primary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.safety_number_changed_description, name),
                    color = colors.text_secondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                if (on_compare != null) {
                    Spacer(Modifier.height(AsterSpacing.sm))
                    Text(
                        text = stringResource(R.string.safety_number_compare),
                        color = colors.accent_blue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(SquircleShape(AsterRadius.sm))
                            .clickable {
                                expanded = false
                                on_compare()
                            }
                            .padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SafetyNumberNotice(email: String?, name: String?, modifier: Modifier = Modifier) {
    val target = safety_number_notice_target(email)
    val state = remember_safety_number_state(target)
    var show_dialog by remember(target) { mutableStateOf(false) }
    if (target == null || state != SafetyNumberState.CHANGED) return
    val display_name = name?.trim()?.ifEmpty { null } ?: target
    SafetyNumberChangedInfo(
        name = display_name,
        on_compare = { show_dialog = true },
        modifier = modifier,
    )
    if (show_dialog) {
        SafetyNumberDialog(
            email = target,
            name = name?.trim().orEmpty(),
            on_dismiss = { show_dialog = false },
        )
    }
}

@Composable
fun SafetyNumberSection(emails: List<String>, name: String) {
    val targets = remember_section_targets(emails)
    targets.forEachIndexed { index, target ->
        key(target) {
            SafetyNumberRow(target = target, name = name, show_title = index == 0, show_address = targets.size > 1)
        }
    }
}

@Composable
private fun SafetyNumberRow(target: String, name: String, show_title: Boolean, show_address: Boolean) {
    val state = remember_safety_number_state(target)
    var show_dialog by remember(target) { mutableStateOf(false) }
    if (state == null || !safety_number_row_visible(target, state)) return
    val colors = AsterMaterial.colors
    val shape = SquircleShape(AsterRadius.xl)
    val display_name = name.trim().ifEmpty { target }
    val status_text = stringResource(
        when (state) {
            SafetyNumberState.VERIFIED -> R.string.safety_number_verified
            SafetyNumberState.CHANGED -> R.string.safety_number_status_changed
            SafetyNumberState.UNVERIFIED -> R.string.safety_number_not_verified
        },
    )
    val row_label = stringResource(R.string.safety_number)
    val is_rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
    ) {
        if (show_title) {
            Text(
                text = stringResource(R.string.safety_number_section_title),
                color = colors.text_tertiary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = AsterSpacing.md, bottom = 6.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .acrylic(colors, shape, colors.bg_secondary)
                .clickable(onClickLabel = row_label) { show_dialog = true }
                .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md)
                .testTag("safety_number_row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = TablerIcons.Lock,
                contentDescription = null,
                tint = colors.text_secondary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(AsterSpacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row_label,
                    color = colors.text_primary,
                    fontSize = 15.sp,
                )
                if (show_address) {
                    Text(
                        text = target,
                        color = colors.text_tertiary,
                        fontSize = 12.sp,
                    )
                }
                Text(
                    text = status_text,
                    color = colors.text_tertiary,
                    fontSize = 12.sp,
                )
            }
            if (state == SafetyNumberState.CHANGED) {
                SafetyNumberChangedInfo(name = display_name, on_compare = { show_dialog = true })
                Spacer(Modifier.width(AsterSpacing.xs))
            }
            Icon(
                imageVector = TablerIcons.ChevronRight,
                contentDescription = null,
                tint = colors.text_muted,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { if (is_rtl) scaleX = -1f },
            )
        }
    }
    if (show_dialog) {
        SafetyNumberDialog(email = target, name = name, on_dismiss = { show_dialog = false })
    }
}
