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

package org.astermail.android

internal const val EXIT_REPORT_LIMIT = 4

internal data class ExitReportPlan(val report: List<Long>, val new_last_seen: Long)

internal fun plan_exit_reports(
    timestamps: List<Long>,
    last_seen: Long,
    installed_at: Long,
    can_report: Boolean,
    limit: Int = EXIT_REPORT_LIMIT,
): ExitReportPlan? {
    val newest = timestamps.maxOrNull() ?: return null
    if (newest <= last_seen) return null
    if (!can_report) return null
    val report = timestamps
        .filter { it > last_seen && it > installed_at }
        .sorted()
        .takeLast(limit)
    return ExitReportPlan(report, newest)
}
