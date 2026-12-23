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

import kotlinx.coroutines.runBlocking
import org.astermail.android.R
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.mail_rules.RuleSystemFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleScriptModelTest {
    private fun folder(name: String, parent: String? = null, type: String = "folder") = LabelItem(
        id = name,
        label_token = "t_${parent.orEmpty()}_$name",
        encrypted_name = name,
        folder_type = type,
        is_system = type != "folder",
        parent_token = parent,
    )

    private val work = folder("Work")
    private val nested = folder("Invoices", work.label_token)
    private val folders = listOf(
        folder("inbox", type = "inbox"),
        folder("archive", type = "archive"),
        folder("spam", type = "spam"),
        folder("trash", type = "trash"),
        work,
        nested,
    )

    private fun build(list: List<LabelItem>) = SieveFolderDirectory(
        folders = list,
        label_names = listOf("Friends"),
        system_name = {
            when (it) {
                RuleSystemFolder.INBOX -> "Posteingang"
                RuleSystemFolder.ARCHIVE -> "Archiv"
                RuleSystemFolder.SPAM -> "Spamordner"
                RuleSystemFolder.TRASH -> "Papierkorb"
            }
        },
        closed_names = listOf("Gesendet", "Entw\u00fcrfe"),
    )

    private val directory = build(folders)
    private val strings: ScriptStrings = { id, args -> (listOf(id.toString()) + args).joinToString("|") }
    private val key = ByteArray(32) { it.toByte() }

    private fun compile(source: String) = compile_script(source, directory, strings)

    @Test
    fun `finds folders by path, case and system name`() {
        mapOf(
            "Work" to work.label_token,
            "work" to work.label_token,
            "Work/Invoices" to nested.label_token,
            "Archive" to folders[1].label_token,
            "archiv" to folders[1].label_token,
            "Junk" to folders[2].label_token,
            "Papierkorb" to folders[3].label_token,
        ).forEach { (name, token) -> assertEquals(name, SieveFolderLookup.Folder(token), directory.lookup(name)) }
    }

    @Test
    fun `explains names it can't file into`() {
        mapOf(
            "Invoices" to SieveFolderLookup.Missing,
            "New" to SieveFolderLookup.Missing,
            "" to SieveFolderLookup.Missing,
            "friends" to SieveFolderLookup.Label,
            "Sent" to SieveFolderLookup.NotAllowed,
            "Gesendet" to SieveFolderLookup.NotAllowed,
            "Archive/2024" to SieveFolderLookup.NotAllowed,
            "Work//x" to SieveFolderLookup.NotAllowed,
            " Padded" to SieveFolderLookup.NotAllowed,
        ).forEach { (name, expected) -> assertEquals(name, expected, directory.lookup(name)) }
    }

    @Test
    fun `refuses a name that two folders share and never exports it`() {
        val twins = build(listOf(folder("news"), folder("News").copy(id = "b", label_token = "b")))
        assertEquals(SieveFolderLookup.Ambiguous, twins.lookup("NEWS"))
        assertEquals("b", (twins.lookup("News") as SieveFolderLookup.Folder).token)
        assertEquals("News", twins.export_name("b"))
        val same = build(listOf(folder("News"), folder("News").copy(id = "b", label_token = "b")))
        assertNull(same.export_name("b"))
    }

    @Test
    fun `suggests the nested path and the new name of a renamed folder`() {
        assertEquals("Work/Invoices", directory.suggest("Invoices", null))
        assertEquals("Work", directory.suggest("Old", work.label_token))
        assertNull(directory.suggest("Nothing", null))
    }

    @Test
    fun `sealed text opens with the right key only`() {
        val text = RuleScriptText("keep; # \u00e9 \"x\"\r\n", mapOf("Work" to "t1", "A/B" to "t2"))
        val sealed = seal_rule_script(text, key)
        assertEquals(text, open_rule_script(sealed, listOf(ByteArray(32), key)))
        assertNull(open_rule_script(sealed, listOf(ByteArray(32))))
        assertNull(open_rule_script(sealed.copy(source_nonce = "!"), listOf(key)))
        assertThrows(RuleScriptTooLarge::class.java) {
            seal_rule_script(RuleScriptText("x".repeat(131072)), key)
        }
    }

    @Test
    fun `reads the payload other clients write and refuses other formats`() {
        fun open(payload: String): RuleScriptText? {
            val nonce = ByteArray(12) { 7 }
            val encoder = java.util.Base64.getEncoder()
            val data = org.astermail.android.crypto.AesGcm.encrypt(key, nonce, payload.toByteArray())
            return open_rule_script(SealedRuleScript(encoder.encodeToString(data), encoder.encodeToString(nonce)), listOf(key))
        }
        assertEquals(
            RuleScriptText("keep;", mapOf("Work" to "t1")),
            open("""{"format":"aster.sieve","version":1,"source":"keep;","folders":[["Work","t1"],["Bad"],3]}"""),
        )
        assertNull(open("""{"format":"aster.sieve","version":2,"source":"keep;","folders":[]}"""))
        assertNull(open("""{"format":"other","version":1,"source":"keep;","folders":[]}"""))
        assertNull(open("""{"format":"aster.sieve","version":1,"source":4,"folders":[]}"""))
        assertNull(open("""{"format":"aster.sieve","version":1,"source":"keep;"}"""))
        assertNull(open("keep;"))
    }

    @Test
    fun `describes problems with a line, a short detail and a suggestion`() {
        val problem = compile("require \"fileinto\";\nfileinto \"Invoices\";").result.problems.single()
        val message = describe_problem(problem, directory, emptyMap(), strings)
        assertEquals(2, message.line)
        assertTrue(message.text.startsWith("${R.string.rule_script_problem_folder_missing}|Invoices "))
        assertTrue(message.text.endsWith("${R.string.rule_script_folder_suggestion}|Work/Invoices"))
        val whole = compile("discard;").result.problems.single()
        assertNull(describe_problem(whole, directory, emptyMap(), strings).line)
        val long = SieveProblem(SieveProblemCode.COMMAND_UNSUPPORTED, 1, "\uD83D\uDE00".repeat(70))
        val shortened = describe_problem(long, directory, emptyMap(), strings).text.substringAfter("|")
        assertEquals("\uD83D\uDE00".repeat(60) + "\u2026", shortened)
    }

    @Test
    fun `summarizes what a script does in one fixed order`() {
        val compiled = compile(
            "require [\"fileinto\",\"mailbox\",\"imap4flags\"];\n" +
                "if size :over 5M { discard; stop; }\n" +
                "if size :over 1M { addflag \"\\\\Flagged\"; fileinto \"Work\"; }\n" +
                "elsif size :over 1K { addflag \"\\\\Seen\"; fileinto :create \"New\"; }",
        )
        assertEquals(emptyList<SieveProblem>(), compiled.result.problems)
        assertEquals(mapOf("Work" to work.label_token), compiled.folders)
        assertEquals(
            listOf(
                R.string.rule_script_effect_folders,
                R.string.rule_script_effect_create,
                R.string.rule_script_effect_trash,
                R.string.rule_script_effect_read,
                R.string.rule_script_effect_star,
            ).map { it.toString() },
            describe_effects(compiled, directory, strings).map { it.substringBefore("|") },
        )
    }

    private fun live(compiled: CompiledScript) = compiled.result.rules.mapIndexed { i, rule ->
        MailRule(
            id = "s$i",
            name = rule.name,
            enabled = true,
            match_mode = rule.match_mode ?: org.astermail.android.api.mail_rules.MatchMode.ALL,
            conditions = rule.conditions,
            actions = rule.actions,
            from_script = true,
        )
    }

    @Test
    fun `notices when the stored rules no longer match the script`() {
        val compiled = compile("if header :contains \"subject\" \"a\" { discard; }")
        val rules = live(compiled)
        assertTrue(script_matches_rules(compiled, rules))
        assertFalse(script_matches_rules(compiled, emptyList()))
        assertFalse(script_matches_rules(compiled, rules.map { it.copy(actions = emptyList()) }))
        assertFalse(script_matches_rules(compile("if header :contains \"subject\" \"b\" { discard; }"), rules))
    }

    @Test
    fun `shows the script once, where its last rule is`() {
        val script = live(compile("if size :over 1M { discard; }")).single()
        val own = script.copy(id = "own", from_script = false)
        val items = group_rules(listOf(script, own, script.copy(id = "s9")))
        assertEquals(listOf("own", SCRIPT_ITEM_ID), items.map { it.id })
        assertEquals(listOf("s0", "s9"), items.last().rules.map { it.id })
    }

    @Test
    fun `accepts the example with and without the folder`() {
        listOf(
            folders to listOf("Invoices"),
            folders + folder("Invoices") to emptyList<String>(),
        ).forEach { (present, created) ->
            val result = compile_script(EXAMPLE_SCRIPT, build(present), strings).result
            assertTrue(result.problems.isEmpty())
            assertTrue(result.warnings.isEmpty())
            assertEquals(1, result.rules.size)
            assertEquals(created, result.folders_to_create)
        }
    }

    @Test
    fun `refuses new folder names that change how text is displayed`() {
        listOf("\u202E", "\u2066", "\u0007").forEach { hidden ->
            val source = "require [\"fileinto\", \"mailbox\"];\nfileinto :create \"In${hidden}box\";"
            val problems = compile(source).result.problems
            assertEquals(listOf(SieveProblemCode.FOLDER_NOT_ALLOWED), problems.map { it.code })
            val text = describe_problem(problems.first(), directory, emptyMap(), strings).text
            assertTrue(text.contains("In\uFFFDbox"))
            assertFalse(text.contains(hidden))
        }
    }

    @Test
    fun `treats only the plain inbox name as the inbox`() {
        listOf("inbox", "INBOX", "Inbox").forEach { assertTrue(is_inbox_name(it)) }
        listOf("\u0131nbox", "\u0130nbox").forEach { name ->
            assertFalse(is_inbox_name(name))
            val source = "require [\"fileinto\", \"mailbox\"];\nfileinto :create \"$name\";"
            assertEquals(listOf(name), compile(source).result.folders_to_create)
        }
    }

    @Test
    fun `counts only growth against the plan`() {
        assertNull(rules_over_limit(9, 0, 5, -1))
        assertNull(rules_over_limit(3, 3, 9, 2))
        assertNull(rules_over_limit(2, 0, 0, 2))
        assertEquals(RulesOverLimit(3, 1), rules_over_limit(3, 1, 2, 2))
        assertEquals(RulesOverLimit(3, 0), rules_over_limit(3, 0, 5, 2))
    }

    @Test
    fun `creates each missing part of a path under its parent`() = runBlocking {
        val calls = mutableListOf<Pair<String, String?>>()
        val made = create_script_folders(listOf("Work/New/Deep"), folders, ::build) { name, parent ->
            calls.add(name to parent)
            folder(name, parent)
        }
        val new_token = "t_${work.label_token}_New"
        assertEquals(listOf("New" to work.label_token, "Deep" to new_token), calls)
        assertNull(made.failed)
        assertNotNull(made.directory.path_of("t_${new_token}_Deep"))
        val failed = create_script_folders(listOf("A/B"), folders, ::build) { _, _ -> null }
        assertEquals("A", failed.failed)
    }
}
