// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListPrefetchPolicyTest {

    @Test
    fun `distance never drops below the minimum`() {
        assertEquals(MIN_PREFETCH_ROWS, list_prefetch_distance(1))
        assertEquals(MIN_PREFETCH_ROWS, list_prefetch_distance(5))
    }

    @Test
    fun `distance covers two screens of rows`() {
        assertEquals(20, list_prefetch_distance(10))
        assertEquals(30, list_prefetch_distance(15))
    }

    @Test
    fun `an empty list is never near the end`() {
        assertFalse(is_near_list_end(0, 0, 0))
    }

    @Test
    fun `a row two screens from the end starts the next page`() {
        assertTrue(is_near_list_end(total = 50, first_visible = 28, last_visible = 37))
    }

    @Test
    fun `the top of a long list does not start the next page`() {
        assertFalse(is_near_list_end(total = 100, first_visible = 0, last_visible = 9))
    }

    @Test
    fun `the old three row window is covered`() {
        assertTrue(is_near_list_end(total = 50, first_visible = 38, last_visible = 47))
    }
}
