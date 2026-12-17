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

package org.astermail.android.imports

import kotlinx.coroutines.CancellationException

class ExternalAccountPurgeFailed : Exception()

object external_account_removal {
    const val max_status_polls = 2400
    const val max_status_errors = 5
    const val status_poll_interval_ms = 1_500L

    suspend fun run(
        delete_messages: Boolean,
        purge: suspend () -> Int,
        purge_status: suspend () -> String,
        delete_account: suspend () -> Unit,
        pause: suspend () -> Unit,
    ): Int {
        var deleted = 0
        if (delete_messages) {
            deleted = try {
                purge()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                throw ExternalAccountPurgeFailed()
            }
            var polls = 0
            var errors = 0
            while (true) {
                polls += 1
                val status = try {
                    purge_status().also { errors = 0 }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    errors += 1
                    null
                }
                if (status != null && status != "purging") break
                if (polls >= max_status_polls || errors >= max_status_errors) break
                pause()
            }
        }
        delete_account()
        return deleted
    }
}
