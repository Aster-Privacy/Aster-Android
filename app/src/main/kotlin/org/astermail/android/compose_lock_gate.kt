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
import androidx.compose.ui.Modifier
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
    content: @Composable () -> Unit,
) {
    if (is_signing_out) {
        BackHandler {}
        aster_boot_placeholder(background_argb)
        return
    }
    Box(modifier = if (is_locked) Modifier.clearAndSetSemantics {} else Modifier) { content() }
    if (is_locked) {
        if (!is_revealing) app_lock_cover(background_argb)
        lock_screen()
    } else {
        hosts()
    }
}

internal fun close_compose_windows(context: Context, except_task_id: Int? = null) {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
    runCatching {
        manager.appTasks.forEach { task ->
            val info = task.taskInfo ?: return@forEach
            val is_compose = info.baseIntent.component?.className == ComposeActivity::class.java.name
            @Suppress("DEPRECATION")
            if (is_compose && info.id != except_task_id) task.finishAndRemoveTask()
        }
    }
}
