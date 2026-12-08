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

import android.os.StrictMode

internal fun install_debug_strict_mode(debug: Boolean) {
    if (!debug) return
    if (org.astermail.android.storage.main_thread_io_guard.mode == org.astermail.android.storage.main_thread_io_guard.Mode.off) {
        org.astermail.android.storage.main_thread_io_guard.mode = org.astermail.android.storage.main_thread_io_guard.Mode.log
    }
    StrictMode.setThreadPolicy(
        StrictMode.ThreadPolicy.Builder()
            .detectDiskReads()
            .detectDiskWrites()
            .detectNetwork()
            .detectCustomSlowCalls()
            .penaltyLog()
            .build(),
    )
}

private const val app_package_prefix = "org.astermail.android."

private val strict_mode_ignored_prefixes = listOf(
    "org.astermail.android.test.",
    "org.astermail.android.StrictMainThreadRunner",
)

internal fun is_app_strict_violation(stack: Array<StackTraceElement>): Boolean =
    stack.any { frame ->
        frame.className.startsWith(app_package_prefix) &&
            strict_mode_ignored_prefixes.none { frame.className.startsWith(it) }
    }
