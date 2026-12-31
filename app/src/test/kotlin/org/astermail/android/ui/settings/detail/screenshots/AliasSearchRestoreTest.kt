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

package org.astermail.android.ui.settings.detail.screenshots

import android.app.Application
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import org.astermail.android.ui.settings.detail.AliasFilter
import org.astermail.android.ui.settings.detail.alias_list_search
import org.astermail.android.ui.settings.detail.remember_alias_list_search
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AliasSearchRestoreTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun going_back_from_an_alias_keeps_the_search_and_filters() {
        val restoration = StateRestorationTester(rule)
        lateinit var search: alias_list_search
        restoration.setContent { search = remember_alias_list_search() }
        rule.runOnIdle {
            search.query.value = "eagle"
            search.filter.value = AliasFilter.Active
            search.domain.value = "aster.cx"
        }

        restoration.emulateSavedInstanceStateRestore()

        rule.runOnIdle {
            assertEquals("eagle", search.query.value)
            assertEquals(AliasFilter.Active, search.filter.value)
            assertEquals("aster.cx", search.domain.value)
        }
    }
}
