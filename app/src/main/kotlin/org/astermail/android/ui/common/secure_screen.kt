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

package org.astermail.android.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

object SecureScreenGuard {
    private val active = AtomicInteger(0)

    fun is_active(): Boolean = active.get() > 0

    fun acquire() {
        active.incrementAndGet()
    }

    fun release() {
        active.updateAndGet { if (it > 0) it - 1 else 0 }
    }
}

internal object obscured_touch_filter {
    private class holder(val previous: Boolean, var count: Int)

    private val holders = WeakHashMap<View, holder>()

    fun acquire(view: View) {
        val held = holders.getOrPut(view) { holder(view.filterTouchesWhenObscured, 0) }
        held.count += 1
        view.filterTouchesWhenObscured = true
    }

    fun release(view: View) {
        val held = holders[view] ?: return
        held.count -= 1
        if (held.count > 0) return
        holders.remove(view)
        view.filterTouchesWhenObscured = held.previous
    }
}

interface SecureFlagHost {
    fun enforce_secure_flag()
}

fun Context.find_host_activity(): Activity? {
    var cursor: Context? = this
    while (cursor is ContextWrapper) {
        if (cursor is Activity) return cursor
        cursor = cursor.baseContext
    }
    return null
}

@Composable
fun secure_screen() {
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(Unit) {
        val activity = context.find_host_activity()
        SecureScreenGuard.acquire()
        activity?.window?.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        val root = activity?.window?.decorView?.rootView
        root?.let(obscured_touch_filter::acquire)
        val own_root = view.rootView.takeIf { it !== root }
        own_root?.let(obscured_touch_filter::acquire)
        onDispose {
            SecureScreenGuard.release()
            root?.let(obscured_touch_filter::release)
            own_root?.let(obscured_touch_filter::release)
            (activity as? SecureFlagHost)?.enforce_secure_flag()
        }
    }
}
