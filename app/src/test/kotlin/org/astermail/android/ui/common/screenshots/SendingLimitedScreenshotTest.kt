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

package org.astermail.android.ui.common.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.R
import org.astermail.android.api.SendingLimitBus
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.billing.PlanLimitsUiState
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.contacts.ContactsUiState
import org.astermail.android.contacts.ContactsViewModel
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.imports.ExternalAccountsUiState
import org.astermail.android.imports.ExternalAccountsViewModel
import org.astermail.android.mail.InboxItem
import org.astermail.android.mail.MailViewModel
import org.astermail.android.mail.ThreadUiState
import org.astermail.android.settings.SettingsUiState
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.share.SharePayload
import org.astermail.android.templates.TemplatesUiState
import org.astermail.android.templates.TemplatesViewModel
import org.astermail.android.ui.common.TopToastState
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.common.reset_app_toast
import org.astermail.android.ui.common.app_toast_host
import org.astermail.android.ui.common.sending_limit_dialog_state
import org.astermail.android.ui.common.sending_limit_surface
import org.astermail.android.ui.compose.ComposeScreen
import org.astermail.android.ui.mail.scheduled_actions_sheet
import org.astermail.android.ui.settings.detail.alias_list_row
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class prepared_host_activity : ComponentActivity(), GeneratedComponentManager<Any> {
    private val component: Any by lazy {
        val entry_point = Class.forName("dagger.hilt.android.internal.lifecycle.HiltViewModelFactory\$ActivityCreatorEntryPoint")
        Proxy.newProxyInstance(entry_point.classLoader, arrayOf(entry_point, GeneratedComponent::class.java)) { _, method, _ ->
            if (method.name == "getViewModelKeys") emptyMap<Class<*>, Boolean>() else null
        }
    }

    override fun generatedComponent(): Any = component
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class SendingLimitedScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addOrUpdateActivity(
                ActivityInfo().apply {
                    name = prepared_host_activity::class.java.name
                    packageName = app.packageName
                    theme = R.style.Theme_Aster
                },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createAndroidComposeRule<prepared_host_activity>()

    private var root: View? = null
    private var upgrades = 0

    @Before
    @After
    fun reset() {
        SendingLimitBus.reset()
        sending_limit_dialog_state.is_open = false
        app_toast.dismiss()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
    }

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/sending_limited").apply { mkdirs() }

    private fun window_roots(): List<View> {
        val global_class = Class.forName("android.view.WindowManagerGlobal")
        val global = global_class.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val names = global_class.getMethod("getViewRootNames").invoke(global) as Array<String>
        val get_root = global_class.getMethod("getRootView", String::class.java)
        return names.mapNotNull { get_root.invoke(global, it) as? View }
    }

    private fun show(content: @Composable () -> Unit) {
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary)) { content() }
                sending_limit_surface(on_upgrade = { upgrades++ })
                app_toast_host()
            }
        }
        compose_rule.waitForIdle()
    }

    private fun settle(millis: Long = 900) {
        compose_rule.mainClock.autoAdvance = false
        repeat(3) {
            compose_rule.mainClock.advanceTimeBy(millis / 3)
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        compose_rule.mainClock.advanceTimeBy(millis)
    }

    private fun shoot(name: String) {
        val bitmap = compose_rule.runOnUiThread {
            val main = requireNotNull(root).rootView
            val out = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            main.draw(canvas)
            window_roots().filter { it !== main && it.width > 0 && it.height > 0 }.forEach { view ->
                val params = view.layoutParams as? WindowManager.LayoutParams
                val dim = params?.takeIf { it.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0 }?.dimAmount ?: 0f
                if (dim > 0f) canvas.drawColor(((dim * 255).toInt() shl 24))
                val vertical = (params?.gravity ?: android.view.Gravity.CENTER) and android.view.Gravity.VERTICAL_GRAVITY_MASK
                val top = when (vertical) {
                    android.view.Gravity.TOP -> params?.y?.toFloat() ?: 0f
                    android.view.Gravity.BOTTOM -> (main.height - view.height - (params?.y ?: 0)).toFloat()
                    else -> (main.height - view.height) / 2f
                }
                val save = canvas.save()
                canvas.translate((main.width - view.width) / 2f, top)
                view.draw(canvas)
                canvas.restoreToCount(save)
            }
            out
        }
        val file = File(out_dir(), "${name}_${if (dark) "dark" else "light"}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun prepare(models: Map<Class<out ViewModel>, ViewModel>) {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = models.getValue(modelClass) as T
        }
        val provider = ViewModelProvider(compose_rule.activity.viewModelStore, factory)
        models.keys.forEach { provider[it] }
    }

    private val toast_locales = listOf(
        "en", "ar", "de", "es", "fr", "hi", "it", "ja", "ko", "nl", "pl", "pt", "pt-BR", "ru", "tr", "zh-CN",
    )

    private val alias_rows = listOf(
        AliasInfo(id = "a1", encrypted_local_part = "shopping", domain = "example.com"),
        AliasInfo(id = "a2", encrypted_local_part = "account.help", domain = "example.com", removed_for_safety = true),
        AliasInfo(id = "a3", encrypted_local_part = "newsletters", domain = "example.com", is_enabled = false),
    )

    private fun mail_model() = mockk<MailViewModel>(relaxed = true).also {
        every { it.thread_state } returns MutableStateFlow(ThreadUiState())
        every { it.get_user_email() } returns "alex@example.com"
        coEvery { it.find_unregistered_aster_addresses(any()) } returns emptyList()
        coEvery { it.save_draft(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns Result.success("draft_1")
    }

    private fun open_composer(mail_vm: MailViewModel) {
        val settings_vm = mockk<SettingsViewModel>(relaxed = true)
        every { settings_vm.state } returns MutableStateFlow(
            SettingsUiState(
                aliases = alias_rows,
                aliases_loaded = true,
            ),
        )
        every { settings_vm.preference_save_failures } returns MutableSharedFlow()
        every { settings_vm.signature_multi } returns MutableStateFlow(false)
        every { settings_vm.signature_loaded } returns MutableStateFlow(true)
        every { settings_vm.signatures } returns MutableStateFlow(emptyList())
        every { settings_vm.signature_for(any(), any()) } returns null
        val contacts_vm = mockk<ContactsViewModel>(relaxed = true)
        every { contacts_vm.state } returns MutableStateFlow(ContactsUiState())
        val plan_vm = mockk<PlanLimitsViewModel>(relaxed = true)
        every { plan_vm.state } returns MutableStateFlow(PlanLimitsUiState())
        val templates_vm = mockk<TemplatesViewModel>(relaxed = true)
        every { templates_vm.state } returns MutableStateFlow(TemplatesUiState())
        val external_vm = mockk<ExternalAccountsViewModel>(relaxed = true)
        every { external_vm.state } returns MutableStateFlow(ExternalAccountsUiState())
        prepare(
            mapOf(
                SettingsViewModel::class.java to settings_vm,
                ContactsViewModel::class.java to contacts_vm,
                PlanLimitsViewModel::class.java to plan_vm,
                TemplatesViewModel::class.java to templates_vm,
                ExternalAccountsViewModel::class.java to external_vm,
            ),
        )
        show {
            ComposeScreen(
                on_back = {},
                on_sent = { throw AssertionError("composer closed") },
                shared_mail_vm = mail_vm,
                shared_settings_vm = settings_vm,
                share_payload = SharePayload(
                    to = listOf("sam@example.com"),
                    subject = "Notes from Thursday",
                    body = "Hi Sam,\n\nHere are the notes from Thursday. The next meeting is on the 14th.\n\nAlex",
                ),
            )
        }
        settle()
    }

    @Before
    fun reset_toast() {
        reset_app_toast()
    }

    @Test
    fun composer_keeps_the_draft_and_makes_no_call() {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        val mail_vm = mail_model()
        open_composer(mail_vm)

        compose_rule.onNodeWithContentDescription(text(R.string.send)).performClick()
        settle()

        shoot("composer_toast")
        assertEquals(text(R.string.sending_limited_title), app_toast.state.value?.message)
        assertEquals(text(R.string.upgrade), app_toast.state.value?.undo_label)
        compose_rule.onNodeWithText("Notes from Thursday").assertIsDisplayed()
        compose_rule.onNodeWithText("sam@example.com", substring = true).assertExists()
        coVerify(exactly = 0) { mail_vm.discard_sent_draft(any()) }
        coVerify(exactly = 0) { mail_vm.get_or_create_thread_token(any(), any()) }
    }

    @Test
    fun the_toast_action_opens_the_upgrade_dialog() {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        open_composer(mail_model())
        SendingLimitBus.block_send()
        settle()
        compose_rule.runOnUiThread { app_toast.state.value?.on_undo?.invoke() }
        compose_rule.runOnUiThread { app_toast.dismiss() }
        settle()

        shoot("dialog")
        compose_rule.onNodeWithText(text(R.string.sending_limited_body_upgrade)).assertIsDisplayed()
        compose_rule.onNodeWithText(text(R.string.upgrade_not_now)).assertIsDisplayed()
        compose_rule.onNodeWithText(text(R.string.sending_limited_upgrade_action)).performClick()
        settle()
        assertEquals(1, upgrades)
        assertTrue(!sending_limit_dialog_state.is_open)
    }

    @Test
    fun the_dialog_without_an_upgrade_only_closes() {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = false)
        open_composer(mail_model())
        SendingLimitBus.block_send()
        settle()
        assertEquals(text(R.string.alias_panel_details_title), app_toast.state.value?.undo_label)
        shoot("composer_toast_no_upgrade")
        compose_rule.runOnUiThread { app_toast.state.value?.on_undo?.invoke() }
        compose_rule.runOnUiThread { app_toast.dismiss() }
        settle()

        shoot("dialog_no_upgrade")
        compose_rule.onNodeWithText(text(R.string.sending_limited_body)).assertIsDisplayed()
        compose_rule.onAllNodesWithText(text(R.string.sending_limited_upgrade_action)).assertCountEquals(0)
        compose_rule.onNodeWithText(text(R.string.close)).performClick()
        settle()
        assertEquals(0, upgrades)
        assertTrue(!sending_limit_dialog_state.is_open)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-xxhdpi")
    fun a_long_translation_shows_the_details_action() {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = false)
        open_composer(mail_model())
        SendingLimitBus.block_send()
        settle()

        shoot("long_language")
        assertEquals("Senden eingeschränkt", app_toast.state.value?.message)
        assertEquals(text(R.string.alias_panel_details_title), app_toast.state.value?.undo_label)
    }

    private fun cut_off_locales(): List<String> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        show {}
        return toast_locales.flatMap { tag ->
            val config = android.content.res.Configuration(app.resources.configuration)
            config.setLocale(java.util.Locale.forLanguageTag(tag))
            val res = app.createConfigurationContext(config).resources
            listOf(R.string.upgrade, R.string.alias_panel_details_title).mapNotNull { action ->
                val message = res.getString(R.string.sending_limited_title)
                app_toast.show(TopToastState(message = message, undo_label = res.getString(action), on_undo = {}))
                settle()
                val layouts = mutableListOf<TextLayoutResult>()
                compose_rule.onNodeWithText(message).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                "$tag: $message | ${res.getString(action)}".takeIf { layouts.single().isLineEllipsized(0) }
            }
        }
    }

    @Test
    fun every_language_fits_the_toast() {
        assertEquals(emptyList<String>(), cut_off_locales())
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xxhdpi")
    fun every_language_fits_the_toast_on_a_narrow_phone() {
        assertEquals(emptyList<String>(), cut_off_locales())
    }

    @Test
    fun a_refused_scheduled_message_says_why_and_stays() {
        val item = InboxItem(
            id = "s1",
            thread_token = null,
            thread_message_count = 1,
            sender_name = "Alex",
            sender_email = "alex@example.com",
            subject = "Notes from Thursday",
            preview = "",
            timestamp = "2026-12-22T09:00:00Z",
            is_read = true,
            is_starred = false,
            is_encrypted = true,
            has_attachments = false,
            is_trashed = false,
            is_archived = false,
            is_spam = false,
            labels = emptyList(),
            raw_item = MailItem(
                id = "s1",
                item_type = "scheduled",
                send_status = "failed",
                send_error = "SENDING_LIMITED",
            ),
            to_addresses = listOf("sam@example.com"),
        )
        show {
            scheduled_actions_sheet(item = item, on_close = {}, on_send_now = {}, on_reschedule = {}, on_delete = {})
        }
        settle()

        shoot("scheduled_failed")
        compose_rule.onNodeWithText(text(R.string.sending_limited_title)).assertIsDisplayed()
    }

    @Test
    fun a_removed_alias_explains_itself_and_has_no_controls() {
        show {
            val context = LocalContext.current
            Column(Modifier.padding(16.dp)) {
                alias_rows.forEachIndexed { index, alias ->
                    alias_list_row(
                        alias = alias,
                        idx = index,
                        last_index = alias_rows.lastIndex,
                        context = context,
                        on_toggle = {},
                        on_delete = {},
                        on_toggle_pin = {},
                        on_edit_note = {},
                        on_toggle_expanded = {},
                        on_open_detail = {},
                        on_compose_from = {},
                    )
                }
            }
        }
        settle()

        shoot("alias_list")
        compose_rule.onNodeWithText(text(R.string.alias_removed_for_safety)).assertIsDisplayed()
        compose_rule.onNodeWithText(text(R.string.alias_removed_for_safety_description)).assertIsDisplayed()
        compose_rule.onAllNodes(isToggleable()).assertCountEquals(2)

        listOf("a1", "a2", "a3").forEach { id ->
            compose_rule.onNodeWithTag("alias_status_icon_$id", useUnmergedTree = true)
                .assertIsDisplayed()
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        }

        val limited_actions = listOf("settings", "compose", "pin", "note", "pause", "delete")
        compose_rule.onNodeWithTag("alias_menu_a2").performClick()
        settle()
        compose_rule.onNodeWithTag("alias_copy_a2").assertExists()
        limited_actions.forEach { compose_rule.onAllNodesWithTag("alias_${it}_a2").assertCountEquals(0) }
        compose_rule.onNodeWithTag("alias_copy_a2").performClick()
        settle()
        compose_rule.onNodeWithTag("alias_menu_a1").performClick()
        settle()
        limited_actions.forEach { compose_rule.onNodeWithTag("alias_${it}_a1").assertExists() }
    }
}
