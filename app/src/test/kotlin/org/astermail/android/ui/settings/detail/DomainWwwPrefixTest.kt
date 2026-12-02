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

package org.astermail.android.ui.settings.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainWwwPrefixTest {
    @Test
    fun leading_www_label_is_flagged() {
        assertTrue(domain_has_www_prefix("www.example.com"))
        assertTrue(domain_has_www_prefix("WWW.Example.com"))
        assertTrue(domain_has_www_prefix("www.sub.example.com"))
    }

    @Test
    fun other_names_are_not_flagged() {
        assertFalse(domain_has_www_prefix("example.com"))
        assertFalse(domain_has_www_prefix("awww.com"))
        assertFalse(domain_has_www_prefix("www2.example.com"))
        assertFalse(domain_has_www_prefix("mywww.example.com"))
        assertFalse(domain_has_www_prefix("www.com"))
    }
}
