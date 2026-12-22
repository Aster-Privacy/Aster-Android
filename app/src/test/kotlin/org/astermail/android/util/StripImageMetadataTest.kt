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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StripImageMetadataTest {
    private fun bytes_of(vararg values: Int): ByteArray =
        ByteArray(values.size) { (values[it] and 0xff).toByte() }

    private fun ascii(text: String): ByteArray =
        ByteArray(text.length) { (text[it].code and 0xff).toByte() }

    private fun u16_be(value: Int): ByteArray =
        bytes_of((value ushr 8) and 0xff, value and 0xff)

    private fun u32_be(value: Int): ByteArray = bytes_of(
        (value ushr 24) and 0xff,
        (value ushr 16) and 0xff,
        (value ushr 8) and 0xff,
        value and 0xff,
    )

    private fun u32_le(value: Int): ByteArray = bytes_of(
        value and 0xff,
        (value ushr 8) and 0xff,
        (value ushr 16) and 0xff,
        (value ushr 24) and 0xff,
    )

    private fun jpeg_segment(marker: Int, payload: ByteArray): ByteArray =
        bytes_of(0xff, marker) + u16_be(payload.size + 2) + payload

    private val jpeg_soi = bytes_of(0xff, 0xd8)

    private val jpeg_dqt = jpeg_segment(0xdb, ByteArray(8) { (it + 1).toByte() })

    private val jpeg_scan =
        bytes_of(0xff, 0xda, 0x00, 0x08, 0x01, 0x01, 0x00, 0x00, 0x3f, 0x00) +
            bytes_of(0x9a, 0x28, 0xa2, 0x8a, 0xff, 0x00, 0x41) +
            bytes_of(0xff, 0xd9)

    private val jpeg_exif_app1 = jpeg_segment(
        0xe1,
        ascii("Exif") + bytes_of(0x00, 0x00) + ascii("MM") + ByteArray(24) { 0x7f },
    )

    private fun jpeg_icc_app2(profile: ByteArray): ByteArray =
        jpeg_segment(0xe2, ascii("ICC_PROFILE") + bytes_of(0x00, 0x01, 0x01) + profile)

    private val jpeg_without_metadata = jpeg_soi + jpeg_dqt + jpeg_scan

    private val owner = "Private Display Owner"

    private fun icc_profile(colorants: List<Double>): ByteArray {
        val table_end = 128 + 4 + 4 * 12
        val description = ascii(owner)
        val tags = listOf("rXYZ", "gXYZ", "bXYZ").mapIndexed { index, tag ->
            ascii(tag) + u32_be(table_end + index * 20) + u32_be(20)
        }.reduce(ByteArray::plus)
        val colors = colorants.chunked(3).map { xyz ->
            ascii("XYZ ") + u32_be(0) + xyz.map { u32_be(Math.round(it * 65536).toInt()) }.reduce(ByteArray::plus)
        }.reduce(ByteArray::plus)
        val size = table_end + 60 + description.size
        val header = (u32_be(size) + ByteArray(8) + ascii("mntrRGB XYZ ") + ByteArray(12) + ascii("acsp")).copyOf(128)
        return header + u32_be(4) + tags + ascii("desc") + u32_be(table_end + 60) + u32_be(description.size) +
            colors + description
    }

    private val p3_profile =
        icc_profile(listOf(0.5151, 0.2412, -0.0011, 0.292, 0.6922, 0.0419, 0.1571, 0.0666, 0.7841))

    private val srgb_profile =
        icc_profile(listOf(0.4361, 0.2225, 0.0139, 0.3851, 0.7169, 0.0971, 0.1431, 0.0606, 0.7141))

    private fun deflate(data: ByteArray): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.DeflaterOutputStream(out).use { it.write(data) }
    }.toByteArray()

    private fun has_text(data: ByteArray, text: String): Boolean =
        String(data, Charsets.ISO_8859_1).contains(text)

    private fun orientation_app1(orientation: Int): ByteArray = jpeg_segment(
        0xe1,
        ascii("Exif") + bytes_of(0x00, 0x00) + ascii("MM") + bytes_of(0x00, 0x2a) + u32_be(8) + u16_be(1) +
            u16_be(0x0112) + u16_be(3) + u32_be(1) + u16_be(orientation) + u16_be(0) + u32_be(0),
    )

    private fun png_chunk(type: String, data: ByteArray): ByteArray =
        u32_be(data.size) + ascii(type) + data + bytes_of(0xde, 0xad, 0xbe, 0xef)

    private val png_signature = bytes_of(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    private val png_ihdr = png_chunk(
        "IHDR",
        u32_be(2) + u32_be(2) + bytes_of(0x08, 0x02, 0x00, 0x00, 0x00),
    )

    private val png_idat = png_chunk("IDAT", ByteArray(20) { (it * 7 + 3).toByte() })

    private val png_iend = png_chunk("IEND", ByteArray(0))

    private fun riff_chunk(fourcc: String, data: ByteArray): ByteArray {
        val padding = if (data.size % 2 == 1) bytes_of(0x00) else ByteArray(0)
        return ascii(fourcc) + u32_le(data.size) + data + padding
    }

    private fun webp_of(body: ByteArray): ByteArray =
        ascii("RIFF") + u32_le(4 + body.size) + ascii("WEBP") + body

    private fun vp8x_payload(flags: Int): ByteArray =
        bytes_of(flags, 0x00, 0x00, 0x00, 0x0f, 0x00, 0x00, 0x0f, 0x00, 0x00)

    @Test
    fun jpeg_drops_exif_app1_and_keeps_scan_data_byte_identical() {
        val original = jpeg_soi + jpeg_exif_app1 + jpeg_dqt + jpeg_scan

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(jpeg_soi + jpeg_dqt + jpeg_scan, result.data)
        assertTrue(result.data.size < original.size)
    }

    @Test
    fun jpeg_profile_is_replaced_with_the_standard_one_for_its_colors() {
        val original = jpeg_soi + jpeg_icc_app2(p3_profile) + jpeg_exif_app1 + jpeg_dqt + jpeg_scan

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        val standard = standard_icc_profile(p3_profile)!!
        assertArrayEquals(jpeg_soi + jpeg_icc_app2(standard) + jpeg_dqt + jpeg_scan, result.data)
        assertFalse(has_text(result.data, owner))
    }

    @Test
    fun jpeg_profile_that_matches_the_default_colors_or_is_unknown_is_dropped() {
        for (profile in listOf(srgb_profile, ByteArray(16) { 0x33 }, icc_profile(List(9) { 0.9 }))) {
            val result = strip_metadata(jpeg_soi + jpeg_icc_app2(profile) + jpeg_dqt + jpeg_scan)

            assertEquals(strip_status.stripped, result.status)
            assertArrayEquals(jpeg_without_metadata, result.data)
        }
    }

    @Test
    fun the_standard_profile_is_the_same_on_every_client() {
        val standard = standard_icc_profile(p3_profile)!!
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(standard)

        assertEquals(
            "e94d40b03b4ea4565fb9425e3f16f9174aacd81b08b431022ac794c33934bb8c",
            digest.joinToString("") { "%02x".format(it) },
        )
        assertArrayEquals(standard, standard_icc_profile(standard))
    }

    @Test
    fun jpeg_ends_at_its_end_marker() {
        val clip = u32_be(24) + ascii("ftypmp42") + ByteArray(64) { 0x21 }

        val result = strip_metadata(jpeg_without_metadata + clip)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(jpeg_without_metadata, result.data)
    }

    @Test
    fun jpeg_drops_segments_between_scans() {
        val first_scan = jpeg_scan.copyOf(jpeg_scan.size - 2)
        val comment = jpeg_segment(0xfe, ascii("private note"))

        val result = strip_metadata(jpeg_soi + jpeg_dqt + first_scan + jpeg_exif_app1 + comment + jpeg_scan)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(jpeg_soi + jpeg_dqt + first_scan + jpeg_scan, result.data)
    }

    @Test
    fun jpeg_without_a_scan_returns_failed() {
        val result = strip_metadata(jpeg_soi + jpeg_dqt + bytes_of(0xff, 0xd9))

        assertEquals(strip_status.failed, result.status)
    }

    @Test
    fun jpeg_keeps_only_the_orientation_from_exif() {
        val result = strip_metadata(jpeg_soi + orientation_app1(6) + jpeg_dqt + jpeg_scan)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(jpeg_soi + orientation_app1(6) + jpeg_dqt + jpeg_scan, result.data)
        assertArrayEquals(
            jpeg_without_metadata,
            strip_metadata(jpeg_soi + orientation_app1(1) + jpeg_dqt + jpeg_scan).data,
        )
    }

    @Test
    fun jpeg_drops_the_jfif_thumbnail_and_extra_adobe_bytes() {
        val jfif = ascii("JFIF") + bytes_of(0x00, 0x01, 0x02, 0x00, 0x00, 0x01, 0x00, 0x01)
        val adobe = ascii("Adobe") + bytes_of(0x00, 0x64, 0x12, 0x34, 0x56, 0x78, 0x01)
        val original = jpeg_soi + jpeg_segment(0xe0, jfif + bytes_of(1, 1, 7, 7, 7)) +
            jpeg_segment(0xee, adobe + ascii("note")) + jpeg_dqt + jpeg_scan

        val result = strip_metadata(original)

        val clean_adobe = ascii("Adobe") + bytes_of(0x00, 0x64, 0x00, 0x00, 0x00, 0x00, 0x01)
        assertArrayEquals(
            jpeg_soi + jpeg_segment(0xe0, jfif + bytes_of(0, 0)) + jpeg_segment(0xee, clean_adobe) + jpeg_dqt + jpeg_scan,
            result.data,
        )
    }

    @Test
    fun jpeg_drops_non_icc_app2_and_comment_segments() {
        val foreign_app2 = jpeg_segment(0xe2, ascii("NOT_ICC") + ByteArray(4) { 0x11 })
        val comment = jpeg_segment(0xfe, ascii("private note"))
        val original = jpeg_soi + foreign_app2 + comment + jpeg_dqt + jpeg_scan

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(jpeg_soi + jpeg_dqt + jpeg_scan, result.data)
    }

    @Test
    fun jpeg_without_metadata_round_trips_unchanged() {
        val original = jpeg_soi + jpeg_dqt + jpeg_scan

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(original, result.data)
    }

    @Test
    fun png_drops_text_and_exif_chunks_and_keeps_idat() {
        val text_chunk = png_chunk("tEXt", ascii("Comment") + bytes_of(0x00) + ascii("camera"))
        val exif_chunk = png_chunk("eXIf", ascii("MM") + ByteArray(12) { 0x5a })
        val original = png_signature + png_ihdr + text_chunk + exif_chunk + png_idat + png_iend

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(png_signature + png_ihdr + png_idat + png_iend, result.data)
    }

    @Test
    fun png_keeps_allowlisted_ancillary_chunks() {
        val icc_chunk = png_chunk("iCCP", ascii("profile") + bytes_of(0x00, 0x00) + ByteArray(8) { 0x21 })
        val palette_chunk = png_chunk("sPLT", ascii(owner))
        val phys_chunk = png_chunk("pHYs", u32_be(2835) + u32_be(2835) + bytes_of(0x01))
        val text_chunk = png_chunk("iTXt", ascii("xmp") + ByteArray(6) { 0x30 })
        val original = png_signature + png_ihdr + icc_chunk + palette_chunk + phys_chunk + text_chunk + png_idat + png_iend

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(png_signature + png_ihdr + phys_chunk + png_idat + png_iend, result.data)
    }

    @Test
    fun png_profile_is_replaced_with_the_standard_one_for_its_colors() {
        val icc_chunk = png_chunk("iCCP", ascii(owner) + bytes_of(0x00, 0x00) + deflate(p3_profile))

        val result = strip_metadata(png_signature + png_ihdr + icc_chunk + png_idat + png_iend)

        assertEquals(strip_status.stripped, result.status)
        val start = png_signature.size + png_ihdr.size
        val size = result.data.size - start - png_idat.size - png_iend.size
        val chunk = result.data.copyOfRange(start, start + size)
        assertEquals("iCCPicc", String(chunk, 4, 7, Charsets.ISO_8859_1))
        val stored = java.util.zip.InflaterInputStream(chunk.copyOfRange(13, size - 4).inputStream()).readBytes()
        assertArrayEquals(standard_icc_profile(p3_profile), stored)
        val crc = java.util.zip.CRC32().apply { update(chunk, 4, size - 8) }.value.toInt()
        assertArrayEquals(u32_be(crc), chunk.copyOfRange(size - 4, size))
    }

    @Test
    fun png_with_an_unknown_required_chunk_returns_failed() {
        val original = png_signature + png_ihdr + png_chunk("NOTE", ascii(owner)) + png_idat + png_iend

        assertEquals(strip_status.failed, strip_metadata(original).status)
    }

    @Test
    fun png_without_iend_returns_failed() {
        val original = png_signature + png_ihdr + png_idat

        val result = strip_metadata(original)

        assertEquals(strip_status.failed, result.status)
        assertArrayEquals(original, result.data)
    }

    @Test
    fun webp_drops_exif_and_xmp_clears_vp8x_flags_and_rewrites_riff_size() {
        val vp8x = riff_chunk("VP8X", vp8x_payload(0x1c))
        val vp8 = riff_chunk("VP8 ", ByteArray(14) { (it + 1).toByte() })
        val exif = riff_chunk("EXIF", ascii("MM") + ByteArray(9) { 0x44 })
        val xmp = riff_chunk("XMP ", ascii("<x:xmpmeta/>"))
        val original = webp_of(vp8x + vp8 + exif + xmp)

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)

        val expected_vp8x = riff_chunk("VP8X", vp8x_payload(0x10))
        assertArrayEquals(webp_of(expected_vp8x + vp8), result.data)

        val declared_size = (result.data[4].toInt() and 0xff) or
            ((result.data[5].toInt() and 0xff) shl 8) or
            ((result.data[6].toInt() and 0xff) shl 16) or
            ((result.data[7].toInt() and 0xff) shl 24)
        assertEquals(result.data.size - 8, declared_size)
        assertEquals(0x10, result.data[12 + 8].toInt() and 0xff)
    }

    @Test
    fun webp_drops_unknown_chunks_and_replaces_its_profile() {
        val vp8 = riff_chunk("VP8 ", ByteArray(14) { (it + 1).toByte() })
        val original = webp_of(
            riff_chunk("VP8X", vp8x_payload(0x30)) + riff_chunk("ICCP", p3_profile) + vp8 +
                riff_chunk("NOTE", ascii(owner)),
        )

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        val standard = standard_icc_profile(p3_profile)!!
        assertArrayEquals(
            webp_of(riff_chunk("VP8X", vp8x_payload(0x30)) + riff_chunk("ICCP", standard) + vp8),
            result.data,
        )
    }

    @Test
    fun webp_handles_odd_sized_chunk_padding() {
        val vp8 = riff_chunk("VP8L", ByteArray(7) { (it + 9).toByte() })
        val exif = riff_chunk("EXIF", ByteArray(3) { 0x66 })
        val original = webp_of(vp8 + exif)

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(webp_of(vp8), result.data)
        assertEquals(0, result.data.size % 2)
    }

    @Test
    fun webp_without_metadata_round_trips_unchanged() {
        val original = webp_of(riff_chunk("VP8 ", ByteArray(12) { (it + 2).toByte() }))

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(original, result.data)
    }

    @Test
    fun unrecognised_format_returns_unsupported_with_original_bytes() {
        val original = ByteArray(64) { (it * 3 + 1).toByte() }

        val result = strip_metadata(original)

        assertEquals(strip_status.unsupported, result.status)
        assertArrayEquals(original, result.data)
    }

    @Test
    fun empty_input_returns_unsupported() {
        val result = strip_metadata(ByteArray(0))

        assertEquals(strip_status.unsupported, result.status)
        assertEquals(0, result.data.size)
    }

    @Test
    fun truncated_jpeg_returns_failed_without_throwing() {
        val original = bytes_of(0xff, 0xd8, 0xff, 0xe1, 0x00, 0xff, 0x01, 0x02, 0x03)

        val result = strip_metadata(original)

        assertEquals(strip_status.failed, result.status)
        assertArrayEquals(original, result.data)
    }

    @Test
    fun truncated_webp_returns_failed_without_throwing() {
        val original = ascii("RIFF") + u32_le(0x7ffffff0) + ascii("WEBP") +
            ascii("VP8X") + u32_le(0x00ffffff) + bytes_of(0x01, 0x02)

        val result = strip_metadata(original)

        assertEquals(strip_status.failed, result.status)
        assertArrayEquals(original, result.data)
    }

    @Test
    fun high_bit_bytes_are_read_unsigned() {
        val payload = ByteArray(200) { 0xff.toByte() }
        val big_exif = jpeg_segment(0xe1, ascii("Exif") + bytes_of(0x00, 0x00) + payload)
        val original = jpeg_soi + big_exif + jpeg_dqt + jpeg_scan

        val result = strip_metadata(original)

        assertEquals(strip_status.stripped, result.status)
        assertArrayEquals(jpeg_soi + jpeg_dqt + jpeg_scan, result.data)
    }
}
