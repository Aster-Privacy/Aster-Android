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

package org.astermail.android

import org.astermail.android.billing.ACADEMIC_URL
import org.astermail.android.billing.CREDITS_URL
import org.astermail.android.billing.FAMILY_MANAGE_URL
import org.astermail.android.billing.PRICING_URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SiteLinksTest {

    @Test
    fun site_pages_open_on_the_current_site() {
        assertEquals("https://aster.me/terms/", SITE_TERMS_URL)
        assertEquals("https://aster.me/privacy/", SITE_PRIVACY_URL)
        assertEquals("https://aster.me/pricing/", SITE_PRICING_URL)
        assertEquals("https://aster.me/appeal/", SITE_APPEAL_URL)
        assertEquals("https://aster.me/download/", SITE_DOWNLOAD_URL)
        assertEquals("https://help.aster.me/", HELP_CENTER_SITE_URL)
    }

    @Test
    fun account_pages_open_in_the_web_app() {
        assertEquals("https://aster.me/pricing/", PRICING_URL)
        assertEquals("https://mail.aster.me/settings/family", FAMILY_MANAGE_URL)
        assertEquals("https://mail.aster.me/settings/credits", CREDITS_URL)
        assertEquals("https://mail.aster.me/settings/billing?academic=1", ACADEMIC_URL)
    }

    @Test
    fun the_new_domain_switch_ships_off() {
        assertFalse(BuildConfig.NEW_DOMAIN_LIVE)
    }
}
