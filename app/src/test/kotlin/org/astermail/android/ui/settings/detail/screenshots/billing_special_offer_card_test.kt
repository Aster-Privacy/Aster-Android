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
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.settings.detail.billing_special_offer_card
import org.astermail.android.ui.upgrade.special_offer_theme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h300dp-xxhdpi", application = Application::class)
class BillingSpecialOfferCardTest {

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
    val compose_rule = createComposeRule()

    private fun render(theme: special_offer_theme, percent_off: Int, months: Int, dark: Boolean = false): View? {
        var root: View? = null
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary).padding(16.dp)) {
                    billing_special_offer_card(
                        percent_off = percent_off,
                        months = months,
                        theme = theme,
                        on_open = {},
                    )
                }
            }
        }
        return root
    }

    private fun save(root: View?, name: String) {
        val bitmap = compose_rule.runOnIdle {
            val view = requireNotNull(root).rootView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/offer_card").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun holiday_card_shows_the_live_campaign_terms() {
        val root = render(special_offer_theme.holiday, 40, 12)

        compose_rule.onNodeWithText("Holiday offer: 40% off for 12 months").assertExists()
        compose_rule.onNodeWithText("Save 40%").assertExists()
        compose_rule.onNodeWithText("Private mail, half the price").assertDoesNotExist()
        save(root, "billing_offer_card_holiday_light")
    }

    @Test
    fun holiday_card_dark_shows_the_live_campaign_terms() {
        val root = render(special_offer_theme.holiday, 40, 12, dark = true)

        compose_rule.onNodeWithText("Holiday offer: 40% off for 12 months").assertExists()
        save(root, "billing_offer_card_holiday_dark")
    }

    @Test
    fun default_campaign_with_other_terms_shows_server_terms() {
        render(special_offer_theme.legacy, 30, 6)

        compose_rule.onNodeWithText("30% off your first 6 months").assertExists()
        compose_rule.onNodeWithText("Private mail, half the price").assertDoesNotExist()
    }

    @Test
    fun default_campaign_at_fifty_percent_keeps_default_title() {
        render(special_offer_theme.legacy, 50, 12)

        compose_rule.onNodeWithText("Private mail, half the price").assertExists()
    }
}
