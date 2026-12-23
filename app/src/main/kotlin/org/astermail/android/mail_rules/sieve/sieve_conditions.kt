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

import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.api.mail_rules.NumericOp

internal enum class GroupKind { AND, OR }

internal sealed class Logic(val id: Int, val size: Int) {
    class Constant(id: Int, val value: Boolean) : Logic(id, 0)
    class Literal(id: Int, val condition: Condition, val negated: Boolean) : Logic(id, 1)
    class Group(id: Int, size: Int, val kind: GroupKind, val children: List<Logic>) : Logic(id, size)
}

internal class ConditionTooComplex : Exception()

private val ALWAYS = Condition.TotalSize(NumericOp.GREATER_THAN, -1)

private fun opposite_of(kind: GroupKind): GroupKind =
    if (kind == GroupKind.AND) GroupKind.OR else GroupKind.AND

internal class ConditionBuilder {
    val yes: Logic = Logic.Constant(0, true)
    val no: Logic = Logic.Constant(1, false)

    private val literals = HashMap<Pair<Boolean, Condition>, Logic>()
    private val groups = HashMap<Pair<GroupKind, List<Int>>, Logic>()
    private val negations = hashMapOf(0 to no, 1 to yes)
    private var next_id = 2

    fun leaf(condition: Condition, negated: Boolean = false): Logic =
        literals.getOrPut(negated to condition) { Logic.Literal(next_id++, condition, negated) }

    fun all(vararg parts: Logic): Logic = group(GroupKind.AND, parts.asList())

    fun all(parts: List<Logic>): Logic = group(GroupKind.AND, parts)

    fun any(vararg parts: Logic): Logic = group(GroupKind.OR, parts.asList())

    fun any(parts: List<Logic>): Logic = group(GroupKind.OR, parts)

    fun constant(value: Boolean): Logic = if (value) yes else no

    fun negate(part: Logic): Logic {
        negations[part.id]?.let { return it }
        val negated = when (part) {
            is Logic.Literal -> leaf(part.condition, !part.negated)
            is Logic.Constant -> constant(!part.value)
            is Logic.Group -> group(opposite_of(part.kind), part.children.map(::negate))
        }
        negations[part.id] = negated
        return negated
    }

    private fun group(kind: GroupKind, parts: List<Logic>): Logic {
        val neutral = constant(kind == GroupKind.AND)
        val absorbing = constant(kind == GroupKind.OR)
        val opposite = opposite_of(kind)
        var children = flatten(kind, parts)
        while (true) {
            if (absorbing.id in children) return absorbing
            children.remove(neutral.id)
            val opposites = children.values.mapTo(HashSet()) { negate(it).id }
            if (children.keys.any { it in opposites }) return absorbing
            var changed = false
            val next = mutableListOf<Logic>()
            for (child in children.values) {
                if (child !is Logic.Group || child.kind != opposite) {
                    next += child
                    continue
                }
                val kept = child.children.filter { it.id !in opposites }
                if (child.children.any { it.id in children }) {
                    changed = true
                } else if (kept.size < child.children.size) {
                    changed = true
                    next += group(opposite, kept)
                } else {
                    next += child
                }
            }
            if (!changed) break
            children = flatten(kind, next)
        }
        val sorted = children.values.sortedBy { it.id }
        if (sorted.isEmpty()) return neutral
        if (sorted.size == 1) return sorted[0]
        return groups.getOrPut(kind to sorted.map { it.id }) {
            val size = 1 + sorted.sumOf { it.size }
            if (size > SieveLimits.RULE_NODES) throw ConditionTooComplex()
            Logic.Group(next_id++, size, kind, sorted)
        }
    }

    private fun flatten(kind: GroupKind, parts: List<Logic>): LinkedHashMap<Int, Logic> {
        val out = LinkedHashMap<Int, Logic>()
        for (part in parts) {
            val children = if (part is Logic.Group && part.kind == kind) part.children else listOf(part)
            for (child in children) out[child.id] = child
        }
        return out
    }
}

private fun wrap(kind: GroupKind, conditions: List<Condition>): Condition = when {
    conditions.size == 1 -> conditions[0]
    kind == GroupKind.AND -> Condition.And(conditions)
    else -> Condition.Or(conditions)
}

private fun limit_level(kind: GroupKind, conditions: List<Condition>): List<Condition> {
    var level = conditions
    while (level.size > SieveLimits.LEVEL_CONDITIONS) {
        level = level.chunked(SieveLimits.LEVEL_CONDITIONS) { wrap(kind, it.toList()) }
    }
    return level
}

private fun emit_children(group: Logic.Group): List<Condition> {
    val negated = mutableListOf<Condition>()
    val out = mutableListOf<Condition>()
    for (child in group.children) {
        if (child is Logic.Literal && child.negated) negated += child.condition else out += emit_condition(child)
    }
    if (negated.isNotEmpty()) {
        val opposite = opposite_of(group.kind)
        out += Condition.Not(wrap(opposite, limit_level(opposite, negated)))
    }
    return limit_level(group.kind, out)
}

private fun emit_condition(logic: Logic): Condition = when (logic) {
    is Logic.Constant -> if (logic.value) ALWAYS else Condition.Not(ALWAYS)
    is Logic.Literal -> if (logic.negated) Condition.Not(logic.condition) else logic.condition
    is Logic.Group -> wrap(logic.kind, emit_children(logic))
}

internal fun emit_rule_conditions(logic: Logic): Pair<MatchMode, List<Condition>> =
    if (logic is Logic.Group) {
        (if (logic.kind == GroupKind.AND) MatchMode.ALL else MatchMode.ANY) to emit_children(logic)
    } else {
        MatchMode.ALL to listOf(emit_condition(logic))
    }
