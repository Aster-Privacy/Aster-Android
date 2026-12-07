//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.

package org.astermail.android.ui.settings.mail_rules

import java.util.Locale
import org.astermail.android.mail_rules.LocalApplyPass
import org.astermail.android.mail_rules.LocalApplyStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MailRulesStatusFormatTest {
    private fun pass_of(status: LocalApplyStatus) = LocalApplyPass(rule_id = "r1", status = status)

    @Test
    fun `counts use the english thousands separator`() {
        assertEquals("1,250", format_rule_count(1250, Locale.ENGLISH))
        assertEquals("5,178", format_rule_count(5178, Locale.US))
    }

    @Test
    fun `counts use the german thousands separator`() {
        assertEquals("1.250", format_rule_count(1250, Locale.GERMAN))
        assertEquals("1.234.567", format_rule_count(1_234_567, Locale.GERMANY))
    }

    @Test
    fun `small counts have no separator`() {
        assertEquals("37", format_rule_count(37, Locale.GERMAN))
        assertEquals("0", format_rule_count(0, Locale.ENGLISH))
    }

    @Test
    fun `the server line shows when no device pass exists`() {
        assertTrue(shows_server_run_line(null))
    }

    @Test
    fun `the server line hides while a device pass has status`() {
        listOf(
            LocalApplyStatus.RUNNING,
            LocalApplyStatus.COMPLETED,
            LocalApplyStatus.CANCELED,
            LocalApplyStatus.FAILED,
        ).forEach { assertFalse(it.name, shows_server_run_line(pass_of(it))) }
    }

    @Test
    fun `the server line stays when the rule cannot run on the device`() {
        assertTrue(shows_server_run_line(pass_of(LocalApplyStatus.UNSUPPORTED)))
    }
}
