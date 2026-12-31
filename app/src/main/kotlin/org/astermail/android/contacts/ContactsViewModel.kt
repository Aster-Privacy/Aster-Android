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

package org.astermail.android.contacts

import android.content.Context
import android.provider.ContactsContract
import org.astermail.android.R
import org.astermail.android.ui.common.display_color_presets
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.astermail.android.ui.contacts.Contact
import org.astermail.android.ui.contacts.ContactEntry

private const val bulk_delete_concurrency = 8

private const val CONTACT_TRASH_RETENTION_DAYS = 30L

private const val DEVICE_PHOTO_MAX_BYTES = 20 * 1024 * 1024

fun contact_trash_days_left(deleted_at: String): Int {
    val deleted = runCatching { java.time.Instant.parse(deleted_at) }.getOrNull()
        ?: return CONTACT_TRASH_RETENTION_DAYS.toInt()
    val elapsed = java.time.Duration.between(deleted, java.time.Instant.now()).toDays()
    return maxOf(0L, CONTACT_TRASH_RETENTION_DAYS - elapsed).toInt()
}

enum class ContactExportFormat {
    VCARD,
    CSV,
}

enum class ContactsTab {
    CONTACTS,
    GROUPS,
    TRASH,
}

data class ContactsUiState(
    val contacts: List<Contact> = emptyList(),
    val trashed_contacts: List<Contact> = emptyList(),
    val selected_contact: Contact? = null,
    val is_loading: Boolean = false,
    val contact_loading: Boolean = false,
    val is_syncing: Boolean = false,
    val sync_message: String? = null,
    val error: String? = null,
    val save_success: Boolean = false,
    val delete_success: Boolean = false,
    val groups: List<ContactGroup> = emptyList(),
    val tab: ContactsTab = ContactsTab.CONTACTS,
    val selected_ids: Set<String> = emptySet(),
    val duplicate_clusters: List<DuplicateCluster> = emptyList(),
    val duplicates_dismissed: Boolean = false,
    val is_bulk_working: Boolean = false,
    val is_transferring: Boolean = false,
    val bulk_done: Int = 0,
    val bulk_total: Int = 0,
    val import_done: Int = 0,
    val import_total: Int = 0,
    val pending_ids: Set<String> = emptySet(),
    val contacts_loaded: Boolean = false,
    val contacts_settled: Boolean = false,
    val contacts_load_error: String? = null,
    val groups_loaded: Boolean = false,
    val groups_load_failed: Boolean = false,
    val group_memberships: Map<String, Set<String>>? = null,
    val group_memberships_failed: Boolean = false,
) {
    val is_selecting: Boolean get() = selected_ids.isNotEmpty()

    private val active_by_id: Map<String, Contact> by lazy { contacts.associateBy { it.id } }

    val memberships_ready: Boolean get() = group_memberships != null && contacts_loaded

    fun group_by_id(group_id: String): ContactGroup? = groups.firstOrNull { it.id == group_id }

    fun group_member_ids(group_id: String): Set<String> {
        val ids = group_memberships?.get(group_id) ?: return emptySet()
        return ids.filterTo(LinkedHashSet()) { it in active_by_id }
    }

    fun group_member_count(group: ContactGroup): Int =
        if (memberships_ready) group_member_ids(group.id).size else group.contact_count

    fun group_members(group_id: String): List<Contact> =
        group_member_ids(group_id)
            .mapNotNull { active_by_id[it] }
            .sortedWith(
                compareBy<Contact, String>(String.CASE_INSENSITIVE_ORDER) { it.name.ifBlank { it.email } }
                    .thenBy { it.email },
            )

    val duplicate_count: Int get() = count_duplicate_contacts(duplicate_clusters)

    val selected_contacts: List<Contact> get() = contacts.filter { it.id in selected_ids }
}

