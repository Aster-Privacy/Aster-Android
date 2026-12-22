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

private const val UNEXPECTED_TEXT_LENGTH = 40
private val test_owners = setOf("if", "elsif", "not")

fun parse_sieve(source: String): List<SieveCommand> = SieveParser(tokenize_sieve(source)).parse()

private class SieveParser(private val tokens: List<SieveToken>) {
    private var position = 0

    private val current: SieveToken get() = tokens[position]

    fun parse(): List<SieveCommand> {
        val commands = commands(0)
        if (current.kind != SieveTokenKind.END) unexpected()
        return commands
    }

    private fun at_symbol(text: String): Boolean =
        current.kind == SieveTokenKind.SYMBOL && current.text == text

    private fun take_symbol(text: String): Boolean {
        if (!at_symbol(text)) return false
        position++
        return true
    }

    private fun unexpected(): Nothing {
        val token = current
        throw SieveError(
            SieveProblemCode.UNEXPECTED_TEXT,
            token.line,
            when (token.kind) {
                SieveTokenKind.END -> null
                SieveTokenKind.NUMBER -> token.value.toString()
                SieveTokenKind.TAG -> ":${token.text}"
                else -> token.text.take(UNEXPECTED_TEXT_LENGTH)
            },
        )
    }

    private fun commands(depth: Int): List<SieveCommand> {
        val out = mutableListOf<SieveCommand>()
        while (current.kind == SieveTokenKind.IDENTIFIER) out += command(depth)
        return out
    }

    private fun command(depth: Int): SieveCommand {
        val node = named_node(0)
        if (at_symbol("{")) {
            val open_line = current.line
            if (depth >= SieveLimits.DEPTH) throw SieveError(SieveProblemCode.NESTING_TOO_DEEP, open_line)
            position++
            val block = commands(depth + 1)
            if (current.kind == SieveTokenKind.END) {
                throw SieveError(SieveProblemCode.UNCLOSED_BLOCK, open_line)
            }
            if (!take_symbol("}")) unexpected()
            return SieveCommand(node, block)
        }
        if (!take_symbol(";")) {
            if (current.kind != SieveTokenKind.END && current.kind != SieveTokenKind.IDENTIFIER && !at_symbol("}")) {
                unexpected()
            }
            throw SieveError(SieveProblemCode.MISSING_SEMICOLON, tokens[position - 1].line)
        }
        return SieveCommand(node, null)
    }

    private fun named_node(test_depth: Int): SieveTest {
        val token = current
        if (token.kind != SieveTokenKind.IDENTIFIER) unexpected()
        if (test_depth > SieveLimits.DEPTH) throw SieveError(SieveProblemCode.NESTING_TOO_DEEP, token.line)
        position++
        val arguments = generateSequence { argument() }.toList()
        return SieveTest(token.text, token.line, arguments, nested_tests(test_depth + 1))
    }

    private fun nested_tests(depth: Int): List<SieveTest> {
        if (current.kind == SieveTokenKind.IDENTIFIER) {
            val previous = tokens[position - 1]
            val takes_test = previous.kind == SieveTokenKind.IDENTIFIER && previous.text in test_owners
            return if (takes_test) listOf(named_node(depth)) else emptyList()
        }
        if (!take_symbol("(")) return emptyList()
        val tests = mutableListOf(named_node(depth))
        while (take_symbol(",")) tests += named_node(depth)
        if (!take_symbol(")")) unexpected()
        return tests
    }

    private fun argument(): SieveArgument? {
        val token = current
        return when (token.kind) {
            SieveTokenKind.TAG -> SieveArgument.Tag(token.text, token.line).also { position++ }
            SieveTokenKind.NUMBER -> SieveArgument.Number(token.value, token.line).also { position++ }
            SieveTokenKind.STRING ->
                SieveArgument.Strings(listOf(token.text), false, token.line).also { position++ }
            else -> if (at_symbol("[")) string_list() else null
        }
    }

    private fun string_list(): SieveArgument {
        val line = current.line
        val values = mutableListOf<String>()
        position++
        do {
            if (current.kind != SieveTokenKind.STRING) unexpected()
            values += current.text
            position++
            if (values.size > SieveLimits.LIST_ENTRIES) throw SieveError(SieveProblemCode.LIST_TOO_LONG, line)
        } while (take_symbol(","))
        if (!take_symbol("]")) unexpected()
        return SieveArgument.Strings(values, true, line)
    }
}
