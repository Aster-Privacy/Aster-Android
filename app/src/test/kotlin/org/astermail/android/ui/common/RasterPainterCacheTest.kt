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

package org.astermail.android.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RasterPainterCacheTest {

    @Test
    fun peeking_an_uncached_drawable_never_decodes_it() {
        val previous = raster_painter_cache.decode
        var decodes = 0
        raster_painter_cache.decode = { _, _ ->
            decodes += 1
            error("decode")
        }
        try {
            assertNull(raster_painter_cache.peek(0x7f_00_ab_cd))
            assertEquals(0, decodes)
        } finally {
            raster_painter_cache.decode = previous
        }
    }
}
