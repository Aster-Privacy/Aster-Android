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

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

enum class strip_status { stripped, unsupported, failed }

data class strip_result(val data: ByteArray, val status: strip_status) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is strip_result) return false
        return status == other.status && data.contentEquals(other.data)
    }

    override fun hashCode(): Int = 31 * data.contentHashCode() + status.hashCode()
}

private enum class image_format { jpeg, png, webp }

private val png_signature = intArrayOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

private val png_keep_chunks = setOf(
    "IHDR",
    "PLTE",
    "IDAT",
    "IEND",
    "tRNS",
    "gAMA",
    "cHRM",
    "sRGB",
    "sBIT",
    "bKGD",
    "hIST",
    "pHYs",
    "acTL",
    "fcTL",
    "fdAT",
    "cICP",
    "mDCv",
    "cLLi",
)

private const val MAX_ICC_BYTES = 4 * 1024 * 1024
private const val ICC_SEGMENT_HEADER = "ICC_PROFILE\u0000"
private const val EXIF_HEADER = "Exif\u0000\u0000"
private const val WEBP_FRAME_HEADER_BYTES = 16
private const val WEBP_FLAG_ICC = 0x20
private const val WEBP_FLAGS_KEPT = 0x12

private val webp_image_chunks = setOf("VP8 ", "VP8L", "ALPH", "ANIM")

private fun byte_at(bytes: ByteArray, offset: Int): Int = bytes[offset].toInt() and 0xff

private fun read_u32_be(bytes: ByteArray, offset: Int): Long =
    ((byte_at(bytes, offset).toLong() shl 24) or
        (byte_at(bytes, offset + 1).toLong() shl 16) or
        (byte_at(bytes, offset + 2).toLong() shl 8) or
        byte_at(bytes, offset + 3).toLong()) and 0xffffffffL

private fun read_u32_le(bytes: ByteArray, offset: Int): Long =
    ((byte_at(bytes, offset + 3).toLong() shl 24) or
        (byte_at(bytes, offset + 2).toLong() shl 16) or
        (byte_at(bytes, offset + 1).toLong() shl 8) or
        byte_at(bytes, offset).toLong()) and 0xffffffffL

private fun write_u32_le(bytes: ByteArray, offset: Int, value: Long) {
    bytes[offset] = (value and 0xffL).toByte()
    bytes[offset + 1] = ((value ushr 8) and 0xffL).toByte()
    bytes[offset + 2] = ((value ushr 16) and 0xffL).toByte()
    bytes[offset + 3] = ((value ushr 24) and 0xffL).toByte()
}

private fun read_ascii(bytes: ByteArray, offset: Int, length: Int): String {
    val builder = StringBuilder(length)
    for (i in 0 until length) builder.append(byte_at(bytes, offset + i).toChar())
    return builder.toString()
}

private fun has_ascii_prefix(bytes: ByteArray, start: Int, end: Int, prefix: String): Boolean {
    if (end - start < prefix.length) return false
    for (i in prefix.indices) {
        if (byte_at(bytes, start + i) != prefix[i].code) return false
    }
    return true
}

private fun concat_chunks(chunks: List<ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    for (chunk in chunks) out.write(chunk)
    return out.toByteArray()
}

private fun detect_format(bytes: ByteArray): image_format? {
    if (bytes.size >= 3 &&
        byte_at(bytes, 0) == 0xff &&
        byte_at(bytes, 1) == 0xd8 &&
        byte_at(bytes, 2) == 0xff
    ) {
        return image_format.jpeg
    }

    if (bytes.size >= 8 && png_signature.indices.all { byte_at(bytes, it) == png_signature[it] }) {
        return image_format.png
    }

    if (bytes.size >= 12 &&
        read_ascii(bytes, 0, 4) == "RIFF" &&
        read_ascii(bytes, 8, 4) == "WEBP"
    ) {
        return image_format.webp
    }

    return null
}

private fun jpeg_segment(marker: Int, payload: ByteArray): ByteArray {
    val length = payload.size + 2
    return byteArrayOf(0xff.toByte(), marker.toByte(), (length ushr 8).toByte(), length.toByte()) + payload
}

