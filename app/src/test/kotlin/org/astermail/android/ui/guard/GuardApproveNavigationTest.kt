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
//

package org.astermail.android.ui.guard

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

class request_probe_view_model(saved: SavedStateHandle) : ViewModel() {
    val request_id: String = saved.get<String>(GuardApproveViewModel.ARG_ID).orEmpty()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GuardApproveNavigationTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val info = ActivityInfo().apply {
                name = ComponentActivity::class.java.name
                packageName = app.packageName
            }
            shadowOf(app.packageManager).addOrUpdateActivity(info)
        }
    }

    @get:Rule(order = 1)
    val rule = createComposeRule()

    @Test
    fun a_second_request_on_top_opens_that_request() {
        lateinit var nav: NavHostController
        rule.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = "guard_approve/{id}") {
                composable(
                    "guard_approve/{id}",
                    arguments = listOf(navArgument(GuardApproveViewModel.ARG_ID) { type = NavType.StringType; defaultValue = "first" }),
                ) { entry ->
                    val model: request_probe_view_model = viewModel(
                        key = guard_approve_vm_key(entry.arguments?.getString(GuardApproveViewModel.ARG_ID)),
                    )
                    Text(model.request_id, Modifier.testTag("request_id"))
                }
            }
        }
        rule.onNodeWithTag("request_id").assertTextEquals("first")
        rule.runOnIdle {
            nav.navigate("guard_approve/second") { launchSingleTop = true }
        }
        rule.onNodeWithTag("request_id").assertTextEquals("second")
    }
}
