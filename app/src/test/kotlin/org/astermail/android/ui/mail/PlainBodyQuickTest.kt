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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlainBodyQuickTest {

    @Test
    fun html_only_body_is_left_for_the_background_conversion() {
        assertNull(plain_body_quick(body = "", plain_fallback = null, body_html = "<p>hello</p>"))
    }

    @Test
    fun plain_body_is_used_without_any_conversion() {
        assertEquals("hello", plain_body_quick(body = "hello", plain_fallback = null, body_html = "<p>x</p>"))
    }

    @Test
    fun plain_fallback_wins_over_html() {
        assertEquals("fallback", plain_body_quick(body = " ", plain_fallback = "fallback", body_html = "<p>x</p>"))
    }

    @Test
    fun empty_message_resolves_to_blank_immediately() {
        assertEquals("", plain_body_quick(body = "", plain_fallback = null, body_html = null))
    }
}
