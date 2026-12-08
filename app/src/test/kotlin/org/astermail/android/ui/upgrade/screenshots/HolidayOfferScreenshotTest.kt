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

package org.astermail.android.ui.upgrade.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.billing.AvailablePlan
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.upgrade.HOLIDAY_MONTHLY
import org.astermail.android.ui.upgrade.HOLIDAY_YEARLY
import org.astermail.android.ui.upgrade.HolidayOfferContent
import org.astermail.android.ui.upgrade.SPECIAL_OFFER_CARD_MAX_WIDTH
import org.astermail.android.ui.upgrade.SPECIAL_OFFER_CARD_SHAPE
import org.astermail.android.ui.upgrade.SpecialOfferCloseButton
import org.astermail.android.ui.upgrade.holiday_includes_for
import org.astermail.android.ui.upgrade.holiday_offer_ui
import org.astermail.android.ui.upgrade.holiday_plan_row
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi", application = Application::class)
class HolidayOfferScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private val gib = 1024L * 1024 * 1024

    private val plans = listOf(
        AvailablePlan(code = "star", name = "Star", storage_limit_bytes = 15 * gib, max_email_aliases = 50, max_custom_domains = 5),
        AvailablePlan(code = "nova", name = "Nova", storage_limit_bytes = 500 * gib, max_email_aliases = -1, max_custom_domains = 30),
        AvailablePlan(code = "supernova", name = "Supernova", storage_limit_bytes = 5120 * gib, max_email_aliases = -1, max_custom_domains = -1),
        AvailablePlan(code = "duo", name = "Duo", storage_limit_bytes = 500 * gib, max_email_aliases = -1, max_custom_domains = 30),
        AvailablePlan(code = "family", name = "Family", storage_limit_bytes = 5120 * gib, max_email_aliases = -1, max_custom_domains = -1),
    ).associateBy { it.code }

    private val ends_at: Instant = Instant.now().plus(Duration.ofDays(27).plusHours(15).plusMinutes(30))

    private val yearly_rows = listOf(
        holiday_plan_row("star", "Star", "$28.99", "$17.39", true),
        holiday_plan_row("nova", "Nova", "$86.99", "$52.19", true),
        holiday_plan_row("supernova", "Supernova", "$173.99", "$104.39", true),
        holiday_plan_row("duo", "Duo", "$119.99", "$71.99", true),
        holiday_plan_row("family", "Family", "$263.99", "$158.39", true),
    )

    private val monthly_rows = listOf(
        holiday_plan_row("star", "Star", "$2.99", "", false, uncovered = true),
        holiday_plan_row("nova", "Nova", "$8.99", "$5.39", true),
        holiday_plan_row("supernova", "Supernova", "$17.99", "$10.79", true),
        holiday_plan_row("duo", "Duo", "$11.99", "$7.19", true),
        holiday_plan_row("family", "Family", "$26.99", "$16.19", true),
    )

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/holiday").apply { mkdirs() }

    private fun shoot(name: String, scroll: ScrollState? = null, content: @Composable (ScrollState?) -> Unit) {
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xE6000000))
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = SPECIAL_OFFER_CARD_MAX_WIDTH)
                                .fillMaxWidth()
                                .clip(SPECIAL_OFFER_CARD_SHAPE)
                                .background(AsterMaterial.colors.bg_card),
                        ) {
                            content(scroll)
                            SpecialOfferCloseButton(enabled = true, onClick = {}, modifier = Modifier.align(Alignment.TopEnd), over_photo = true)
                        }
                    }
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
        if (scroll != null) {
            compose_rule.runOnIdle { runBlocking { scroll.scrollTo(scroll.maxValue) } }
            compose_rule.mainClock.advanceTimeBy(500)
        }
        val bitmap = compose_rule.runOnIdle {
            val view = requireNotNull(root).rootView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        File(out_dir(), "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Composable
    private fun sheet(interval: String, scroll: ScrollState?, plan_code: String = "nova") {
        val plan = plans.getValue(plan_code)
        val ui = holiday_offer_ui(
            plan_code = plan_code,
            plan_name = plan.name,
            percent_off = 40,
            months = 12,
            interval = interval,
            rows = if (interval == HOLIDAY_YEARLY) yearly_rows else monthly_rows,
            includes = holiday_includes_for(plan_code, plan),
            ends_at = ends_at,
        )
        if (scroll != null) {
            HolidayOfferContent(ui, {}, {}, {}, {}, scroll_state = scroll)
        } else {
            HolidayOfferContent(ui, {}, {}, {}, {})
        }
    }

    @Test
    fun holiday_01_yearly() = shoot("holiday_01_yearly") { sheet(HOLIDAY_YEARLY, it) }

    @Test
    fun holiday_02_monthly() = shoot("holiday_02_monthly") { sheet(HOLIDAY_MONTHLY, it) }

    @Test
    fun holiday_03_scrolled() = shoot("holiday_03_scrolled", ScrollState(0)) { sheet(HOLIDAY_YEARLY, it) }

    @Test
    fun holiday_04_supernova() = shoot("holiday_04_supernova") { sheet(HOLIDAY_YEARLY, it, "supernova") }

    @Test
    fun holiday_05_large_text() = shoot("holiday_05_large_text") {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, 1.6f)) {
            sheet(HOLIDAY_MONTHLY, it, "supernova")
        }
    }
}
