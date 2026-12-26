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

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.Resources
import android.graphics.Bitmap
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.android.EntryPointAccessors
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.astermail.android.R
import org.astermail.android.security.AppLockStore
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshotStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class NotificationConversationStyleTest {

    @Suppress("DEPRECATION")
    private class stub_resources(base: Resources) :
        Resources(base.assets, base.displayMetrics, base.configuration) {
        override fun getText(id: Int): CharSequence = when (id) {
            R.string.app_name -> "Aster Mail"
            R.string.notif_new_message -> "New message"
            else -> "label"
        }
    }

    private class stub_context(base: Context) : ContextWrapper(base) {
        private val stubbed = stub_resources(base.resources)
        override fun getResources(): Resources = stubbed
        override fun getApplicationContext(): Context = this
    }

    private lateinit var context: Context
    private lateinit var manager: NotificationManager

    private val item_id = "fd4c753b-0de6-4fa4-aeec-23f1a0434ae2"
    private val message_id = MailPollingWorker.message_notification_id(item_id.hashCode())

    @Before
    fun set_up() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager = application.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancelAll()
        context = stub_context(application)
        ShortcutManagerCompat.removeAllDynamicShortcuts(context)
    }

    @After
    fun tear_down() {
        unmockkAll()
        LockKeyHolder.close()
    }

    private fun app_lock_off_and_private_mode_off() {
        val lock_store = mockk<AppLockStore>()
        every { lock_store.is_configured() } returns false
        val entry = mockk<MailPollingWorker.MailRepositoryEntryPoint>()
        every { entry.app_lock_store() } returns lock_store
        mockkStatic(EntryPointAccessors::class)
        every {
            EntryPointAccessors.fromApplication(any(), MailPollingWorker.MailRepositoryEntryPoint::class.java)
        } returns entry
        MailPollingWorker.set_private_notifications(context, false)
    }

    private fun sender_shortcut_ids(): List<String> =
        ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }.filter { it.startsWith(SENDER_SHORTCUT_PREFIX) }

    private fun post(large_icon: Bitmap?) {
        MailPollingWorker.show_message(
            context = context,
            sender = "Alice Example",
            subject = "Lunch on Friday",
            preview = "Are you free at noon?",
            message_id = message_id,
            item_id = item_id,
            silent = true,
            large_icon = large_icon,
            sender_email = "alice@example.com",
        )
    }

    private fun posted(): Notification = manager.activeNotifications.single { it.id == message_id }.notification

    private fun sender_photo(): Bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)

    @Test
    fun a_sender_photo_rides_on_the_sender_person_instead_of_a_large_icon() {
        post(sender_photo())

        val notification = posted()
        assertNull(notification.getLargeIcon())
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        assertNotNull(style)
        assertFalse(style!!.isGroupConversation)
        val message = style.messages.single()
        assertEquals("Alice Example", message.person?.name?.toString())
        assertNotNull(message.person?.icon)
        assertTrue(message.text.toString().startsWith("Lunch on Friday"))
        assertEquals(R.drawable.ic_notification, notification.smallIcon.resId)
    }

    @Test
    fun without_a_photo_the_sender_gets_a_generated_avatar_and_no_app_logo() {
        post(null)

        val notification = posted()
        assertNull(notification.getLargeIcon())
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        assertNotNull(style)
        assertNotNull(style!!.messages.single().person?.icon)
    }

    @Test
    fun the_posted_sender_avatar_is_clipped_to_a_circle() {
        val photo = sender_photo().apply { eraseColor(android.graphics.Color.BLUE) }

        post(photo)

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted())
        val icon = requireNotNull(style!!.messages.single().person?.icon)
        val shown = (icon.loadDrawable(context) as android.graphics.drawable.BitmapDrawable).bitmap
        assertEquals(0, android.graphics.Color.alpha(shown.getPixel(0, 0)))
        assertEquals(android.graphics.Color.BLUE, shown.getPixel(shown.width / 2, shown.height / 2))
    }

    @Test
    fun the_conversation_is_linked_to_a_long_lived_sender_shortcut() {
        app_lock_off_and_private_mode_off()
        post(sender_photo())

        val shortcut_id = posted().shortcutId
        assertNotNull(shortcut_id)
        val shortcut = context.getSystemService(ShortcutManager::class.java)
            .dynamicShortcuts.single { it.id == shortcut_id }
        assertTrue(shortcut.javaClass.getMethod("isLongLived").invoke(shortcut) as Boolean)
        assertEquals("Alice Example", shortcut.shortLabel.toString())
        assertFalse(shortcut.isExcludedFromSurfaces(ShortcutInfo.SURFACE_LAUNCHER))
    }

    @Test
    fun the_lock_screen_version_carries_no_sender_or_photo() {
        post(sender_photo())

        val public_version = posted().publicVersion
        assertNotNull(public_version)
        assertNull(public_version.getLargeIcon())
        assertNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(public_version))
        assertEquals("Aster Mail", public_version.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
    }

    @Test
    fun clearing_sender_shortcuts_removes_every_conversation_shortcut() {
        app_lock_off_and_private_mode_off()
        post(sender_photo())
        assertTrue(sender_shortcut_ids().isNotEmpty())

        clear_sender_shortcuts(context)

        assertTrue(ShortcutManagerCompat.getDynamicShortcuts(context).none { it.id.startsWith(SENDER_SHORTCUT_PREFIX) })
    }

    @Test
    fun private_mode_publishes_no_sender_shortcut_but_keeps_the_sender_avatar() {
        post(sender_photo())

        val notification = posted()
        assertNull(notification.shortcutId)
        assertTrue(sender_shortcut_ids().isEmpty())
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        assertNotNull(style!!.messages.single().person?.icon)
    }

    @Test
    fun turning_private_mode_on_clears_existing_sender_shortcuts() {
        app_lock_off_and_private_mode_off()
        post(sender_photo())
        assertTrue(sender_shortcut_ids().isNotEmpty())

        MailPollingWorker.set_private_notifications(context, true)

        assertTrue(sender_shortcut_ids().isEmpty())
    }

    @Test
    fun enabling_app_lock_clears_existing_sender_shortcuts() {
        app_lock_off_and_private_mode_off()
        post(sender_photo())
        assertTrue(sender_shortcut_ids().isNotEmpty())
        val prefs = context.getSharedPreferences("app_lock_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns prefs
        val key_store = mockk<SessionKeyStore>(relaxed = true)
        every { key_store.has_sealed_values() } returns false
        val snapshot_store = mockk<SessionSnapshotStore>(relaxed = true)
        every { snapshot_store.has_sealed_values() } returns false
        val store = AppLockStore(
            context,
            dagger.Lazy<SessionKeyStore> { key_store },
            dagger.Lazy<SessionSnapshotStore> { snapshot_store },
        )

        store.setup_pin("482916", "numeric", 6)

        assertTrue(store.is_configured())
        assertTrue(sender_shortcut_ids().isEmpty())
    }
}
