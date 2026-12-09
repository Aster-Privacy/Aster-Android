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

package org.astermail.android.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class PushAttemptWindowTest {
    @Test
    fun failed_attempt_releases_the_cooldown() {
        assertEquals(0L, attempt_stamp_after(false, 1_700_000L))
    }

    @Test
    fun successful_attempt_keeps_its_timestamp() {
        assertEquals(1_700_000L, attempt_stamp_after(true, 1_700_000L))
    }

    private fun posts_over_a_day(status: Int, endpoint_changes_at: Int = -1): Int {
        var refused_endpoint: String? = null
        var refused_until = 0L
        var posts = 0
        val quarter_hour = 15L * 60L * 1000L
        for (run in 0 until 24) {
            val now = 1_700_000_000_000L + run * quarter_hour
            val endpoint = if (endpoint_changes_at in 0..run) "https://push.example/b" else "https://push.example/a"
            if (subscribe_paused(refused_endpoint, refused_until, endpoint, now)) continue
            posts += 1
            refused_endpoint = endpoint
            refused_until = subscribe_refused_until(status, now)
        }
        return posts
    }

    @Test
    fun a_refused_subscription_is_not_posted_on_every_sync() {
        assertEquals(1, posts_over_a_day(403))
        assertEquals(1, posts_over_a_day(400))
        assertEquals(1, posts_over_a_day(401))
    }

    @Test
    fun a_busy_server_is_retried_on_the_next_sync() {
        assertEquals(24, posts_over_a_day(503))
        assertEquals(24, posts_over_a_day(429))
    }

    @Test
    fun a_new_endpoint_is_posted_even_while_the_old_one_is_paused() {
        assertEquals(2, posts_over_a_day(403, endpoint_changes_at = 8))
    }
}
