//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.

package org.astermail.android.ui.settings.mail_rules

import java.text.NumberFormat
import java.util.Locale
import org.astermail.android.mail_rules.LocalApplyPass
import org.astermail.android.mail_rules.LocalApplyStatus

internal fun format_rule_count(value: Long, locale: Locale): String =
    NumberFormat.getIntegerInstance(locale).format(value)

internal fun shows_server_run_line(local_pass: LocalApplyPass?): Boolean =
    local_pass == null || local_pass.status == LocalApplyStatus.UNSUPPORTED