@HiltViewModel
class ContactsViewModel @Inject constructor(
    private val repository: ContactsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(ContactsUiState())
    val state: StateFlow<ContactsUiState> = _state.asStateFlow()

    private var list_in_flight = false
    private var load_generation = 0
    private var mutation_in_flight = false
    private var groups_in_flight = false
    private var groups_reload_pending = false

    private fun remember_deleted(contacts: Collection<Contact>) {
        if (contacts.isEmpty()) return
        val account_id = repository.current_account() ?: return
        runCatching { DeletedContactTombstones(context).record(account_id, deletion_tombstone_keys(contacts)) }
    }

    private fun forget_deleted(contact: Contact) {
        val account_id = repository.current_account() ?: return
        runCatching { DeletedContactTombstones(context).forget(account_id, deletion_tombstone_keys(contact)) }
    }

    init {
        viewModelScope.launch {
            org.astermail.android.contacts.sync.ContactSyncAccounts.remote_updated.collect {
                load_contacts(quiet = true)
                if (_state.value.groups_loaded) load_groups()
            }
        }
        viewModelScope.launch {
            var previous = emptySet<String>()
            repository.pending_contact_ids.collect { ids ->
                _state.value = _state.value.copy(pending_ids = ids)
                if ((previous - ids).isNotEmpty()) load_contacts(quiet = true)
                previous = ids
            }
        }
    }

    fun load_contacts(quiet: Boolean = false, force: Boolean = false) {
        if (list_in_flight && !force) return
        list_in_flight = true
        val generation = ++load_generation
        val needs_first_paint = _state.value.contacts.isEmpty() && !_state.value.contacts_loaded
        if (!quiet) {
            _state.value = _state.value.copy(is_loading = _state.value.contacts.isEmpty(), error = null)
        }
        viewModelScope.launch {
            if (needs_first_paint) {
                val cached = repository.cached_contacts_snapshot()
                    ?.filterNot { is_trash_expired(it.deleted_at) }
                if (!cached.isNullOrEmpty() && _state.value.contacts.isEmpty() && !_state.value.contacts_loaded) {
                    _state.value = with_contacts(_state.value, cached).copy(is_loading = false)
                }
            }
            val outcome = repository.fetch_contacts()
            if (generation != load_generation) return@launch
            list_in_flight = false
            outcome.fold(
                onSuccess = { contacts ->
                    val expired = contacts.filter { is_trash_expired(it.deleted_at) }
                    val expired_ids = expired.map { it.id }.toSet()
                    val kept = contacts.filterNot { it.id in expired_ids }
                    _state.value = with_contacts(_state.value, kept).copy(
                        is_loading = false,
                        contacts_loaded = true,
                        contacts_settled = true,
                        contacts_load_error = null,
                    )
                    if (expired_ids.isNotEmpty()) {
                        remember_deleted(expired)
                        launch { repository.bulk_delete_contacts(expired_ids.toList()) }
                    }
                },
                onFailure = { t ->
                    val reason = friendly_error(t)
                    if (!quiet) {
                        _state.value = _state.value.copy(
                            is_loading = false,
                            contacts_settled = true,
                            contacts_load_error = reason,
                            error = reason,
                        )
                    } else {
                        _state.value = _state.value.copy(contacts_settled = true, contacts_load_error = reason)
                    }
                },
            )
        }
    }

    private var latest_contact_request: String? = null

    fun load_contact(contact_id: String) {
        latest_contact_request = contact_id
        _state.value = _state.value.copy(
            contact_loading = true,
            error = null,
            selected_contact = _state.value.selected_contact?.takeIf { it.id == contact_id },
        )
        viewModelScope.launch {
            val result = repository.fetch_contact(contact_id)
            if (latest_contact_request != contact_id) return@launch
            result.fold(
                onSuccess = { contact ->
                    _state.value = _state.value.copy(
                        selected_contact = contact,
                        contact_loading = false,
                    )
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(
                        contact_loading = false,
                        error = friendly_error(t),
                    )
                },
            )
        }
    }

    private suspend fun saved_contacts(ids: Set<String>): Map<String, Contact> =
        runCatching { repository.cached_contacts_snapshot() }.getOrNull().orEmpty()
            .filter { it.id in ids && it.raw_json.isNotBlank() }
            .associateBy { it.id }

    private suspend fun adopt_saved_versions(ids: Set<String>): Set<String> {
        val saved = saved_contacts(ids)
        if (saved.isNotEmpty()) {
            val current = _state.value
            val all = (current.contacts + current.trashed_contacts).map { saved[it.id] ?: it }
            val selected = current.selected_contact?.let { saved[it.id] ?: it }
            _state.value = with_contacts(current.copy(selected_contact = selected), all)
        }
        return ids - saved.keys
    }

    fun save_contact(
        contact: Contact,
        existing_id: String? = null,
        on_complete: ((Boolean) -> Unit)? = null,
    ) {
        if (mutation_in_flight) return
        mutation_in_flight = true
        _state.value = _state.value.copy(is_loading = true, error = null, save_success = false)
        viewModelScope.launch {
            val result = if (existing_id != null) {
                repository.update_contact(existing_id, contact).map { existing_id }
            } else {
                repository.create_contact(contact).map { it.id.orEmpty() }
            }
            val stored = if (result.isSuccess) saved_contacts(setOf(existing_id ?: result.getOrNull().orEmpty())) else emptyMap()
            mutation_in_flight = false
            result.fold(
                onSuccess = { saved_id ->
                    val current = _state.value
                    val next = if (saved_id.isNotBlank()) {
                        val saved = stored[saved_id] ?: if (existing_id == null) contact.copy(id = saved_id) else null
                        if (saved == null) {
                            current
                        } else {
                            val merged = current.contacts.filter { it.id != saved_id } + saved
                            with_contacts(current, merged + current.trashed_contacts).let { updated ->
                                if (updated.selected_contact?.id == saved_id) updated.copy(selected_contact = saved) else updated
                            }
                        }
                    } else {
                        current
                    }
                    _state.value = next.copy(
                        is_loading = false,
                        save_success = true,
                    )
                    on_complete?.invoke(true)
                    load_contacts(quiet = true)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(
                        is_loading = false,
                        error = friendly_error(t),
                    )
                    on_complete?.invoke(false)
                },
            )
        }
    }

    fun delete_contact(contact_id: String, on_complete: ((Boolean) -> Unit)? = null) {
        if (mutation_in_flight) return
        val target = _state.value.contacts.firstOrNull { it.id == contact_id }
            ?: _state.value.selected_contact?.takeIf { it.id == contact_id }
        mutation_in_flight = true
        _state.value = _state.value.copy(is_loading = true, error = null, delete_success = false)
        viewModelScope.launch {
            val trashed_at = java.time.Instant.now().toString()
            val outcome = if (target != null) {
                repository.trash_contact(target)
            } else {
                repository.delete_contact(contact_id).map { }
            }
            val stored = saved_contacts(setOf(contact_id))
            mutation_in_flight = false
            outcome.fold(
                onSuccess = {
                    remember_deleted(listOfNotNull(target))
                    val remaining = _state.value.contacts.filter { it.id != contact_id }
                    val trashed = _state.value.trashed_contacts +
                        listOfNotNull(stored[contact_id] ?: target?.copy(deleted_at = trashed_at))
                    _state.value = with_contacts(_state.value, remaining + trashed).copy(
                        is_loading = false,
                        delete_success = true,
                    )
                    on_complete?.invoke(true)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(
                        is_loading = false,
                        error = friendly_error(t),
                    )
                    on_complete?.invoke(false)
                },
            )
        }
    }

    fun sync_device_contacts(context: Context) {
        if (_state.value.is_syncing) return
        _state.value = _state.value.copy(
            is_syncing = true,
            error = null,
            sync_message = null,
            import_done = 0,
            import_total = 0,
        )
        viewModelScope.launch {
            try {
                val device_contacts = withContext(Dispatchers.IO) {
                    read_device_contacts(context)
                }
                if (device_contacts.isEmpty()) {
                    _state.value = _state.value.copy(
                        is_syncing = false,
                        sync_message = context.getString(R.string.no_device_contacts),
                    )
                    return@launch
                }
                val existing = repository.fetch_contacts().getOrElse { t ->
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    _state.value = _state.value.copy(
                        is_syncing = false,
                        error = friendly_error(t),
                    )
                    return@launch
                }
                val account_id = repository.current_account()
                val baseline = DeviceImportBaseline(context)
                remember_deleted(existing.filter { it.deleted_at.isNotBlank() })
                val plan = plan_contact_import(
                    incoming = device_contacts,
                    existing = existing,
                    previously_seen = account_id?.let(baseline::load),
                    refresh_details = true,
                    tombstones = account_id
                        ?.let { runCatching { DeletedContactTombstones(context).load(it) }.getOrNull() }
                        .orEmpty(),
                    known_identities = account_id?.let(baseline::load_identities).orEmpty(),
                )
                val in_trash = plan.in_trash
                val new_contacts = plan.new_contacts
                _state.value = _state.value.copy(import_done = 0, import_total = new_contacts.size)
                val upload = upload_device_contacts(
                    contacts = new_contacts,
                    create = { contact ->
                        val prepared = withContext(Dispatchers.Default) {
                            contact.copy(avatar_url = normalize_contact_photo(contact.avatar_url))
                        }
                        repository.create_contact(prepared)
                    },
                    on_progress = { done -> _state.value = _state.value.copy(import_done = done) },
                )
                _state.value = _state.value.copy(import_done = 0, import_total = 0)
                val pending_updates = plan.updates.filterNot { repository.is_constant_sealed(it.id) }
                var merged = 0
                for (update in pending_updates) {
                    if (repository.update_contact(update.id, update).isSuccess) merged++
                }
                if (account_id != null) {
                    val unsent = upload.unsent.toSet()
                    baseline.save_identities(account_id, device_identity_keys(device_contacts.filterNot { it in unsent }))
                    if (merged == pending_updates.size) {
                        baseline.save(account_id, device_entry_keys(device_contacts))
                    }
                }
                val imported = upload.imported
                val failed = upload.failed
                val failure = upload.last_failure
                if (imported == 0 && merged == 0 && failure != null) {
                    _state.value = _state.value.copy(
                        is_syncing = false,
                        error = friendly_error(failure),
                    )
                    return@launch
                }
                _state.value = _state.value.copy(
                    is_syncing = false,
                    sync_message = when {
                        imported + merged > 0 -> context.resources.getQuantityString(
                            R.plurals.imported_contacts,
                            imported + merged,
                            imported + merged,
                        )
                        in_trash > 0 -> context.getString(R.string.contacts_already_in_trash)
                        failed == 0 -> context.getString(R.string.no_new_contacts)
                        else -> null
                    },
                    error = if (imported == 0 && upload.limit_reached) context.getString(R.string.contacts_import_failed) else null,
                )
                load_contacts()
            } catch (e: kotlinx.coroutines.CancellationException) {
                _state.value = _state.value.copy(is_syncing = false)
                throw e
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    is_syncing = false,
                    error = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                )
            }
        }
    }

    fun import_contacts_from_file(context: Context, uri: android.net.Uri) {
        if (_state.value.is_transferring) return
        _state.value = _state.value.copy(
            is_transferring = true,
            error = null,
            sync_message = null,
            import_done = 0,
            import_total = 0,
        )
        viewModelScope.launch {
            try {
                var skipped_records = 0
                var restores_groups = false
                val parsed = withContext(Dispatchers.IO) {
                    val name = display_name_for(context, uri)
                    val content = context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.readBytes().toString(Charsets.UTF_8)
                    }.orEmpty()
                    parse_contacts_file(name, content) { skipped_records++ }.also { contacts ->
                        restores_groups = is_vcard_file(name, content) && contacts.any { it.groups.isNotEmpty() }
                    }
                }
                if (parsed.isEmpty()) {
                    _state.value = _state.value.copy(
                        is_transferring = false,
                        error = if (skipped_records > 0) {
                            context.getString(R.string.contacts_import_skips_summary, 0, skipped_records, MAX_IMPORTED_CONTACTS)
                        } else context.getString(R.string.contacts_import_empty),
                    )
                    return@launch
                }
                val existing = repository.fetch_contacts().getOrElse { t ->
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    _state.value = _state.value.copy(
                        is_transferring = false,
                        error = friendly_error(t),
                    )
                    return@launch
                }
                val plan = plan_contact_import(parsed, existing)
                val in_trash = plan.in_trash
                val new_contacts = plan.new_contacts
                val prepared = withContext(Dispatchers.Default) {
                    new_contacts.map { it.copy(avatar_url = normalize_contact_photo(it.avatar_url)) }
                }
                val summary = if (prepared.isEmpty()) {
                    null
                } else {
                    repository.import_contacts(prepared) { done, total ->
                        _state.value = _state.value.copy(import_done = done, import_total = total)
                    }
                }
                var merged = 0
                for (update in plan.updates.filterNot { repository.is_constant_sealed(it.id) }) {
                    if (repository.update_contact(update.id, update).isSuccess) merged++
                }
                val group_failure = if (restores_groups) {
                    runCatching { restore_groups(parsed) }.exceptionOrNull()
                } else {
                    null
                }
                if (group_failure is kotlinx.coroutines.CancellationException) throw group_failure
                _state.value = _state.value.copy(import_done = 0, import_total = 0)
                val imported = ((summary?.imported ?: 0L) + (summary?.updated ?: 0L)).toInt() + merged
                val failure = summary?.last_failure
                if (imported == 0 && failure != null) {
                    _state.value = _state.value.copy(
                        is_transferring = false,
                        error = friendly_error(failure),
                    )
                    return@launch
                }
                _state.value = _state.value.copy(
                    is_transferring = false,
                    sync_message = if (skipped_records > 0) {
                        context.getString(R.string.contacts_import_skips_summary, imported, skipped_records, MAX_IMPORTED_CONTACTS)
                    } else if (imported > 0) {
                        context.resources.getQuantityString(
                            R.plurals.imported_contacts,
                            imported,
                            imported,
                        )
                    } else if (in_trash > 0) {
                        context.getString(R.string.contacts_already_in_trash)
                    } else {
                        context.getString(R.string.no_new_contacts)
                    },
                    error = if (imported == 0 && summary != null && summary.limit_reached) {
                        context.getString(R.string.contacts_import_failed)
                    } else {
                        group_failure?.let { friendly_error(it) }
                    },
                )
                load_contacts()
                if (restores_groups) load_groups()
            } catch (e: kotlinx.coroutines.CancellationException) {
                _state.value = _state.value.copy(is_transferring = false)
                throw e
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    is_transferring = false,
                    error = org.astermail.android.localized_api_error(
                        context,
                        t,
                        context.getString(R.string.contacts_import_failed),
                    ),
                )
            }
        }
    }

    fun export_contacts_to_file(
        context: Context,
        uri: android.net.Uri,
        format: ContactExportFormat,
        only_selected: Boolean,
    ) {
        if (_state.value.is_transferring) return
        val targets = if (only_selected) {
            _state.value.selected_contacts
        } else {
            _state.value.contacts
        }
        if (targets.isEmpty()) return
        _state.value = _state.value.copy(is_transferring = true, error = null, sync_message = null)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val payload = when (format) {
                        ContactExportFormat.VCARD -> contacts_to_vcard(with_server_groups(targets))
                        ContactExportFormat.CSV -> contacts_to_csv(targets)
                    }
                    context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                        stream.write(payload.toByteArray(Charsets.UTF_8))
                    } ?: throw java.io.IOException("stream unavailable")
                }
                _state.value = _state.value.copy(
                    is_transferring = false,
                    sync_message = context.resources.getQuantityString(
                        R.plurals.exported_contacts,
                        targets.size,
                        targets.size,
                    ),
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                _state.value = _state.value.copy(is_transferring = false)
                throw e
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    is_transferring = false,
                    error = org.astermail.android.localized_api_error(
                        context,
                        t,
                        context.getString(R.string.contacts_export_failed),
                    ),
                )
            }
        }
    }

    suspend fun with_server_groups(contacts: List<Contact>): List<Contact> {
        val groups = repository.list_contact_groups().getOrThrow()
        val memberships = if (groups.isEmpty()) {
            emptyMap()
        } else {
            repository.list_group_memberships().getOrThrow()
        }
        return with_group_names(contacts, groups, memberships)
    }

    private suspend fun restore_groups(parsed: List<Contact>) {
        val assignments = plan_group_assignments(parsed, repository.fetch_contacts().getOrThrow())
        restore_contact_groups(
            assignments,
            repository.list_contact_groups().getOrThrow(),
            create_group = { name, position ->
                val color = display_color_presets[position % display_color_presets.size]
                repository.create_contact_group(name, color).getOrThrow().id
            },
            add_members = { group_id, contact_ids ->
                repository.add_contacts_to_group(group_id, contact_ids).getOrThrow()
            },
        )
    }

    private fun display_name_for(context: Context, uri: android.net.Uri): String {
        val projection = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) {
                return cursor.getString(index) ?: ""
            }
        }
        return uri.lastPathSegment.orEmpty()
    }

    private fun device_photo_data_uri(context: Context, contact_id: String): String {
        val id = contact_id.toLongOrNull() ?: return ""
        val uri = android.content.ContentUris.withAppendedId(
            ContactsContract.Contacts.CONTENT_URI,
            id,
        )
        val bytes = try {
            ContactsContract.Contacts
                .openContactPhotoInputStream(context.contentResolver, uri, true)
                ?.use { it.readBytes() }
        } catch (_: Exception) {
            null
        } ?: return ""
        if (bytes.isEmpty() || bytes.size > DEVICE_PHOTO_MAX_BYTES) return ""
        return runCatching { encode_contact_photo_bytes(bytes) }.getOrNull().orEmpty()
    }

    private fun read_device_contacts(context: Context): List<Contact> {
        val contacts = linkedMapOf<String, Contact>()
        val resolver = context.contentResolver

        val name_projection = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
            ContactsContract.Contacts.PHOTO_ID,
        )
        val with_photo = mutableSetOf<String>()

        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            name_projection,
            null,
            null,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY + " ASC",
        )?.use { cursor ->
            val id_idx = cursor.getColumnIndex(ContactsContract.Contacts._ID)
            val name_idx = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
            val photo_idx = cursor.getColumnIndex(ContactsContract.Contacts.PHOTO_ID)
            if (id_idx < 0 || name_idx < 0) return@use
            while (cursor.moveToNext()) {
                val contact_id = cursor.getString(id_idx) ?: continue
                val name = cursor.getString(name_idx) ?: ""
                if (name.isBlank()) continue
                if (photo_idx >= 0 && !cursor.isNull(photo_idx)) with_photo.add(contact_id)
                contacts[contact_id] = Contact(
                    id = "",
                    name = name.trim(),
                    email = "",
                )
            }
        }

        if (contacts.isEmpty()) return emptyList()

        val own_account_type = org.astermail.android.contacts.sync.ContactSyncAccounts.account_type(context)
        val foreign_selection = "(" + ContactsContract.RawContacts.ACCOUNT_TYPE + " IS NULL OR " +
            ContactsContract.RawContacts.ACCOUNT_TYPE + " != ?)"
        val foreign_contact_ids = mutableSetOf<String>()
        resolver.query(
            ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(ContactsContract.RawContacts.CONTACT_ID),
            ContactsContract.RawContacts.DELETED + "=0 AND " + foreign_selection,
            arrayOf(own_account_type),
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.let { foreign_contact_ids.add(it) }
            }
        }
        contacts.keys.retainAll(foreign_contact_ids)
        with_photo.retainAll(foreign_contact_ids)
        if (contacts.isEmpty()) return emptyList()

        val mime_types = listOf(
            ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE,
        )

        val data_projection = arrayOf(
            ContactsContract.Data.CONTACT_ID,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DATA1,
            ContactsContract.Data.DATA2,
            ContactsContract.Data.DATA3,
            ContactsContract.Data.DATA4,
            ContactsContract.Data.DATA7,
            ContactsContract.Data.DATA8,
            ContactsContract.Data.DATA9,
            ContactsContract.Data.DATA10,
        )

        val all_phones = mutableMapOf<String, MutableList<ContactEntry>>()
        val all_emails = mutableMapOf<String, MutableList<ContactEntry>>()
        val labels = org.astermail.android.contacts.sync.DeviceLabels(
            sibling = context.getString(R.string.contact_sync_label_sibling),
            graduation = context.getString(R.string.contact_sync_label_graduation),
            wedding = context.getString(R.string.contact_sync_label_wedding),
            personal = context.getString(R.string.personal),
        )

        val selection = ContactsContract.Data.MIMETYPE +
            " IN (" + mime_types.joinToString(",") { "?" } + ") AND " + foreign_selection

        resolver.query(
            ContactsContract.Data.CONTENT_URI,
            data_projection,
            selection,
            (mime_types + own_account_type).toTypedArray(),
            null,
        )?.use { cursor ->
            val id_idx = cursor.getColumnIndex(ContactsContract.Data.CONTACT_ID)
            val mime_idx = cursor.getColumnIndex(ContactsContract.Data.MIMETYPE)
            val d1_idx = cursor.getColumnIndex(ContactsContract.Data.DATA1)
            val d2_idx = cursor.getColumnIndex(ContactsContract.Data.DATA2)
            val d3_idx = cursor.getColumnIndex(ContactsContract.Data.DATA3)
            val d4_idx = cursor.getColumnIndex(ContactsContract.Data.DATA4)
            val d7_idx = cursor.getColumnIndex(ContactsContract.Data.DATA7)
            val d8_idx = cursor.getColumnIndex(ContactsContract.Data.DATA8)
            val d9_idx = cursor.getColumnIndex(ContactsContract.Data.DATA9)
            val d10_idx = cursor.getColumnIndex(ContactsContract.Data.DATA10)
            if (id_idx < 0 || mime_idx < 0 || d1_idx < 0) return@use

            fun column(index: Int): String =
                if (index < 0) "" else cursor.getString(index).orEmpty().trim()

            while (cursor.moveToNext()) {
                val contact_id = cursor.getString(id_idx) ?: continue
                val existing = contacts[contact_id] ?: continue
                val mime = cursor.getString(mime_idx) ?: continue
                val value = column(d1_idx)
                val kind = if (d2_idx < 0) 0 else cursor.getInt(d2_idx)
                val kind_code = if (d2_idx < 0 || cursor.isNull(d2_idx)) null else kind

                if (mime == ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE && value.isNotBlank()) {
                    val list = all_emails.getOrPut(contact_id) { mutableListOf() }
                    if (list.none { it.value.equals(value, ignoreCase = true) }) {
                        list.add(device_entry(mime, value, kind_code, column(d3_idx), labels))
                    }
                }
                if (mime == ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE && value.isNotBlank()) {
                    val list = all_phones.getOrPut(contact_id) { mutableListOf() }
                    if (list.none { phone_digits(it.value) == phone_digits(value) }) {
                        list.add(device_entry(mime, value, kind_code, column(d3_idx), labels))
                    }
                }

                contacts[contact_id] = when (mime) {
                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE -> {
                        if (value.isBlank()) {
                            existing
                        } else if (existing.email.equals(value, ignoreCase = true) ||
                            existing.work_email.equals(value, ignoreCase = true)
                        ) {
                            existing
                        } else if (kind == ContactsContract.CommonDataKinds.Email.TYPE_WORK) {
                            if (existing.work_email.isBlank()) {
                                existing.copy(work_email = value)
                            } else if (existing.email.isBlank()) {
                                existing.copy(email = value)
                            } else {
                                existing
                            }
                        } else if (existing.email.isBlank()) {
                            existing.copy(email = value)
                        } else if (existing.work_email.isBlank()) {
                            existing.copy(work_email = value)
                        } else {
                            existing
                        }
                    }

                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> {
                        if (value.isBlank()) {
                            existing
                        } else if (existing.phones.any { phone_digits(it.value) == phone_digits(value) }) {
                            existing
                        } else if (kind == ContactsContract.CommonDataKinds.Phone.TYPE_WORK ||
                            kind == ContactsContract.CommonDataKinds.Phone.TYPE_WORK_MOBILE
                        ) {
                            if (existing.work_phone.isBlank()) {
                                existing.copy(work_phone = value)
                            } else if (existing.phone.isBlank()) {
                                existing.copy(phone = value)
                            } else {
                                existing
                            }
                        } else if (existing.phone.isBlank()) {
                            existing.copy(phone = value)
                        } else if (existing.work_phone.isBlank()) {
                            existing.copy(work_phone = value)
                        } else {
                            existing
                        }
                    }

                    ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> {
                        val job_title = column(d4_idx)
                        existing.copy(
                            company = if (existing.company.isBlank()) value else existing.company,
                            title = if (existing.title.isBlank()) job_title else existing.title,
                        )
                    }

                    ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE -> {
                        if (existing.address.isNotBlank() || existing.city.isNotBlank()) {
                            existing
                        } else {
                            existing.copy(
                                address = column(d4_idx).ifBlank { value },
                                city = column(d7_idx),
                                region = column(d8_idx),
                                postal_code = column(d9_idx),
                                country = column(d10_idx),
                            )
                        }
                    }

                    ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE -> {
                        if (kind == ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY &&
                            value.isNotBlank() &&
                            existing.birthday.isBlank()
                        ) {
                            existing.copy(birthday = value)
                        } else {
                            existing
                        }
                    }

                    ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE ->
                        if (value.isNotBlank() && existing.website.isBlank()) {
                            existing.copy(website = value)
                        } else {
                            existing
                        }

                    ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE ->
                        if (value.isNotBlank() && existing.notes.isBlank()) {
                            existing.copy(notes = value)
                        } else {
                            existing
                        }

                    else -> existing
                }
            }
        }

        for (contact_id in (all_phones.keys + all_emails.keys)) {
            val contact = contacts[contact_id] ?: continue
            val device_phones = all_phones[contact_id].orEmpty()
            val device_emails = all_emails[contact_id].orEmpty()
            contacts[contact_id] = contact.with_typed_fields(
                emails = device_emails.ifEmpty { contact.email_entries() },
                phones = device_phones.ifEmpty { contact.phone_entries() },
                addresses = contact.address_entries(),
            )
        }

        for (contact_id in with_photo) {
            val contact = contacts[contact_id] ?: continue
            val photo = device_photo_data_uri(context, contact_id)
            if (photo.isNotBlank()) contacts[contact_id] = contact.copy(avatar_url = photo)
        }

        return contacts.values.toList()
    }

    private val auto_save_in_flight = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private val auto_save_email_pattern = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    fun auto_save_recipients(recipients: List<String>, own_addresses: Set<String>, enabled: Boolean) {
        if (!enabled) return
        val own = own_addresses.map { it.lowercase(java.util.Locale.ROOT).trim() }.toSet()
        val targets = recipients
            .map { it.lowercase(java.util.Locale.ROOT).trim() }
            .filter { it.matches(auto_save_email_pattern) }
            .filterNot { it in own }
            .distinct()
        if (targets.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for (email in targets) {
                if (!auto_save_in_flight.add(email)) continue
                try {
                    val existing = repository.search_contacts(email, "email", 1).getOrNull() ?: continue
                    if (existing.isNotEmpty()) continue
                    val local_part = email.substringBefore("@")
                    val derived_name = local_part.split(".").filter { it.isNotBlank() }
                        .joinToString(" ") { part -> part.replaceFirstChar { ch -> ch.uppercase(java.util.Locale.ROOT) } }
                    repository.create_contact(
                        Contact(
                            id = "",
                            name = derived_name.ifBlank { local_part },
                            email = email,
                        ),
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                } finally {
                    auto_save_in_flight.remove(email)
                }
            }
        }
    }

    fun load_groups() {
        if (groups_in_flight) {
            groups_reload_pending = true
            return
        }
        groups_in_flight = true
        groups_reload_pending = false
        viewModelScope.launch {
            val groups_call = async { repository.list_contact_groups() }
            val memberships_call = async { repository.list_group_memberships() }
            val groups = groups_call.await()
            val memberships = memberships_call.await()
            val current = _state.value
            _state.value = current.copy(
                groups = groups.getOrNull() ?: current.groups,
                groups_loaded = current.groups_loaded || groups.isSuccess,
                groups_load_failed = groups.isFailure,
                group_memberships = memberships.getOrNull() ?: current.group_memberships,
                group_memberships_failed = memberships.isFailure,
            )
            groups_in_flight = false
            if (groups_reload_pending) load_groups()
        }
    }

    fun add_contacts_to_group(
        group_id: String,
        contact_ids: Collection<String>,
        on_complete: ((Int) -> Unit)? = null,
    ) {
        val ids = contact_ids.distinct()
        if (ids.isEmpty() || mutation_in_flight) {
            on_complete?.invoke(0)
            return
        }
        mutation_in_flight = true
        _state.value = _state.value.copy(is_bulk_working = true, error = null)
        viewModelScope.launch {
            val outcome = repository.add_contacts_to_group(group_id, ids)
            mutation_in_flight = false
            outcome.fold(
                onSuccess = {
                    val current = _state.value
                    _state.value = current.copy(
                        is_bulk_working = false,
                        group_memberships = current.group_memberships?.let { map ->
                            map + (group_id to (map[group_id].orEmpty() + ids))
                        },
                    )
                    on_complete?.invoke(ids.size)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(is_bulk_working = false, error = friendly_error(t))
                    on_complete?.invoke(0)
                },
            )
            load_groups()
            load_contacts(quiet = true)
        }
    }

    fun remove_contact_from_group(
        group_id: String,
        contact_id: String,
        on_complete: ((Boolean) -> Unit)? = null,
    ) {
        if (mutation_in_flight) {
            on_complete?.invoke(false)
            return
        }
        mutation_in_flight = true
        viewModelScope.launch {
            val outcome = repository.remove_contact_from_group(contact_id, group_id)
            mutation_in_flight = false
            outcome.fold(
                onSuccess = {
                    val current = _state.value
                    _state.value = current.copy(
                        group_memberships = current.group_memberships?.let { map ->
                            map + (group_id to (map[group_id].orEmpty() - contact_id))
                        },
                    )
                    on_complete?.invoke(true)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(error = friendly_error(t))
                    on_complete?.invoke(false)
                },
            )
            load_groups()
            load_contacts(quiet = true)
        }
    }

    fun select_tab(tab: ContactsTab) {
        _state.value = _state.value.copy(tab = tab, selected_ids = emptySet())
        if (tab == ContactsTab.GROUPS) load_groups()
    }

    fun toggle_selection(contact_id: String) {
        val current = _state.value.selected_ids
        _state.value = _state.value.copy(
            selected_ids = if (contact_id in current) current - contact_id else current + contact_id,
        )
    }

    fun set_selection(ids: Set<String>) {
        _state.value = _state.value.copy(selected_ids = ids)
    }

    fun clear_selection() {
        _state.value = _state.value.copy(selected_ids = emptySet())
    }

    fun dismiss_duplicates() {
        _state.value = _state.value.copy(duplicates_dismissed = true)
    }

    fun create_group(
        name: String,
        color: String,
        icon: String? = null,
        add_selection: Boolean = false,
        on_complete: ((Boolean) -> Unit)? = null,
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || mutation_in_flight) {
            on_complete?.invoke(false)
            return
        }
        val member_ids = if (add_selection) _state.value.selected_ids.toList() else emptyList()
        mutation_in_flight = true
        _state.value = _state.value.copy(is_bulk_working = true, error = null)
        viewModelScope.launch {
            val outcome = repository.create_contact_group(trimmed, color, icon)
            val created_id = outcome.getOrNull()?.id
            var last_failure: Throwable? = null
            if (created_id != null && member_ids.isNotEmpty()) {
                for (id in member_ids) {
                    repository.add_contact_to_group(id, created_id).onFailure { t -> last_failure = t }
                }
            }
            mutation_in_flight = false
            val member_failure = last_failure
            _state.value = _state.value.copy(
                is_bulk_working = false,
                selected_ids = if (created_id != null && member_ids.isNotEmpty()) {
                    emptySet()
                } else {
                    _state.value.selected_ids
                },
                error = member_failure?.let { friendly_error(it) },
            )
            outcome.fold(
                onSuccess = {
                    on_complete?.invoke(true)
                    load_groups()
                    if (member_ids.isNotEmpty()) load_contacts()
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(error = friendly_error(t))
                    on_complete?.invoke(false)
                },
            )
        }
    }

    fun update_group(
        group_id: String,
        name: String,
        color: String,
        icon: String? = null,
        on_complete: ((Boolean) -> Unit)? = null,
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || mutation_in_flight) {
            on_complete?.invoke(false)
            return
        }
        mutation_in_flight = true
        _state.value = _state.value.copy(is_bulk_working = true, error = null)
        viewModelScope.launch {
            val outcome = repository.update_contact_group(group_id, trimmed, color, icon)
            mutation_in_flight = false
            _state.value = _state.value.copy(is_bulk_working = false)
            outcome.fold(
                onSuccess = {
                    on_complete?.invoke(true)
                    load_groups()
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(error = friendly_error(t))
                    on_complete?.invoke(false)
                },
            )
        }
    }

    fun delete_group(group_id: String, on_complete: ((Boolean) -> Unit)? = null) {
        if (mutation_in_flight) {
            on_complete?.invoke(false)
            return
        }
        mutation_in_flight = true
        viewModelScope.launch {
            val outcome = repository.delete_contact_group(group_id)
            mutation_in_flight = false
            outcome.fold(
                onSuccess = {
                    _state.value = _state.value.copy(
                        groups = _state.value.groups.filter { it.id != group_id },
                        group_memberships = _state.value.group_memberships?.minus(group_id),
                    )
                    on_complete?.invoke(true)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(error = friendly_error(t))
                    on_complete?.invoke(false)
                },
            )
        }
    }

    fun add_selection_to_group(group_id: String, on_complete: ((Int) -> Unit)? = null) {
        val ids = _state.value.selected_ids.toList()
        if (ids.isEmpty() || mutation_in_flight) {
            on_complete?.invoke(0)
            return
        }
        mutation_in_flight = true
        _state.value = _state.value.copy(is_bulk_working = true, error = null)
        viewModelScope.launch {
            var added = 0
            var last_failure: Throwable? = null
            for (id in ids) {
                repository.add_contact_to_group(id, group_id).fold(
                    onSuccess = { added++ },
                    onFailure = { t -> last_failure = t },
                )
            }
            mutation_in_flight = false
            val failure = last_failure
            _state.value = _state.value.copy(
                is_bulk_working = false,
                selected_ids = emptySet(),
                error = if (added == 0 && failure != null) friendly_error(failure) else null,
            )
            on_complete?.invoke(added)
            load_groups()
            load_contacts()
        }
    }

    fun set_selection_favorite(on_complete: ((Boolean) -> Unit)? = null) {
        val selected = _state.value.selected_contacts
        val target = favorite_target(selected)
        if (target == null || mutation_in_flight) {
            on_complete?.invoke(false)
            return
        }
        val changes = contacts_needing_favorite(selected, target)
        if (changes.isEmpty()) {
            _state.value = _state.value.copy(selected_ids = emptySet())
            on_complete?.invoke(true)
            return
        }
        mutation_in_flight = true
        val change_ids = changes.map { it.id }.toSet()
        _state.value = _state.value.copy(
            contacts = apply_favorite(_state.value.contacts, change_ids, target),
            error = null,
        )
        viewModelScope.launch {
            val failed = java.util.Collections.synchronizedSet(mutableSetOf<String>())
            val gate = kotlinx.coroutines.sync.Semaphore(bulk_delete_concurrency)
            kotlinx.coroutines.coroutineScope {
                changes.map { contact ->
                    async {
                        val outcome = gate.withPermit {
                            repository.update_contact(contact.id, contact.copy(is_favorite = target))
                        }
                        if (outcome.isFailure) failed.add(contact.id)
                    }
                }.awaitAll()
            }
            val unread_ids = adopt_saved_versions(change_ids - failed.toSet())
            mutation_in_flight = false
            val failed_ids = failed.toSet()
            if (unread_ids.isNotEmpty()) {
                _state.value = _state.value.copy(
                    contacts = apply_favorite(_state.value.contacts, unread_ids, !target),
                )
                load_contacts(quiet = true, force = true)
            }
            if (failed_ids.isEmpty()) {
                _state.value = _state.value.copy(selected_ids = emptySet())
                on_complete?.invoke(true)
            } else {
                _state.value = _state.value.copy(
                    contacts = apply_favorite(_state.value.contacts, failed_ids, !target),
                )
                on_complete?.invoke(false)
            }
        }
    }

    fun delete_selection(on_complete: ((Boolean) -> Unit)? = null) {
        val ids = _state.value.selected_ids.toList()
        if (ids.isEmpty() || mutation_in_flight) {
            on_complete?.invoke(false)
            return
        }
        val targets = _state.value.contacts.filter { it.id in ids }
        val untracked = ids.filterNot { id -> targets.any { it.id == id } }
        mutation_in_flight = true
        _state.value = _state.value.copy(
            is_bulk_working = true,
            error = null,
            bulk_done = 0,
            bulk_total = targets.size + if (untracked.isEmpty()) 0 else 1,
        )
        viewModelScope.launch {
            val trashed_at = java.time.Instant.now().toString()
            val completed = java.util.concurrent.atomic.AtomicInteger(0)
            val outcome = runCatching {
                val gate = kotlinx.coroutines.sync.Semaphore(bulk_delete_concurrency)
                kotlinx.coroutines.coroutineScope {
                    targets.map { contact ->
                        async {
                            gate.withPermit { repository.trash_contact(contact).getOrThrow() }
                            _state.value = _state.value.copy(
                                bulk_done = completed.incrementAndGet(),
                            )
                        }
                    }.awaitAll()
                }
                if (untracked.isNotEmpty()) {
                    repository.bulk_delete_contacts(untracked).getOrThrow()
                    _state.value = _state.value.copy(bulk_done = completed.incrementAndGet())
                }
            }
            val stored = saved_contacts(targets.map { it.id }.toSet())
            mutation_in_flight = false
            outcome.fold(
                onSuccess = {
                    remember_deleted(targets)
                    val remaining = _state.value.contacts.filterNot { it.id in ids }
                    val trashed = _state.value.trashed_contacts +
                        targets.map { stored[it.id] ?: it.copy(deleted_at = trashed_at) }
                    _state.value = with_contacts(_state.value, remaining + trashed).copy(
                        is_bulk_working = false,
                        delete_success = true,
                        bulk_done = 0,
                        bulk_total = 0,
                    )
                    on_complete?.invoke(true)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(
                        is_bulk_working = false,
                        error = friendly_error(t),
                        bulk_done = 0,
                        bulk_total = 0,
                    )
                    on_complete?.invoke(false)
                },
            )
        }
    }

    fun restore_contact(contact: Contact, on_complete: ((Boolean) -> Unit)? = null) {
        if (mutation_in_flight) return
        mutation_in_flight = true
        _state.value = _state.value.copy(is_bulk_working = true, error = null)
        viewModelScope.launch {
            val outcome = repository.restore_contact(contact)
            val stored = saved_contacts(setOf(contact.id))
            mutation_in_flight = false
            outcome.fold(
                onSuccess = {
                    forget_deleted(contact)
                    val restored = stored[contact.id] ?: contact.copy(deleted_at = "")
                    val trashed = _state.value.trashed_contacts.filterNot { it.id == contact.id }
                    _state.value = with_contacts(
                        _state.value,
                        _state.value.contacts + restored + trashed,
                    ).copy(is_bulk_working = false)
                    on_complete?.invoke(true)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(
                        is_bulk_working = false,
                        error = friendly_error(t),
                    )
                    on_complete?.invoke(false)
                },
            )
        }
    }

    fun delete_contact_forever(contact_id: String, on_complete: ((Boolean) -> Unit)? = null) {
        if (mutation_in_flight) return
        mutation_in_flight = true
        _state.value = _state.value.copy(is_bulk_working = true, error = null)
        viewModelScope.launch {
            val outcome = repository.delete_contact(contact_id)
            mutation_in_flight = false
            outcome.fold(
                onSuccess = {
                    remember_deleted(_state.value.trashed_contacts.filter { it.id == contact_id })
                    val trashed = _state.value.trashed_contacts.filterNot { it.id == contact_id }
                    _state.value = with_contacts(
                        _state.value,
                        _state.value.contacts + trashed,
                    ).copy(is_bulk_working = false)
                    on_complete?.invoke(true)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(
                        is_bulk_working = false,
                        error = friendly_error(t),
                    )
                    on_complete?.invoke(false)
                },
            )
        }
    }

    fun empty_trash(on_complete: ((Boolean) -> Unit)? = null) {
        val emptied = _state.value.trashed_contacts
        val ids = emptied.map { it.id }
        if (ids.isEmpty() || mutation_in_flight) {
            on_complete?.invoke(false)
            return
        }
        mutation_in_flight = true
        _state.value = _state.value.copy(is_bulk_working = true, error = null)
        viewModelScope.launch {
            val outcome = repository.bulk_delete_contacts(ids)
            mutation_in_flight = false
            outcome.fold(
                onSuccess = {
                    remember_deleted(emptied)
                    _state.value = with_contacts(_state.value, _state.value.contacts).copy(
                        is_bulk_working = false,
                    )
                    on_complete?.invoke(true)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(
                        is_bulk_working = false,
                        error = friendly_error(t),
                    )
                    on_complete?.invoke(false)
                },
            )
        }
    }

    fun merge_duplicates(ordered: List<Contact>, on_complete: ((Boolean) -> Unit)? = null) {
        if (ordered.size < 2 || mutation_in_flight) {
            on_complete?.invoke(false)
            return
        }
        mutation_in_flight = true
        _state.value = _state.value.copy(is_bulk_working = true, error = null)
        viewModelScope.launch {
            val primary = ordered.first()
            val merged = merge_contacts(ordered)
            val discarded = ordered.drop(1).map { it.id }
            val outcome = repository.update_contact(primary.id, merged)
                .mapCatching { repository.bulk_delete_contacts(discarded).getOrThrow() }
            val stored = saved_contacts(setOf(primary.id))
            mutation_in_flight = false
            outcome.fold(
                onSuccess = {
                    val remaining = _state.value.contacts
                        .filterNot { it.id in discarded }
                        .map { if (it.id == primary.id) stored[primary.id] ?: merged else it }
                    _state.value = with_contacts(
                        _state.value,
                        remaining + _state.value.trashed_contacts,
                    ).copy(
                        is_bulk_working = false,
                    )
                    on_complete?.invoke(true)
                    load_contacts(force = true)
                },
                onFailure = { t ->
                    _state.value = _state.value.copy(
                        is_bulk_working = false,
                        error = friendly_error(t),
                    )
                    on_complete?.invoke(false)
                },
            )
        }
    }

    private fun is_trash_expired(deleted_at: String): Boolean {
        if (deleted_at.isBlank()) return false
        runCatching { java.time.Instant.parse(deleted_at) }.getOrNull() ?: return false
        return contact_trash_days_left(deleted_at) == 0
    }

    private fun with_contacts(state: ContactsUiState, contacts: List<Contact>): ContactsUiState {
        val active = contacts.filter { it.deleted_at.isBlank() }
        val trashed = contacts.filter { it.deleted_at.isNotBlank() }
        val ids = active.map { it.id }.toSet()
        val selected = state.selected_contact
        val refreshed_selected = if (selected != null) {
            (active + trashed).firstOrNull { it.id == selected.id } ?: selected
        } else {
            selected
        }
        return state.copy(
            contacts = active,
            trashed_contacts = trashed.sortedByDescending { it.deleted_at },
            selected_ids = state.selected_ids.filter { it in ids }.toSet(),
            duplicate_clusters = find_duplicate_clusters(active),
            selected_contact = refreshed_selected,
        )
    }

    fun clear_sync_message() {
        _state.value = _state.value.copy(sync_message = null)
    }

    fun clear_flags() {
        _state.value = _state.value.copy(save_success = false, delete_success = false, error = null)
    }

    private fun friendly_error(t: Throwable): String {
        val msg = t.message?.lowercase(java.util.Locale.ROOT).orEmpty()
        return when {
            t is java.net.UnknownHostException -> context.getString(R.string.error_no_connection)
            t is java.net.ConnectException -> context.getString(R.string.error_no_connection)
            t is java.net.SocketTimeoutException -> context.getString(R.string.error_timeout)
            t is javax.net.ssl.SSLException -> context.getString(R.string.error_ssl)
            "timeout" in msg || "timed out" in msg -> context.getString(R.string.error_timeout)
            "connection" in msg && ("refused" in msg || "reset" in msg) -> context.getString(R.string.error_no_connection)
            else -> org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong))
        }
    }
}

private fun device_entry(
    mime: String,
    value: String,
    kind: Int?,
    label: String,
    labels: org.astermail.android.contacts.sync.DeviceLabels,
): ContactEntry {
    val row = org.astermail.android.contacts.sync.DeviceDataRow(
        mime,
        mapOf(
            ContactsContract.Data.DATA1 to value,
            ContactsContract.Data.DATA2 to kind,
            ContactsContract.Data.DATA3 to label,
        ),
    )
    val entry = if (mime == ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE) {
        org.astermail.android.contacts.sync.device_email_entry(row, labels)
    } else {
        org.astermail.android.contacts.sync.device_phone_entry(row, labels)
    }
    return ContactEntry(entry.value, entry.type, entry.label)
}

private fun phone_digits(value: String): String = value.filter { it.isDigit() }

