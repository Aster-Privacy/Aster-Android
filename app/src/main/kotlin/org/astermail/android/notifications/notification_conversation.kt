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

package org.astermail.android.notifications

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import androidx.core.app.Person
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.astermail.android.MainActivity
import java.security.MessageDigest
import java.util.Locale

internal const val SENDER_SHORTCUT_PREFIX = "sender_"
private const val SENDER_SHORTCUT_HASH_BYTES = 12

fun sender_conversation_key(sender_email: String?, sender_name: String): String =
    sender_email?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        ?: sender_name.trim().lowercase(Locale.ROOT)

fun sender_shortcut_id(account_tag: String, conversation_key: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("$account_tag|$conversation_key".toByteArray(Charsets.UTF_8))
    return SENDER_SHORTCUT_PREFIX + digest.take(SENDER_SHORTCUT_HASH_BYTES).joinToString("") { "%02x".format(it) }
}

fun conversation_message_text(subject: String, body: String): String =
    if (body.isBlank()) subject else "$subject\n$body"

private fun circular_avatar_bitmap(source: Bitmap): Bitmap {
    val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    paint.shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    Canvas(output).drawCircle(source.width / 2f, source.height / 2f, minOf(source.width, source.height) / 2f, paint)
    return output
}

fun sender_person(name: String, key: String, avatar: Bitmap?): Person =
    Person.Builder()
        .setName(name)
        .setKey(key)
        .apply { if (avatar != null) setIcon(IconCompat.createWithBitmap(circular_avatar_bitmap(avatar))) }
        .build()

fun publish_sender_shortcut(context: Context, shortcut_id: String, person: Person): ShortcutInfoCompat? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    return runCatching {
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
        val label = person.name?.toString().orEmpty().ifBlank { return null }
        val shortcut = ShortcutInfoCompat.Builder(context, shortcut_id)
            .setShortLabel(label)
            .setLongLived(true)
            .setPerson(person)
            .setIntent(intent)
            .apply { person.icon?.let { setIcon(it) } }
            .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
        shortcut
    }.getOrNull()
}

fun clear_sender_shortcuts(context: Context) {
    runCatching {
        val ids = ShortcutManagerCompat.getShortcuts(
            context,
            ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED,
        ).map { it.id }.filter { it.startsWith(SENDER_SHORTCUT_PREFIX) }
        if (ids.isEmpty()) return
        ShortcutManagerCompat.removeLongLivedShortcuts(context, ids)
        ShortcutManagerCompat.removeDynamicShortcuts(context, ids)
    }
}
