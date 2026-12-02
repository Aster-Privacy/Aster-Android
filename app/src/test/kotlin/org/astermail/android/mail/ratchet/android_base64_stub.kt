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

package org.astermail.android.mail.ratchet

import android.util.Base64
import io.mockk.every
import io.mockk.mockkStatic

internal fun stub_android_base64() {
    mockkStatic(Base64::class)
    every { Base64.encodeToString(any(), any()) } answers {
        val bytes = firstArg<ByteArray>()
        if (secondArg<Int>() and Base64.URL_SAFE != 0) {
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        } else {
            java.util.Base64.getEncoder().encodeToString(bytes)
        }
    }
    every { Base64.decode(any<String>(), any()) } answers {
        val value = firstArg<String>()
        if (secondArg<Int>() and Base64.URL_SAFE != 0) {
            val mod = value.length % 4
            val padded = if (mod != 0) value + "=".repeat(4 - mod) else value
            java.util.Base64.getUrlDecoder().decode(padded)
        } else {
            java.util.Base64.getDecoder().decode(value)
        }
    }
}
