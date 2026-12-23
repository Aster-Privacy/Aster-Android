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

package org.astermail.android.mail_rules

internal class RuleSwitchHistory {
    private class SavedSwitch(val enabled: Boolean, val saved_at: Long)

    private val saved_switches = mutableMapOf<String, SavedSwitch>()
    private var clock = 0L
    private var newest_list = 0L

    fun request_started(): Long = ++clock

    fun switch_saved(rule_id: String, enabled: Boolean) {
        saved_switches[rule_id] = SavedSwitch(enabled, ++clock)
    }

    fun accept_list(started: Long): Boolean {
        if (started < newest_list) return false
        newest_list = started
        return true
    }

    fun position(rule_id: String, reply: Boolean, started: Long): Boolean =
        saved_switches[rule_id]?.takeIf { it.saved_at > started }?.enabled ?: reply
}
