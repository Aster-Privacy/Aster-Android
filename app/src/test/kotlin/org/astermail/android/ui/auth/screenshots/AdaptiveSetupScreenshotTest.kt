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

package org.astermail.android.ui.auth.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import org.astermail.android.api.billing.AvailablePlan
import org.astermail.android.api.billing.AvailablePlansResponse
import org.astermail.android.api.billing.BillingApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.billing.BillingViewModel
import org.astermail.android.storage.PreferencesCacheStore
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.auth.RegisterPasswordStep
import org.astermail.android.ui.auth.RegisterPlanStep
import org.astermail.android.ui.auth.RegisterGeneratingStep
import org.astermail.android.ui.auth.RegisterRecoveryStep
import org.astermail.android.ui.auth.RegisterUsernameStep
import org.astermail.android.ui.auth.remember_register_flow_state
import org.astermail.android.auth.mail_provider
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import androidx.compose.ui.res.stringResource
import org.astermail.android.R
import org.astermail.android.api.mail.MailItem
import org.astermail.android.mail.InboxItem
import org.astermail.android.mail.scheduled_message_content
import org.astermail.android.ui.mail.ScheduledBodyState
import org.astermail.android.ui.mail.scheduled_message_page
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import org.astermail.android.settings.SettingsViewModel
import org.junit.Assert.assertEquals
import org.astermail.android.ui.auth.custom_alias_form
import org.astermail.android.ui.auth.bring_mail_content
import org.astermail.android.ui.auth.bring_mail_progress
import org.astermail.android.ui.auth.RegisterSourceStep
import org.astermail.android.ui.auth.onboarding_header
import org.astermail.android.ui.auth.setup_mail_choices
import org.astermail.android.ui.auth.setup_mail_content
import org.astermail.android.ui.common.page_surface
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h1100dp-xxhdpi", application = Application::class)
class AdaptiveSetupScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private fun shoot(name: String, before: () -> Unit = {}, header: Boolean = true, content: @Composable () -> Unit) {
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().page_surface(AsterMaterial.colors)) {
                    Column(Modifier.fillMaxSize().systemBarsPadding()) {
                        if (header) onboarding_header(show_back = false, on_back = {})
                        content()
                    }
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
        before()
        val bitmap = compose_rule.runOnIdle {
            val view = requireNotNull(root).rootView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/adaptive").apply { mkdirs() }
        File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun scheduled_item() = InboxItem(
        id = "s1",
        thread_token = null,
        thread_message_count = 1,
        sender_name = "Lucas",
        sender_email = "lucas@aster.me",
        subject = "Notes from Thursday",
        preview = "",
        timestamp = "2027-01-05T09:00:00Z",
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = "s1", item_type = "scheduled", send_status = "pending"),
        to_addresses = listOf("sam@example.com"),
    )

    @Test
    fun scheduled_message() = shoot("10_scheduled_message", header = false, before = {
        compose_rule.onNodeWithText("Notes from Thursday").assertExists()
        compose_rule.onNodeWithText("alex@example.com").assertExists()
    }) {
        scheduled_message_page(
            item = scheduled_item(),
            body_state = ScheduledBodyState.Ready(
                scheduled_message_content(
                    org.json.JSONObject(
                        """{"to_recipients":["sam@example.com"],"cc_recipients":["alex@example.com"],"body":"Hi Sam,\n\nHere are my notes from Thursday."}""",
                    ),
                ),
            ),
            on_back = {},
            on_menu = {},
            on_retry = {},
            body_view = { html ->
                androidx.compose.material3.Text(
                    text = androidx.core.text.HtmlCompat.fromHtml(html, 0).toString().trim(),
                    color = AsterMaterial.colors.text_primary,
                )
            },
        )
    }

    @Test
    fun source() = shoot("5_where_from") {
        RegisterSourceStep(on_pick = {}, on_new = {})
    }

    @Test
    fun source_other_focuses_the_box_and_done_sends_the_address() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val events = mutableListOf<String>()
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.fillMaxSize()) {
                    RegisterSourceStep(
                        on_pick = { events.add(it.name) },
                        on_new = {},
                        on_address = { events.add(it) },
                    )
                }
            }
        }
        compose_rule.onNode(hasSetTextAction()).assertDoesNotExist()
        compose_rule.onNodeWithText(context.getString(R.string.setup_source_other)).performScrollTo().performClick()
        compose_rule.waitForIdle()
        compose_rule.onNode(hasSetTextAction()).assertIsFocused()
        compose_rule.onNode(hasSetTextAction()).performTextInput("lucas@gmail.com ")
        compose_rule.onNode(hasSetTextAction()).performImeAction()
        compose_rule.waitForIdle()
        assertEquals(listOf("lucas@gmail.com", "gmail"), events)
    }

    @Test
    fun transfer_gmail() = shoot("6_transfer_gmail") { transfer_preview(mail_provider.gmail) }

    @Test
    fun transfer_outlook() = shoot("6_transfer_outlook") { transfer_preview(mail_provider.outlook) }

    @Test
    fun transfer_yahoo() = shoot("6_transfer_yahoo") { transfer_preview(mail_provider.yahoo) }

    @Test
    fun transfer_icloud() = shoot("6_transfer_icloud") { transfer_preview(mail_provider.icloud) }

    @Test
    fun transfer_proton() = shoot("6_transfer_proton") { transfer_preview(mail_provider.proton) }

    @Test
    fun transfer_other() = shoot("6_transfer_other") { transfer_preview(mail_provider.other) }

    @Test
    fun transfer_connecting() = shoot("6_transfer_connecting") { transfer_preview(mail_provider.gmail, typed = true, is_busy = true) }

    @Test
    fun transfer_wrong_password() = shoot("6_transfer_wrong_password") { transfer_preview(mail_provider.gmail, typed = true, password_error = R.string.setup_bring_password_refused) }

    @Test
    fun transfer_starting() = shoot("6_transfer_starting") { transfer_preview(mail_provider.gmail, progress = bring_mail_progress("Starting your import", null)) }

    @Test
    fun transfer_progress() = shoot("6_transfer_progress") { transfer_preview(mail_provider.gmail, progress = bring_mail_progress("Importing 3,120 of 8,450 emails", 0.37f)) }

    @Test
    fun transfer_done() = shoot("6_transfer_done") { transfer_preview(mail_provider.gmail, progress = bring_mail_progress("Your import has completed", 1f, true)) }

    @Composable
    private fun transfer_preview(
        provider: mail_provider,
        typed: Boolean = false,
        is_busy: Boolean = false,
        error: Int? = null,
        progress: bring_mail_progress? = null,
        page: Int? = 9,
        only_new: Boolean? = false,
        on_mode: (Boolean?) -> Unit = {},
        password_error: Int? = null,
    ) {
        bring_mail_content(
            provider = provider,
            email = if (typed) "lucas@gmail.com" else "",
            password = if (typed) "abcdefghijklmnop" else "",
            is_busy = is_busy,
            error = error?.let { stringResource(it) },
            progress = progress,
            on_email = {},
            on_password = {},
            on_create_password = {},
            on_connect = {},
            on_cancel = null,
            on_file = {},
            on_change_provider = {},
            on_done = {},
            initial_page = page,
            only_new = only_new,
            on_mode = on_mode,
            password_error = password_error?.let { stringResource(it) },
        )
    }

    @Test
    fun transfer_new_mail_only() = shoot("6_transfer_new_mail_only") { transfer_preview(mail_provider.gmail, only_new = true) }

    @Test
    fun transfer_new_mail_only_never_promises_a_copy() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shoot(
            name = "6_transfer_new_mail_only_progress",
            before = {
                compose_rule.onNodeWithText(context.getString(R.string.setup_bring_connect, "Gmail")).assertExists()
                compose_rule.onNodeWithText(context.getString(R.string.setup_bring_title)).assertDoesNotExist()
                compose_rule.onNodeWithText(context.getString(R.string.setup_bring_started)).assertDoesNotExist()
                compose_rule.onNodeWithText("Starting your import").assertDoesNotExist()
            },
        ) {
            transfer_preview(
                mail_provider.gmail,
                progress = bring_mail_progress("Starting your import", null),
                only_new = true,
            )
        }
    }

    @Test
    fun an_uploaded_file_still_reads_as_a_copy_after_new_mail_only() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shoot(
            name = "6_transfer_new_mail_only_upload",
            before = {
                compose_rule.onNodeWithText(context.getString(R.string.setup_bring_title)).assertExists()
                compose_rule.onNodeWithText("Uploading your file").assertExists()
            },
        ) {
            transfer_preview(
                mail_provider.gmail,
                progress = bring_mail_progress("Uploading your file", 0.4f, is_upload = true),
                only_new = true,
            )
        }
    }

    @Test
    fun guide_gmail_1() = shoot("5_guide_gmail_1") { transfer_preview(mail_provider.gmail, page = 0) }

    @Test
    fun guide_gmail_2() = shoot("5_guide_gmail_2") { transfer_preview(mail_provider.gmail, page = 1) }

    @Test
    fun guide_yahoo() = shoot("5_guide_yahoo") { transfer_preview(mail_provider.yahoo, page = 0) }

    @Test
    fun guide_icloud() = shoot("5_guide_icloud") { transfer_preview(mail_provider.icloud, page = 0) }

    @Test
    fun guide_proton() = shoot("5_guide_proton") { transfer_preview(mail_provider.proton, page = 0) }

    @Test
    fun guide_other() = shoot("5_guide_other") { transfer_preview(mail_provider.other, page = 0) }

    @Test
    fun guide_leads_to_the_form_and_back() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val next = context.getString(R.string.setup_guide_next)
        val show = context.getString(R.string.setup_guide_show)
        val known = context.getString(R.string.setup_guide_skip)
        val connect = context.getString(R.string.setup_bring_connect, "Gmail")
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.fillMaxSize()) { transfer_preview(mail_provider.gmail, page = 0) }
            }
        }
        compose_rule.onNodeWithText(connect).assertDoesNotExist()
        repeat(2) { compose_rule.onNodeWithText(next).performScrollTo().performClick() }
        compose_rule.onNodeWithText(connect).assertExists()
        compose_rule.onNodeWithText(show).performScrollTo().performClick()
        compose_rule.onNodeWithText(connect).assertDoesNotExist()
        compose_rule.onNodeWithText(known).performScrollTo().performClick()
        compose_rule.onNodeWithText(connect).assertExists()
    }

    @Test
    fun fixing_a_refused_password_after_going_back_stays_on_the_form() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val connect = context.getString(R.string.setup_bring_connect, "Gmail")
        var only_new by mutableStateOf<Boolean?>(false)
        var refused by mutableStateOf<Int?>(R.string.setup_bring_password_refused)
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.fillMaxSize()) {
                    transfer_preview(
                        mail_provider.gmail,
                        typed = true,
                        only_new = only_new,
                        on_mode = { only_new = it },
                        password_error = refused,
                    )
                }
            }
        }
        compose_rule.onNodeWithText(context.getString(R.string.setup_guide_show)).performScrollTo().performClick()
        compose_rule.onNodeWithText(context.getString(R.string.back)).performScrollTo().performClick()
        compose_rule.onNodeWithText(context.getString(R.string.setup_mode_all)).performClick()
        compose_rule.onNodeWithText(connect).assertExists()

        compose_rule.runOnIdle { refused = null }
        compose_rule.waitForIdle()
        compose_rule.onNodeWithText(connect).assertExists()
    }

    @Test
    fun password_empty() = shoot("2_password_empty") { password_preview("", "") }

    @Test
    fun setup_mail() = shoot("8_set_up_mail") { setup_page() }

    @Composable
    private fun setup_page(on_add_alias: (String) -> Unit = {}, on_save: () -> Unit = {}) {
        setup_mail_content(
            display_name = "Lucas Findley",
            on_display_name = {},
            choices = setup_mail_choices(),
            on_change = {},
            aliases = listOf("lucas.shop@aster.me", "lucas.news@aster.me", "lucas.signup@aster.me"),
            chosen = listOf("lucas.shop@aster.me"),
            on_toggle_alias = {},
            on_add_alias = on_add_alias,
            check_alias = { _, _ -> SettingsViewModel.AliasAvailability.Available },
            domains = alias_domains,
            start_domain = "aster.me",
            on_save = on_save,
            on_skip = {},
        )
    }

    private val alias_domains = listOf("aster.me", "astermail.org")

    private fun alias_form(
        result: SettingsViewModel.AliasAvailability = SettingsViewModel.AliasAvailability.Available,
        on_add: (String) -> Unit = {},
    ): @Composable () -> Unit = {
        custom_alias_form(
            domains = alias_domains,
            start_domain = "aster.me",
            taken = emptyList(),
            check_alias = { _, _ -> result },
            on_cancel = {},
            on_add = on_add,
        )
    }

    @Test
    fun alias_own() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shoot(
            name = "8_alias_own",
            before = {
                compose_rule.onNodeWithText(context.getString(R.string.setup_alias_own)).performScrollTo()
                compose_rule.mainClock.advanceTimeBy(1_000)
                compose_rule.mainClock.autoAdvance = true
                compose_rule.onNodeWithText(context.getString(R.string.setup_alias_own)).performClick()
                compose_rule.waitUntil(5_000) {
                    compose_rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 2
                }
                compose_rule.mainClock.autoAdvance = false
                compose_rule.onAllNodes(hasSetTextAction())[1].performTextInput("lucas.travel")
                compose_rule.mainClock.advanceTimeBy(1_500)
                compose_rule.onNodeWithText(context.getString(R.string.add)).performScrollTo()
                compose_rule.mainClock.advanceTimeBy(500)
            },
        ) { setup_page() }
    }

    @Test
    fun continue_adds_the_typed_alias_before_saving() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val added = mutableListOf<String>()
        var saves = 0
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.fillMaxSize()) {
                    setup_page(on_add_alias = { added.add(it) }, on_save = { saves += 1 })
                }
            }
        }
        val next = compose_rule.onNodeWithText(context.getString(R.string.setup_mail_continue))
        compose_rule.onNodeWithText(context.getString(R.string.setup_alias_own)).performScrollTo().performClick()
        compose_rule.waitUntil(5_000) {
            compose_rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 2
        }
        compose_rule.onAllNodes(hasSetTextAction())[1].performTextInput("lucas.travel")
        compose_rule.waitForIdle()
        next.performScrollTo().performClick()
        compose_rule.waitUntil(5_000) { added.isNotEmpty() }
        compose_rule.waitForIdle()
        assertEquals(listOf("lucas.travel@aster.me"), added)
        assertEquals(0, saves)

        next.performScrollTo().performClick()
        compose_rule.waitForIdle()
        assertEquals(listOf("lucas.travel@aster.me"), added)
        assertEquals(1, saves)
    }

    @Test
    fun alias_that_is_taken_cannot_be_added() {
        val sent = mutableListOf<String>()
        var add = ""
        var taken = ""
        compose_rule.setContent {
            add = stringResource(R.string.add)
            taken = stringResource(R.string.setup_alias_taken)
            AsterTheme(use_dark_theme = dark) {
                alias_form(SettingsViewModel.AliasAvailability.Taken) { sent.add(it) }()
            }
        }
        compose_rule.onNode(hasSetTextAction()).performTextInput("lucas.shop")
        compose_rule.mainClock.advanceTimeBy(1_000)
        compose_rule.onNodeWithText(taken).assertExists()
        compose_rule.onNodeWithText(add).performClick()
        compose_rule.waitForIdle()
        assertEquals(emptyList<String>(), sent)
    }

    @Test
    fun a_short_alias_keeps_the_same_hint_after_it_is_refused() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val message = context.getString(R.string.create_alias_too_short)
        val hint = message.removeSuffix(".")
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) { alias_form()() }
        }
        compose_rule.onNode(hasSetTextAction()).performTextInput("ab")
        compose_rule.waitForIdle()
        compose_rule.onNodeWithText(hint).assertExists()
        compose_rule.onNode(hasSetTextAction()).performImeAction()
        compose_rule.waitForIdle()
        compose_rule.onNodeWithText(hint).assertExists()
        compose_rule.onNodeWithText(message).assertDoesNotExist()
    }

    @Test
    fun which_mail() = shoot("5_which_mail") {
        transfer_preview(mail_provider.gmail, page = null, only_new = null)
    }

    @Test
    fun which_mail_comes_before_the_guide() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val picked = mutableListOf<Boolean?>()
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.fillMaxSize()) {
                    transfer_preview(mail_provider.gmail, page = null, only_new = null, on_mode = { picked.add(it) })
                }
            }
        }
        compose_rule.onNodeWithText(context.getString(R.string.setup_guide_next)).assertDoesNotExist()
        compose_rule.onNodeWithText(context.getString(R.string.setup_mode_new)).performClick()
        compose_rule.onNodeWithText(context.getString(R.string.setup_mode_all)).performClick()
        assertEquals(listOf<Boolean?>(true, false), picked)
    }

    @Test
    fun alias_own_uses_the_picked_domain() {
        val sent = mutableListOf<String>()
        var add = ""
        compose_rule.setContent {
            add = stringResource(R.string.add)
            AsterTheme(use_dark_theme = dark) { alias_form(on_add = { sent.add(it) })() }
        }
        compose_rule.onNode(hasSetTextAction()).performTextInput("Lucas.Travel")
        compose_rule.onNodeWithText("@aster.me").performClick()
        compose_rule.onNodeWithText("@astermail.org").performClick()
        compose_rule.onNodeWithText(add).performClick()
        compose_rule.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("lucas.travel@astermail.org"), sent)
    }

    @Test
    fun password_partial() = shoot("2_password_partial") { password_preview("aster2024", "") }

    @Test
    fun password_good() = shoot("3_password_good") { password_preview("Correct-horse-battery-7", "Correct-horse-battery-7") }

    @Composable
    private fun password_preview(password: String, confirm: String) {
        val state = remember_register_flow_state()
        state.password.value = password
        state.confirm_password.value = confirm
        RegisterPasswordStep(state = state, error_message = null, is_loading = false, on_next = {}, on_sign_in = {})
    }

    @Test
    fun plans() {
        val api = mockk<BillingApi>(relaxed = true)
        coEvery { api.get_available_plans() } returns AvailablePlansResponse(
            plans = listOf(
                AvailablePlan(id = "star", code = "star", storage_limit_bytes = 50 * 1_073_741_824L, max_email_aliases = 15, max_custom_domains = 5, name = "Star", price_cents = 299, yearly_price_cents = 2899),
                AvailablePlan(id = "nova", code = "nova", storage_limit_bytes = 500 * 1_073_741_824L, max_email_aliases = -1, max_custom_domains = 30, name = "Nova", price_cents = 899, yearly_price_cents = 8699),
                AvailablePlan(id = "supernova", code = "supernova", storage_limit_bytes = 5120 * 1_073_741_824L, max_email_aliases = -1, max_custom_domains = -1, name = "Supernova", price_cents = 1799, yearly_price_cents = 17399),
            ),
        )
        val auth = mockk<AuthRepository>(relaxed = true)
        every { auth.active_account_id } returns MutableStateFlow("user1")
        val view_model = BillingViewModel(
            ApplicationProvider.getApplicationContext(),
            api,
            auth,
            PreferencesCacheStore(null),
            SessionKeyStore(null),
        )
        shoot("9_plans") { RegisterPlanStep(on_continue = {}, billing_vm = view_model) }
    }

    @Test
    fun address() = shoot("1_address") {
        val state = remember_register_flow_state()
        state.username.value = "lucas.findley"
        state.display_name.value = "Lucas Findley"
        state.email_domain.value = "aster.me"
        RegisterUsernameStep(
            state = state,
            domain_options = listOf("aster.me", "astermail.org", "aster.cx"),
            error_message = null,
            on_next = {},
            on_sign_in = {},
        )
    }

    @Test
    fun address_taken() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val message = context.getString(R.string.error_username_taken)
        shoot(
            name = "1_address_taken",
            before = {
                compose_rule.onNodeWithText(message.removeSuffix(".")).assertExists()
                compose_rule.onNodeWithText(message).assertDoesNotExist()
            },
        ) {
            val state = remember_register_flow_state()
            state.username.value = "lucas.findley"
            state.email_domain.value = "aster.me"
            RegisterUsernameStep(
                state = state,
                domain_options = listOf("aster.me", "astermail.org"),
                error_message = message,
                on_next = {},
                on_sign_in = {},
            )
        }
    }

    @Test
    fun creating_account() = shoot("4_creating_account") { RegisterGeneratingStep(initial_stage = 1) }

    @Test
    fun recovery_codes() = shoot("7_recovery_codes") {
        RegisterRecoveryStep(
            codes = listOf("ASTER-7KQ2-M9XD-4HTP-WN3C", "ASTER-R3WN-8VCF-2LZA-K7PT", "ASTER-P6JY-1QBG-5MSE-V2HR", "ASTER-D4TK-9ARU-7NXH-B6QF"),
            account_email = "lucas.findley@aster.me",
            on_continue = {},
        )
    }

    @Test
    fun recovery_codes_loading() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shoot(
            name = "7_recovery_codes_loading",
            before = {
                compose_rule.onNodeWithText(context.getString(R.string.error_generic)).assertDoesNotExist()
                compose_rule.onNodeWithText(context.getString(R.string.continue_action)).assertDoesNotExist()
            },
        ) { RegisterRecoveryStep(codes = emptyList(), on_continue = {}) }
    }

    @Test
    fun recovery_codes_failed() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        var reloads = 0
        shoot(
            name = "7_recovery_codes_failed",
            before = {
                compose_rule.onNodeWithText(context.getString(R.string.error_generic)).assertExists()
                compose_rule.onNodeWithText(context.getString(R.string.retry)).performScrollTo().performClick()
                compose_rule.mainClock.advanceTimeBy(500)
            },
        ) { RegisterRecoveryStep(codes = emptyList(), load_failed = true, on_reload = { reloads += 1 }, on_continue = {}) }
        assertEquals(1, reloads)
    }

    @Test
    fun recovery_email() = shoot("7_recovery_email") { recovery_email_page() }

    @Test
    fun recovery_email_required() = shoot("7_recovery_email_required") { recovery_email_page(required = true) }

    @Test
    fun recovery_email_sent() = shoot("7_recovery_email_sent") { recovery_email_page(sent = true) }

    @Test
    fun address_too_short() = shoot("1_address_too_short") {
        val state = remember_register_flow_state()
        state.username.value = "x"
        state.display_name.value = "X"
        state.email_domain.value = "aster.me"
        RegisterUsernameStep(
            state = state,
            domain_options = listOf("aster.me", "astermail.org"),
            error_message = null,
            on_next = {},
            on_sign_in = {},
        )
    }

    @androidx.compose.runtime.Composable
    private fun recovery_email_page(required: Boolean = false, sent: Boolean = false) {
        val state = remember_register_flow_state()
        state.recovery_email.value = "lucas@example.com"
        state.recovery_email_required.value = required
        if (sent) state.saved_recovery_email.value = "lucas@example.com"
        org.astermail.android.ui.auth.RegisterRecoveryEmailStep(
            state = state,
            error_message = null,
            is_saving = false,
            check_verified = { false },
            on_resend = { true },
            on_edit = {},
            on_continue = {},
            on_done = {},
        )
    }
}
