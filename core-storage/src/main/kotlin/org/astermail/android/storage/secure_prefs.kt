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

package org.astermail.android.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

private const val ANDROID_KEY_STORE = "AndroidKeyStore"
private const val health_prefs_name = "aster_secure_prefs_health"
private const val failure_key_prefix = "keystore_failure_"
private const val key_material_lost_flag = "key_material_lost"
private const val shared_prefs_dir_name = "shared_prefs"
private const val quarantine_marker = ".quarantine."
private const val master_key_alias = "aster_prefs_master_v2"
private const val tee_master_key_alias = "aster_prefs_master_v3"
private const val keystore_uri_prefix = "android-keystore://"
private const val tee_wrapped_key_prefix = "tee_v3_"
private const val pref_key_keyset_name = "__androidx_security_crypto_encrypted_prefs_key_keyset__"
private const val pref_value_keyset_name = "__androidx_security_crypto_encrypted_prefs_value_keyset__"
private const val migration_prefs_name = "aster_secure_prefs_migration"
private const val rekeyed_key_prefix = "rekeyed_v2_"
private const val rekey_attempts_prefix = "rekey_attempts_"

const val rekey_max_attempts = 3

internal val create_retry_delays_ms = longArrayOf(150L, 450L)

internal const val rekeyed_suffix = "_v2"

private const val index_prefs_name = "aster_secure_prefs_index"
private const val index_key = "names"

const val warm_index_limit = 64

val prefs_keyset_names: List<String> = listOf(pref_key_keyset_name, pref_value_keyset_name)

fun rewrap_keysets(
    names: List<String>,
    stored: (String) -> Boolean,
    opens_with_new: (String) -> Boolean,
    move_from_old: (String) -> Boolean,
): Boolean {
    for (name in names) {
        if (!stored(name)) continue
        if (runCatching { opens_with_new(name) }.getOrDefault(false)) continue
        if (!runCatching { move_from_old(name) }.getOrDefault(false)) return false
    }
    return true
}

fun late_warm_names(
    indexed: Collection<String>,
    already_open: Set<String>,
    exists: (String) -> Boolean,
): List<String> =
    indexed.asSequence()
        .filterNot { it in already_open }
        .distinct()
        .sorted()
        .take(warm_index_limit)
        .filter(exists)
        .toList()

object SecurePrefs {

    @Volatile
    var key_material_lost: Boolean = false
        private set

    private val opened = java.util.concurrent.ConcurrentHashMap<String, SharedPreferences>()

    @Volatile
    private var cached_master_key: MasterKey? = null

    @Volatile
    private var cached_tee_master_key: MasterKey? = null

    @Volatile
    private var cached_old_aead: com.google.crypto.tink.Aead? = null

    @Volatile
    private var cached_new_aead: com.google.crypto.tink.Aead? = null

    private val master_key_lock = Any()

    private val tee_master_key_lock = Any()

    private val aead_lock = Any()

    @androidx.annotation.VisibleForTesting
    @Volatile
    var open_override: ((Context, String) -> SharedPreferences)? = null

    private val _warm_complete = kotlinx.coroutines.flow.MutableStateFlow(false)
    val warm_complete: kotlinx.coroutines.flow.StateFlow<Boolean> = _warm_complete

    fun is_open(name: String): Boolean = opened.containsKey(name)

    fun open(context: Context, name: String): SharedPreferences {
        opened[name]?.let { return it }
        main_thread_io_guard.check("SecurePrefs.open $name")
        val app = context.applicationContext
        val lock = name_locks.computeIfAbsent(name) { Any() }
        synchronized(lock) {
            opened[name]?.let { return it }
            val override = open_override
            val made = if (override != null) override(app, name) else open_uncached(app, name)
            return made.also {
                opened[name] = it
                remember_opened(app, name)
            }
        }
    }

    private val indexed_names: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun index_prefs(app: Context): SharedPreferences =
        app.getSharedPreferences(index_prefs_name, Context.MODE_PRIVATE)

    private fun remember_opened(app: Context, name: String) {
        if (name in indexed_names) return
        runCatching {
            val prefs = index_prefs(app)
            val current = prefs.getStringSet(index_key, null).orEmpty()
            indexed_names.addAll(current)
            if (name in current || current.size >= warm_index_limit) {
                indexed_names.add(name)
                return
            }
            prefs.edit().putStringSet(index_key, HashSet(current).apply { add(name) }).apply()
            indexed_names.add(name)
        }
    }