private fun clean_jfif_segment(payload: ByteArray): ByteArray? {
    if (payload.size < 12 || !has_ascii_prefix(payload, 0, payload.size, "JFIF\u0000")) return null
    return jpeg_segment(0xe0, payload.copyOf(12) + ByteArray(2))
}

private fun clean_icc_segment(payload: ByteArray): ByteArray? {
    val start = ICC_SEGMENT_HEADER.length + 2
    if (payload.size < start || !has_ascii_prefix(payload, 0, payload.size, ICC_SEGMENT_HEADER)) return null
    if (byte_at(payload, start - 2) != 1 || byte_at(payload, start - 1) != 1) return null
    val profile = standard_icc_profile(payload.copyOfRange(start, payload.size)) ?: return null
    return jpeg_segment(0xe2, payload.copyOf(start) + profile)
}

private fun clean_adobe_segment(payload: ByteArray): ByteArray? {
    if (payload.size < 12 || !has_ascii_prefix(payload, 0, payload.size, "Adobe")) return null
    val clean = payload.copyOf(5) + ByteArray(7)
    clean[6] = 100
    clean[11] = payload[11]
    return jpeg_segment(0xee, clean)
}

private fun clean_app_segment(marker: Int, payload: ByteArray): ByteArray? = when (marker) {
    0xe0 -> clean_jfif_segment(payload)
    0xe2 -> clean_icc_segment(payload)
    0xee -> clean_adobe_segment(payload)
    else -> null
}

private fun read_exif_orientation(payload: ByteArray): Int? {
    if (!has_ascii_prefix(payload, 0, payload.size, EXIF_HEADER)) return null
    val tiff = EXIF_HEADER.length
    if (tiff + 8 > payload.size) return null
    val little_endian = when (read_ascii(payload, tiff, 2)) {
        "II" -> true
        "MM" -> false
        else -> return null
    }
    fun read_u16(at: Int): Int = if (little_endian) {
        byte_at(payload, at) or (byte_at(payload, at + 1) shl 8)
    } else {
        (byte_at(payload, at) shl 8) or byte_at(payload, at + 1)
    }
    fun read_u32(at: Int): Long = if (little_endian) read_u32_le(payload, at) else read_u32_be(payload, at)
    if (read_u16(tiff + 2) != 0x002a) return null
    val ifd_offset = read_u32(tiff + 4)
    if (ifd_offset + tiff + 2 > payload.size) return null
    val ifd = tiff + ifd_offset.toInt()
    for (index in 0 until read_u16(ifd)) {
        val entry = ifd + 2 + index * 12
        if (entry + 12 > payload.size) return null
        if (read_u16(entry) != 0x0112) continue
        if (read_u16(entry + 2) != 3 || read_u32(entry + 4) != 1L) return null
        return read_u16(entry + 8).takeIf { it in 2..8 }
    }
    return null
}

private fun build_orientation_segment(orientation: Int): ByteArray {
    val tiff = byteArrayOf(
        0x4d, 0x4d, 0x00, 0x2a, 0x00, 0x00, 0x00, 0x08,
        0x00, 0x01,
        0x01, 0x12, 0x00, 0x03, 0x00, 0x00, 0x00, 0x01, 0x00, orientation.toByte(), 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00,
    )
    return jpeg_segment(0xe1, EXIF_HEADER.toByteArray(Charsets.US_ASCII) + tiff)
}

private fun find_scan_end(bytes: ByteArray, scan_start: Int): Int {
    var at = scan_start
    while (at + 1 < bytes.size) {
        if (byte_at(bytes, at) != 0xff) {
            at += 1
            continue
        }
        val next = byte_at(bytes, at + 1)
        if (next == 0xff) {
            at += 1
            continue
        }
        if (next != 0x00 && next !in 0xd0..0xd7) return at
        at += 2
    }
    return bytes.size
}

