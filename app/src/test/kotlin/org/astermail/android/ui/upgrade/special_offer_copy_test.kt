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
package org.astermail.android.ui.upgrade

import org.astermail.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SpecialOfferCopyTest {

    @Test
    fun holiday_headline_uses_live_percent_and_months() {
        val text = special_offer_headline(special_offer_theme.holiday, 40, 12)

        assertEquals(R.string.special_offer_holiday_title, text.res)
        assertEquals(listOf(40, 12), text.args)
    }

    @Test
    fun black_friday_headline_uses_live_percent_and_months() {
        val text = special_offer_headline(special_offer_theme.black_friday, 50, 12)

        assertEquals(R.string.special_offer_black_friday_title, text.res)
        assertEquals(listOf(50, 12), text.args)
    }

    @Test
    fun default_campaign_at_fifty_percent_keeps_default_title() {
        val text = special_offer_headline(special_offer_theme.legacy, 50, 12)

        assertEquals(R.string.special_offer_title, text.res)
        assertEquals(emptyList<Int>(), text.args)
    }

    @Test
    fun default_campaign_with_other_terms_reads_server_terms() {
        val text = special_offer_headline(special_offer_theme.legacy, 40, 6)

        assertNotEquals(R.string.special_offer_title, text.res)
        assertEquals(R.string.special_offer_terms, text.res)
        assertEquals(listOf(40, 6), text.args)
    }
}
