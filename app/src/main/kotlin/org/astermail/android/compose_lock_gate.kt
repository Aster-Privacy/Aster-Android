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

package org.astermail.android

import android.app.ActivityManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import org.astermail.android.ui.common.app_lock_cover
import org.astermail.android.ui.common.aster_boot_placeholder

@Composable
internal fun compose_lock_gate(
    is_locked: Boolean,
    is_revealing: Boolean,
    is_signing_out: Boolean,
    background_argb: Int,
    lock_screen: @Composable () -> Unit,
    hosts: @Composable () -> Unit,
    cover: @Composable () -> Unit = { app_lock_cover(background_argb) },
    content: @Composable () -> Unit,
) {
    if (is_signing_out) {
        BackHandler {}
        aster_boot_placeholder(background_argb)
        return
    }
    Box(modifier = if (is_locked) Modifier.clearAndSetSemantics {} else Modifier) { content() }
    if (is_locked) {
        if (!is_revealing) cover()
        lock_screen()
    } else {
        hosts()
    }
}

@Composable
internal fun lock_sign_out_cover(
    background_argb: Int,
    started_here: Boolean,
    is_signed_in: () -> Boolean,
    sign_out: suspend () -> Unit,
    open_welcome: suspend () -> Unit,
    on_finished: () -> Unit,
) {
    BackHandler {}
    Box(modifier = Modifier.pointerInput(Unit) {}) { aster_boot_placeholder(background_argb) }
    LaunchedEffect(Unit) {
        if (started_here) sign_out()
        if (started_here || !is_signed_in()) open_welcome()
        on_finished()
    }
}

internal fun close_compose_windows(context: Context) = close_windows(context) { task ->
    task.taskInfo?.baseIntent?.component?.className == ComposeActivity::class.java.name
}

@Suppress("DEPRECATION")
internal fun close_other_windows(context: Context, kept_task_id: Int) = close_windows(context) { task ->
    task.taskInfo?.let { it.id != kept_task_id } == true
}

private fun close_windows(context: Context, should_close: (ActivityManager.AppTask) -> Boolean) {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
    val tasks = runCatching { manager.appTasks }.getOrNull().orEmpty()
    tasks.forEach { task ->
        runCatching { if (should_close(task)) task.finishAndRemoveTask() }
    }
}
