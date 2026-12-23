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

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.astermail.android.api.mail_rules.Action
import org.astermail.android.api.mail_rules.AddressOp
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.CreateRuleRequest
import org.astermail.android.api.mail_rules.NumericOp
import org.astermail.android.api.mail_rules.ReadState
import org.astermail.android.api.mail_rules.TextOp

sealed interface SieveFolderLookup {
    data class Folder(val token: String) : SieveFolderLookup
    data object Label : SieveFolderLookup
    data object NotAllowed : SieveFolderLookup
    data object Missing : SieveFolderLookup
    data object Ambiguous : SieveFolderLookup
}

sealed interface SieveEffect {
    data class Move(val token: String) : SieveEffect
    data class MoveToNew(val name: String) : SieveEffect
    data object Trash : SieveEffect
    data object Read : SieveEffect
    data object Star : SieveEffect
}

data class SieveCompileResult(
    val rules: List<CreateRuleRequest> = emptyList(),
    val effects: List<List<SieveEffect>> = emptyList(),
    val problems: List<SieveProblem> = emptyList(),
    val warnings: List<SieveWarning> = emptyList(),
    val folders_to_create: List<String> = emptyList(),
)

private const val RULE_COLOR = "indigo"
private const val MAX_TESTS_PER_COMMAND = 500
private const val MAX_ADDRESS_LIST_BYTES = 4000
private val header_name_pattern = Regex("[!-9;-~]{1,200}")
private val flag_separator = Regex("[\\t-\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")
private val capabilities = setOf(
    "fileinto",
    "imap4flags",
    "body",
    "subaddress",
    "mailbox",
    "comparator-i;octet",
    "comparator-i;ascii-casemap",
)
private val address_fields = mapOf(
    "from" to SieveAddressField.FROM,
    "to" to SieveAddressField.TO,
    "cc" to SieveAddressField.CC,
    "bcc" to SieveAddressField.BCC,
    "reply-to" to SieveAddressField.REPLY_TO,
)

private class TagRule(
    val group: String,
    val capability: String? = null,
    val takes_strings: Boolean = false,
)

private class TagValue(val name: String, val values: List<String>)

private class ReadArguments(val tags: Map<String, TagValue>, val positional: List<SieveArgument>)

private class Flags(val seen: Boolean, val flagged: Boolean)

private val match_tags = mapOf(
    "is" to TagRule("match"),
    "contains" to TagRule("match"),
    "matches" to TagRule("match"),
    "comparator" to TagRule("comparator", takes_strings = true),
)
private val address_tags = match_tags + mapOf(
    "all" to TagRule("part"),
    "localpart" to TagRule("part"),
    "domain" to TagRule("part"),
    "user" to TagRule("part", "subaddress"),
    "detail" to TagRule("part", "subaddress"),
)
private val body_tags = match_tags + ("text" to TagRule("transform"))
private val size_tags = mapOf("over" to TagRule("size"), "under" to TagRule("size"))
private val flag_tags = mapOf("flags" to TagRule("flags", "imap4flags", true))
private val fileinto_tags = flag_tags + ("create" to TagRule("create", "mailbox"))

private sealed interface Destination {
    data object Inbox : Destination
    data class Folder(val token: String) : Destination
    data class NewFolder(val name: String) : Destination
}

private data class PathState(val destination: Destination?, val discarded: Boolean)

private class Outcome(val stopped: Logic, val states: List<PathState>)

private fun fail(code: SieveProblemCode, line: Int, detail: String? = null): Nothing =
    throw SieveError(code, line, detail)

private fun refused(problem: SieveProblem) = SieveCompileResult(problems = listOf(problem))

