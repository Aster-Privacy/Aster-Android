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

package org.astermail.android.crypto

import java.util.concurrent.atomic.AtomicBoolean

internal class PgpWarmUp(
    private val launch: (() -> Unit) -> Unit,
    private val work: () -> Unit = ::prepare_pgp,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        launch { runCatching(work) }
    }
}

internal val pgp_warm_up = PgpWarmUp(
    launch = { work ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
            work()
        }, "aster-pgp-warm").start()
    },
)

internal fun prepare_pgp() {
    val passphrase = java.util.UUID.randomUUID().toString().toCharArray()
    val keys = PgpKeyGenerator.generate("warm", "warm@localhost", passphrase)
    val sealed = checkNotNull(PgpEncryptor.encrypt_to_keys("warm", listOf(keys.armored_public_key)))
    check(PgpDecryptor.decrypt(sealed, keys.armored_private_key, passphrase) == "warm")
}
