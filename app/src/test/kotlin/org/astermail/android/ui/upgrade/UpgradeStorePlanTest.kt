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

package org.astermail.android.ui.upgrade

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpgradeStorePlanTest {

    @After
    fun reset() {
        UpgradeStore.close()
    }

    @Test
    fun alias_limit_from_server_preselects_star() {
        UpgradeStore.show_plan_limit("email aliases", "limit reached")
        assertEquals(UpgradeLimitKey.MaxEmailAliases, UpgradeStore.state.value.limit_key)
        assertEquals("star", UpgradeStore.state.value.preferred_plan_code)
    }

    @Test
    fun alias_limit_from_screen_preselects_star() {
        UpgradeStore.show_plan_limit_for(UpgradeLimitKey.MaxEmailAliases, null)
        assertEquals("star", UpgradeStore.state.value.preferred_plan_code)
    }

    @Test
    fun other_limits_keep_default_plan() {
        UpgradeStore.show_plan_limit("custom domains", null)
        assertNull(UpgradeStore.state.value.preferred_plan_code)
        UpgradeStore.show_plan_limit_for(UpgradeLimitKey.MaxLabels, null)
        assertNull(UpgradeStore.state.value.preferred_plan_code)
    }
}