private class SieveCompiler(
    private val rule_name: (Int) -> String,
    private val resolve_folder: (String) -> SieveFolderLookup,
) {
    private val builder = ConditionBuilder()
    private val required = mutableSetOf<String>()
    private val problems = mutableListOf<SieveProblem>()
    private val path_problems = mutableListOf<SieveProblem>()
    private val warnings = mutableListOf<SieveWarning>()
    private val folders_to_create = linkedSetOf<String>()
    private val deliveries = LinkedHashMap<Destination, Logic>()
    private val finished = mutableListOf<PathState>()
    private val delivered = mutableListOf<Logic>()
    private var pending_flag_lines = emptyList<Int>()
    private var opaque_tests = 0
    private var first_discard_line = 0
    private var seen = builder.no
    private var flagged = builder.no
    private var discarded = builder.no
    private var delivered_seen = builder.no
    private var delivered_flagged = builder.no

    fun compile(commands: List<SieveCommand>): SieveCompileResult {
        val requirements = commands.takeWhile { it.name == "require" }
        for (command in requirements) attempt { run_require(command) }
        finished += run_block(
            commands.drop(requirements.size),
            builder.yes,
            listOf(PathState(null, false)),
            true,
        ).states
        for (line in pending_flag_lines) warn(SieveWarningCode.FLAG_AFTER_DELIVERY, line)
        val trash = undelivered(discarded)
        val always_discarded = finished.isNotEmpty() &&
            finished.all { it.discarded && it.destination == null }
        if (trash === builder.yes || always_discarded) {
            path_problems += SieveProblem(SieveProblemCode.DISCARDS_EVERYTHING, first_discard_line)
        }
        val found = problems.ifEmpty { path_problems }
        if (found.isNotEmpty()) return SieveCompileResult(problems = found.sortedBy { it.line })
        val result = emit(trash)
        if (result.rules.isEmpty()) warn(SieveWarningCode.NO_EFFECT, 1)
        return result.copy(
            warnings = warnings.sortedBy { it.line },
            folders_to_create = folders_to_create.toList(),
        )
    }

    private fun warn(code: SieveWarningCode, line: Int) {
        warnings += SieveWarning(code, line)
    }

    private fun <T : Any> attempt(run: () -> T): T? = try {
        run()
    } catch (error: SieveError) {
        problems += error.problem
        null
    }

    private fun run_require(command: SieveCommand) {
        val read = read_arguments(command, emptyMap())
        refuse_tests(command)
        refuse_block(command)
        for (name in strings_of(command, read.positional, 1)[0]) {
            required += name
            if (name !in capabilities) {
                problems += SieveProblem(SieveProblemCode.EXTENSION_UNSUPPORTED, command.line, name)
            }
        }
    }

    private fun run_block(
        commands: List<SieveCommand>,
        entry: Logic,
        incoming: List<PathState>,
        reachable: Boolean,
    ): Outcome {
        var stopped = builder.no
        var states = incoming
        var warned = !reachable
        var index = 0
        while (index < commands.size) {
            val command = commands[index]
            val condition = builder.all(entry, builder.negate(stopped))
            val live = reachable && condition !== builder.no && states.isNotEmpty()
            if (!live && !warned) {
                warn(SieveWarningCode.UNREACHABLE, command.line)
                warned = true
            }
            index++
            when (command.name) {
                "if" -> {
                    val chain = mutableListOf(command)
                    while (index < commands.size && commands[index].name in setOf("elsif", "else")) {
                        chain += commands[index]
                        if (commands[index++].name == "else") break
                    }
                    val outcome = run_chain(chain, condition, states, live)
                    stopped = builder.any(stopped, outcome.stopped)
                    if (live) states = outcome.states
                }
                "stop" -> {
                    attempt { read_plain(command) }
                    if (live) finished += states
                    stopped = builder.yes
                    states = emptyList()
                }
                else -> {
                    val before = states
                    val next = attempt { run_action(command, condition, before, live) }
                    if (live && next != null) states = next
                }
            }
        }
        return Outcome(stopped, states)
    }

    private fun run_chain(
        chain: List<SieveCommand>,
        condition: Logic,
        states: List<PathState>,
        live: Boolean,
    ): Outcome {
        val after = linkedSetOf<PathState>()
        var earlier = builder.no
        var stopped = builder.no
        for (branch in chain) {
            val test = attempt { branch_test(branch) } ?: opaque_test()
            val taken = builder.all(builder.negate(earlier), test)
            val entry = builder.all(condition, taken)
            val block = branch.block.orEmpty()
            val reachable = live && entry !== builder.no
            if (live && !reachable && block.isNotEmpty()) {
                warn(SieveWarningCode.UNREACHABLE, block[0].line)
            }
            val outcome = run_block(block, entry, states, reachable)
            if (reachable) {
                after += outcome.states
                stopped = builder.any(stopped, builder.all(taken, outcome.stopped))
            }
            earlier = builder.any(earlier, test)
        }
        if (builder.all(condition, builder.negate(earlier)) !== builder.no) after += states
        return Outcome(stopped, after.toList())
    }

    private fun branch_test(branch: SieveCommand): Logic {
        if (branch.arguments.isNotEmpty() || branch.block == null) refuse_arguments(branch)
        if (branch.name == "else") {
            refuse_tests(branch)
            return builder.yes
        }
        if (branch.tests.size != 1) refuse_arguments(branch)
        return run_test(branch.tests[0])
    }

    private fun opaque_test(): Logic = builder.leaf(header_present("invalid-${opaque_tests++}"))

    private fun run_action(
        command: SieveCommand,
        condition: Logic,
        states: List<PathState>,
        live: Boolean,
    ): List<PathState> = when (command.name) {
        "keep" -> run_keep(command, condition, states, live)
        "fileinto" -> run_fileinto(command, condition, states, live)
        "discard" -> {
            read_plain(command)
            if (!live) {
                states
            } else {
                if (first_discard_line == 0) first_discard_line = command.line
                discarded = builder.any(discarded, condition)
                states.map { it.copy(discarded = true) }.distinct()
            }
        }
        "addflag", "setflag", "removeflag" -> {
            run_flags(command, condition, states, live)
            states
        }
        "require" -> fail(SieveProblemCode.REQUIRE_NOT_FIRST, command.line)
        "elsif", "else" -> refuse_arguments(command)
        else -> fail(SieveProblemCode.COMMAND_UNSUPPORTED, command.line, command.name)
    }

    private fun run_keep(
        command: SieveCommand,
        condition: Logic,
        states: List<PathState>,
        live: Boolean,
    ): List<PathState> {
        val read = read_arguments(command, flag_tags)
        refuse_tests(command)
        refuse_block(command)
        strings_of(command, read.positional, 0)
        val flags = flag_override(read.tags, command.line)
        return if (live) deliver(Destination.Inbox, condition, states, flags, command.line) else states
    }

    private fun run_fileinto(
        command: SieveCommand,
        condition: Logic,
        states: List<PathState>,
        live: Boolean,
    ): List<PathState> {
        need("fileinto", command.line)
        val read = read_arguments(command, fileinto_tags)
        refuse_tests(command)
        refuse_block(command)
        val folder = strings_of(command, read.positional, 1, true)[0][0]
        val flags = flag_override(read.tags, command.line)
        val destination = find_folder(folder, "create" in read.tags, command.line)
        return if (live) deliver(destination, condition, states, flags, command.line) else states
    }

    private fun find_folder(name: String, create: Boolean, line: Int): Destination {
        if (is_inbox_name(name)) return Destination.Inbox
        when (val found = resolve_folder(name)) {
            is SieveFolderLookup.Folder -> return Destination.Folder(found.token)
            SieveFolderLookup.Ambiguous -> fail(SieveProblemCode.FOLDER_AMBIGUOUS, line, name)
            SieveFolderLookup.Label -> fail(SieveProblemCode.FOLDER_IS_LABEL, line, name)
            SieveFolderLookup.NotAllowed -> fail(SieveProblemCode.FOLDER_NOT_ALLOWED, line, name)
            SieveFolderLookup.Missing -> Unit
        }
        if (!create || name.isBlank()) fail(SieveProblemCode.FOLDER_MISSING, line, name)
        folders_to_create += name
        return Destination.NewFolder(name)
    }

    private fun deliver(
        destination: Destination,
        condition: Logic,
        states: List<PathState>,
        override: Flags?,
        line: Int,
    ): List<PathState> {
        val possible = states.filter {
            it.destination == null || it.destination == destination || overlaps(it.destination, condition)
        }
        if (possible.any { it.destination != null && it.destination != destination }) {
            path_problems += SieveProblem(SieveProblemCode.TWO_DESTINATIONS, line)
            return states
        }
        val repeated = possible.any { it.destination == destination }
        fun combine(previous: Logic, value: Logic): Logic = builder.any(
            if (repeated) builder.all(builder.negate(condition), previous) else previous,
            builder.all(condition, value),
        )
        delivered_seen = combine(delivered_seen, override?.let { builder.constant(it.seen) } ?: seen)
        delivered_flagged = combine(delivered_flagged, override?.let { builder.constant(it.flagged) } ?: flagged)
        delivered += condition
        deliveries[destination] = builder.any(deliveries[destination] ?: builder.no, condition)
        pending_flag_lines = emptyList()
        return possible.map { it.copy(destination = destination) }.distinct()
    }

    private fun undelivered(condition: Logic): Logic =
        if (condition === builder.no) {
            condition
        } else {
            builder.all(condition, builder.negate(builder.any(delivered)))
        }

    private fun overlaps(destination: Destination, condition: Logic): Boolean {
        val earlier = deliveries[destination] ?: return false
        return builder.all(earlier, condition) !== builder.no
    }

    private fun run_flags(
        command: SieveCommand,
        condition: Logic,
        states: List<PathState>,
        live: Boolean,
    ) {
        need("imap4flags", command.line)
        val read = read_arguments(command, emptyMap())
        refuse_tests(command)
        refuse_block(command)
        val flags = read_flags(strings_of(command, read.positional, 1)[0], command.line)
        if (!live) return
        if (states.all { it.destination != null || it.discarded }) pending_flag_lines += command.line
        fun update(previous: Logic, named: Boolean): Logic = when {
            command.name != "removeflag" && named -> builder.any(previous, condition)
            command.name == "setflag" || named -> builder.all(previous, builder.negate(condition))
            else -> previous
        }
        seen = update(seen, flags.seen)
        flagged = update(flagged, flags.flagged)
    }

    private fun flag_override(tags: Map<String, TagValue>, line: Int): Flags? =
        tags["flags"]?.let { read_flags(it.values, line) }

    private fun read_flags(values: List<String>, line: Int): Flags {
        var has_seen = false
        var has_flagged = false
        for (name in values.flatMap { it.split(flag_separator) }) {
            when (name.lowercase()) {
                "" -> Unit
                "\\seen" -> has_seen = true
                "\\flagged" -> has_flagged = true
                else -> fail(SieveProblemCode.FLAG_UNSUPPORTED, line, name)
            }
        }
        return Flags(has_seen, has_flagged)
    }

    private fun run_test(test: SieveTest): Logic = when (test.name) {
        "true", "false" -> {
            if (test.arguments.isNotEmpty()) refuse_arguments(test)
            refuse_tests(test)
            builder.constant(test.name == "true")
        }
        "not" -> {
            if (test.arguments.isNotEmpty() || test.tests.size != 1) refuse_arguments(test)
            builder.negate(run_test(test.tests[0]))
        }
        "allof", "anyof" -> {
            if (test.arguments.isNotEmpty() || test.tests.isEmpty()) refuse_arguments(test)
            val parts = test.tests.map { inner -> attempt { run_test(inner) } ?: opaque_test() }
            if (test.name == "allof") builder.all(parts) else builder.any(parts)
        }
        "exists" -> exists_test(test)
        "size" -> size_test(test)
        "header" -> header_test(test)
        "address" -> address_test(test)
        "body" -> body_test(test)
        else -> fail(SieveProblemCode.TEST_UNSUPPORTED, test.line, test.name)
    }

    private fun exists_test(test: SieveTest): Logic {
        val read = read_arguments(test, emptyMap())
        refuse_tests(test)
        val names = strings_of(test, read.positional, 1)[0]
        return builder.all(header_names(names, test.line).map { builder.leaf(header_present(it)) })
    }

    private fun size_test(test: SieveTest): Logic {
        val read = read_arguments(test, size_tags)
        refuse_tests(test)
        val limit = read.positional.singleOrNull() as? SieveArgument.Number ?: refuse_arguments(test)
        val op = when (read.tags["size"]?.name) {
            "over" -> NumericOp.GREATER_THAN
            "under" -> NumericOp.LESS_THAN
            else -> refuse_arguments(test)
        }
        return builder.leaf(Condition.TotalSize(op, limit.value))
    }

    private fun header_test(test: SieveTest): Logic {
        val read = read_arguments(test, match_tags)
        refuse_tests(test)
        val (names, keys) = strings_of(test, read.positional, 2)
        val headers = header_names(names, test.line)
        val patterns = patterns(read.tags, keys, test.line)
        check_product(headers.size, patterns.size, test.line)
        return builder.any(
            headers.flatMap { name ->
                patterns.map { builder.leaf(it.text_condition(SieveTextTarget.Header(name))) }
            },
        )
    }

    private fun body_test(test: SieveTest): Logic {
        need("body", test.line)
        val read = read_arguments(test, body_tags)
        refuse_tests(test)
        val keys = strings_of(test, read.positional, 1)[0]
        return builder.any(
            patterns(read.tags, keys, test.line).map {
                builder.leaf(it.text_condition(SieveTextTarget.Body))
            },
        )
    }

    private fun address_test(test: SieveTest): Logic {
        val read = read_arguments(test, address_tags)
        refuse_tests(test)
        val (names, keys) = strings_of(test, read.positional, 2)
        val part = when (read.tags["part"]?.name) {
            "localpart" -> SieveAddressPart.LOCALPART
            "domain" -> SieveAddressPart.DOMAIN
            "user" -> SieveAddressPart.USER
            "detail" -> SieveAddressPart.DETAIL
            else -> SieveAddressPart.ALL
        }
        val patterns = patterns(read.tags, keys, test.line)
        val headers = header_names(names, test.line)
        check_product(headers.size, patterns.size, test.line)
        return builder.any(
            headers.map { name ->
                val field = address_fields[name]
                    ?: fail(SieveProblemCode.ADDRESS_HEADER_UNSUPPORTED, test.line, name)
                val conditions = patterns.mapNotNull { it.address_condition(field, part) }
                val matched = builder.any(merge_addresses(conditions).map { builder.leaf(it) })
                if (field == SieveAddressField.REPLY_TO) {
                    builder.all(builder.leaf(header_present(name, "[^\\s,]")), matched)
                } else {
                    matched
                }
            },
        )
    }

    private fun merge_addresses(conditions: List<Condition>): List<Condition> {
        val out = mutableListOf<Condition>()
        val open = HashMap<Boolean?, Int>()
        for (condition in conditions) {
            val entry = plain_address_value(condition)
            if (entry == null) {
                out += condition
                continue
            }
            val at = open[entry.second]
            val joined = at?.let { plain_address_value(out[it]) }?.let { "${it.first},${entry.first}" }
            if (at != null && joined != null && utf8_length(joined) <= MAX_ADDRESS_LIST_BYTES) {
                out[at] = with_address_value(condition, joined)
            } else {
                open[entry.second] = out.size
                out += condition
            }
        }
        return out
    }

    private fun plain_address_value(condition: Condition): Pair<String, Boolean?>? = when (condition) {
        is Condition.From -> (condition.value to condition.case_sensitive).takeIf { condition.op == AddressOp.IS }
        is Condition.To -> (condition.value to condition.case_sensitive).takeIf { condition.op == AddressOp.IS }
        is Condition.Cc -> (condition.value to condition.case_sensitive).takeIf { condition.op == AddressOp.IS }
        is Condition.Bcc -> (condition.value to condition.case_sensitive).takeIf { condition.op == AddressOp.IS }
        is Condition.ReplyTo -> (condition.value to condition.case_sensitive).takeIf { condition.op == AddressOp.IS }
        else -> null
    }

    private fun with_address_value(condition: Condition, value: String): Condition = when (condition) {
        is Condition.From -> condition.copy(value = value)
        is Condition.To -> condition.copy(value = value)
        is Condition.Cc -> condition.copy(value = value)
        is Condition.Bcc -> condition.copy(value = value)
        is Condition.ReplyTo -> condition.copy(value = value)
        else -> condition
    }

    private fun patterns(tags: Map<String, TagValue>, keys: List<String>, line: Int): List<PatternCompiler> {
        val match = when (tags["match"]?.name) {
            "contains" -> SieveMatchType.CONTAINS
            "matches" -> SieveMatchType.MATCHES
            else -> SieveMatchType.IS
        }
        val comparator = when (val name = tags["comparator"]?.values?.get(0)) {
            null, "i;ascii-casemap" -> SieveComparator.ASCII_CASEMAP
            "i;octet" -> SieveComparator.OCTET
            else -> fail(SieveProblemCode.COMPARATOR_UNSUPPORTED, line, name)
        }
        return keys.distinct().map { PatternCompiler(match, it, comparator, line) }
    }

    private fun header_names(names: List<String>, line: Int): List<String> {
        for (name in names) {
            if (!header_name_pattern.matches(name)) fail(SieveProblemCode.HEADER_NAME_INVALID, line, name)
        }
        return names.map { it.lowercase() }.distinct()
    }

    private fun check_product(headers: Int, keys: Int, line: Int) {
        if (headers * keys > MAX_TESTS_PER_COMMAND) fail(SieveProblemCode.SCRIPT_TOO_COMPLEX, line)
    }

    private fun need(capability: String, line: Int) {
        if (capability !in required) fail(SieveProblemCode.EXTENSION_NOT_REQUIRED, line, capability)
    }

    private fun refuse_arguments(node: SieveTest): Nothing =
        fail(SieveProblemCode.ARGUMENTS_INVALID, node.line, node.name)

    private fun read_plain(command: SieveCommand) {
        if (command.arguments.isNotEmpty()) refuse_arguments(command)
        refuse_tests(command)
        refuse_block(command)
    }

    private fun refuse_tests(node: SieveTest) {
        if (node.tests.isNotEmpty()) refuse_arguments(node)
    }

    private fun refuse_block(command: SieveCommand) {
        if (command.block != null) refuse_arguments(command)
    }

    private fun read_arguments(node: SieveTest, allowed: Map<String, TagRule>): ReadArguments {
        val tags = LinkedHashMap<String, TagValue>()
        val positional = mutableListOf<SieveArgument>()
        var i = 0
        while (i < node.arguments.size) {
            val argument = node.arguments[i++]
            if (argument !is SieveArgument.Tag) {
                positional += argument
                continue
            }
            val label = ":${argument.name}"
            val rule = allowed[argument.name]
                ?: fail(SieveProblemCode.ARGUMENT_UNSUPPORTED, argument.line, label)
            rule.capability?.let { need(it, argument.line) }
            if (positional.isNotEmpty() || rule.group in tags) {
                fail(SieveProblemCode.ARGUMENTS_INVALID, argument.line, label)
            }
            var values = emptyList<String>()
            if (rule.takes_strings) {
                val next = node.arguments.getOrNull(i++) as? SieveArgument.Strings
                if (next == null || (rule.group == "comparator" && next.is_list)) {
                    fail(SieveProblemCode.ARGUMENTS_INVALID, argument.line, label)
                }
                values = next.values
            }
            tags[rule.group] = TagValue(argument.name, values)
        }
        return ReadArguments(tags, positional)
    }

    private fun strings_of(
        node: SieveTest,
        positional: List<SieveArgument>,
        count: Int,
        single: Boolean = false,
    ): List<List<String>> {
        if (positional.size != count) refuse_arguments(node)
        return positional.map {
            if (it !is SieveArgument.Strings || (single && it.is_list)) refuse_arguments(node)
            it.values
        }
    }

    private class RuleGroup(val condition: Logic) {
        val actions = mutableListOf<Action>()
        val effects = mutableListOf<SieveEffect>()
    }

    private fun emit(trash: Logic): SieveCompileResult {
        val grouped = LinkedHashMap<Int, RuleGroup>()
        fun implicitly_kept(condition: Logic): Logic = undelivered(
            if (condition === builder.no) condition else builder.all(condition, builder.negate(discarded)),
        )
        fun add(condition: Logic, action: Action, effect: SieveEffect) {
            if (condition === builder.no) return
            val group = grouped.getOrPut(condition.id) { RuleGroup(condition) }
            group.actions += action
            group.effects += effect
        }
        for ((destination, condition) in deliveries) {
            when (destination) {
                Destination.Inbox -> Unit
                is Destination.Folder ->
                    add(condition, Action.MoveTo(destination.token), SieveEffect.Move(destination.token))
                is Destination.NewFolder ->
                    add(condition, Action.MoveTo(destination.name), SieveEffect.MoveToNew(destination.name))
            }
        }
        add(trash, Action.Delete, SieveEffect.Trash)
        add(builder.any(delivered_seen, implicitly_kept(seen)), Action.MarkAs(ReadState.READ), SieveEffect.Read)
        add(builder.any(delivered_flagged, implicitly_kept(flagged)), Action.Star, SieveEffect.Star)
        val rules = grouped.values.mapIndexed { index, group ->
            val (match_mode, conditions) = emit_rule_conditions(group.condition)
            CreateRuleRequest(
                name = rule_name(index + 1),
                color = RULE_COLOR,
                enabled = true,
                match_mode = match_mode,
                conditions = conditions,
                actions = group.actions,
            )
        }
        return SieveCompileResult(rules, grouped.values.map { it.effects })
    }
}