private fun strip_jpeg(bytes: ByteArray): ByteArray? {
    if (bytes.size < 4 || byte_at(bytes, 0) != 0xff || byte_at(bytes, 1) != 0xd8) return null

    val kept = mutableListOf(bytes.copyOfRange(0, 2))
    val rebuilt = mutableSetOf<Int>()
    var offset = 2
    var has_scan = false
    var has_orientation = false

    while (offset < bytes.size) {
        if (byte_at(bytes, offset) != 0xff) return null

        var marker_offset = offset

        while (marker_offset < bytes.size && byte_at(bytes, marker_offset) == 0xff) {
            marker_offset++
        }

        if (marker_offset >= bytes.size) return if (has_scan) concat_chunks(kept) else null

        val marker = byte_at(bytes, marker_offset)

        if (marker == 0xd8) return null

        if (marker == 0xd9) {
            if (!has_scan) return null
            kept.add(bytes.copyOfRange(offset, marker_offset + 1))
            return concat_chunks(kept)
        }

        if (marker == 0x01 || marker in 0xd0..0xd7) {
            kept.add(bytes.copyOfRange(offset, marker_offset + 1))
            offset = marker_offset + 1
            continue
        }

        val length_offset = marker_offset + 1

        if (length_offset + 1 >= bytes.size) return null

        val segment_length = (byte_at(bytes, length_offset) shl 8) or byte_at(bytes, length_offset + 1)

        if (segment_length < 2) return null

        val segment_end = length_offset + segment_length

        if (segment_end > bytes.size) return null

        if (marker == 0xda) {
            val scan_end = find_scan_end(bytes, segment_end)
            kept.add(bytes.copyOfRange(offset, scan_end))
            offset = scan_end
            has_scan = true
            continue
        }

        if (marker == 0xfe || marker in 0xe0..0xef) {
            val payload = bytes.copyOfRange(length_offset + 2, segment_end)
            val clean = if (marker in rebuilt) null else clean_app_segment(marker, payload)

            if (clean != null) {
                kept.add(clean)
                rebuilt.add(marker)
            }

            if (marker == 0xe1 && !has_scan && !has_orientation) {
                read_exif_orientation(payload)?.let {
                    kept.add(build_orientation_segment(it))
                    has_orientation = true
                }
            }

            offset = segment_end
            continue
        }

        kept.add(bytes.copyOfRange(offset, segment_end))
        offset = segment_end
    }

    return if (has_scan) concat_chunks(kept) else null
}

private fun u32_be(value: Long): ByteArray =
    byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())

private fun inflate_profile(data: ByteArray): ByteArray? {
    val inflater = Inflater()
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    try {
        inflater.setInput(data)
        while (!inflater.finished()) {
            val count = inflater.inflate(buffer)
            if ((count == 0 && !inflater.finished()) || out.size() + count > MAX_ICC_BYTES) return null
            out.write(buffer, 0, count)
        }
    } finally {
        inflater.end()
    }
    return out.toByteArray()
}

private fun deflate_profile(data: ByteArray): ByteArray {
    val deflater = Deflater()
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(1024)
    try {
        deflater.setInput(data)
        deflater.finish()
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
    } finally {
        deflater.end()
    }
    return out.toByteArray()
}

private fun clean_png_icc_chunk(payload: ByteArray): ByteArray? {
    val name_end = payload.indexOf(0)
    if (name_end !in 1..79 || name_end + 2 > payload.size || byte_at(payload, name_end + 1) != 0) return null
    val stored = try {
        inflate_profile(payload.copyOfRange(name_end + 2, payload.size))
    } catch (_: java.util.zip.DataFormatException) {
        null
    } ?: return null
    val profile = standard_icc_profile(stored) ?: return null
    val body = "iCCPicc\u0000\u0000".toByteArray(Charsets.US_ASCII) + deflate_profile(profile)
    val crc = CRC32().apply { update(body) }.value
    return u32_be(body.size - 4L) + body + u32_be(crc)
}

