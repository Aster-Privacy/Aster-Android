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

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val logo_fill_sample_size = 32
private const val logo_fill_ring_steps = 48
private const val logo_fill_ring_radius = 0.9
private const val logo_fill_min_alpha = 230
private const val logo_fill_square_ratio = 1.1f
private const val logo_fill_cache_size = 512

internal fun logo_fill_color(pixels: IntArray, side: Int): Int? {
    if (side <= 0 || pixels.size != side * side) return null
    var red = 0
    var green = 0
    var blue = 0
    val center = side / 2.0
    for (step in 0 until logo_fill_ring_steps) {
        val angle = 2 * PI * step / logo_fill_ring_steps
        val x = (center + cos(angle) * center * logo_fill_ring_radius).toInt().coerceIn(0, side - 1)
        val y = (center + sin(angle) * center * logo_fill_ring_radius).toInt().coerceIn(0, side - 1)
        val pixel = pixels[y * side + x]
        if ((pixel ushr 24) < logo_fill_min_alpha) return null
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        red += r
        green += g
        blue += b
    }
    return (0xFF shl 24) or
        ((red / logo_fill_ring_steps) shl 16) or
        ((green / logo_fill_ring_steps) shl 8) or
        (blue / logo_fill_ring_steps)
}

internal fun logo_fill_color_of(source: Bitmap): Int? = runCatching {
    val shorter = minOf(source.width, source.height)
    if (shorter <= 0 || maxOf(source.width, source.height) > shorter * logo_fill_square_ratio) return@runCatching null
    val readable = if (source.config == Bitmap.Config.HARDWARE) {
        source.copy(Bitmap.Config.ARGB_8888, false)
    } else {
        source
    }
    val side = logo_fill_sample_size
    val square = minOf(readable.width, readable.height)
    val centered = Bitmap.createBitmap(
        readable,
        (readable.width - square) / 2,
        (readable.height - square) / 2,
        square,
        square,
    )
    val scaled = Bitmap.createScaledBitmap(centered, side, side, true)
    val pixels = IntArray(side * side)
    scaled.getPixels(pixels, 0, side, 0, 0, side, side)
    logo_fill_color(pixels, side)
}.getOrNull()

private val logo_fills = object : LinkedHashMap<String, Int?>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int?>?): Boolean =
        size > logo_fill_cache_size
}

internal fun cached_logo_fill(key: String): Int? = synchronized(logo_fills) { logo_fills[key] }

internal fun measure_logo_fill(key: String, drawable: Drawable?): Int? {
    val bitmap = (drawable as? BitmapDrawable)?.bitmap ?: return null
    val fill = logo_fill_color_of(bitmap)
    synchronized(logo_fills) { logo_fills[key] = fill }
    return fill
}
