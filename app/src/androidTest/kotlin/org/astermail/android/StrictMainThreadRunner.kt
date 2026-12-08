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

import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import androidx.test.runner.AndroidJUnitRunner
import org.astermail.android.storage.main_thread_io_guard

class StrictMainThreadRunner : AndroidJUnitRunner() {

    override fun callApplicationOnCreate(app: Application) {
        super.callApplicationOnCreate(app)
        main_thread_io_guard.on_fail = { violation -> crash_on_main(violation) }
        main_thread_io_guard.mode = main_thread_io_guard.Mode.fail
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Handler(Looper.getMainLooper()).post { install_test_policy() }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private fun install_test_policy() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyLog()
                .penaltyListener(java.util.concurrent.Executors.newSingleThreadExecutor()) { violation ->
                    if (is_app_strict_violation(violation.stackTrace)) crash_on_main(violation)
                }
                .build(),
        )
    }

    private fun crash_on_main(cause: Throwable) {
        Handler(Looper.getMainLooper()).post { throw AssertionError("main thread I/O in app code", cause) }
    }
}
