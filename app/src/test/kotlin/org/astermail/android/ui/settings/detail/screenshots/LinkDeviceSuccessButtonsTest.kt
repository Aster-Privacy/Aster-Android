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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.R
import org.astermail.android.devices.LinkDeviceStep
import org.astermail.android.devices.LinkDeviceUiState
import org.astermail.android.devices.LinkDeviceViewModel
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.settings.detail.LinkDeviceScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkDeviceSuccessButtonsTest : ComposeWindowTest() {

    @Test
    fun `done comes first after a device is linked`() {
        val vm = mockk<LinkDeviceViewModel>(relaxed = true)
        every { vm.state } returns MutableStateFlow(LinkDeviceUiState(step = LinkDeviceStep.SUCCESS))
        var closed = 0
        show { LinkDeviceScreen(on_back = { closed++ }, vm = vm) }

        val done = rule.onNode(hasText(text(R.string.done)) and hasClickAction())
        val another = rule.onNode(hasText(text(R.string.link_device_link_another)) and hasClickAction())
        assertTrue(
            done.fetchSemanticsNode().positionInRoot.y < another.fetchSemanticsNode().positionInRoot.y,
        )

        tap(done)
        assertEquals(1, closed)
        verify(exactly = 0) { vm.start_over() }
    }
}
