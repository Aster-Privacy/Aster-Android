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

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarGoldenVectorsTest {

    private data class AvatarVector(
        val email: String,
        val name: String,
        val key: String,
        val hash: Long,
        val index: Int,
    )

    private val shared_vectors = listOf(
        AvatarVector("alice@example.com", "", "alice@example.com", 0x94a4b546L, 9),
        AvatarVector("Alice@Example.COM", "Alice", "alice@example.com", 0x94a4b546L, 9),
        AvatarVector("  alice@example.com\u000a", "", "alice@example.com", 0x94a4b546L, 9),
        AvatarVector("\u00a0alice@example.com\ufeff", "Alice", "alice@example.com", 0x94a4b546L, 9),
        AvatarVector("\u0009alice@EXAMPLE.com\u3000", "", "alice@example.com", 0x94a4b546L, 9),
        AvatarVector("bob@astermail.org", "Bob", "bob@astermail.org", 0x9b9ce9e8L, 9),
        AvatarVector("qa@astermail.org", "", "qa@astermail.org", 0x86be960fL, 8),
        AvatarVector("zoe@example.com", "Zoe", "zoe@example.com", 0x1779ab94L, 1),
        AvatarVector("sher@aster.cx", "", "sher@aster.cx", 0x356e6e57L, 3),
        AvatarVector("noreply@astermail.org", "Aster", "noreply@astermail.org", 0x61c21c2aL, 6),
        AvatarVector("john.doe+newsletter@sub.example.co.uk", "", "john.doe+newsletter@sub.example.co.uk", 0x8774bf94L, 8),
        AvatarVector("user_name-99@domain.io", "", "user_name-99@domain.io", 0x37af5647L, 3),
        AvatarVector("", "Maya Chen", "maya chen", 0x60b951f7L, 6),
        AvatarVector("   ", "  MAYA CHEN ", "maya chen", 0x60b951f7L, 6),
        AvatarVector("", "", "?", 0x3a0cb08eL, 3),
        AvatarVector("\u0009", " ", "?", 0x3a0cb08eL, 3),
        AvatarVector("", "\u674e\u96f7", "\u674e\u96f7", 0x34eb561fL, 3),
        AvatarVector("\u674e\u96f7@\u4f8b\u5b50.\u4e2d\u56fd", "", "\u674e\u96f7@\u4f8b\u5b50.\u4e2d\u56fd", 0x91f72cfaL, 9),
        AvatarVector("", "Jos\u00e9 \u00c1lvarez", "jos\u00e9 \u00c1lvarez", 0xe5e94f8bL, 14),
        AvatarVector("\u00d6D\u00d6@example.com", "", "\u00d6d\u00d6@example.com", 0xab036ed8L, 10),
        AvatarVector("\u0130stanbul@example.com", "", "\u0130stanbul@example.com", 0xa0e7939dL, 10),
        AvatarVector("\u200bzero@width.com", "", "\u200bzero@width.com", 0xb46880e5L, 11),
        AvatarVector("", "\ud83c\udf89", "\ud83c\udf89", 0x70d77d09L, 7),
        AvatarVector("", "\ud83d\udc69\u200d\ud83d\udc69\u200d\ud83d\udc67\u200d\ud83d\udc66 family", "\ud83d\udc69\u200d\ud83d\udc69\u200d\ud83d\udc67\u200d\ud83d\udc66 family", 0xbba8ec0dL, 11),
        AvatarVector("x".repeat(1000), "", "x".repeat(1000), 0x07d18165L, 0),
        AvatarVector("\ud83d\ude00".repeat(300), "Smile", "\ud83d\ude00".repeat(300), 0x5eae22a5L, 5),
    )

    private val expected_palette = listOf(
        "#1565c0",
        "#c62828",
        "#2e7d32",
        "#b45309",
        "#7b1fa2",
        "#ad1457",
        "#00838f",
        "#512da8",
        "#bf360c",
        "#00796b",
        "#303f9f",
        "#827717",
        "#5d4037",
        "#0277bd",
        "#33691e",
        "#a16207",
    )

    private val contrast_vectors = listOf(
        "#1e88e5" to 0xFFFFFFFF,
        "#e53935" to 0xFFFFFFFF,
        "#43a047" to 0xFFFFFFFF,
        "#fb8c00" to 0xFFFFFFFF,
        "#8e24aa" to 0xFFFFFFFF,
        "#d81b60" to 0xFFFFFFFF,
        "#00acc1" to 0xFFFFFFFF,
        "#5e35b1" to 0xFFFFFFFF,
        "#f4511e" to 0xFFFFFFFF,
        "#00897b" to 0xFFFFFFFF,
        "#3949ab" to 0xFFFFFFFF,
        "#c0ca33" to 0xFFFFFFFF,
        "#6d4c41" to 0xFFFFFFFF,
        "#039be5" to 0xFFFFFFFF,
        "#7cb342" to 0xFFFFFFFF,
        "#ff6f00" to 0xFFFFFFFF,
        "#3b82f6" to 0xFFFFFFFF,
        "#8b5cf6" to 0xFFFFFFFF,
        "#ec4899" to 0xFFFFFFFF,
        "#ef4444" to 0xFFFFFFFF,
        "#f97316" to 0xFFFFFFFF,
        "#22c55e" to 0xFFFFFFFF,
        "#14b8a6" to 0xFFFFFFFF,
        "#6b7280" to 0xFFFFFFFF,
        "#ffffff" to 0xFF111827,
        "#fff" to 0xFF111827,
        "#FFF" to 0xFF111827,
        "#000000" to 0xFFFFFFFF,
        "#000" to 0xFFFFFFFF,
        "#fde047" to 0xFF111827,
        "#FDE047" to 0xFF111827,
        "#1e3a5f" to 0xFFFFFFFF,
        "#e5e7eb" to 0xFF111827,
        "#9ca3af" to 0xFFFFFFFF,
        "3b82f6" to 0xFFFFFFFF,
        "fde047" to 0xFF111827,
        "#abc" to 0xFFFFFFFF,
        "#c8cb04" to 0xFFFFFFFF,
        "#75dc0e" to 0xFF111827,
    )

    private fun unsigned(value: Int): Long = value.toLong() and 0xffffffffL

    private fun channel_to_linear(channel: Double): Double =
        if (channel <= 0.03928) channel / 12.92 else Math.pow((channel + 0.055) / 1.055, 2.4)

    private fun contrast_with_white(hex: String): Double {
        val value = hex.removePrefix("#").toInt(16)
        val luminance = 0.2126 * channel_to_linear(((value shr 16) and 255) / 255.0) +
            0.7152 * channel_to_linear(((value shr 8) and 255) / 255.0) +
            0.0722 * channel_to_linear((value and 255) / 255.0)
        return 1.05 / (luminance + 0.05)
    }

    @Test
    fun palette_matches_the_shared_sixteen_colors_in_order() {
        assertEquals(expected_palette, avatar_palette_hex)
    }

    @Test
    fun white_initials_reach_four_point_five_to_one_on_every_swatch() {
        for (hex in avatar_palette_hex) {
            assertEquals("text for $hex", Color.White, contrast_text_for_hex(hex))
            assertTrue("contrast for $hex", contrast_with_white(hex) >= 4.5)
        }
    }

    @Test
    fun shared_vectors_match_key_hash_and_index() {
        for (vector in shared_vectors) {
            val label = "${vector.email.take(24)}|${vector.name.take(24)}"
            val key = avatar_key_for(vector.email, vector.name)
            assertEquals("key for $label", vector.key, key)
            assertEquals("hash for $label", vector.hash, unsigned(avatar_hash(key)))
            assertEquals("index for $label", vector.index, avatar_color_index(key))
            val (background, text) = avatar_colors_for(key)
            val hex = avatar_palette_hex[vector.index]
            assertEquals("background for $label", Color(0xFF000000L or hex.removePrefix("#").toLong(16)), background)
            assertEquals("text for $label", Color.White, text)
        }
    }

    @Test
    fun hash_matches_published_fnv1a_reference_values() {
        assertEquals(0x811c9dc5L, unsigned(avatar_hash("")))
        assertEquals(0xe40c292cL, unsigned(avatar_hash("a")))
        assertEquals(0xbf9cf968L, unsigned(avatar_hash("foobar")))
    }

    @Test
    fun lone_surrogates_hash_as_the_replacement_character() {
        assertEquals(avatar_hash("\ufffd"), avatar_hash("\ud800"))
        assertEquals(avatar_hash("\ufffdx"), avatar_hash("\udfffx"))
    }

    @Test
    fun index_stays_in_range_for_edge_case_input() {
        val inputs = listOf("", "\ud800", "\udfffx", "\u0000", "\ud83d\ude00".repeat(5000), "a".repeat(100000))
        for (input in inputs) {
            val index = avatar_color_index(input)
            assertTrue("index for ${input.take(8)}", index in avatar_palette_hex.indices)
        }
    }

    @Test
    fun normalization_trims_whitespace_and_lowers_ascii_only() {
        assertEquals("mixed@case.org", normalize_avatar_input("  MiXeD@Case.ORG \n"))
        assertEquals("\u200ba", normalize_avatar_input("\u200ba"))
        assertEquals("\u00c9lodie", normalize_avatar_input("\u00c9LODIE"))
        assertEquals("", normalize_avatar_input(null))
    }

    @Test
    fun contrast_text_matches_every_vector() {
        for ((hex, text) in contrast_vectors) {
            assertEquals("text for $hex", Color(text), contrast_text_for_hex(hex))
        }
    }
}
