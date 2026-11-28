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

package org.astermail.android.notifications

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PushReceivedAtTest {

    @Test
    fun the_server_time_from_the_push_is_passed_on() {
        val payload = JSONObject().put("created_at", " 2026-11-26T10:00:00Z ")

        assertEquals("2026-11-26T10:00:00Z", push_received_at(payload))
    }

    @Test
    fun a_push_without_a_server_time_has_no_received_time() {
        assertNull(push_received_at(JSONObject()))
        assertNull(push_received_at(JSONObject().put("created_at", "  ")))
    }
}
