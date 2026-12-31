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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.astermail.android.R
import org.astermail.android.subscriptions.ManualUnsubscribePrompt
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.mail.manual_unsubscribe_check
import org.astermail.android.ui.mail.manual_unsubscribe_prompt_saver
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ManualUnsubscribeCheckTest : ComposeWindowTest() {

    private class screen_owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val owner = screen_owner()
    private val done = mutableListOf<ManualUnsubscribePrompt>()
    private var not_yet = 0
    private var prompt by mutableStateOf<ManualUnsubscribePrompt?>(null)
    private val opened = ManualUnsubscribePrompt(
        subscription_id = "1",
        sender_email = "news@example.org",
        sender_name = "News",
        url = "https://example.org/unsubscribe",
    )

    private fun move_to(state: Lifecycle.State) {
        rule.runOnUiThread { owner.registry.currentState = state }
        settle()
    }

    private fun open_page_and_return() {
        rule.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        show {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                manual_unsubscribe_check(
                    prompt = prompt,
                    on_done = {
                        prompt = null
                        done += it
                    },
                    on_not_yet = {
                        prompt = null
                        not_yet++
                    },
                )
            }
        }
        rule.runOnUiThread { prompt = opened }
        settle()
        title().assertDoesNotExist()
        move_to(Lifecycle.State.STARTED)
        move_to(Lifecycle.State.RESUMED)
        title().assertExists()
        assertEquals(emptyList<ManualUnsubscribePrompt>(), done)
    }

    private fun title() = rule.onNodeWithText(text(R.string.unsubscribe_finished_title))

    private fun answer(res: Int) = tap(rule.onNode(hasText(text(res)) and hasClickAction()))

    @Test
    fun `the sender is marked only after the person says so`() {
        open_page_and_return()
        answer(R.string.unsubscribe_finished_confirm)
        assertEquals(listOf(opened), done)
        assertEquals(0, not_yet)
        title().assertDoesNotExist()
    }

    @Test
    fun `an open question survives leaving the screen`() {
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        listOf(opened, opened.copy(list_unsubscribe_header = "<mailto:leave@example.org>")).forEach { waiting ->
            val saved = with(manual_unsubscribe_prompt_saver) { scope.save(waiting) }
            assertEquals(waiting, manual_unsubscribe_prompt_saver.restore(checkNotNull(saved)))
        }
    }

    @Test
    fun `not yet leaves the sender as it was`() {
        open_page_and_return()
        answer(R.string.unsubscribe_finished_not_yet)
        assertEquals(emptyList<ManualUnsubscribePrompt>(), done)
        assertEquals(1, not_yet)
        title().assertDoesNotExist()
    }
}
