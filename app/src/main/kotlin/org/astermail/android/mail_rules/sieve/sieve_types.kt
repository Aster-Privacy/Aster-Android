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

package org.astermail.android.mail_rules.sieve

enum class SieveProblemCode {
    SCRIPT_TOO_LARGE,
    INVALID_CHARACTER,
    UNEXPECTED_TEXT,
    UNCLOSED_STRING,
    UNCLOSED_COMMENT,
    MISSING_SEMICOLON,
    UNCLOSED_BLOCK,
    NESTING_TOO_DEEP,
    STRING_TOO_LONG,
    LIST_TOO_LONG,
    INVALID_NUMBER,
    REQUIRE_NOT_FIRST,
    EXTENSION_UNSUPPORTED,
    EXTENSION_NOT_REQUIRED,
    COMMAND_UNSUPPORTED,
    TEST_UNSUPPORTED,
    ARGUMENT_UNSUPPORTED,
    ARGUMENTS_INVALID,
    COMPARATOR_UNSUPPORTED,
    HEADER_NAME_INVALID,
    ADDRESS_HEADER_UNSUPPORTED,
    FLAG_UNSUPPORTED,
    PATTERN_TOO_COMPLEX,
    VALUE_TOO_LONG,
    FOLDER_MISSING,
    FOLDER_AMBIGUOUS,
    FOLDER_IS_LABEL,
    FOLDER_NOT_ALLOWED,
    TWO_DESTINATIONS,
    DISCARDS_EVERYTHING,
    SCRIPT_TOO_COMPLEX,
    TOO_MANY_RULES,
}

data class SieveProblem(val code: SieveProblemCode, val line: Int, val detail: String? = null)

enum class SieveWarningCode { FLAG_AFTER_DELIVERY, UNREACHABLE, NO_EFFECT }

data class SieveWarning(val code: SieveWarningCode, val line: Int)

sealed interface SieveArgument {
    val line: Int

    data class Tag(val name: String, override val line: Int) : SieveArgument
    data class Number(val value: Long, override val line: Int) : SieveArgument
    data class Strings(
        val values: List<String>,
        val is_list: Boolean,
        override val line: Int,
    ) : SieveArgument
}

open class SieveTest(
    val name: String,
    val line: Int,
    val arguments: List<SieveArgument>,
    val tests: List<SieveTest>,
)

class SieveCommand(node: SieveTest, val block: List<SieveCommand>?) :
    SieveTest(node.name, node.line, node.arguments, node.tests)

object SieveLimits {
    const val SCRIPT_BYTES = 32 * 1024
    const val DEPTH = 15
    const val STRING_BYTES = 1000
    const val LIST_ENTRIES = 100
    const val RULES = 50
    const val RULE_NODES = 500
    const val SCRIPT_NODES = 4000
    const val CONDITION_DEPTH = 32
    const val LEVEL_CONDITIONS = 32
    const val REGEX_CONDITIONS = 400
    const val WILDCARDS = 2
    const val BODY_BYTES = 480 * 1024
}

class SieveError(val problem: SieveProblem) : Exception(problem.code.name) {
    constructor(code: SieveProblemCode, line: Int, detail: String? = null) :
        this(SieveProblem(code, line, detail))
}

internal fun utf8_length(value: String): Int = value.toByteArray(Charsets.UTF_8).size
