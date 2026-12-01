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

package org.astermail.android.ui.settings.detail

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryEmailReadableNoticeTest {

    private fun read_source(path: String): String = File(path).readText().replace("\r\n", "\n")

    private val screen = read_source("src/main/kotlin/org/astermail/android/ui/settings/detail/recovery_email_screen.kt")

    private val locale_dirs = listOf(
        "values", "values-ar", "values-de", "values-es", "values-fr", "values-hi", "values-it", "values-ja",
        "values-ko", "values-nl", "values-pl", "values-pt", "values-pt-rBR", "values-ru", "values-tr", "values-zh-rCN",
    )

    @Test
    fun the_address_field_carries_the_readable_copy_notice() {
        val field_at = screen.indexOf("label = stringResource(R.string.recovery_email),\n            placeholder")
        assertTrue("missing recovery address field", field_at >= 0)
        val save_at = screen.indexOf("stringResource(R.string.update_recovery_email)", field_at)
        assertTrue("missing save button", save_at > field_at)
        val between = screen.substring(field_at, save_at)
        assertTrue(
            "the add and edit field must show the readable copy notice",
            between.contains("stringResource(R.string.recovery_email_readable_notice)"),
        )
        assertTrue(
            "the notice must sit beside the field, outside any condition",
            between.contains(
                "\n        )\n        Spacer(Modifier.height(AsterSpacing.xs))\n        Text(\n" +
                    "            text = stringResource(R.string.recovery_email_readable_notice),",
            ),
        )
    }

    @Test
    fun every_locale_defines_the_notice() {
        val missing = locale_dirs.filterNot { dir ->
            read_source("src/main/res/$dir/strings_recovery_delivery.xml")
                .contains("<string name=\"recovery_email_readable_notice\">")
        }
        assertTrue("missing in $missing", missing.isEmpty())
    }
}
