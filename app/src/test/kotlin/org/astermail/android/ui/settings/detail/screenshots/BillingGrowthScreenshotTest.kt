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
package org.astermail.android.ui.settings.detail.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import java.io.File
import org.astermail.android.api.billing.YearlySwitchOffer
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.renewal_approval_banner
import org.astermail.android.ui.settings.detail.AliasUpgradeHint
import org.astermail.android.ui.settings.detail.alias_plan_usage_card
import org.astermail.android.ui.settings.detail.card_decline_notice
import org.astermail.android.ui.settings.detail.yearly_switch_card
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class BillingGrowthScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/billing_growth").apply { mkdirs() }

    private fun shoot(name: String, content: @Composable () -> Unit) {
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary)) {
                    content()
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
        compose_rule.waitForIdle()
        val bitmap = compose_rule.runOnIdle {
            val main = requireNotNull(root).rootView
            val out = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
            main.draw(Canvas(out))
            out
        }
        val file = File(out_dir(), "${name}_${if (dark) "dark" else "light"}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun renewal_approval() = shoot("asd_282_confirm_payment_banner") {
        Column(Modifier.padding(16.dp)) { renewal_approval_banner(on_approve = {}) }
    }

    @Test
    fun decline_notices() = shoot("asd_277_decline_notices") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(
                "insufficient_funds", "expired_card", "card_details", "card_not_supported",
                "authentication_required", "try_again", "limit_exceeded", "contact_bank",
            ).forEach { card_decline_notice(it) }
        }
    }

    @Test
    fun yearly_switch() = shoot("asd_281_yearly_switch_card") {
        Column(Modifier.padding(16.dp)) {
            yearly_switch_card(
                offer = YearlySwitchOffer("star", 299, 2899, 689),
                currency = "usd",
                enabled = true,
                on_switch = {},
            )
        }
    }

    @Test
    fun alias_limit() = shoot("asd_275_alias_limit_card") {
        Column(Modifier.padding(16.dp)) {
            alias_plan_usage_card(
                used = 5,
                limit = 5,
                on_create = {},
                on_upgrade = {},
                upgrade_hint = AliasUpgradeHint("Star", 15),
                on_limit_reached = {},
            )
        }
    }
}
