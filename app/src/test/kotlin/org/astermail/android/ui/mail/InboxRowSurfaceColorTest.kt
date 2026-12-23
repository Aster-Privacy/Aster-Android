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


package org.astermail.android.ui.mail

import android.app.Application
import org.astermail.android.design.dark_semantic_colors
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class InboxRowSurfaceColorTest {

    private fun themed(opacity: Float) = dark_semantic_colors.copy(is_glass = true, glass_opacity = opacity)

    @Test
    fun rows_follow_the_chosen_transparency_level() {
        for (level in listOf(0.38f, 0.62f, 0.82f, 1f, 0.38f)) {
            assertEquals(level, inbox_row_surface_color(themed(level)).alpha, 0.01f)
        }
    }

    @Test
    fun rows_stay_solid_without_an_image_theme() {
        assertEquals(1f, inbox_row_surface_color(dark_semantic_colors).alpha, 0.001f)
    }

    @Test
    fun text_contrast_surface_stays_solid_under_an_image_theme() {
        assertEquals(1f, inbox_card_read_color(themed(0.38f)).alpha, 0.001f)
    }
}
