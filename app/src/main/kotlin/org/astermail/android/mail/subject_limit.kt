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
package org.astermail.android.mail

const val MAX_SUBJECT_LENGTH = 998

private val subject_line_break_run = Regex("""\s*[\x00-\x1f\x7f-\x9f][\s\x00-\x1f\x7f-\x9f]*""")

fun fold_subject_line_breaks(subject: String): String {
    if (subject.none { Character.isISOControl(it) }) return subject
    return subject.replace(subject_line_break_run, " ").trim()
}

fun clamp_subject(raw_subject: String): String {
    val subject = fold_subject_line_breaks(raw_subject)
    if (subject.codePointCount(0, subject.length) <= MAX_SUBJECT_LENGTH) return subject
    return subject.substring(0, subject.offsetByCodePoints(0, MAX_SUBJECT_LENGTH)).trimEnd()
}
