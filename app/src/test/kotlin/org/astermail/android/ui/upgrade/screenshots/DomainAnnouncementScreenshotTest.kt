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
package org.astermail.android.ui.upgrade.screenshots

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.R
import org.astermail.android.api.account.NewDomainMove
import org.astermail.android.api.account.PrimaryAddressApi
import org.astermail.android.api.account.PrimaryAddressAvailabilityResponse
import org.astermail.android.api.account.PrimaryAddressEligibilityResponse
import org.astermail.android.api.account.PrimaryAddressStartResponse
import org.astermail.android.api.auth.UserInfo
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.api.settings.SubscriptionInfo
import org.astermail.android.api.settings.SubscriptionPlanNested
import org.astermail.android.auth.AuthRepository
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.settings.PrimaryAddressViewModel
import org.astermail.android.settings.SettingsUiState
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.primary_address_eligibility_cache
import org.astermail.android.settings.primary_address_reason_plan
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.upgrade.SpecialOfferState
import org.astermail.android.ui.upgrade.SpecialOfferViewModel
import org.astermail.android.ui.upgrade.domain_announcement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class DomainAnnouncementScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val owner = UUID.randomUUID().toString()
    private val api = mockk<PrimaryAddressApi>(relaxed = true)
    private val auth = mockk<AuthRepository>(relaxed = true)
    private val key_store = mockk<SessionKeyStore>(relaxed = true)
    private var root: View? = null
    private var offer_shown = false
    private lateinit var settings: SettingsViewModel
    private var plans_opened = false

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun prefs() = context.getSharedPreferences("domain_announcement", Context.MODE_PRIVATE)
    private val title get() = text(R.string.announcement_new_domain_title)

    @Before
    fun setup() {
        primary_address_eligibility_cache.memo.clear()
        every { key_store.get_user_id() } returns owner
        coEvery { auth.derive_password_hash_b64(any()) } returns "hash"
        coEvery { api.check_availability(any()) } returns PrimaryAddressAvailabilityResponse(available = true)
        coEvery { api.start(any()) } returns PrimaryAddressStartResponse()
        serve(predates = true)
    }

    @After
    fun teardown() {
        primary_address_eligibility_cache.memo.clear()
    }

    private fun serve(predates: Boolean) {
        coEvery { api.get_eligibility() } returns PrimaryAddressEligibilityResponse(
            eligible = false,
            reason = primary_address_reason_plan,
            current_address = "robin.lee@astermail.org",
            new_domain_move = NewDomainMove("aster.me", "robin.lee@aster.me", true),
            predates_new_domain = predates,
        )
    }

    private fun show(plan: String = "free", inbox: Boolean = true, seen_elsewhere: Boolean = false) {
        settings = mockk<SettingsViewModel>(relaxed = true)
        every { settings.signature_multi } returns MutableStateFlow(false)
        every { settings.state } returns MutableStateFlow(
            SettingsUiState(
                user = UserInfo(user_id = owner, email = "robin.lee@astermail.org", display_name = "Robin Lee"),
                subscription = SubscriptionInfo(plan = SubscriptionPlanNested(code = plan)),
                preferences = UserPreferences(new_domain_announcement_seen = seen_elsewhere),
                preferences_authoritative = true,
            ),
        )
        val offer = mockk<SpecialOfferViewModel>(relaxed = true)
        every { offer.state } returns MutableStateFlow(SpecialOfferState())
        val vm = PrimaryAddressViewModel(
            context,
            api,
            auth,
            key_store,
            org.astermail.android.settings.pending_primary_address_store(context),
        )
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().page_surface(AsterMaterial.colors)) {
                    domain_announcement(
                        owner = owner,
                        inbox = inbox,
                        settings = settings,
                        vm = vm,
                        offer_vm = offer,
                        on_plans = { plans_opened = true },
                        offer_host = { offer_shown = true },
                    )
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(2_000)
        compose_rule.waitForIdle()
    }

    @Test
    fun a_window_closed_on_another_device_stays_closed_here() {
        show(seen_elsewhere = true)
        compose_rule.onAllNodesWithText(title).assertCountEquals(0)
        assertTrue(prefs().getBoolean(owner, false))
    }

    @Test
    fun showing_the_window_is_saved_for_other_devices() {
        show()
        io.mockk.verify { settings.save_preferences(match { it.new_domain_announcement_seen }) }
    }

    private fun save(name: String) {
        compose_rule.waitForIdle()
        val bitmap = compose_rule.runOnIdle {
            val page = requireNotNull(root).rootView
            Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also { target ->
                val canvas = Canvas(target)
                page.draw(canvas)
                val dialog = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }?.window?.decorView
                if (dialog != null) {
                    canvas.drawColor(Color.argb(110, 0, 0, 0))
                    canvas.translate((page.width - dialog.width) / 2f, (page.height - dialog.height) / 2f)
                    dialog.draw(canvas)
                }
            }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/domain").apply { mkdirs() }
        File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun button(id: Int) = compose_rule.onNode(hasText(text(id)) and hasClickAction())

    private fun wait_for(value: String) = compose_rule.waitUntil(10_000) {
        compose_rule.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()
    }

    private fun assert_hidden() {
        assertTrue(compose_rule.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun free_plan_shows_once_and_can_be_dismissed() {
        show()
        compose_rule.onNodeWithText(title).assertIsDisplayed()
        assertTrue(prefs().getBoolean(owner, false))
        save("01_popup_free_plan")
        button(R.string.upgrade_not_now).performScrollTo()
        save("02_popup_free_plan_bottom")
        button(R.string.upgrade_not_now).performClick()
        compose_rule.waitForIdle()
        assert_hidden()
        assertFalse(offer_shown)
    }

    @Test
    fun free_plan_opens_plans() {
        show()
        button(R.string.upgrade_view_plans).performScrollTo().performClick()
        compose_rule.waitForIdle()
        assertTrue(plans_opened)
        assert_hidden()
    }

    @Test
    fun paid_plan_offers_no_upgrade() {
        show(plan = "nova")
        button(R.string.done).performScrollTo()
        assertTrue(compose_rule.onAllNodesWithText(text(R.string.upgrade_view_plans)).fetchSemanticsNodes().isEmpty())
        save("03_popup_paid_plan_bottom")
    }

    @Test
    fun switched_off_on_the_server_stays_hidden() {
        serve(predates = false)
        show()
        assert_hidden()
        assertFalse(prefs().getBoolean(owner, false))
        assertEquals(org.astermail.android.BuildConfig.SPECIAL_OFFER, offer_shown)
    }

    @Test
    fun failed_request_stays_hidden() {
        coEvery { api.get_eligibility() } throws IOException("offline")
        show()
        assert_hidden()
        assertFalse(prefs().getBoolean(owner, false))
    }

    @Test
    fun already_seen_stays_hidden() {
        prefs().edit().putBoolean(owner, true).commit()
        show()
        assert_hidden()
        coVerify(exactly = 0) { api.get_eligibility() }
    }

    @Test
    fun outside_the_inbox_stays_hidden() {
        show(inbox = false)
        assert_hidden()
        coVerify(exactly = 0) { api.get_eligibility() }
    }

    @Test
    fun change_address_walks_to_the_code_step() {
        show()
        button(R.string.announcement_new_domain_move_action).performScrollTo().performClick()
        compose_rule.waitForIdle()
        save("04_change_address_start")
        val hidden = text(R.string.address_change_keep_old_body)
        compose_rule.onAllNodesWithText(hidden, substring = true).assertCountEquals(0)
        compose_rule.onAllNodesWithContentDescription(text(R.string.info))[0].performScrollTo().performClick()
        compose_rule.waitForIdle()
        compose_rule.onNodeWithText(hidden, substring = true).assertExists()
        button(R.string.got_it).performClick()
        compose_rule.waitForIdle()
        compose_rule.onAllNodesWithText(hidden, substring = true).assertCountEquals(0)
        button(R.string.continue_action).performClick()
        wait_for(text(R.string.address_change_pick_title))
        compose_rule.mainClock.advanceTimeBy(1_000)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        compose_rule.waitForIdle()
        save("05_change_address_pick")
        button(R.string.continue_action).performClick()
        wait_for(text(R.string.address_change_review_title))
        button(R.string.continue_action).assertIsNotEnabled()
        compose_rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("robin.lee@aster.me")
        compose_rule.mainClock.advanceTimeBy(1_000)
        compose_rule.waitForIdle()
        val field = compose_rule.onNodeWithTag("address_change_confirm", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(field.size.height.toFloat(), field.boundsInRoot.height, 1f)
        save("06_change_address_review")
        button(R.string.continue_action).performClick()
        wait_for(text(R.string.address_change_password_title))
        compose_rule.onNode(hasSetTextAction()).performTextInput("Winter-Lantern-42")
        save("07_change_address_password")
        button(R.string.continue_action).performClick()
        wait_for(text(R.string.address_change_code_title))
        save("08_change_address_code")
        coVerify(exactly = 1) {
            api.start(match { it.new_local_part == "robin.lee" && it.new_domain == "aster.me" && it.password_hash == "hash" })
        }
    }
}