    private fun warm_indexed(app: Context) {
        val indexed = runCatching { index_prefs(app).getStringSet(index_key, null).orEmpty().toList() }
            .getOrDefault(emptyList())
        val dir = shared_prefs_dir(app) ?: return
        val names = late_warm_names(indexed, opened.keys) { name ->
            java.io.File(dir, name + rekeyed_suffix + ".xml").exists()
        }
        for (name in names) {
            if (Thread.currentThread().isInterrupted) return
            runCatching { open(app, name) }
        }
    }

    suspend fun open_async(context: Context, name: String): SharedPreferences =
        opened[name] ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { open(context, name) }

    private val name_locks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    private val background_opens: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private val background_io = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task, "aster-prefs-io").apply { isDaemon = true }
    }

    fun open_off_main(context: Context, name: String): SharedPreferences? {
        opened[name]?.let { return it }
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return open(context, name)
        val app = context.applicationContext
        if (background_opens.add(name)) {
            runCatching {
                background_io.execute {
                    try {
                        runCatching { open(app, name) }
                    } finally {
                        background_opens.remove(name)
                    }
                }
            }.onFailure { background_opens.remove(name) }
        }
        return null
    }

    fun with_off_main(context: Context, name: String, block: (SharedPreferences) -> Unit) {
        val app = context.applicationContext
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            runCatching { block(open(app, name)) }
            return
        }
        runCatching {
            background_io.execute { runCatching { block(open(app, name)) } }
        }
    }

    fun edit_off_main(context: Context, name: String, change: (SharedPreferences.Editor) -> Unit) {
        with_off_main(context, name) { prefs -> prefs.edit().also(change).apply() }
    }

    fun warm(
        context: Context,
        names: Collection<String>,
        deferred: Collection<String> = emptyList(),
        after_first_frame: () -> Unit = {},
    ) {
        val app = context.applicationContext
        try {
            val pending = names.filterNot { opened.containsKey(it) }
            if (pending.isNotEmpty()) {
                for (name in pending) {
                    if (Thread.currentThread().isInterrupted) break
                    runCatching { open(app, name) }
                }
            }
            runCatching { after_first_frame() }
        } finally {
            _warm_complete.value = true
        }
        for (name in deferred) {
            if (Thread.currentThread().isInterrupted) return
            runCatching { open(app, name) }
        }
        runCatching { warm_indexed(app) }
    }

    @androidx.annotation.VisibleForTesting
    fun forget_for_test(name: String) {
        opened.remove(name)
    }

    private fun open_uncached(app: Context, name: String): SharedPreferences {
        runCatching { rekey_legacy_prefs(app, name) }
        val file = name + rekeyed_suffix
        return try {
            with_create_retries(create_retry_delays_ms) { create_encrypted(app, file) }
                .also { clear_failure_record(app, file) }
        } catch (failure: Throwable) {
            open_after_failure(app, file)
        }
    }

    fun was_key_material_lost(context: Context): Boolean =
        key_material_lost || health_prefs(context).getBoolean(key_material_lost_flag, false)

    private fun open_after_failure(app: Context, file: String): SharedPreferences {
        quarantine_prefs(app, file)
        return try {
            create_encrypted(app, file).also { clear_failure_record(app, file) }
        } catch (second: Throwable) {
            if (!record_failure(app, file)) {
                StorageHealth.mark_secure_prefs_degraded()
                return InMemoryPrefs()
            }
            reset_key_material(app, file)
            try {
                create_encrypted(app, file).also { clear_failure_record(app, file) }
            } catch (third: Throwable) {
                key_material_lost = true
                StorageHealth.mark_key_material_lost()
                InMemoryPrefs()
            }
        }
    }

    private fun health_prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(health_prefs_name, Context.MODE_PRIVATE)

    private fun migration_prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(migration_prefs_name, Context.MODE_PRIVATE)

    private fun record_failure(context: Context, name: String): Boolean =
        record_failure_in(health_prefs(context), failure_key_prefix + name)

    @androidx.annotation.VisibleForTesting
    fun record_failure_in(prefs: SharedPreferences, key: String): Boolean {
        val already_failed = runCatching { prefs.getBoolean(key, false) }.getOrNull()
        if (already_failed == null) {
            StorageHealth.mark_secure_prefs_degraded()
            return false
        }
        if (already_failed) return true
        val stored = runCatching { prefs.edit().putBoolean(key, true).commit() }.getOrDefault(false)
        if (!stored) StorageHealth.mark_secure_prefs_degraded()
        return false
    }

    private fun clear_failure_record(context: Context, name: String) {
        clear_failure_record_in(health_prefs(context), failure_key_prefix + name)
    }

    @androidx.annotation.VisibleForTesting
    fun clear_failure_record_in(prefs: SharedPreferences, key: String): Boolean {
        val present = runCatching { prefs.contains(key) }.getOrNull()
        if (present == null) {
            StorageHealth.mark_secure_prefs_degraded()
            return false
        }
        if (!present) return true
        val cleared = runCatching { prefs.edit().remove(key).commit() }.getOrDefault(false)
        if (!cleared) StorageHealth.mark_secure_prefs_degraded()
        return cleared
    }

    private fun reset_key_material(context: Context, name: String) {
        key_material_lost = true
        StorageHealth.mark_key_material_lost()
        runCatching { health_prefs(context).edit().putBoolean(key_material_lost_flag, true).commit() }
        quarantine_prefs(context, name)
        cached_master_key = null
        cached_tee_master_key = null
        cached_old_aead = null
        cached_new_aead = null
        runCatching {
            val store = java.security.KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            for (alias in listOf(master_key_alias, tee_master_key_alias)) {
                if (store.containsAlias(alias)) {
                    store.deleteEntry(alias)
                }
            }
        }
    }

    private fun quarantine_prefs(context: Context, name: String) {
        val directory = shared_prefs_dir(context)
        if (directory != null) {
            runCatching {
                quarantine_prefs_file(directory, name, System.currentTimeMillis())
            }.onFailure {
                StorageHealth.mark_secure_prefs_degraded()
                return
            }
        } else {
            StorageHealth.mark_secure_prefs_degraded()
            return
        }
        runCatching { context.deleteSharedPreferences(name) }
    }

    private fun shared_prefs_dir(context: Context): java.io.File? =
        context.filesDir?.parentFile?.let { java.io.File(it, shared_prefs_dir_name) }

    private fun master_key(context: Context): MasterKey {
        cached_master_key?.let { return it }
        synchronized(master_key_lock) {
            cached_master_key?.let { return it }
            return build_master_key(context).also { cached_master_key = it }
        }
    }

    private fun build_master_key(context: Context): MasterKey =
        StrongBoxKeys.create(
            available = StrongBoxKeys.available(context),
            fresh = StrongBoxKeys.has_key(master_key_alias) == false,
            probe = { StrongBoxKeys.stored_key(master_key_alias)?.let(StrongBoxKeys::round_trips) == true },
            discard = { StrongBoxKeys.delete_key(master_key_alias) },
        ) { strongbox ->
            MasterKey.Builder(context, master_key_alias)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .setRequestStrongBoxBacked(strongbox)
                .build()
        }

    private fun tee_master_key(context: Context): MasterKey {
        cached_tee_master_key?.let { return it }
        synchronized(tee_master_key_lock) {
            cached_tee_master_key?.let { return it }
            return MasterKey.Builder(context, tee_master_key_alias)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
                .also { cached_tee_master_key = it }
        }
    }

    private fun keystore_aead(alias: String, old: Boolean): com.google.crypto.tink.Aead {
        (if (old) cached_old_aead else cached_new_aead)?.let { return it }
        synchronized(aead_lock) {
            (if (old) cached_old_aead else cached_new_aead)?.let { return it }
            val made = com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient()
                .getAead(keystore_uri_prefix + alias)
            if (old) cached_old_aead = made else cached_new_aead = made
            return made
        }
    }

    private fun tee_wrapped(app: Context, file: String): Boolean =
        runCatching { migration_prefs(app).getBoolean(tee_wrapped_key_prefix + file, false) }.getOrDefault(false)

    private fun wrap_with_tee_key(app: Context, file: String): Boolean {
        com.google.crypto.tink.daead.DeterministicAeadConfig.register()
        com.google.crypto.tink.aead.AeadConfig.register()
        val raw = app.getSharedPreferences(file, Context.MODE_PRIVATE)
        val moved = rewrap_keysets(
            names = prefs_keyset_names,
            stored = { keyset -> raw.contains(keyset) },
            opens_with_new = { keyset -> read_keyset(app, file, keyset, old = false) },
            move_from_old = { keyset ->
                val handle = com.google.crypto.tink.KeysetHandle.read(
                    com.google.crypto.tink.integration.android.SharedPrefKeysetReader(app, keyset, file),
                    keystore_aead(master_key_alias, old = true),
                )
                handle.write(
                    com.google.crypto.tink.integration.android.SharedPrefKeysetWriter(app, keyset, file),
                    keystore_aead(tee_master_key_alias, old = false),
                )
                read_keyset(app, file, keyset, old = false)
            },
        )
        if (!moved) return false
        return runCatching {
            migration_prefs(app).edit().putBoolean(tee_wrapped_key_prefix + file, true).commit()
        }.getOrDefault(false)
    }

    private fun read_keyset(app: Context, file: String, keyset: String, old: Boolean): Boolean {
        val alias = if (old) master_key_alias else tee_master_key_alias
        com.google.crypto.tink.KeysetHandle.read(
            com.google.crypto.tink.integration.android.SharedPrefKeysetReader(app, keyset, file),
            keystore_aead(alias, old),
        )
        return true
    }

    private fun legacy_master_key(context: Context): MasterKey =
        MasterKey.Builder(context, MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

    private fun create_encrypted(context: Context, file: String): SharedPreferences {
        val wrapped = tee_wrapped(context, file)
        val tee_key = runCatching { tee_master_key(context) }.getOrNull()
        if (tee_key == null) {
            if (wrapped) throw java.security.GeneralSecurityException("secure prefs key unavailable")
            return create_encrypted_with(context, file, master_key(context))
        }
        if (!wrapped && !wrap_with_tee_key(context, file)) {
            return create_encrypted_with(context, file, master_key(context))
        }
        return create_encrypted_with(context, file, tee_key)
    }

    private fun create_encrypted_with(
        context: Context,
        file: String,
        key: MasterKey,
    ): SharedPreferences =
        EncryptedSharedPreferences.create(
            context,
            file,
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )

    private fun rekey_legacy_prefs(app: Context, name: String) {
        val markers = migration_prefs(app)
        val marker_key = rekeyed_key_prefix + name
        if (markers.getBoolean(marker_key, false)) return
        val directory = shared_prefs_dir(app)
        val legacy_file = directory?.let { java.io.File(it, "$name.xml") }
        if (legacy_file == null || !legacy_file.exists()) {
            markers.edit().putBoolean(marker_key, true).commit()
            return
        }
        val snapshot = runCatching {
            create_encrypted_with(app, name, legacy_master_key(app)).all
        }.getOrNull()
        if (snapshot == null) {
            if (!exhausted_rekey_attempts(markers, rekey_attempts_prefix + name)) {
                StorageHealth.mark_secure_prefs_degraded()
                return
            }
            quarantine_prefs(app, name)
            markers.edit().putBoolean(marker_key, true).commit()
            return
        }
        val target = runCatching { create_encrypted(app, name + rekeyed_suffix) }.getOrNull() ?: return
        val target_entries = runCatching { target.all }.getOrNull()
        if (target_entries == null) {
            StorageHealth.mark_secure_prefs_degraded()
            return
        }
        if (target_entries.isNotEmpty()) {
            markers.edit().putBoolean(marker_key, true).commit()
            return
        }
        val copied = runCatching { copy_entries(snapshot, target) }.getOrDefault(false)
        if (!copied) return
        val marked = runCatching { markers.edit().putBoolean(marker_key, true).commit() }.getOrDefault(false)
        if (!marked) {
            StorageHealth.mark_secure_prefs_degraded()
            return
        }
        runCatching { app.deleteSharedPreferences(name) }
    }

    @androidx.annotation.VisibleForTesting
    fun exhausted_rekey_attempts(markers: SharedPreferences, attempts_key: String): Boolean {
        val previous = runCatching { markers.getInt(attempts_key, 0) }.getOrNull() ?: return false
        val attempts = previous + 1
        val recorded = runCatching {
            markers.edit().putInt(attempts_key, attempts).commit()
        }.getOrDefault(false)
        if (!recorded) return false
        return attempts >= rekey_max_attempts
    }

    private fun copy_entries(snapshot: Map<String, Any?>, target: SharedPreferences): Boolean {
        val editor = target.edit()
        editor.clear()
        for ((key, value) in snapshot) {
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                else -> {}
            }
        }
        return editor.commit()
    }
}

fun <T> with_create_retries(
    delays_ms: LongArray,
    sleep: (Long) -> Unit = { Thread.sleep(it) },
    create: () -> T,
): T {
    var last: Throwable? = null
    for (attempt in 0..delays_ms.size) {
        if (attempt > 0) sleep(delays_ms[attempt - 1])
        try {
            return create()
        } catch (failure: Throwable) {
            if (failure is InterruptedException) throw failure
            last = failure
        }
    }
    throw last ?: IllegalStateException("secure prefs create failed")
}

internal fun quarantine_prefs_file(prefs_dir: java.io.File, name: String, now_ms: Long): java.io.File? {
    val source = java.io.File(prefs_dir, "$name.xml")
    if (!source.exists()) return null
    var target = java.io.File(prefs_dir, "$name$quarantine_marker$now_ms.xml")
    var attempt = 0
    while (target.exists() && attempt < 100) {
        attempt += 1
        target = java.io.File(prefs_dir, "$name$quarantine_marker$now_ms-$attempt.xml")
    }
    if (!source.renameTo(target)) {
        throw java.io.IOException("could not quarantine $name")
    }
    return target
}
