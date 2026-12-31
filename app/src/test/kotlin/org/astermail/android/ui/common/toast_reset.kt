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

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

@Suppress("UNCHECKED_CAST")
fun reset_app_toast() {
    fun field(name: String) = ToastController::class.java.getDeclaredField(name).apply { isAccessible = true }
    listOf("timer", "swap", "settling", "delayed").map(::field).forEach { job ->
        (job.get(app_toast) as Job?)?.cancel()
        job.set(app_toast, null)
    }
    listOf("transient", "sticky", "held_key").map(::field).forEach { it.set(app_toast, null) }
    (field("visible").get(app_toast) as MutableStateFlow<TopToastState?>).value = null
}
