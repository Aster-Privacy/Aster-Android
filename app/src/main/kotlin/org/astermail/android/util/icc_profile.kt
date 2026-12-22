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

package org.astermail.android.util

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.floor

private const val HEADER_BYTES = 128
private const val TAG_ENTRY_BYTES = 12
private const val MAX_TAGS = 100L
private const val COLORANT_TOLERANCE = 0.03

private val colorant_tags = listOf("rXYZ", "gXYZ", "bXYZ")
private val d50_white = listOf(0.9642, 1.0, 0.82491)
private val srgb_curve = listOf(2.4, 1 / 1.055, 0.055 / 1.055, 1 / 12.92, 0.04045)

private enum class color_space(val profile_name: String?, val colorants: List<Double>) {
    srgb(null, listOf(0.43607, 0.22249, 0.01392, 0.38515, 0.71687, 0.09708, 0.14307, 0.06061, 0.7141)),
    display_p3(
        "Display P3",
        listOf(0.51512, 0.2412, -0.00105, 0.29198, 0.69225, 0.04189, 0.1571, 0.06657, 0.78407),
    ),
    adobe_rgb(
        "RGB 1998",
        listOf(0.60974, 0.31111, 0.01947, 0.20528, 0.62567, 0.06087, 0.14919, 0.06322, 0.74457),
    ),
    prophoto_rgb(
        "ProPhoto",
        listOf(0.79767, 0.28804, 0.0, 0.13519, 0.71188, 0.0, 0.03134, 0.00009, 0.82491),
    ),
}

private fun read_colorants(profile: ByteArray): List<Double>? {
    if (profile.size < HEADER_BYTES + 4) return null
    fun tag_at(at: Int) = String(profile, at, 4, Charsets.ISO_8859_1)
    if (tag_at(16) != "RGB " || tag_at(36) != "acsp") return null
    val view = ByteBuffer.wrap(profile)
    val tag_count = minOf(view.getInt(HEADER_BYTES).toLong() and 0xffffffffL, MAX_TAGS).toInt()
    val offsets = mutableMapOf<String, Long>()
    for (index in 0 until tag_count) {
        val entry = HEADER_BYTES + 4 + index * TAG_ENTRY_BYTES
        if (entry + TAG_ENTRY_BYTES > profile.size) return null
        offsets[tag_at(entry)] = view.getInt(entry + 4).toLong() and 0xffffffffL
    }
    return colorant_tags.flatMap { tag ->
        val offset = offsets[tag] ?: return null
        if (offset + 20 > profile.size) return null
        (0 until 3).map { axis -> view.getInt(offset.toInt() + 8 + axis * 4) / 65536.0 }
    }
}

private fun closest_color_space(colorants: List<Double>): color_space? =
    color_space.entries
        .associateWith { space -> space.colorants.indices.maxOf { abs(space.colorants[it] - colorants[it]) } }
        .filterValues { it < COLORANT_TOLERANCE }
        .minByOrNull { it.value }
        ?.key

private fun ascii(text: String): ByteArray = text.toByteArray(Charsets.US_ASCII)

private fun u16(value: Int): ByteArray = byteArrayOf((value ushr 8).toByte(), value.toByte())

private fun u32(value: Int): ByteArray = u16(value ushr 16) + u16(value and 0xffff)

private fun fixed(values: List<Double>): ByteArray =
    values.map { u32(floor(it * 65536 + 0.5).toInt()) }.reduce(ByteArray::plus)

private fun text_tag(text: String): ByteArray {
    val encoded = text.toByteArray(Charsets.UTF_16BE)
    return ascii("mluc") + u32(0) + u32(1) + u32(12) + ascii("enUS") + u32(encoded.size) + u32(28) + encoded
}

private fun xyz_tag(values: List<Double>): ByteArray = ascii("XYZ ") + u32(0) + fixed(values)

private fun curve_tag(space: color_space): ByteArray {
    if (space == color_space.display_p3) return ascii("para") + u32(0) + u16(3) + u16(0) + fixed(srgb_curve)
    val gamma = if (space == color_space.adobe_rgb) 0x0233 else 0x01cd
    return ascii("curv") + u32(0) + u32(1) + u16(gamma) + u16(0)
}

private fun build_profile(space: color_space, profile_name: String): ByteArray {
    val blocks = listOf(
        listOf("desc") to text_tag(profile_name),
        listOf("cprt") to text_tag("CC0 "),
        listOf("wtpt") to xyz_tag(d50_white),
        listOf("rXYZ") to xyz_tag(space.colorants.subList(0, 3)),
        listOf("gXYZ") to xyz_tag(space.colorants.subList(3, 6)),
        listOf("bXYZ") to xyz_tag(space.colorants.subList(6, 9)),
        listOf("rTRC", "gTRC", "bTRC") to curve_tag(space),
    )
    val tag_count = blocks.sumOf { it.first.size }
    val body_start = HEADER_BYTES + 4 + tag_count * TAG_ENTRY_BYTES
    var table = u32(tag_count)
    var body = ByteArray(0)
    for ((tags, data) in blocks) {
        for (tag in tags) table += ascii(tag) + u32(body_start + body.size) + u32(data.size)
        body += data
    }
    val opening = u32(body_start + body.size) + u32(0) + u32(0x04300000) + ascii("mntrRGB XYZ ") +
        u16(2020) + u16(1) + u16(1) + ByteArray(6) + ascii("acsp")
    val header = (opening.copyOf(68) + fixed(d50_white)).copyOf(HEADER_BYTES)
    return header + table + body
}

internal fun standard_icc_profile(profile: ByteArray): ByteArray? {
    val space = read_colorants(profile)?.let(::closest_color_space) ?: return null
    return space.profile_name?.let { build_profile(space, it) }
}