internal fun is_inbox_name(name: String): Boolean = name.lowercase() == "inbox"

private class ConditionCount(val nodes: Int, val depth: Int)

private fun regex_key(condition: Condition): Pair<Boolean?, String>? = when (condition) {
    is Condition.Header -> (condition.case_sensitive to condition.value).takeIf { condition.op == TextOp.MATCHES_REGEX }
    is Condition.Body -> (condition.case_sensitive to condition.value).takeIf { condition.op == TextOp.MATCHES_REGEX }
    is Condition.From -> (condition.case_sensitive to condition.value).takeIf { condition.op == AddressOp.MATCHES_REGEX }
    is Condition.To -> (condition.case_sensitive to condition.value).takeIf { condition.op == AddressOp.MATCHES_REGEX }
    is Condition.Cc -> (condition.case_sensitive to condition.value).takeIf { condition.op == AddressOp.MATCHES_REGEX }
    is Condition.Bcc -> (condition.case_sensitive to condition.value).takeIf { condition.op == AddressOp.MATCHES_REGEX }
    is Condition.ReplyTo -> (condition.case_sensitive to condition.value).takeIf { condition.op == AddressOp.MATCHES_REGEX }
    else -> null
}

private fun count_conditions(
    conditions: List<Condition>,
    depth: Int,
    patterns: MutableSet<Pair<Boolean?, String>>,
): ConditionCount {
    var nodes = 0
    var deepest = depth
    for (condition in conditions) {
        nodes++
        regex_key(condition)?.let { patterns += it }
        val children = when (condition) {
            is Condition.And -> condition.conditions
            is Condition.Or -> condition.conditions
            is Condition.Not -> listOf(condition.condition)
            else -> continue
        }
        val inner = count_conditions(children, depth + 1, patterns)
        nodes += inner.nodes
        deepest = maxOf(deepest, inner.depth)
    }
    return ConditionCount(nodes, deepest)
}

