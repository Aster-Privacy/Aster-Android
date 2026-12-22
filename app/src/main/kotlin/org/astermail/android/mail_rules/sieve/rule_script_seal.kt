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

import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.astermail.android.crypto.AesGcm

private const val SCRIPT_FORMAT = "aster.sieve"
private const val SCRIPT_FORMAT_VERSION = 1
private const val NONCE_BYTES = 12
private const val MAX_ENCRYPTED_BYTES = 131072

data class RuleScriptText(val source: String, val folders: Map<String, String> = emptyMap())

data class SealedRuleScript(val encrypted_source: String, val source_nonce: String)

class RuleScriptTooLarge : Exception()

fun seal_rule_script(text: RuleScriptText, key: ByteArray): SealedRuleScript {
    val payload = buildJsonObject {
        put("format", SCRIPT_FORMAT)
        put("version", SCRIPT_FORMAT_VERSION)
        put("source", text.source)
        putJsonArray("folders") {
            text.folders.forEach { (name, token) ->
                addJsonArray {
                    add(name)
                    add(token)
                }
            }
        }
    }
    val nonce = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }
    val encrypted = AesGcm.encrypt(key, nonce, payload.toString().toByteArray(Charsets.UTF_8))
    if (encrypted.size > MAX_ENCRYPTED_BYTES) throw RuleScriptTooLarge()
    val encoder = Base64.getEncoder()
    return SealedRuleScript(encoder.encodeToString(encrypted), encoder.encodeToString(nonce))
}

private fun text_of(element: JsonElement?): String? =
    (element as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun read_script_text(raw: String): RuleScriptText? {
    val parsed = Json.parseToJsonElement(raw) as? JsonObject ?: return null
    val version = (parsed["version"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
    val source = text_of(parsed["source"])
    val folders = parsed["folders"] as? JsonArray
    if (text_of(parsed["format"]) != SCRIPT_FORMAT || version != SCRIPT_FORMAT_VERSION) return null
    if (source == null || folders == null) return null
    val tokens = LinkedHashMap<String, String>()
    for (entry in folders) {
        val pair = entry as? JsonArray ?: continue
        val name = text_of(pair.getOrNull(0)) ?: continue
        tokens[name] = text_of(pair.getOrNull(1)) ?: continue
    }
    return RuleScriptText(source, tokens)
}

fun open_rule_script(sealed: SealedRuleScript, keys: List<ByteArray>): RuleScriptText? {
    val decoder = Base64.getDecoder()
    val data = runCatching { decoder.decode(sealed.encrypted_source) }.getOrNull() ?: return null
    val nonce = runCatching { decoder.decode(sealed.source_nonce) }.getOrNull() ?: return null
    val opened = keys.firstNotNullOfOrNull { key ->
        runCatching { AesGcm.decrypt(key, nonce, data) }.getOrNull()
    } ?: return null
    return runCatching { read_script_text(String(opened, Charsets.UTF_8)) }.getOrNull()
}
