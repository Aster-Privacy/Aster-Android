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

package org.astermail.android.storage

object main_thread_io_guard {

    enum class Mode { off, log, fail }

    @Volatile
    var mode: Mode = Mode.off

    @Volatile
    var is_main: () -> Boolean = {
        runCatching { android.os.Looper.getMainLooper()?.isCurrentThread == true }.getOrDefault(false)
    }

    @Volatile
    var reporter: (String, Throwable) -> Unit = { message, trace ->
        runCatching { android.util.Log.w("AsterMainIo", message, trace) }
    }

    private val default_fail: (MainThreadIoViolation) -> Unit = { trace -> throw trace }

    @Volatile
    var on_fail: (MainThreadIoViolation) -> Unit = default_fail

    private val reported: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private val recorded = java.util.concurrent.ConcurrentLinkedQueue<String>()

    fun violations(): List<String> = recorded.toList()

    fun check(what: String) {
        val current = mode
        if (current == Mode.off) return
        if (!is_main()) return
        val message = "main thread I/O: $what"
        val trace = MainThreadIoViolation(message)
        if (reported.add(what)) {
            recorded.add(what)
            reporter(message, trace)
        }
        if (current == Mode.fail) on_fail(trace)
    }

    fun reset_for_test() {
        mode = Mode.off
        reported.clear()
        recorded.clear()
        on_fail = default_fail
        is_main = { runCatching { android.os.Looper.getMainLooper()?.isCurrentThread == true }.getOrDefault(false) }
        reporter = { message, trace -> runCatching { android.util.Log.w("AsterMainIo", message, trace) } }
    }
}

class MainThreadIoViolation(message: String) : IllegalStateException(message)