private fun strip_png(bytes: ByteArray): ByteArray? {
    if (bytes.size < 8) return null

    for (i in 0 until 8) {
        if (byte_at(bytes, i) != png_signature[i]) return null
    }

    val kept = mutableListOf(bytes.copyOfRange(0, 8))
    var offset = 8
    var saw_end = false

    while (offset + 8 <= bytes.size) {
        val length = read_u32_be(bytes, offset)

        if (length > 0x7fffffffL) return null

        val type = read_ascii(bytes, offset + 4, 4)
        val chunk_end = offset.toLong() + 12L + length

        if (chunk_end > bytes.size.toLong()) return null

        val is_critical = (byte_at(bytes, offset + 4) and 0x20) == 0

        if (png_keep_chunks.contains(type)) {
            kept.add(bytes.copyOfRange(offset, chunk_end.toInt()))
        } else if (is_critical) {
            return null
        } else if (type == "iCCP") {
            clean_png_icc_chunk(bytes.copyOfRange(offset + 8, chunk_end.toInt() - 4))?.let(kept::add)
        }

        offset = chunk_end.toInt()

        if (type == "IEND") {
            saw_end = true
            break
        }
    }

    if (!saw_end) return null

    return concat_chunks(kept)
}

private fun webp_chunk(fourcc: String, payload: ByteArray): ByteArray {
    val chunk = ByteArray(8 + payload.size + payload.size % 2)
    fourcc.toByteArray(Charsets.US_ASCII).copyInto(chunk)
    write_u32_le(chunk, 4, payload.size.toLong())
    payload.copyInto(chunk, 8)
    return chunk
}

private fun clean_webp_chunks(bytes: ByteArray): List<ByteArray>? {
    val kept = mutableListOf<ByteArray>()
    var header: ByteArray? = null
    var has_icc = false
    var offset = 0

    while (offset + 8 <= bytes.size) {
        val fourcc = read_ascii(bytes, offset, 4)
        val size = read_u32_le(bytes, offset + 4)
        val chunk_end = offset.toLong() + 8L + size + size % 2L

        if (chunk_end > bytes.size.toLong()) return null

        val payload = bytes.copyOfRange(offset + 8, offset + 8 + size.toInt())

        if (fourcc in webp_image_chunks) {
            kept.add(webp_chunk(fourcc, payload))
        } else if (fourcc == "VP8X" && size >= 10L && header == null) {
            header = webp_chunk(fourcc, payload.copyOf(10))
            kept.add(header)
        } else if (fourcc == "ANMF" && size >= WEBP_FRAME_HEADER_BYTES) {
            val frame = clean_webp_chunks(payload.copyOfRange(WEBP_FRAME_HEADER_BYTES, payload.size)) ?: return null
            kept.add(webp_chunk(fourcc, concat_chunks(listOf(payload.copyOf(WEBP_FRAME_HEADER_BYTES)) + frame)))
        } else if (fourcc == "ICCP" && header != null && !has_icc) {
            standard_icc_profile(payload)?.let {
                kept.add(webp_chunk(fourcc, it))
                has_icc = true
            }
        }

        offset = chunk_end.toInt()
    }

    if (header != null) {
        val flags = (byte_at(header, 8) and WEBP_FLAGS_KEPT) or (if (has_icc) WEBP_FLAG_ICC else 0)
        header[8] = flags.toByte()
    }

    return kept
}

private fun strip_webp(bytes: ByteArray): ByteArray? {
    if (bytes.size < 12) return null
    if (read_ascii(bytes, 0, 4) != "RIFF") return null
    if (read_ascii(bytes, 8, 4) != "WEBP") return null

    val declared_end = minOf(bytes.size.toLong(), 8L + read_u32_le(bytes, 4)).toInt()

    if (declared_end < 12) return null

    val kept = clean_webp_chunks(bytes.copyOfRange(12, declared_end))

    if (kept.isNullOrEmpty()) return null

    val out = concat_chunks(listOf(bytes.copyOf(12)) + kept)

    write_u32_le(out, 4, out.size - 8L)

    return out
}

private fun strip_lossless(bytes: ByteArray, format: image_format): ByteArray? = when (format) {
    image_format.jpeg -> strip_jpeg(bytes)
    image_format.png -> strip_png(bytes)
    image_format.webp -> strip_webp(bytes)
}

fun strip_metadata(data: ByteArray): strip_result {
    val format = detect_format(data) ?: return strip_result(data, strip_status.unsupported)

    val stripped = try {
        strip_lossless(data, format)
    } catch (_: Throwable) {
        null
    }

    if (stripped != null && stripped.isNotEmpty()) {
        return strip_result(stripped, strip_status.stripped)
    }

    return strip_result(data, strip_status.failed)
}
