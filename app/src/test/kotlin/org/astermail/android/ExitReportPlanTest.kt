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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExitReportPlanTest {

    @Test
    fun exits_before_opt_in_are_kept_for_later() {
        assertNull(plan_exit_reports(listOf(500L, 600L), last_seen = 100L, installed_at = 0L, can_report = false))
        val plan = plan_exit_reports(listOf(500L, 600L), last_seen = 100L, installed_at = 0L, can_report = true)
        assertEquals(listOf(500L, 600L), plan?.report)
        assertEquals(600L, plan?.new_last_seen)
    }

    @Test
    fun first_launch_exit_after_a_clean_install_is_reported() {
        val plan = plan_exit_reports(listOf(2_000L), last_seen = 0L, installed_at = 1_000L, can_report = true)
        assertEquals(listOf(2_000L), plan?.report)
    }

    @Test
    fun exits_from_before_the_install_are_skipped() {
        val plan = plan_exit_reports(listOf(500L, 2_000L), last_seen = 0L, installed_at = 1_000L, can_report = true)
        assertEquals(listOf(2_000L), plan?.report)
        assertEquals(2_000L, plan?.new_last_seen)
    }

    @Test
    fun already_seen_exits_produce_no_plan() {
        assertNull(plan_exit_reports(listOf(500L), last_seen = 500L, installed_at = 0L, can_report = true))
    }

    @Test
    fun only_the_newest_exits_are_reported() {
        val plan = plan_exit_reports((1L..10L).map { it * 100 }, last_seen = 50L, installed_at = 0L, can_report = true)
        assertEquals(listOf(700L, 800L, 900L, 1_000L), plan?.report)
        assertEquals(1_000L, plan?.new_last_seen)
    }
}
