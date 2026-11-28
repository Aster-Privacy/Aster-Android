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

package org.astermail.android.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerTimeTest {

    @Test
    fun a_server_time_keeps_its_microseconds() {
        assertEquals(1_795_687_200_123_456L, parse_server_time_us("2026-11-26T10:00:00.123456+00:00"))
        assertEquals(1_795_687_200_123_456L, parse_server_time_us("2026-11-26T10:00:00.123456Z"))
    }

    @Test
    fun two_server_times_in_the_same_millisecond_stay_ordered() {
        val first = parse_server_time_us("2026-11-26T10:00:00.123456+00:00")!!
        val second = parse_server_time_us("2026-11-26T10:00:00.123457+00:00")!!

        assertEquals(1L, second - first)
    }

    @Test
    fun a_server_time_without_a_fraction_is_whole_seconds() {
        assertEquals(1_795_687_200_000_000L, parse_server_time_us("2026-11-26T10:00:00+00:00"))
    }

    @Test
    fun an_unreadable_server_time_has_no_value() {
        assertNull(parse_server_time_us(""))
        assertNull(parse_server_time_us("yesterday"))
    }
}
