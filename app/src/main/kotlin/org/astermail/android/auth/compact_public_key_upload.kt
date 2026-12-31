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

package org.astermail.android.auth

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.astermail.android.api.encryption.EncryptionApi
import org.astermail.android.api.encryption.PutCompactPgpKeyRequest
import org.astermail.android.crypto.build_compact_public_key
import org.astermail.android.crypto.pgp_key_fingerprint

const val COMPACT_KEY_START_DELAY_MS = 10_000L
val COMPACT_KEY_RETRY_DELAYS_MS = listOf(60_000L, 300_000L, 1_800_000L)

suspend fun upload_compact_public_keys(
    api: EncryptionApi,
    private_keys: List<String>,
    passphrase: CharArray,
    still_owner: () -> Boolean,
): Boolean {
    var complete = true
    try {
        val missing = api.list_compact_public_keys().keys.filter { !it.has_copy }
        for (entry in missing) {
            val private_key = private_keys.firstOrNull {
                is_pgp_private_key(it) && pgp_key_fingerprint(it).equals(entry.fingerprint, ignoreCase = true)
            } ?: continue
            try {
                val copy = build_compact_public_key(entry.public_key, private_key, passphrase)
                if (!still_owner()) return false
                val reply = api.put_compact_public_key(PutCompactPgpKeyRequest(entry.fingerprint, copy))
                if (!reply.stored) complete = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                complete = false
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        return false
    }
    return complete
}

class CompactKeyUploadSchedule(
    private val scope: CoroutineScope,
    private val upload: suspend () -> Boolean,
) {
    private var pending: Job? = null

    @Synchronized
    fun schedule() {
        pending?.cancel()
        pending = scope.launch {
            for (wait in listOf(COMPACT_KEY_START_DELAY_MS) + COMPACT_KEY_RETRY_DELAYS_MS) {
                delay(wait)
                if (upload()) break
            }
        }
    }
}
