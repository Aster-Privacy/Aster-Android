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

package org.astermail.android.notifications

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineNotificationUpgradeTest {

    private val generic = UpgradeTarget(item_id = null, account_tag = "a1")
    private val neutral = UpgradeTarget(item_id = "m1", account_tag = "a1")

    @Test
    fun placeholder_is_upgraded_while_the_push_wake_window_is_still_open() = runTest {
        var calls = 0
        val finished = mutableListOf<UpgradeTarget>()
        val left = drive_inline_upgrades(
            targets = listOf(neutral),
            attempt = { calls++; calls >= 3 },
            on_finished = { finished += it },
            budget_ms = inline_upgrade_budget_ms(PUSH_FETCH_TIMEOUT_MS, 8_000L),
            clock = { testScheduler.currentTime },
            pause = { delay(it) },
        )
        assertTrue(left.isEmpty())
        assertEquals(listOf(neutral), finished)
        assertEquals(3, calls)
        assertTrue(testScheduler.currentTime < 20_000L)
    }

    @Test
    fun generic_and_placeholder_are_both_upgraded_in_one_wake() = runTest {
        val finished = mutableListOf<UpgradeTarget>()
        val left = drive_inline_upgrades(
            targets = listOf(generic, neutral),
            attempt = { true },
            on_finished = { finished += it },
            budget_ms = 60_000L,
            clock = { testScheduler.currentTime },
            pause = { delay(it) },
        )
        assertTrue(left.isEmpty())
        assertEquals(listOf(generic, neutral), finished)
    }

    @Test
    fun unreadable_mail_stops_at_the_budget_and_stays_with_scheduled_work() = runTest {
        val finished = mutableListOf<UpgradeTarget>()
        val left = drive_inline_upgrades(
            targets = listOf(neutral),
            attempt = { false },
            on_finished = { finished += it },
            budget_ms = 10_000L,
            clock = { testScheduler.currentTime },
            pause = { delay(it) },
        )
        assertEquals(listOf(neutral), left)
        assertTrue(finished.isEmpty())
        assertTrue(testScheduler.currentTime <= 10_000L)
    }

    @Test
    fun stalled_fetch_cannot_run_past_the_budget() = runTest {
        val left = drive_inline_upgrades(
            targets = listOf(neutral),
            attempt = { delay(120_000L); true },
            on_finished = {},
            budget_ms = 30_000L,
            clock = { testScheduler.currentTime },
            pause = { delay(it) },
        )
        assertEquals(listOf(neutral), left)
        assertTrue(testScheduler.currentTime <= 30_000L)
    }

    @Test
    fun failing_target_does_not_block_the_next_one() = runTest {
        val finished = mutableListOf<UpgradeTarget>()
        val left = drive_inline_upgrades(
            targets = listOf(generic, neutral),
            attempt = { if (it == generic) error("offline") else true },
            on_finished = { finished += it },
            budget_ms = 5_000L,
            clock = { testScheduler.currentTime },
            pause = { delay(it) },
        )
        assertEquals(listOf(neutral), finished)
        assertEquals(listOf(generic), left)
    }

    @Test
    fun budget_leaves_room_before_the_push_fetch_timeout() {
        assertEquals(50_000L, inline_upgrade_budget_ms(90_000L, 30_000L))
        assertEquals(0L, inline_upgrade_budget_ms(90_000L, 85_000L))
    }

    @Test
    fun scheduled_upgrades_are_handed_to_the_push_run_once() {
        val targets = UpgradeTargets()
        targets.add(neutral)
        targets.add(neutral.copy())
        targets.add(generic)
        targets.add(UpgradeTarget(item_id = "m1", account_tag = "a2"))
        assertEquals(3, targets.take_all().size)
        assertTrue(targets.take_all().isEmpty())
    }
}
