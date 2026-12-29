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

import org.junit.Assert.assertEquals
import org.junit.Test

class PgpWarmUpTest {

    @Test
    fun `the warm up opens a message sealed to its own throwaway key`() {
        prepare_pgp()
    }

    @Test
    fun `the warm up runs once however often the inbox is shown`() {
        var runs = 0
        val warm_up = PgpWarmUp(launch = { it() }, work = { runs++ })

        repeat(3) { warm_up.start() }

        assertEquals(1, runs)
    }

    @Test
    fun `a failed warm up does not reach the app`() {
        PgpWarmUp(launch = { it() }, work = { error("no provider") }).start()
    }
}
