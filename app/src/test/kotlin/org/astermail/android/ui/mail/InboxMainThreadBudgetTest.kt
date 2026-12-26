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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxMainThreadBudgetTest {

    @Test
    fun inbox_preview_text_is_capped_before_layout() {
        val huge = "a".repeat(2_000_000)
        val shown = inbox_preview_display(huge)
        assertEquals(inbox_preview_display_chars, shown.length)
        val short = "Your order shipped"
        assertSame(short, inbox_preview_display(short))
    }

    @Test
    fun composition_lookup_never_runs_order_detection() {
        clear_inbox_order_hints()
        val lookup = peek_inbox_order_hint("id-1", "Your order has shipped", "Track your package, arriving Monday")
        assertFalse(lookup.known)
        assertNull(lookup.hint)
        assertFalse(peek_inbox_order_hint("id-1", "Your order has shipped", "Track your package, arriving Monday").known)
    }

    @Test
    fun web_view_warm_waits_until_cold_start_is_over() {
        assertEquals(BODY_WEB_VIEW_WARM_MIN_PROCESS_AGE_MS, body_web_view_warm_delay_ms(low_ram = false, process_age_ms = 0L))
        assertEquals(BODY_WEB_VIEW_WARM_DELAY_MS, body_web_view_warm_delay_ms(low_ram = false, process_age_ms = 60_000L))
        assertTrue(body_web_view_warm_delay_ms(low_ram = false, process_age_ms = 2_000L)!! >= 6_000L)
    }

    @Test
    fun web_view_warm_is_skipped_on_low_ram_devices() {
        assertNull(body_web_view_warm_delay_ms(low_ram = true, process_age_ms = 60_000L))
    }

    @Test
    fun a_cancelled_idle_callback_cannot_allocate_or_consume_a_new_request() {
        val old = body_web_view_warm_request { true }
        assertTrue(old.can_start())
        old.cancel()
        val next = body_web_view_warm_request { true }
        assertFalse(old.claim_on_idle())
        assertTrue(next.claim_on_idle())
        assertFalse(next.claim_on_idle())
    }

    @Test
    fun idle_allocation_rechecks_focus_lifecycle_and_scrolling_after_the_probe() {
        var resumed = true
        var focused = true
        var busy = false
        fun request() = body_web_view_warm_request {
            body_web_view_warm_allowed(resumed, focused, busy)
        }

        val background = request()
        assertTrue(background.can_start())
        resumed = false
        assertFalse(background.claim_on_idle())
        resumed = true

        val unfocused = request()
        assertTrue(unfocused.can_start())
        focused = false
        assertFalse(unfocused.claim_on_idle())
        focused = true

        val scrolling = request()
        assertTrue(scrolling.can_start())
        busy = true
        assertFalse(scrolling.claim_on_idle())
    }
}