private fun rules_fit(rules: List<CreateRuleRequest>): Boolean {
    val patterns = mutableSetOf<Pair<Boolean?, String>>()
    var script_nodes = 0
    for (rule in rules) {
        val size = count_conditions(rule.conditions, 1, patterns)
        script_nodes += size.nodes
        if (size.nodes > SieveLimits.RULE_NODES || size.depth > SieveLimits.CONDITION_DEPTH) return false
    }
    return script_nodes <= SieveLimits.SCRIPT_NODES &&
        patterns.size <= SieveLimits.REGEX_CONDITIONS &&
        utf8_length(Json.encodeToString(rules)) <= SieveLimits.BODY_BYTES
}

fun compile_sieve(
    source: String,
    rule_name: (Int) -> String,
    resolve_folder: (String) -> SieveFolderLookup,
): SieveCompileResult = try {
    val result = SieveCompiler(rule_name, resolve_folder).compile(parse_sieve(source))
    when {
        result.rules.size > SieveLimits.RULES -> refused(SieveProblem(SieveProblemCode.TOO_MANY_RULES, 1))
        rules_fit(result.rules) -> result
        else -> refused(SieveProblem(SieveProblemCode.SCRIPT_TOO_COMPLEX, 1))
    }
} catch (error: SieveError) {
    refused(error.problem)
} catch (_: ConditionTooComplex) {
    refused(SieveProblem(SieveProblemCode.SCRIPT_TOO_COMPLEX, 1))
}
