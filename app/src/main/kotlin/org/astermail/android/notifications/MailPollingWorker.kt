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
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.astermail.android.MainActivity
import org.astermail.android.R
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError
import org.astermail.android.api.billing.BillingApiImpl
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailApiImpl
import org.astermail.android.mail.MailRepository
import org.astermail.android.storage.TokenStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

private fun localized(context: Context): Context =
    org.astermail.android.settings.app_language.wrap(context)

class MailPollingWorker(
    private val context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    private val notifier = Notifier(context)

    override suspend fun doWork(): Result {
        val reconcile_only = inputData.getBoolean(KEY_RECONCILE_ONLY, false)
        if (!reconcile_only && inputData.getString(KEY_UPGRADE_ACCOUNT) == null) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putLong(KEY_LAST_WORK_START_MS, System.currentTimeMillis()).apply()
        }
        if (org.astermail.android.BuildConfig.DEBUG) {
            val test_count = inputData.getInt(KEY_TEST_COUNT, 0)
            if (test_count > 0) {
                show_notification(test_count)
                return Result.success()
            }
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PUSH_ENABLED, true)) return Result.success()

        val token_store = TokenStore(context)
        if (token_store.access_token == null) return Result.success()
        if (DeadSessionGate.is_paused(prefs, token_store.refresh_token)) {
            if (!reconcile_only) check_other_accounts_quietly()
            return Result.success()
        }

        val refresher = runCatching {
            EntryPointAccessors
                .fromApplication(applicationContext, PersistentPushService.SessionEntryPoint::class.java)
                .session_refresher()
        }.getOrNull()
        if (refresher != null) {
            runCatching {
                org.astermail.android.api.auth.refresh_if_expiring(token_store.access_token, refresher)
            }
        }

        if (UnifiedPushState.has_pending_registration(context)) {
            UnifiedPushState.sync_registration(context)
        } else if (UnifiedPushState.subscription_stale(context)) {
            UnifiedPushState.refresh_backend_subscription(context)
        }

        if (reconcile_only) {
            notifier.reconcile_active_notifications()
            return Result.success()
        }

        val upgrade_account = inputData.getString(KEY_UPGRADE_ACCOUNT)
        if (upgrade_account != null) {
            val finished = try {
                notifier.upgrade_notification(inputData.getString(KEY_UPGRADE_ITEM_ID), upgrade_account)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            }
            return if (finished || runAttemptCount + 1 >= UPGRADE_MAX_ATTEMPTS) Result.success() else Result.retry()
        }

        if (inputData.getBoolean(KEY_FORCE_NOTIFY, false)) {
            notifier.run_forced(prefs, inputData.getLong(KEY_FORCE_TRIGGER_MS, System.currentTimeMillis()))
            return Result.success()
        }

        val client = try {
            shared_api_client(applicationContext)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return Result.retry()
        }
        val result = try {
            poll_and_notify(context, prefs, MailApiImpl(client), notifier)
        } catch (_: ApiError.UnauthorizedError) {
            val presented = token_store.refresh_token
            val dead = refresher != null && DeadSessionGate.confirm_dead(
                refresh = { refresher.refresh() },
                me = { org.astermail.android.api.auth.AuthApiImpl(client).me() },
            )
            if (dead) DeadSessionGate.mark_dead(prefs, presented)
            check_other_accounts_quietly()
            return Result.success()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Result.retry()
        }
        check_other_accounts_quietly()
        check_billing_state(prefs, client)
        notifier.reconcile_active_notifications()
        return result
    }

    private suspend fun check_other_accounts_quietly() {
        try {
            check_other_accounts(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        }
    }

    private suspend fun check_billing_state(
        prefs: android.content.SharedPreferences,
        client: ApiClient,
    ) {
        val now = System.currentTimeMillis()
        val last = prefs.getLong(KEY_LAST_BILLING_CHECK_MS, 0L)

        if (now - last < BILLING_CHECK_INTERVAL_MS) return

        prefs.edit().putLong(KEY_LAST_BILLING_CHECK_MS, now).apply()

        runCatching {
            val subscription = kotlinx.coroutines.withTimeout(20_000L) {
                BillingApiImpl(client).get_subscription()
            }

            org.astermail.android.billing.PaymentFailedNotifier.observe(
                context,
                subscription.status,
                subscription.payment_failed_at,
                subscription.current_period_end,
                subscription.plan.name,
            )
        }
    }

    private fun show_notification(unread_count: Int) {
        show_generic(context, unread_count)
    }

    class Notifier(private val context: Context) {
        suspend fun reconcile_active_notifications() {
            val shown = active_message_item_ids(context)
            if (shown.isEmpty()) return
            val account_at_start = current_account_tag(context)
            val mail_api = try {
                MailApiImpl(shared_api_client(context.applicationContext))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                return
            }
            val stale = mutableSetOf<Int>()
            for ((item_id, notification_id) in shown.entries.take(RECONCILE_MAX_ITEMS)) {
                val handled = try {
                    val item = kotlinx.coroutines.withTimeout(RECONCILE_FETCH_TIMEOUT_MS) {
                        mail_api.get_message(item_id)
                    }
                    is_notification_handled_elsewhere(
                        is_read = item.is_read,
                        is_trashed = item.is_trashed,
                        is_spam = item.is_spam,
                        is_archived = item.is_archived,
                    )
                } catch (_: ApiError.NotFoundError) {
                    true
                } catch (_: ApiError.UnauthorizedError) {
                    return
                } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                    false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    false
                }
                if (handled) stale.add(notification_id)
            }
            if (stale.isEmpty() || current_account_tag(context) != account_at_start) return
            cancel_notification_ids(context, stale)
        }

        var posted_this_run = false
        private set

        private fun resolve_sender(item: org.astermail.android.mail.InboxItem): String =
            if (!MailPollingWorker.has_notifiable_text(item.is_envelope_missing || item.is_envelope_settling, item.is_undecryptable, item.is_decrypt_pending)) {
                ""
            } else if (item.is_undecryptable) {
                localized(context).getString(org.astermail.android.R.string.app_name)
            } else {
                MailPollingWorker.notification_sender_label(
                    org.astermail.android.security.trusted_sender_name(
                        org.astermail.android.ui.mail.inbox_item_trust_message(item),
                        item.display_sender_name?.takeIf { it.isNotBlank() }
                            ?: item.sender_name.takeIf { it.isNotBlank() }
                            ?: item.display_sender_email?.takeIf { it.isNotBlank() }
                            ?: item.sender_email,
                        "",
                    ),
                    item.display_sender_email?.takeIf { it.isNotBlank() } ?: item.sender_email,
                )
            }

        suspend fun notify_for_new_mail(
            arrived: Int,
            fetch_limit: Int = arrived.coerceIn(1, 5),
            inbox_arrivals: Int = arrived,
            trigger_ms: Long = System.currentTimeMillis(),
        ): Boolean {
            if (!is_notify_new_email(context) && !is_notify_replies(context)) return true
            var eligible_count: Int? = null
            fun generic_count(): Int = generic_notification_count(inbox_arrivals, eligible_count, fetch_limit)
            val throttled = message_notified_recently(context)
            val floor_ms = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_BASELINE_MS, 0L)
            val entry = try {
                EntryPointAccessors.fromApplication(
                    context.applicationContext,
                    MailRepositoryEntryPoint::class.java,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            val app_lock_hides = runCatching { entry?.app_lock_store()?.hides_notification_content() ?: true }.getOrDefault(true)
            val content_hidden = org.astermail.android.security.LockdownStore.is_enabled(context) || app_lock_hides
            val muted_categories = muted_notification_categories(context)
            val mute_filters_active = has_mute_filters(muted_categories, muted_folder_tokens(context))
            if (content_hidden && !mute_filters_active) {
                if (throttled) return true
                posted_this_run = show_generic(context, generic_count())
                return true
            }
            val repo = entry?.mail_repository()
            if (repo == null) {
                if (throttled) return true
                posted_this_run = show_generic(context, generic_count(), silent = mute_filters_active)
                return true
            }
            runCatching { repo.ensure_custom_categories_loaded() }
            runCatching { repo.await_decrypt_keys(KEY_SETTLE_TIMEOUT_MS) }
            var newest: org.astermail.android.mail.InboxItem? = null
            var sender: String? = null
            var also_arrived: List<org.astermail.android.mail.InboxItem> = emptyList()
            var fetched_any_page = false
            var unreadable: org.astermail.android.mail.InboxItem? = null
            var retry_delay_ms = 1_500L
            var protected_pending = false
            var healed = false
            repeat(UNREADABLE_RETRY_ATTEMPTS) { attempt ->
                if (newest != null) return@repeat
                if (attempt > 0) kotlinx.coroutines.delay(retry_delay_ms)
                val page = try {
                    kotlinx.coroutines.withTimeout(20_000L) {
                        repo.fetch_inbox(limit = fetch_limit, backfill_envelopes = true)
                    }.getOrNull()
                } catch (_: Throwable) { null }
                if (page != null) fetched_any_page = true
                page?.items?.let { notify_for_unseen_reactions(it) }
                var candidates = page?.items?.let { pick_notifiable_candidates(context, it, floor_ms) }.orEmpty()
                var candidate = candidates.firstOrNull()
                if (page?.items?.let { has_protected_candidate(context, it, floor_ms) } == true) protected_pending = true

                if (candidate == null) {
                    val folders = try {
                        kotlinx.coroutines.withTimeout(20_000L) {
                            repo.list_notifiable_folders()
                        }.getOrNull()
                    } catch (_: Throwable) { null }
                    if (folders != null) fetched_any_page = true
                    val muted = muted_folder_tokens(context)
                    for (folder in folders.orEmpty()) {
                        if (folder.label_token in muted) continue
                        val folder_page = try {
                            kotlinx.coroutines.withTimeout(20_000L) {
                                repo.fetch_inbox(limit = fetch_limit, label_token = folder.label_token, backfill_envelopes = true)
                            }.getOrNull()
                        } catch (_: Throwable) { null }
                        if (folder_page != null) fetched_any_page = true
                        candidates = folder_page?.items?.let { pick_notifiable_candidates(context, it, floor_ms) }.orEmpty()
                        candidate = candidates.firstOrNull()
                        if (folder_page?.items?.let { has_protected_candidate(context, it, floor_ms) } == true) {
                            protected_pending = true
                        }
                        if (candidate != null) break
                    }
                }
                if (fetched_any_page) eligible_count = maxOf(eligible_count ?: 0, candidates.size)

                if (!fetched_any_page && attempt < UNREADABLE_RETRY_ATTEMPTS - 1) {
                    retry_delay_ms = 1_500L
                    return@repeat
                }

                val retry = if (candidate == null) {
                    UnreadableRetry.None
                } else {
                    combine_unreadable_retry(
                        candidates.take(fetch_limit).map {
                            unreadable_retry(it.is_undecryptable, it.is_decrypt_pending, attempt)
                        },
                        healed,
                    )
                }
                if (retry == UnreadableRetry.Heal) {
                    repo.begin_decrypt_retry()
                    healed = true
                    retry_delay_ms = UNREADABLE_HEAL_DELAY_MS
                    return@repeat
                }
                if (retry == UnreadableRetry.Wait) {
                    retry_delay_ms = 1_500L
                    return@repeat
                }

                val readable = candidates.firstOrNull { resolve_sender(it).isNotBlank() }
                if (readable == null) unreadable = candidates.firstOrNull() ?: unreadable
                val candidate_sender = readable?.let { resolve_sender(it) }
                if (readable != null &&
                    !candidate_sender.isNullOrBlank() &&
                    claim_item_notification(context, readable.id)
                ) {
                    newest = readable
                    sender = candidate_sender
                    also_arrived = candidates.filter { it.id != readable.id }.take(fetch_limit - 1)
                }
            }
            val fresh = newest
            val resolved_sender = sender
            val neutral = unreadable
            if ((fresh == null || resolved_sender.isNullOrBlank()) && neutral != null &&
                claim_item_notification(context, neutral.id)
            ) {
                val neutral_silent = message_alert_silent(throttled, true, muted_categories)
                if (content_hidden) {
                    val posted = show_generic(context, generic_count(), silent = neutral_silent)
                    if (!posted) release_item_notification(context, neutral.id)
                    posted_this_run = posted
                    return posted || !throttled
                }
                val neutral_posted = post_message_notification(
                    item_id = neutral.id,
                    sender = neutral_sender_label(neutral),
                    subject = if (is_item_readable(neutral)) shown_subject(neutral, neutral.subject.trim()) else "",
                    preview = "",
                    message_id = message_notification_id(neutral.id.hashCode()),
                    silent = neutral_silent,
                    arrived_at_ms = item_arrived_ms(neutral),
                )
                if (neutral_posted && !is_item_readable(neutral)) enqueue_upgrade(context, neutral.id)
                return neutral_posted
            }
            if (fresh == null || resolved_sender.isNullOrBlank()) {
                if (throttled) return true
                if (!fetched_any_page && message_covers_trigger(context, trigger_ms)) return false
                when (fallback_alert(fetched_any_page, protected_pending, mute_filters_active)) {
                    FallbackAlert.Audible -> posted_this_run = show_generic(context, generic_count())
                    FallbackAlert.Silent -> posted_this_run = show_generic(context, generic_count(), silent = true)
                    FallbackAlert.None -> Unit
                }
                if (posted_this_run && !fetched_any_page) enqueue_upgrade(context, null)
                return true
            }
            val silent = message_alert_silent(throttled, fresh.is_undecryptable, muted_categories)
            if (content_hidden) {
                val posted = show_generic(context, generic_count(), silent = silent)
                if (!posted) release_item_notification(context, fresh.id)
                posted_this_run = posted
                return posted || !throttled
            }
            val (subject, preview) = notification_text(
                fresh.subject,
                fresh.preview,
                fresh.is_undecryptable,
                fresh.is_decrypt_pending,
                fresh.is_envelope_missing || fresh.is_envelope_settling,
            )
            val message_id = message_notification_id(fresh.id.hashCode())
            val avatar_settings = notification_avatar_settings(
                context,
                runCatching { repo.cached_avatar_preferences() }.getOrNull(),
            )
            warm_saved_names(org.astermail.android.security.SenderTrustStore::contacts_ready) {
                entry?.notification_contacts()?.get()?.warm_sender_trust() ?: false
            }
            val sender_name = resolve_sender(fresh).ifBlank { resolved_sender }
            val avatar_budget = NotificationAvatarBudget()
            prepare_sender_avatars(
                settings = avatar_settings,
                content_hidden = content_hidden,
                trust_budget = NotificationAvatarBudget(),
                picture_budget = avatar_budget,
                ready = org.astermail.android.security.SenderTrustStore::contacts_ready,
                warm = { entry?.notification_contacts()?.get()?.warm_sender_trust() ?: false },
                prefetch = {
                    val emails = (listOf(fresh) + also_arrived).mapNotNull { item ->
                        avatar_prefetch_email(
                            org.astermail.android.ui.mail.inbox_item_trust_message(item),
                            org.astermail.android.ui.mail.displayed_sender_email(item.display_sender_email, item.sender_email),
                        )
                    }
                    org.astermail.android.mail.AsterProfileResolverHolder.shared?.resolve_pictures(emails)
                },
            )
            val posted = post_message_notification(
                item_id = fresh.id,
                sender = sender_name,
                subject = shown_subject(fresh, subject),
                preview = preview,
                message_id = message_id,
                silent = silent,
                large_icon = sender_large_icon(fresh, sender_name, avatar_settings, avatar_budget, content_hidden),
                arrived_at_ms = item_arrived_ms(fresh),
                sender_email = fresh.sender_email,
                system_mail = org.astermail.android.mail.is_system_mail(
                    fresh.raw_item.system_origin,
                    fresh.raw_item.is_external,
                ),
            )
            if (posted && !is_item_readable(fresh)) enqueue_upgrade(context, fresh.id)
            if (posted) post_also_arrived(also_arrived, avatar_settings, avatar_budget, content_hidden)
            return posted
        }

        private suspend fun sender_large_icon(
            item: org.astermail.android.mail.InboxItem,
            shown_name: String,
            settings: NotificationAvatarSettings,
            budget: NotificationAvatarBudget,
            content_hidden: Boolean,
        ): android.graphics.Bitmap? = guarded_avatar_icon(
            content_hidden = content_hidden,
            plan = { inbox_item_avatar_plan(item, shown_name, settings, content_hidden) },
            render = { plan -> NotificationAvatars.large_icon(context, plan, budget) },
            release_claim = { release_item_notification(context, item.id) },
        )

        private suspend fun post_also_arrived(
            items: List<org.astermail.android.mail.InboxItem>,
            avatar_settings: NotificationAvatarSettings,
            avatar_budget: NotificationAvatarBudget,
            content_hidden: Boolean,
        ) {
            for (item in items) {
                val item_sender = resolve_sender(item)
                if (item_sender.isBlank()) continue
                if (!claim_item_notification(context, item.id)) continue
                val (item_subject, item_preview) = notification_text(
                    item.subject,
                    item.preview,
                    item.is_undecryptable,
                    item.is_decrypt_pending,
                    item.is_envelope_missing || item.is_envelope_settling,
                )
                val item_posted = post_message_notification(
                    item_id = item.id,
                    sender = item_sender,
                    subject = shown_subject(item, item_subject),
                    preview = item_preview,
                    message_id = message_notification_id(item.id.hashCode()),
                    silent = true,
                    large_icon = sender_large_icon(item, item_sender, avatar_settings, avatar_budget, content_hidden),
                    arrived_at_ms = item_arrived_ms(item),
                    sender_email = item.sender_email,
                    system_mail = org.astermail.android.mail.is_system_mail(
                        item.raw_item.system_origin,
                        item.raw_item.is_external,
                    ),
                )
                if (item_posted && !is_item_readable(item)) enqueue_upgrade(context, item.id)
            }
        }

        private fun is_item_readable(item: org.astermail.android.mail.InboxItem): Boolean =
            is_text_readable(
                item.is_undecryptable,
                item.is_decrypt_pending,
                item.is_envelope_missing || item.is_envelope_settling,
            )

        private fun shown_subject(item: org.astermail.android.mail.InboxItem, subject: String): String =
            subject_line(subject, is_item_readable(item), localized(context).getString(org.astermail.android.R.string.no_subject))

        private suspend fun is_generic_leftover(
            repo: MailRepository,
            inbox: List<org.astermail.android.mail.InboxItem>,
            floor_ms: Long,
        ): Boolean {
            if (protected_folder_tokens(context)?.isEmpty() != true) return false
            val generic_ms = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_GENERIC_MS, 0L)
            val announced = inbox.filter { was_item_notified(context, it.id) }.mapNotNull { item_arrived_ms(it) }
            if (!is_generic_answered(generic_ms, announced)) return false
            val muted = muted_folder_tokens(context)
            val folders = kotlinx.coroutines.withTimeoutOrNull(UPGRADE_FETCH_TIMEOUT_MS) {
                repo.list_notifiable_folders().getOrNull()
            } ?: return false
            for (folder in folders) {
                if (folder.label_token in muted) continue
                val page = kotlinx.coroutines.withTimeoutOrNull(UPGRADE_FETCH_TIMEOUT_MS) {
                    repo.fetch_inbox(
                        limit = FORCED_FETCH_LIMIT,
                        label_token = folder.label_token,
                        backfill_envelopes = true,
                    ).getOrNull()
                } ?: return false
                if (pick_notifiable_candidates(context, page.items, floor_ms).isNotEmpty()) return false
            }
            return true
        }

        suspend fun upgrade_notification(item_id: String?, account_tag: String): Boolean {
            if (current_account_tag(context) != account_tag) return true
            if (!is_upgrade_target_shown(context, item_id)) return true
            val entry = EntryPointAccessors.fromApplication(
                context.applicationContext,
                MailRepositoryEntryPoint::class.java,
            )
            val app_lock_hides = runCatching { entry.app_lock_store().hides_notification_content() }.getOrDefault(true)
            if (app_lock_hides || org.astermail.android.security.LockdownStore.is_enabled(context)) return true
            val repo = entry.mail_repository()
            runCatching { repo.await_decrypt_keys(KEY_SETTLE_TIMEOUT_MS) }
            val target = if (item_id == null) {
                val floor_ms = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getLong(KEY_BASELINE_MS, 0L)
                val page = kotlinx.coroutines.withTimeoutOrNull(UPGRADE_FETCH_TIMEOUT_MS) {
                    repo.fetch_inbox(limit = FORCED_FETCH_LIMIT, backfill_envelopes = true).getOrNull()
                } ?: return false
                val candidates = pick_notifiable_candidates(context, page.items, floor_ms)
                candidates.firstOrNull { is_item_readable(it) } ?: run {
                    if (candidates.isNotEmpty() || !is_generic_leftover(repo, page.items, floor_ms)) return false
                    notify_lock.withLock { cancel_notification_ids(context, setOf(NOTIFICATION_ID)) }
                    return true
                }
            } else {
                val raw = try {
                    kotlinx.coroutines.withTimeoutOrNull(UPGRADE_FETCH_TIMEOUT_MS) {
                        MailApiImpl(shared_api_client(context.applicationContext)).get_message(item_id)
                    } ?: return false
                } catch (_: ApiError.NotFoundError) {
                    return true
                } catch (_: ApiError.UnauthorizedError) {
                    return true
                }
                val item = repo.decrypt_items_for_cache(listOf(raw)).firstOrNull() ?: return false
                if (!is_item_readable(item)) {
                    if (!item.is_decrypt_pending) repo.begin_decrypt_retry()
                    return false
                }
                item
            }
            if (is_notification_handled_elsewhere(
                    is_read = target.is_read,
                    is_trashed = target.is_trashed,
                    is_spam = target.is_spam,
                    is_archived = target.is_archived,
                )
            ) {
                return true
            }
            if (is_item_in_muted_folder(target, muted_folder_tokens(context)) ||
                is_item_in_protected_folder(target, protected_folder_tokens(context)) ||
                is_item_in_muted_category(target, muted_notification_categories(context), active_category_tabs(context))
            ) {
                return true
            }
            warm_saved_names(org.astermail.android.security.SenderTrustStore::contacts_ready) {
                entry.notification_contacts().get().warm_sender_trust()
            }
            notify_lock.withLock {
                if (current_account_tag(context) != account_tag) return true
                if (!is_upgrade_target_shown(context, item_id)) return true
                if (item_id == null && !claim_item_notification(context, target.id)) return true
                val (subject, preview) = notification_text(target.subject, target.preview, false, false)
                val shown = runCatching {
                    show_message(
                        context = context,
                        sender = resolve_sender(target),
                        subject = shown_subject(target, subject),
                        preview = preview,
                        message_id = message_notification_id(target.id.hashCode()),
                        item_id = target.id,
                        silent = true,
                        arrived_at_ms = item_arrived_ms(target),
                        sender_email = target.sender_email,
                        system_mail = org.astermail.android.mail.is_system_mail(
                            target.raw_item.system_origin,
                            target.raw_item.is_external,
                        ),
                        updates_existing = true,
                    )
                }.isSuccess
                if (!shown && item_id == null) release_item_notification(context, target.id)
            }
            return true
        }

        private var reactions_checked_this_run = false

        internal fun notify_for_unseen_reactions(items: List<org.astermail.android.mail.InboxItem>) {
            if (reactions_checked_this_run) return
            reactions_checked_this_run = true
            for (item in items) {
                if (item.has_unseen_reaction) continue
                for (key in listOf(reaction_claim_key(item.thread_token, item.id), reaction_claim_key(null, item.id))) {
                    if (was_item_notified(context, key)) release_item_notification(context, key)
                }
            }
            val groups = unseen_reaction_groups(items)
            if (groups.isEmpty()) return
            val muted = muted_folder_tokens(context)
            val muted_categories = muted_notification_categories(context)
            val category_tabs = active_category_tabs(context)
            val protected_tokens = protected_folder_tokens(context)
            var can_notify = !is_quiet_hours_now(context)
            for ((key, group) in groups) {
                val target = group.first()
                if (can_notify && protected_tokens == null && is_item_in_protected_folder(target, null)) continue
                val is_new = claim_item_notification(context, key)
                val target_key = reaction_claim_key(null, target.id)
                val target_is_new = target_key == key || claim_item_notification(context, target_key)
                if (!is_new || !target_is_new || !can_notify) continue
                if (is_item_in_muted_folder(target, muted) ||
                    is_item_in_protected_folder(target, protected_tokens) ||
                    is_item_in_muted_category(target, muted_categories, category_tabs)
                ) {
                    continue
                }
                show_reaction(context, target.id, opens_target = true)
                can_notify = false
            }
        }

        private suspend fun post_message_notification(
            item_id: String,
            sender: String,
            subject: String,
            preview: String,
            message_id: Int,
            silent: Boolean = false,
            large_icon: android.graphics.Bitmap? = null,
            arrived_at_ms: Long? = null,
            sender_email: String? = null,
            system_mail: Boolean = false,
        ): Boolean {
            return notify_lock.withLock {
                val posted = runCatching {
                    show_message(
                        context = context,
                        sender = sender,
                        subject = subject,
                        preview = preview,
                        message_id = message_id,
                        item_id = item_id,
                        silent = silent,
                        large_icon = large_icon,
                        arrived_at_ms = arrived_at_ms,
                        sender_email = sender_email,
                        system_mail = system_mail,
                    )
                }.isSuccess
                if (!posted) release_item_notification(context, item_id)
                if (posted) posted_this_run = true
                posted
            }
        }

        suspend fun run_forced(
            prefs: android.content.SharedPreferences,
            trigger_ms: Long = System.currentTimeMillis(),
        ) {
            notify_for_new_mail(1, fetch_limit = FORCED_FETCH_LIMIT, trigger_ms = trigger_ms)
            if (posted_this_run) advance_baseline_for_push(prefs)
            reconcile_active_notifications()
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface MailRepositoryEntryPoint {
        fun mail_repository(): MailRepository
        fun app_lock_store(): org.astermail.android.security.AppLockStore
        fun api_client(): ApiClient
        fun account_store(): org.astermail.android.storage.AccountStore
        fun notification_contacts(): dagger.Lazy<org.astermail.android.contacts.ContactsRepository>
    }

    enum class UnreadableRetry { None, Wait, Heal }

    companion object {
        const val CHANNEL_ID = "aster_new_mail_v3"
        const val CHANNEL_ID_SOUND_ONLY = "aster_new_mail_sound_only_v3"
        const val CHANNEL_ID_VIBRATE_ONLY = "aster_new_mail_vibrate_only_v3"
        const val CHANNEL_ID_SILENT = "aster_new_mail_silent_v3"
        val LEGACY_CHANNEL_IDS = listOf(
            "aster_new_mail_v2",
            "aster_new_mail_sound_only_v2",
            "aster_new_mail_vibrate_only_v2",
            "aster_new_mail_silent_v2",
            "aster_new_mail",
            "aster_new_mail_sound_only",
            "aster_new_mail_vibrate_only",
            "aster_new_mail_silent",
        )
        const val NOTIFICATION_ID = 1001
        const val SUMMARY_NOTIFICATION_ID = 1000
        const val GROUP_KEY_NEW_MAIL = "aster_new_mail_group"
        const val WORK_NAME = "mail_polling"
        const val WORK_NAME_CHAIN = "mail_polling_chain"
        const val WORK_NAME_IMMEDIATE = "mail_polling_immediate"
        const val KEY_TEST_COUNT = "test_count"
        const val KEY_FORCE_NOTIFY = "force_notify"
        const val KEY_FORCE_TRIGGER_MS = "force_trigger_ms"
        const val KEY_RECONCILE_ONLY = "reconcile_only"
        const val WORK_NAME_RECONCILE = "mail_notification_reconcile"
        const val EXTRA_NOTIFIED_ITEM_ID = "org.astermail.android.notified_item_id"
        const val EXTRA_NOTIFIED_ACCOUNT = "org.astermail.android.notified_account"
        const val EXTRA_HAS_SUBJECT = "org.astermail.android.has_subject"
        const val RECONCILE_MAX_ITEMS = 20
        private const val RECONCILE_FETCH_TIMEOUT_MS = 10_000L
        private const val RECONCILE_DEBOUNCE_MS = 1_500L
        private val RECONCILE_ACTIONS = setOf(
            "update_metadata",
            "mark_read",
            "trash",
            "delete",
            "archive",
            "mark_spam",
            "move",
            "bulk",
        )
        private const val PREFS_NAME = "mail_polling_prefs"
        private const val KEY_CACHED_UNREAD = "cached_unread_count"
        private const val KEY_CACHED_NOTIFIABLE = "cached_notifiable_count"
        private const val KEY_BASELINE_MS = "baseline_ms"
        const val BASELINE_SLACK_MS = 15L * 60_000L
        const val FORCED_FETCH_LIMIT = 5
        private const val KEY_PUSH_ENABLED = "push_notifications_enabled"
        private const val KEY_OTHER_ACCOUNTS_CHECK_MS = "other_accounts_check_ms"
        private const val KEY_OTHER_ACCOUNT_NOTIFIABLE_PREFIX = "other_account_notifiable_"
        const val OTHER_ACCOUNTS_CHECK_INTERVAL_MS = 9L * 60_000L
        private val other_accounts_check = kotlinx.coroutines.sync.Mutex()
        internal const val EXTRA_ACCOUNT_MAIL_COUNT = "org.astermail.android.extra.ACCOUNT_MAIL_COUNT"
        private const val OTHER_ACCOUNT_FETCH_TIMEOUT_MS = 20_000L
        private const val KEY_LAST_NOTIFIED_COUNT = "last_notified_notifiable_count"
        private const val KEY_NOTIFIED_ITEM_IDS = "notified_item_ids"
        private const val NOTIFIED_ITEM_IDS_MAX = 100
        private const val REACTION_CLAIM_PREFIX = "reaction:"
        private const val KEY_PRIVATE_NOTIFICATIONS = "private_notifications"
        private const val KEY_NOTIFY_NEW_EMAIL = "notify_new_email"
        private const val KEY_NOTIFY_REPLIES = "notify_replies"
        private const val KEY_SOUND_ENABLED = "notification_sound_enabled"
        private const val KEY_VIBRATE_ENABLED = "notification_vibrate_enabled"
        private const val KEY_MUTED_FOLDER_TOKENS = "muted_folder_tokens"
        private const val KEY_MUTED_NOTIFICATION_CATEGORIES = "muted_notification_categories"
        private const val KEY_NOTIFICATION_ACTIONS = "notification_actions"
        private const val KEY_ACTIVE_CATEGORY_TABS = "active_category_tabs"
        private const val KEY_PROTECTED_FOLDER_TOKENS = "protected_folder_tokens"
        private const val KEY_PROTECTED_FOLDER_TOKENS_KNOWN = "protected_folder_tokens_known"
        private const val KEY_PROTECTED_FOLDER_TOKENS_ACCOUNT = "protected_folder_tokens_account"
        private const val KEY_QUIET_HOURS_ENABLED = "quiet_hours_enabled"
        private const val KEY_QUIET_HOURS_START = "quiet_hours_start"
        private const val KEY_QUIET_HOURS_END = "quiet_hours_end"
        private const val KEY_LAST_WORK_START_MS = "last_work_start_ms"
        private const val KEY_LAST_BILLING_CHECK_MS = "last_billing_check_ms"
        private const val BILLING_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L
        private const val WORKER_IN_FLIGHT_GRACE_MS = 90_000L
        internal const val KEY_LAST_MESSAGE_NOTIFY_MS = "last_message_notify_ms"
        const val MESSAGE_NOTIFY_DEDUPE_WINDOW_MS = 90_000L
        private const val KEY_LAST_GENERIC_COUNT = "last_generic_notify_count"
        private const val KEY_LAST_GENERIC_MS = "last_generic_notify_ms"
        private const val GENERIC_NOTIFY_COOLDOWN_MS = 60_000L
        private const val KEY_LAST_GENERIC_ALERT_MS = "last_generic_alert_ms"
        const val GENERIC_ALERT_COVER_MS = 10L * 60L * 1000L
        const val KEY_SETTLE_TIMEOUT_MS = 8_000L
        private val notify_lock = Mutex()
        val FORCED_NOTIFY_POLICY: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE
        private const val SENDER_MAX_LENGTH = 80
        private const val SUBJECT_MAX_LENGTH = 120

        fun set_quiet_hours(context: Context, enabled: Boolean, start: String, end: String) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_QUIET_HOURS_ENABLED, enabled)
                .putString(KEY_QUIET_HOURS_START, start)
                .putString(KEY_QUIET_HOURS_END, end)
                .apply()
            QuietHoursSync.push(context, enabled, start, end)
        }

        fun is_quiet_hours_now(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_QUIET_HOURS_ENABLED, false)) return false
            val start = prefs.getString(KEY_QUIET_HOURS_START, "22:00") ?: "22:00"
            val end = prefs.getString(KEY_QUIET_HOURS_END, "07:00") ?: "07:00"
            val start_min = parse_hhmm(start) ?: return false
            val end_min = parse_hhmm(end) ?: return false
            val cal = java.util.Calendar.getInstance()
            val now_min = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
            return if (start_min == end_min) false
            else if (start_min < end_min) now_min in start_min until end_min
            else now_min >= start_min || now_min < end_min
        }

        private fun parse_hhmm(value: String): Int? {
            val parts = value.split(":")
            val h = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 0..23 } ?: return null
            val m = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
            return h * 60 + m
        }

        fun is_sound_enabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SOUND_ENABLED, true)
        }

        fun is_vibrate_enabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_VIBRATE_ENABLED, true)
        }

        fun set_notification_alerts(context: Context, sound: Boolean, vibrate: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SOUND_ENABLED, sound)
                .putBoolean(KEY_VIBRATE_ENABLED, vibrate)
                .apply()
            create_channel(context)
        }

        fun notification_channel_id(sound: Boolean, vibrate: Boolean): String = when {
            sound && vibrate -> CHANNEL_ID
            sound -> CHANNEL_ID_SOUND_ONLY
            vibrate -> CHANNEL_ID_VIBRATE_ONLY
            else -> CHANNEL_ID_SILENT
        }

        fun alert_channel_ids(): List<String> =
            listOf(CHANNEL_ID, CHANNEL_ID_SOUND_ONLY, CHANNEL_ID_VIBRATE_ONLY, CHANNEL_ID_SILENT)

        fun active_channel_id(context: Context): String =
            notification_channel_id(is_sound_enabled(context), is_vibrate_enabled(context))

        fun create_channel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val active = active_channel_id(context)
            val channel = NotificationChannel(
                active,
                localized(context).getString(R.string.notif_channel_new_mail_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            channel.description = localized(context)
                .getString(R.string.notif_channel_new_mail_description)
            channel.setShowBadge(true)
            if (is_sound_enabled(context)) {
                channel.setSound(aster_new_mail_sound_uri(context), aster_sound_attributes())
            } else {
                channel.setSound(null, null)
            }
            create_alert_channel(
                manager,
                channel,
                vibrate = is_vibrate_enabled(context),
                replaced_ids = alert_channel_ids() + LEGACY_CHANNEL_IDS,
            )
        }

        fun is_private_notifications(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_PRIVATE_NOTIFICATIONS, true)
        }

        fun set_private_notifications(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PRIVATE_NOTIFICATIONS, enabled)
                .apply()
            if (enabled) clear_sender_shortcuts(context)
        }

        fun is_notify_new_email(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_NOTIFY_NEW_EMAIL, true)
        }

        fun is_notify_replies(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_NOTIFY_REPLIES, true)
        }

        fun is_envelope_notifiable_by_type(
            context: Context,
            envelope: org.astermail.android.mail.DecryptedEnvelope,
        ): Boolean {
            val is_reply = envelope.raw_headers.any { (name, value) ->
                value.isNotBlank() &&
                    (name.equals("in-reply-to", ignoreCase = true) ||
                        name.equals("references", ignoreCase = true))
            }
            return if (is_reply) is_notify_replies(context) else is_notify_new_email(context)
        }

        fun is_item_notifiable_by_type(
            context: Context,
            item: org.astermail.android.mail.InboxItem,
        ): Boolean {
            return if (item.thread_message_count > 1) {
                is_notify_replies(context)
            } else {
                is_notify_new_email(context)
            }
        }

        private fun stored_token_set(context: Context, key: String): Set<String> {
            val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(key, "") ?: ""
            return stored.split('\n').filter { it.isNotBlank() }.toSet()
        }

        fun muted_folder_tokens(context: Context): Set<String> =
            stored_token_set(context, KEY_MUTED_FOLDER_TOKENS) +
                protected_folder_tokens(context).orEmpty()

        fun protected_folder_tokens(context: Context): Set<String>? =
            stored_protected_folder_tokens(context, current_account_tag(context))

        internal fun stored_protected_folder_tokens(context: Context, account: String): Set<String>? {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (account.isEmpty() || !prefs.getBoolean(KEY_PROTECTED_FOLDER_TOKENS_KNOWN, false)) return null
            if (prefs.getString(KEY_PROTECTED_FOLDER_TOKENS_ACCOUNT, "") != account) return null
            return stored_token_set(context, KEY_PROTECTED_FOLDER_TOKENS)
        }

        internal fun set_protected_folder_tokens(context: Context, account: String, tokens: Collection<String>) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(
                    KEY_PROTECTED_FOLDER_TOKENS,
                    tokens.filter { it.isNotBlank() }.distinct().joinToString("\n"),
                )
                .putBoolean(KEY_PROTECTED_FOLDER_TOKENS_KNOWN, true)
                .putString(KEY_PROTECTED_FOLDER_TOKENS_ACCOUNT, account)
                .apply()
        }

        fun set_muted_folder_tokens(context: Context, tokens: Collection<String>) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(
                    KEY_MUTED_FOLDER_TOKENS,
                    tokens.filter { it.isNotBlank() }.distinct().joinToString("\n"),
                )
                .apply()
            MutedFolderSync.push(context, tokens)
        }

        fun notification_actions(context: Context): List<String> {
            val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_NOTIFICATION_ACTIONS, null)
            return NotificationActionChoices.sanitize(stored?.split(","))
        }

        fun set_notification_actions(context: Context, actions: List<String>) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_NOTIFICATION_ACTIONS, NotificationActionChoices.sanitize(actions).joinToString(","))
                .apply()
        }

        fun muted_notification_categories(context: Context): Set<String> =
            stored_token_set(context, KEY_MUTED_NOTIFICATION_CATEGORIES)

        fun set_muted_notification_categories(context: Context, categories: Collection<String>) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(
                    KEY_MUTED_NOTIFICATION_CATEGORIES,
                    categories.filter { it.isNotBlank() && it != "primary" }
                        .distinct()
                        .joinToString("\n"),
                )
                .apply()
        }

        fun active_category_tabs(context: Context): List<String>? {
            val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ACTIVE_CATEGORY_TABS, null) ?: return null
            return stored.split('\n').filter { it.isNotBlank() }.ifEmpty { null }
        }

        fun set_active_category_tabs(context: Context, tabs: Collection<String>) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(
                    KEY_ACTIVE_CATEGORY_TABS,
                    tabs.filter { it.isNotBlank() }.distinct().joinToString("\n"),
                )
                .apply()
        }

        fun has_mute_filters(muted_categories: Set<String>, muted_folders: Set<String>): Boolean =
            muted_categories.isNotEmpty() || muted_folders.isNotEmpty()

        fun fallback_alert(
            fetched_any_page: Boolean,
            protected_pending: Boolean,
            mute_filters_active: Boolean,
        ): FallbackAlert = when {
            protected_pending -> FallbackAlert.Audible
            fetched_any_page -> FallbackAlert.None
            mute_filters_active -> FallbackAlert.Silent
            else -> FallbackAlert.Audible
        }

        fun generic_notification_count(inbox_arrivals: Int, eligible: Int?, page_limit: Int): Int {
            val inbox_new = inbox_arrivals.coerceAtLeast(0)
            val counted = when {
                eligible == null -> inbox_new
                eligible >= page_limit -> maxOf(eligible, inbox_new)
                else -> eligible
            }
            return counted.coerceAtLeast(1)
        }

        const val UNREADABLE_RETRY_ATTEMPTS = 4
        const val UNREADABLE_HEAL_DELAY_MS = 2_500L
        const val UPGRADE_MAX_ATTEMPTS = 5
        private const val UPGRADE_INITIAL_DELAY_SECONDS = 20L
        private const val UPGRADE_BACKOFF_SECONDS = 30L
        private const val UPGRADE_FETCH_TIMEOUT_MS = 20_000L
        private const val KEY_UPGRADE_ACCOUNT = "upgrade_account"
        private const val KEY_UPGRADE_ITEM_ID = "upgrade_item_id"
        private const val WORK_NAME_UPGRADE = "mail_notification_upgrade"

        fun is_text_readable(
            is_undecryptable: Boolean,
            is_decrypt_pending: Boolean,
            is_envelope_placeholder: Boolean,
        ): Boolean = !is_undecryptable && !is_decrypt_pending && !is_envelope_placeholder

        fun subject_line(subject: String, readable: Boolean, no_subject: String): String =
            if (readable && subject.isBlank()) no_subject else subject

        private fun is_upgrade_target_shown(context: Context, item_id: String?): Boolean {
            if (item_id != null) return active_message_item_ids(context).containsKey(item_id)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            return runCatching { manager.activeNotifications.any { it.id == NOTIFICATION_ID } }.getOrDefault(false)
        }

        internal val inline_upgrade_targets = UpgradeTargets()

        fun enqueue_upgrade(context: Context, item_id: String?) {
            runCatching { inline_upgrade_targets.add(UpgradeTarget(item_id, current_account_tag(context))) }
            runCatching {
                val request = OneTimeWorkRequestBuilder<MailPollingWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setInitialDelay(UPGRADE_INITIAL_DELAY_SECONDS, TimeUnit.SECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, UPGRADE_BACKOFF_SECONDS, TimeUnit.SECONDS)
                    .addTag(WORK_NAME_UPGRADE)
                    .setInputData(
                        Data.Builder()
                            .putString(KEY_UPGRADE_ACCOUNT, current_account_tag(context))
                            .putString(KEY_UPGRADE_ITEM_ID, item_id)
                            .build(),
                    )
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "$WORK_NAME_UPGRADE:${item_id.orEmpty()}",
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
            }
        }

        fun unreadable_retry(is_undecryptable: Boolean, is_decrypt_pending: Boolean, attempt: Int): UnreadableRetry = when {
            attempt >= UNREADABLE_RETRY_ATTEMPTS - 1 -> UnreadableRetry.None
            !is_undecryptable -> UnreadableRetry.None
            is_decrypt_pending -> UnreadableRetry.Wait
            else -> UnreadableRetry.Heal
        }

        fun combine_unreadable_retry(retries: List<UnreadableRetry>, healed: Boolean): UnreadableRetry = when {
            UnreadableRetry.Heal in retries && !healed -> UnreadableRetry.Heal
            UnreadableRetry.Heal in retries || UnreadableRetry.Wait in retries -> UnreadableRetry.Wait
            else -> UnreadableRetry.None
        }

        fun notification_text(
            subject: String,
            preview: String,
            is_undecryptable: Boolean,
            is_decrypt_pending: Boolean,
            is_envelope_placeholder: Boolean = false,
        ): Pair<String, String> = when {
            is_envelope_placeholder -> "" to ""
            !is_undecryptable -> subject.trim() to preview
            is_decrypt_pending -> subject.trim() to ""
            else -> "" to ""
        }

        fun has_notifiable_text(
            is_envelope_missing: Boolean,
            is_undecryptable: Boolean,
            is_decrypt_pending: Boolean,
        ): Boolean = !is_envelope_missing && (!is_undecryptable || is_decrypt_pending)

        fun is_candidate_silent(is_undecryptable: Boolean, muted_categories: Set<String>): Boolean =
            is_undecryptable && muted_categories.isNotEmpty()

        fun message_alert_silent(
            throttled: Boolean,
            is_undecryptable: Boolean,
            muted_categories: Set<String>,
        ): Boolean = throttled || is_candidate_silent(is_undecryptable, muted_categories)

        fun locked_push_needs_fetch(muted_categories: Set<String>, muted_folders: Set<String>): Boolean =
            has_mute_filters(muted_categories, muted_folders)

        fun is_item_in_muted_category(
            item: org.astermail.android.mail.InboxItem,
            muted: Set<String>,
            active_tabs: List<String>? = null,
        ): Boolean {
            if (muted.isEmpty()) return false
            if (active_tabs == null) {
                return item.category in muted ||
                    org.astermail.android.mail.category_for_tab(item.category) in muted
            }
            return org.astermail.android.mail.category_for_tab(item.category, active_tabs) in muted
        }

        fun item_folder_tokens(item: org.astermail.android.mail.InboxItem): List<String> =
            (
                item.labels +
                    listOfNotNull(item.raw_item.folder_token) +
                    (item.raw_item.folders?.mapNotNull { it.folder_token } ?: emptyList())
                ).distinct()

        fun is_item_in_muted_folder(
            item: org.astermail.android.mail.InboxItem,
            muted: Set<String>,
        ): Boolean {
            if (muted.isEmpty()) return false
            return item_folder_tokens(item).any { it in muted }
        }

        fun is_item_in_protected_folder(
            item: org.astermail.android.mail.InboxItem,
            protected_tokens: Set<String>?,
        ): Boolean =
            item_folder_tokens(item).any { protected_tokens == null || it in protected_tokens }

        fun set_notify_new_email(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_NOTIFY_NEW_EMAIL, enabled)
                .apply()
        }

        fun set_notify_replies(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_NOTIFY_REPLIES, enabled)
                .apply()
        }

        fun reset_new_mail_baseline(context: Context) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_CACHED_UNREAD)
                .remove(KEY_CACHED_NOTIFIABLE)
                .remove(KEY_LAST_NOTIFIED_COUNT)
                .remove(KEY_BASELINE_MS)
                .remove(KEY_NOTIFIED_ITEM_IDS)
                .remove(KEY_LAST_MESSAGE_NOTIFY_MS)
                .remove(KEY_LAST_GENERIC_ALERT_MS)
                .apply()
        }

        fun schedule_next(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_PUSH_ENABLED, true)) return
            val chain_needed = org.astermail.android.api.network.should_chain_polls(
                push_registered = !UnifiedPushState.active_registration_pending(context),
                socket_live = PersistentPushService.socket_live,
            )
            if (!chain_needed) return
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val next = OneTimeWorkRequestBuilder<MailPollingWorker>()
                .setConstraints(constraints)
                .setInitialDelay(
                    org.astermail.android.api.network.poll_chain_delay_minutes(
                        org.astermail.android.network.low_network_monitor.is_active(context),
                    ),
                    TimeUnit.MINUTES,
                )
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_CHAIN,
                ExistingWorkPolicy.REPLACE,
                next,
            )
        }

        fun enqueue(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_PUSH_ENABLED, true)) return
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val worker_likely_in_flight =
                System.currentTimeMillis() - prefs.getLong(KEY_LAST_WORK_START_MS, 0L) < WORKER_IN_FLIGHT_GRACE_MS
            if (!worker_likely_in_flight) {
                val immediate = OneTimeWorkRequestBuilder<MailPollingWorker>()
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    WORK_NAME_CHAIN,
                    ExistingWorkPolicy.KEEP,
                    immediate,
                )
            }
            val backup = PeriodicWorkRequestBuilder<MailPollingWorker>(
                15, TimeUnit.MINUTES,
                5, TimeUnit.MINUTES,
            )
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                backup,
            )
        }

        internal suspend fun poll_and_notify(
            context: Context,
            prefs: android.content.SharedPreferences,
            mail_api: MailApi,
            notifier: Notifier,
        ): Result {
            val stats = try {
                kotlinx.coroutines.withTimeout(20_000L) { mail_api.get_stats() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (unauthorized: ApiError.UnauthorizedError) {
                throw unauthorized
            } catch (_: Throwable) {
                return Result.retry()
            }
            val new_unread = stats.unread
            val new_notifiable = stats.notifiable ?: stats.inbox
            if (new_unread == 0) cancel_notification_ids(context, setOf(NOTIFICATION_ID))

            val has_baseline = prefs.contains(KEY_CACHED_UNREAD)
            val cached_unread = prefs.getInt(KEY_CACHED_UNREAD, new_unread)
            val cached_notifiable = prefs.getInt(KEY_CACHED_NOTIFIABLE, new_notifiable)

            val unread_arrivals = new_unread - cached_unread
            val notifiable_arrivals = new_notifiable - cached_notifiable
            val arrived = maxOf(unread_arrivals, notifiable_arrivals)

            val has_pending_new_mail = has_baseline && arrived > 0
            val suppressed_by_quiet_hours = has_pending_new_mail && is_quiet_hours_now(context)
            var deferred = false
            if (has_pending_new_mail && !suppressed_by_quiet_hours) {
                deferred = !notifier.notify_for_new_mail(arrived, inbox_arrivals = unread_arrivals)
                if (!deferred) {
                    prefs.edit().putInt(KEY_LAST_NOTIFIED_COUNT, new_unread).apply()
                }
            }

            val editor = prefs.edit()
            if (!suppressed_by_quiet_hours && !deferred) {
                editor.putInt(KEY_CACHED_UNREAD, new_unread)
                editor.putInt(KEY_CACHED_NOTIFIABLE, new_notifiable)
                editor.putLong(KEY_BASELINE_MS, System.currentTimeMillis())
            } else if (new_notifiable < cached_notifiable) {
                editor.putInt(KEY_CACHED_NOTIFIABLE, new_notifiable)
            }
            editor.apply()
            schedule_next(context)
            return Result.success()
        }

        suspend fun check_missed(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_PUSH_ENABLED, true)) return true
            val token_store = TokenStore(context)
            if (token_store.access_token == null) return true
            if (DeadSessionGate.is_paused(prefs, token_store.refresh_token)) return true
            return poll_and_notify(
                context,
                prefs,
                MailApiImpl(shared_api_client(context.applicationContext)),
                Notifier(context),
            ) == Result.success()
        }

        suspend fun notify_now(
            context: Context,
            fetch_timeout_ms: Long = PUSH_FETCH_TIMEOUT_MS,
            trigger_ms: Long = System.currentTimeMillis(),
        ) {
            val started_ms = android.os.SystemClock.elapsedRealtime()
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_PUSH_ENABLED, true)) return
            val token_store = TokenStore(context)
            if (token_store.access_token == null) return
            runCatching {
                val refresher = EntryPointAccessors
                    .fromApplication(context.applicationContext, PersistentPushService.SessionEntryPoint::class.java)
                    .session_refresher()
                org.astermail.android.api.auth.refresh_if_expiring(token_store.access_token, refresher)
            }
            val notifier = Notifier(context)
            notifier.run_forced(prefs, trigger_ms)
            val targets = inline_upgrade_targets.take_all()
            if (targets.isEmpty()) return
            if (keys_sealed(context)) {
                targets.forEach { inline_upgrade_targets.add(it) }
                return
            }
            val unfinished = drive_inline_upgrades(
                targets = targets,
                attempt = { notifier.upgrade_notification(it.item_id, it.account_tag) },
                on_finished = { cancel_scheduled_upgrade(context, it.item_id) },
                budget_ms = inline_upgrade_budget_ms(
                    fetch_timeout_ms,
                    android.os.SystemClock.elapsedRealtime() - started_ms,
                ),
                clock = { android.os.SystemClock.elapsedRealtime() },
                pause = { kotlinx.coroutines.delay(it) },
            )
            unfinished.forEach { inline_upgrade_targets.add(it) }
        }

        private fun keys_sealed(context: Context): Boolean = runCatching {
            EntryPointAccessors.fromApplication(context.applicationContext, MailRepositoryEntryPoint::class.java)
                .mail_repository()
                .keys_locked()
        }.getOrDefault(false)

        private fun cancel_scheduled_upgrade(context: Context, item_id: String?) {
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork("$WORK_NAME_UPGRADE:${item_id.orEmpty()}")
            }
        }

        fun enqueue_forced_notify(context: Context, trigger_ms: Long = System.currentTimeMillis()) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_PUSH_ENABLED, true)) return
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<MailPollingWorker>()
                .setConstraints(constraints)
                .apply {
                    if (org.astermail.android.api.network.should_run_expedited_poll(
                            org.astermail.android.network.low_network_monitor.is_active(context),
                        )
                    ) {
                        setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    }
                }
                .setInputData(
                    Data.Builder()
                        .putBoolean(KEY_FORCE_NOTIFY, true)
                        .putLong(KEY_FORCE_TRIGGER_MS, trigger_ms)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_IMMEDIATE,
                FORCED_NOTIFY_POLICY,
                request,
            )
        }

        fun set_push_enabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PUSH_ENABLED, enabled)
                .apply()
            if (enabled) {
                enqueue(context)
            } else {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME_CHAIN)
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME_IMMEDIATE)
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME_RECONCILE)
                WorkManager.getInstance(context).cancelAllWorkByTag(WORK_NAME_UPGRADE)
            }
        }

        fun is_within_message_dedupe_window(last_notify_ms: Long, now_ms: Long): Boolean {
            if (last_notify_ms <= 0L) return false
            val elapsed = now_ms - last_notify_ms
            return elapsed in 0 until MESSAGE_NOTIFY_DEDUPE_WINDOW_MS
        }

        fun should_post_group_summary(active_mail_notifications: Int): Boolean {
            return active_mail_notifications >= 1
        }

        data class LockScreenPolicy(val visibility: Int, val redacted_public_version: Boolean)

        fun message_lock_screen_policy(
            private_mode: Boolean,
            has_sender_avatar: Boolean = false,
            has_code: Boolean = false,
        ): LockScreenPolicy {
            return LockScreenPolicy(
                visibility = NotificationCompat.VISIBILITY_PRIVATE,
                redacted_public_version = private_mode || has_sender_avatar || has_code,
            )
        }

        fun is_trigger_covered(last_message_ms: Long, trigger_ms: Long): Boolean =
            last_message_ms > 0L && last_message_ms > trigger_ms - MESSAGE_NOTIFY_DEDUPE_WINDOW_MS

        fun is_generic_answered(generic_ms: Long, announced_ms: List<Long>): Boolean =
            generic_ms > 0L && announced_ms.any { it in (generic_ms - GENERIC_ALERT_COVER_MS)..generic_ms }

        fun message_covers_trigger(context: Context, trigger_ms: Long): Boolean =
            is_trigger_covered(
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong(KEY_LAST_MESSAGE_NOTIFY_MS, 0L),
                trigger_ms,
            )

        private fun message_notified_recently(context: Context): Boolean {
            val last = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_MESSAGE_NOTIFY_MS, 0L)
            return is_within_message_dedupe_window(last, System.currentTimeMillis())
        }

        fun message_alert_quiet(
            silent: Boolean,
            last_message_ms: Long,
            last_generic_alert_ms: Long,
            arrived_ms: Long?,
            now_ms: Long,
        ): Boolean = silent ||
            is_within_message_dedupe_window(last_message_ms, now_ms) ||
            is_within_message_dedupe_window(last_generic_alert_ms, now_ms) ||
            (
                arrived_ms != null &&
                    last_generic_alert_ms > 0L &&
                    arrived_ms <= last_generic_alert_ms &&
                    now_ms - last_generic_alert_ms in 0 until GENERIC_ALERT_COVER_MS
                )

        @Synchronized
        fun message_post_quiet(
            context: Context,
            silent: Boolean,
            arrived_at_ms: Long?,
            now_ms: Long = System.currentTimeMillis(),
        ): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return message_alert_quiet(
                silent = silent,
                last_message_ms = prefs.getLong(KEY_LAST_MESSAGE_NOTIFY_MS, 0L),
                last_generic_alert_ms = prefs.getLong(KEY_LAST_GENERIC_ALERT_MS, 0L),
                arrived_ms = arrived_at_ms,
                now_ms = now_ms,
            )
        }

        @Synchronized
        fun claim_generic_post(
            context: Context,
            unread_count: Int,
            silent: Boolean,
            now_ms: Long = System.currentTimeMillis(),
            generic_showing: Boolean = true,
        ): GenericPost {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (is_within_message_dedupe_window(prefs.getLong(KEY_LAST_MESSAGE_NOTIFY_MS, 0L), now_ms)) {
                return GenericPost.Skip
            }
            val repeat_of_last = prefs.getInt(KEY_LAST_GENERIC_COUNT, -1) == unread_count &&
                now_ms - prefs.getLong(KEY_LAST_GENERIC_MS, 0L) < GENERIC_NOTIFY_COOLDOWN_MS
            if (repeat_of_last) return GenericPost.Skip
            val last_alert_ms = prefs.getLong(KEY_LAST_GENERIC_ALERT_MS, 0L)
            val quiet = silent ||
                is_within_message_dedupe_window(last_alert_ms, now_ms) ||
                (generic_showing &&
                    is_generic_repeat_covered(prefs.getInt(KEY_LAST_GENERIC_COUNT, -1), unread_count, last_alert_ms, now_ms))
            val edit = prefs.edit()
                .putInt(KEY_LAST_GENERIC_COUNT, unread_count)
                .putLong(KEY_LAST_GENERIC_MS, now_ms)
            if (!quiet) edit.putLong(KEY_LAST_GENERIC_ALERT_MS, now_ms)
            edit.commit()
            return if (quiet) GenericPost.Quiet else GenericPost.Audible
        }

        fun is_generic_repeat_covered(last_count: Int, unread_count: Int, last_alert_ms: Long, now_ms: Long): Boolean =
            last_alert_ms > 0L && unread_count <= last_count && now_ms - last_alert_ms in 0 until GENERIC_ALERT_COVER_MS

        fun claim_push_generic(context: Context, item_id: String): Boolean =
            item_id.isBlank() || claim_item_notification(context, item_id)

        fun item_arrived_ms(item: org.astermail.android.mail.InboxItem): Long? =
            parse_timestamp_ms(item.raw_item.created_at) ?: parse_timestamp_ms(item.timestamp)

        fun neutral_sender_label(item: org.astermail.android.mail.InboxItem): String =
            if (item.is_envelope_missing || item.is_envelope_settling) {
                ""
            } else {
                notification_sender_label(
                    "",
                    item.display_sender_email?.takeIf { it.isNotBlank() } ?: item.sender_email,
                )
            }

        private fun parse_timestamp_ms(timestamp: String?): Long? {
            val value = timestamp?.takeIf { it.isNotBlank() } ?: return null
            return runCatching { java.time.Instant.parse(value).toEpochMilli() }
                .getOrElse { runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull() }
        }

        @Synchronized
        fun show_generic(context: Context, unread_count: Int, silent: Boolean = false): Boolean {
            if (!can_post(context)) return false
            val decision = claim_generic_post(
                context,
                unread_count,
                silent,
                generic_showing = is_upgrade_target_shown(context, null),
            )
            if (decision == GenericPost.Skip) return false
            val text = localized(context).resources.getQuantityString(
                R.plurals.new_mail_notification, unread_count, unread_count,
            )
            val notification = base_builder(context, decision == GenericPost.Quiet)
                .setContentTitle(localized(context).getString(R.string.app_name))
                .setContentText(text)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setGroup(GROUP_KEY_NEW_MAIL)
                .setDeleteIntent(dismiss_intent(context, NOTIFICATION_ID))
                .build()
            val manager = NotificationManagerCompat.from(context)
            if (decision == GenericPost.Audible) manager.cancel(NOTIFICATION_ID)
            manager.notify(NOTIFICATION_ID, notification)
            post_group_summary(context, manager, NOTIFICATION_ID)
            return true
        }

        private fun other_account_baseline_key(account_id: String): String =
            KEY_OTHER_ACCOUNT_NOTIFIABLE_PREFIX + account_tag(account_id)

        suspend fun check_other_accounts(
            context: Context,
            now_ms: Long = System.currentTimeMillis(),
            only: Set<String>? = null,
            fetch_notifiable: suspend (String) -> Int? = { fetch_other_account_notifiable(context, it) },
        ) = other_accounts_check.withLock {
            run_other_accounts_check(context, now_ms, only, fetch_notifiable)
        }

        private suspend fun run_other_accounts_check(
            context: Context,
            now_ms: Long,
            only: Set<String>?,
            fetch_notifiable: suspend (String) -> Int?,
        ) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_PUSH_ENABLED, true)) return
            val last_check_ms = prefs.getLong(KEY_OTHER_ACCOUNTS_CHECK_MS, 0L)
            val checked_lately = last_check_ms != 0L &&
                now_ms - last_check_ms in 0 until OTHER_ACCOUNTS_CHECK_INTERVAL_MS
            if (only == null && checked_lately) return
            val accounts = runCatching { UnifiedPushState.unregistered_other_accounts(context) }
                .getOrDefault(emptyList())
            val kept_keys = accounts.map { other_account_baseline_key(it) }.toSet()
            val stale_keys = prefs.all.keys.filter {
                it.startsWith(KEY_OTHER_ACCOUNT_NOTIFIABLE_PREFIX) && it !in kept_keys
            }
            if (stale_keys.isNotEmpty()) {
                val editor = prefs.edit()
                stale_keys.forEach { editor.remove(it) }
                editor.apply()
            }
            for (account_id in accounts.filter { only == null || it in only }) {
                val notifiable = try {
                    fetch_notifiable(account_id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                } ?: continue
                val baseline_key = other_account_baseline_key(account_id)
                val added = notifiable - prefs.getInt(baseline_key, notifiable)
                val rose = added > 0
                if (rose && is_quiet_hours_now(context)) continue
                if (rose && (is_notify_new_email(context) || is_notify_replies(context))) {
                    show_account_generic(
                        context, account_id, UnifiedPushState.account_label(context, account_id), added,
                    )
                }
                prefs.edit().putInt(baseline_key, notifiable).apply()
            }
            if (only == null) prefs.edit().putLong(KEY_OTHER_ACCOUNTS_CHECK_MS, now_ms).apply()
        }

        private suspend fun fetch_other_account_notifiable(context: Context, account_id: String): Int? {
            val session = org.astermail.android.contacts.sync.open_contact_sync_session(context, account_id)
                ?: return null
            return session.use {
                val stats = kotlinx.coroutines.withTimeout(OTHER_ACCOUNT_FETCH_TIMEOUT_MS) {
                    MailApiImpl(it.client).get_stats()
                }
                stats.notifiable ?: stats.inbox
            }
        }

        fun account_generic_notification_id(account_id: String): Int =
            message_notification_id("acct:$account_id".hashCode())

        private fun shown_account_mail_count(context: Context, notification_id: Int): Int = runCatching {
            NotificationManagerCompat.from(context).activeNotifications
                .firstOrNull { it.id == notification_id }
                ?.notification?.extras?.getInt(EXTRA_ACCOUNT_MAIL_COUNT, 1)
        }.getOrNull() ?: 0

        @Synchronized
        fun show_account_generic(
            context: Context,
            account_id: String,
            account_label: String?,
            added: Int = 1,
        ): Boolean {
            if (!can_post(context)) return false
            val notification_id = account_generic_notification_id(account_id)
            val mail_count = shown_account_mail_count(context, notification_id) + added.coerceAtLeast(1)
            val open_intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_OPEN_ACCOUNT_ID, account_id)
                putExtra(internal_launch_token.EXTRA_TOKEN, internal_launch_token.get(context))
            }
            val hide_label = org.astermail.android.security.AppLockNotificationPolicy.redacts_public_version(
                app_lock_configured(context),
                is_private_notifications(context),
            )
            val builder = base_builder(context, false)
                .setContentTitle(localized(context).getString(R.string.app_name))
                .setContentText(
                    localized(context).resources.getQuantityString(
                        R.plurals.new_mail_notification, mail_count, mail_count,
                    ),
                )
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setGroup(GROUP_KEY_NEW_MAIL)
                .setDeleteIntent(dismiss_intent(context, notification_id))
                .setContentIntent(
                    PendingIntent.getActivity(
                        context, notification_id, open_intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            if (!hide_label && !account_label.isNullOrBlank()) {
                builder.setSubText(org.astermail.android.mail.safe_display_text(account_label, SENDER_MAX_LENGTH))
            }
            builder.extras.putString(EXTRA_NOTIFIED_ACCOUNT, account_tag(account_id))
            builder.extras.putInt(EXTRA_ACCOUNT_MAIL_COUNT, mail_count)
            val manager = NotificationManagerCompat.from(context)
            manager.cancel(notification_id)
            manager.notify(notification_id, builder.build())
            post_group_summary(context, manager, notification_id)
            return true
        }

        fun notification_sender_label(trusted_name: String, raw_email: String?): String {
            val name = trusted_name.trim()
            if (name.isNotEmpty()) return name
            val email = raw_email?.trim().orEmpty()
            return if (email.length > 2 && email.indexOf('@') in 1 until email.length - 1) email else ""
        }

        fun preview_without_subject(subject: String, preview: String): String {
            val trimmed_preview = preview.trim()
            if (trimmed_preview.isEmpty()) return ""
            val subject_chars = subject.filterNot { it.isWhitespace() }.lowercase()
            if (subject_chars.isEmpty()) return trimmed_preview
            var preview_index = 0
            var subject_index = 0
            while (preview_index < trimmed_preview.length && subject_index < subject_chars.length) {
                val current = trimmed_preview[preview_index]
                if (current.isWhitespace()) {
                    preview_index++
                    continue
                }
                if (current.lowercaseChar() != subject_chars[subject_index]) break
                preview_index++
                subject_index++
            }
            if (subject_index < subject_chars.length) {
                return if (preview_index == trimmed_preview.length) "" else trimmed_preview
            }
            val next = trimmed_preview.getOrNull(preview_index)
            if (next != null && next.isLetterOrDigit() && subject_chars.last().isLetterOrDigit()) {
                return trimmed_preview
            }
            return trimmed_preview.substring(preview_index)
                .trimStart { it.isWhitespace() || it in PREVIEW_SUBJECT_SEPARATORS }
        }

        private const val PREVIEW_SUBJECT_SEPARATORS = "-:|.,;–—•"

        fun show_message(
            context: Context,
            sender: String,
            subject: String,
            preview: String,
            message_id: Int,
            item_id: String = "",
            silent: Boolean = false,
            large_icon: android.graphics.Bitmap? = null,
            arrived_at_ms: Long? = null,
            sender_email: String? = null,
            updates_existing: Boolean = false,
            system_mail: Boolean = false,
        ) {
            if (!can_post(context)) return
            val readable_subject = org.astermail.android.mail.safe_display_text(subject, SUBJECT_MAX_LENGTH)
            if (readable_subject.isBlank() && is_subject_posted(context, message_id, item_id)) return
            val quiet = message_post_quiet(context, silent, arrived_at_ms)
            val app_lock_on = app_lock_configured(context)
            val private_mode = org.astermail.android.security.AppLockNotificationPolicy.redacts_public_version(
                app_lock_on,
                is_private_notifications(context),
            )
            val safe_sender = org.astermail.android.mail.safe_display_text(sender, SENDER_MAX_LENGTH)
                .ifBlank { localized(context).getString(R.string.app_name) }
            val one_line_subject = readable_subject
                .ifBlank { localized(context).getString(R.string.notif_new_message) }
            val one_line_preview = org.astermail.android.mail.safe_display_text(preview)
            val code = org.astermail.android.mail.detect_verification_code_for_display(one_line_subject, one_line_preview, sender_email)
                ?.takeIf { org.astermail.android.security.AppLockNotificationPolicy.offers_copy_code(app_lock_on, true) }
            val builder = base_builder(context, quiet)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setGroup(GROUP_KEY_NEW_MAIL)
                .setContentTitle(safe_sender)
                .setContentText(one_line_subject)
                .setDeleteIntent(dismiss_intent(context, message_id))
            if (item_id.isNotBlank()) {
                val open_intent = mail_open_intent(context, item_id)
                builder.setContentIntent(
                    PendingIntent.getActivity(
                        context, message_id, open_intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                val actions_auth = NotificationActionAuthPolicy.requires_auth(
                    active_mail_notification_count(context, message_id),
                )
                add_message_actions(context, builder, item_id, message_id, code, actions_auth, system_mail)
                builder.extras.putBoolean(EXTRA_ACTIONS_AUTH, actions_auth)
                builder.extras.putBoolean(EXTRA_HAS_COPY_CODE, code != null)
                if (is_valid_notified_item_id(item_id)) {
                    builder.extras.putString(EXTRA_NOTIFIED_ITEM_ID, item_id)
                    builder.extras.putString(EXTRA_NOTIFIED_ACCOUNT, current_account_tag(context))
                    builder.extras.putBoolean(EXTRA_HAS_SUBJECT, readable_subject.isNotBlank())
                }
            }
            val body_text = preview_without_subject(
                org.astermail.android.mail.safe_display_text(subject),
                one_line_preview,
            )
            val conversation_key = sender_conversation_key(sender_email, safe_sender)
            val sender_avatar = large_icon ?: NotificationAvatars.offline_icon(
                context,
                notification_initials_plan(safe_sender, sender_email.orEmpty()),
            )
            val sender_entry = sender_person(safe_sender, conversation_key, sender_avatar)
            builder.setStyle(
                NotificationCompat.MessagingStyle(
                    Person.Builder()
                        .setName(localized(context).getString(R.string.notif_conversation_self))
                        .build(),
                )
                    .setGroupConversation(false)
                    .addMessage(
                        NotificationCompat.MessagingStyle.Message(
                            conversation_message_text(one_line_subject, body_text),
                            arrived_at_ms ?: System.currentTimeMillis(),
                            sender_entry,
                        ),
                    ),
            )
            if (private_mode) {
                clear_sender_shortcuts(context)
            } else if (item_id.isNotBlank()) {
                publish_sender_shortcut(
                    context,
                    sender_shortcut_id(current_account_tag(context), conversation_key),
                    sender_entry,
                )?.let { builder.setShortcutInfo(it) }
            }
            val lock_screen = message_lock_screen_policy(
                private_mode,
                has_sender_avatar = large_icon != null,
                has_code = code != null,
            )
            builder.setVisibility(lock_screen.visibility)
            if (lock_screen.redacted_public_version) {
                builder.setPublicVersion(
                    base_builder(context)
                        .setContentTitle(localized(context).getString(R.string.app_name))
                        .setContentText(localized(context).getString(R.string.notif_new_message))
                        .setGroup(GROUP_KEY_NEW_MAIL)
                        .build(),
                )
            }
            val system_notice = item_id.isNotBlank() &&
                !sender_email.isNullOrBlank() &&
                org.astermail.android.ui.mail.is_aster_system_address(sender_email)
            if (system_notice && !NotificationDedupe.track_system_mail(context, item_id, message_id, sender_email)) return
            val manager = NotificationManagerCompat.from(context)
            synchronized(this) {
                manager.cancel(NOTIFICATION_ID)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove(KEY_LAST_GENERIC_COUNT)
                    .remove(KEY_LAST_GENERIC_MS)
                    .apply { if (!updates_existing) putLong(KEY_LAST_MESSAGE_NOTIFY_MS, System.currentTimeMillis()) }
                    .commit()
                manager.notify(message_id, builder.build())
            }
            post_group_summary(context, manager, message_id)
            if (system_notice && !NotificationDedupe.system_mail_tracked(context, item_id, message_id)) {
                cancel_notification_id(context, message_id)
            }
        }

        private fun is_subject_posted(context: Context, message_id: Int, item_id: String): Boolean {
            if (!is_valid_notified_item_id(item_id)) return false
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            return runCatching {
                val account = current_account_tag(context)
                manager.activeNotifications.any { active ->
                    val extras = active.notification.extras
                    active.id == message_id &&
                        extras.getString(EXTRA_NOTIFIED_ITEM_ID) == item_id &&
                        extras.getString(EXTRA_NOTIFIED_ACCOUNT) == account &&
                        extras.getBoolean(EXTRA_HAS_SUBJECT)
                }
            }.getOrDefault(false)
        }

        private fun app_lock_configured(context: Context): Boolean =
            runCatching {
                EntryPointAccessors.fromApplication(
                    context.applicationContext,
                    MailRepositoryEntryPoint::class.java,
                ).app_lock_store().is_configured()
            }.getOrDefault(true)

        private fun add_message_actions(
            context: Context,
            builder: NotificationCompat.Builder,
            item_id: String,
            message_id: Int,
            code: String?,
            actions_auth: Boolean,
            system_mail: Boolean,
        ) {
            if (code != null) add_copy_code_action(context, builder, code, item_id, message_id)
            val chosen = NotificationActionChoices.visible(
                notification_actions(context),
                has_code = code != null,
                system_mail = system_mail,
            )
            chosen.forEach { choice ->
                val (action, icon, label) = when (choice) {
                    NotificationActionChoices.ARCHIVE -> Triple(
                        MailNotificationActionReceiver.ACTION_ARCHIVE,
                        R.drawable.ic_action_archive,
                        R.string.archive,
                    )
                    NotificationActionChoices.TRASH -> Triple(
                        MailNotificationActionReceiver.ACTION_TRASH,
                        R.drawable.ic_action_trash,
                        R.string.delete,
                    )
                    NotificationActionChoices.MARK_READ -> Triple(
                        MailNotificationActionReceiver.ACTION_MARK_READ,
                        R.drawable.ic_action_mark_read,
                        R.string.mark_read_action,
                    )
                    else -> Triple(
                        MailNotificationActionReceiver.ACTION_SPAM,
                        R.drawable.ic_action_spam,
                        R.string.report_spam,
                    )
                }
                val intent = Intent(context, MailNotificationActionReceiver::class.java).apply {
                    this.action = action
                    putExtra(MailNotificationActionReceiver.EXTRA_ITEM_ID, item_id)
                    putExtra(MailNotificationActionReceiver.EXTRA_NOTIFICATION_ID, message_id)
                    putExtra(EXTRA_NOTIFIED_ACCOUNT, current_account_tag(context))
                }
                val pending = PendingIntent.getBroadcast(
                    context,
                    message_id * ACTION_REQUEST_STRIDE + NotificationActionChoices.request_offset(choice),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(
                    NotificationCompat.Action.Builder(icon, localized(context).getString(label), pending)
                        .setShowsUserInterface(false)
                        .setAuthenticationRequired(actions_auth)
                        .build(),
                )
            }
        }

        private fun add_copy_code_action(
            context: Context,
            builder: NotificationCompat.Builder,
            code: String,
            item_id: String,
            message_id: Int,
        ) {
            val intent = Intent(context, MailNotificationActionReceiver::class.java).apply {
                action = MailNotificationActionReceiver.ACTION_COPY_CODE
                putExtra(MailNotificationActionReceiver.EXTRA_CODE, code)
                putExtra(MailNotificationActionReceiver.EXTRA_ITEM_ID, item_id)
                putExtra(MailNotificationActionReceiver.EXTRA_NOTIFICATION_ID, message_id)
                putExtra(EXTRA_NOTIFIED_ACCOUNT, current_account_tag(context))
            }
            val pending = PendingIntent.getBroadcast(
                context,
                message_id * ACTION_REQUEST_STRIDE + COPY_CODE_REQUEST_OFFSET,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_action_copy_code,
                    localized(context).getString(R.string.copy_code),
                    pending,
                )
                    .setShowsUserInterface(false)
                    .setAuthenticationRequired(true)
                    .build(),
            )
        }

        private const val MAX_VISIBLE_ACTIONS = 3
        private const val EXTRA_ACTIONS_AUTH = "org.astermail.android.actions_auth"
        private const val EXTRA_HAS_COPY_CODE = "org.astermail.android.has_copy_code"

        fun actions_posted_with_auth(context: Context, notification_id: Int): Boolean {
            if (notification_id == 0) return false
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            return runCatching {
                manager.activeNotifications
                    .firstOrNull { it.id == notification_id }
                    ?.notification
                    ?.extras
                    ?.getBoolean(EXTRA_ACTIONS_AUTH, true)
                    ?: false
            }.getOrDefault(false)
        }

        fun require_unlock_for_actions(context: Context, tapped_id: Int) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            refresh_action_auth(manager, after_locked_tap = true, first = tapped_id)
        }

        private fun is_mail_notification_id(id: Int): Boolean = id >= MESSAGE_ID_BASE || id == NOTIFICATION_ID

        private fun refresh_action_auth(
            manager: NotificationManager,
            excluded: Set<Int> = emptySet(),
            just_posted: Int = 0,
            after_locked_tap: Boolean = false,
            first: Int = 0,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            runCatching {
                val active = manager.activeNotifications
                    .filter { is_mail_notification_id(it.id) && it.id !in excluded }
                val ids = active.map { it.id }.toMutableSet()
                if (just_posted != 0) ids.add(just_posted)
                val carrying = active
                    .filter { it.id != just_posted && it.notification.extras.containsKey(EXTRA_ACTIONS_AUTH) }
                    .associateBy { it.id }
                val plan = NotificationActionAuthPolicy.reposts(
                    carrying.mapValues { it.value.notification.extras.getBoolean(EXTRA_ACTIONS_AUTH) },
                    ids.size,
                    after_locked_tap,
                )
                NotificationActionAuthPolicy.repost_order(plan.keys.toList(), first).forEach { id ->
                    val sbn = carrying[id] ?: return@forEach
                    val auth = plan.getValue(id)
                    runCatching {
                        manager.notify(sbn.tag, sbn.id, with_action_auth(sbn.notification, auth))
                    }
                }
            }
        }

        @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
        private fun with_action_auth(source: android.app.Notification, auth: Boolean): android.app.Notification {
            val copy = source.clone()
            val keeps_auth_first = source.extras.getBoolean(EXTRA_HAS_COPY_CODE, false)
            copy.actions = source.actions?.mapIndexed { index, action ->
                android.app.Notification.Action.Builder(action)
                    .setAuthenticationRequired(auth || (keeps_auth_first && index == 0))
                    .build()
            }?.toTypedArray()
            copy.extras.putBoolean(EXTRA_ACTIONS_AUTH, auth)
            copy.flags = copy.flags or android.app.Notification.FLAG_ONLY_ALERT_ONCE
            return copy
        }
        private const val ACTION_REQUEST_STRIDE = 8
        private const val COPY_CODE_REQUEST_OFFSET = 3
        private const val DISMISS_REQUEST_OFFSET = 7

        private fun dismiss_intent(context: Context, notification_id: Int): PendingIntent {
            val intent = Intent(context, MailNotificationActionReceiver::class.java).apply {
                action = MailNotificationActionReceiver.ACTION_DISMISSED
                putExtra(MailNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notification_id)
            }
            return PendingIntent.getBroadcast(
                context,
                notification_id * ACTION_REQUEST_STRIDE + DISMISS_REQUEST_OFFSET,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        fun on_notification_dismissed(context: Context, notification_id: Int) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            clear_summary_if_empty(manager, setOf(notification_id))
        }

        private fun active_mail_notification_count(context: Context, just_posted_id: Int): Int {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return if (just_posted_id == 0) 0 else 1
            return runCatching {
                val ids = manager.activeNotifications
                    .map { it.id }
                    .filter { it >= MESSAGE_ID_BASE || it == NOTIFICATION_ID }
                    .toMutableSet()
                if (just_posted_id != 0) ids.add(just_posted_id)
                ids.size
            }.getOrDefault(if (just_posted_id == 0) 0 else 1)
        }

        private fun post_group_summary(context: Context, manager: NotificationManagerCompat, just_posted_id: Int) {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.let { refresh_action_auth(it, just_posted = just_posted_id) }
            if (!should_post_group_summary(active_mail_notification_count(context, just_posted_id))) {
                manager.cancel(SUMMARY_NOTIFICATION_ID)
                return
            }
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val summary_title = localized(context).getString(R.string.notif_group_summary_new_mail)
            val public_summary = NotificationCompat.Builder(context, active_channel_id(context))
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFF3B82F6.toInt())
                .setContentTitle(localized(context).getString(R.string.app_name))
                .setContentText(summary_title)
                .setGroup(GROUP_KEY_NEW_MAIL)
                .setGroupSummary(true)
                .setCategory(NotificationCompat.CATEGORY_EMAIL)
                .build()
            val summary = NotificationCompat.Builder(context, active_channel_id(context))
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFF3B82F6.toInt())
                .setContentTitle(summary_title)
                .setGroup(GROUP_KEY_NEW_MAIL)
                .setGroupSummary(true)
                .setCategory(NotificationCompat.CATEGORY_EMAIL)
                .setVisibility(GROUP_SUMMARY_VISIBILITY)
                .setPublicVersion(public_summary)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            manager.notify(SUMMARY_NOTIFICATION_ID, summary)
        }

        const val MESSAGE_ID_BASE = 2000

        fun message_notification_id(seed: Int): Int {
            return MESSAGE_ID_BASE + ((seed and 0x7fffffff) % 1_000_000)
        }

        fun has_protected_candidate(
            context: Context,
            items: List<org.astermail.android.mail.InboxItem>,
            floor_ms: Long = 0L,
        ): Boolean {
            val protected_tokens = protected_folder_tokens(context)
            if (protected_tokens?.isEmpty() == true) return false
            val muted = muted_folder_tokens(context)
            val muted_categories = muted_notification_categories(context)
            val category_tabs = active_category_tabs(context)
            return items.any {
                !it.is_read &&
                    is_item_newer_than_baseline(it, floor_ms) &&
                    !was_item_notified(context, it.id) &&
                    is_item_in_protected_folder(it, protected_tokens) &&
                    !is_item_in_muted_folder(it, muted) &&
                    !is_item_in_muted_category(it, muted_categories, category_tabs)
            }
        }

        fun is_item_newer_than_baseline(item: org.astermail.android.mail.InboxItem, floor_ms: Long): Boolean {
            if (is_newer_than_baseline(item.timestamp, floor_ms)) return true
            val arrived_at = item.raw_item.created_at?.takeIf { it.isNotBlank() } ?: return false
            return is_newer_than_baseline(arrived_at, floor_ms)
        }

        fun is_newer_than_baseline(timestamp: String, floor_ms: Long, slack_ms: Long = BASELINE_SLACK_MS): Boolean {
            if (floor_ms <= 0L) return true
            val item_ms = runCatching { java.time.Instant.parse(timestamp).toEpochMilli() }
                .getOrElse { runCatching { java.time.OffsetDateTime.parse(timestamp).toInstant().toEpochMilli() }.getOrNull() }
                ?: return true
            return item_ms >= floor_ms - slack_ms
        }

        fun shared_api_client(context: Context): ApiClient =
            EntryPointAccessors
                .fromApplication(context.applicationContext, MailRepositoryEntryPoint::class.java)
                .api_client()

        fun advance_baseline_for_push(prefs: android.content.SharedPreferences, count: Int = 1) {
            if (!prefs.contains(KEY_CACHED_UNREAD)) return
            prefs.edit()
                .putInt(KEY_CACHED_UNREAD, prefs.getInt(KEY_CACHED_UNREAD, 0) + count)
                .putInt(KEY_CACHED_NOTIFIABLE, prefs.getInt(KEY_CACHED_NOTIFIABLE, 0) + count)
                .commit()
        }

        fun note_push_notification_posted(context: Context) {
            advance_baseline_for_push(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
        }

        fun pick_notifiable_candidate(
            context: Context,
            items: List<org.astermail.android.mail.InboxItem>,
            floor_ms: Long = 0L,
        ): org.astermail.android.mail.InboxItem? =
            pick_notifiable_candidates(context, items, floor_ms).firstOrNull()

        fun pick_notifiable_candidates(
            context: Context,
            items: List<org.astermail.android.mail.InboxItem>,
            floor_ms: Long = 0L,
        ): List<org.astermail.android.mail.InboxItem> {
            val muted = muted_folder_tokens(context)
            val muted_categories = muted_notification_categories(context)
            val category_tabs = active_category_tabs(context)
            val protected_tokens = protected_folder_tokens(context)
            val sign_in_marker = NotificationDedupe.sign_in_marker(context)
            return items.filter {
                !it.is_read &&
                    is_item_newer_than_baseline(it, floor_ms) &&
                    !was_item_notified(context, it.id) &&
                    !is_item_in_muted_folder(it, muted) &&
                    !is_item_in_protected_folder(it, protected_tokens) &&
                    !is_item_in_muted_category(it, muted_categories, category_tabs) &&
                    !NotificationDedupe.is_probable_sign_in_alert_mail(sign_in_marker, it.sender_email) &&
                    is_item_notifiable_by_type(context, it) &&
                    !claim_guard_notice_item(context, it)
            }
        }

        private fun claim_guard_notice_item(
            context: Context,
            item: org.astermail.android.mail.InboxItem,
        ): Boolean {
            if (!NotificationDedupe.claim_guard_notice_mail(context, item.sender_email)) return false
            claim_item_notification(context, item.id)
            return true
        }

        @Synchronized
        fun was_item_notified(context: Context, item_id: String): Boolean {
            if (item_id.isBlank()) return false
            val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_NOTIFIED_ITEM_IDS, "") ?: ""
            return stored.split('\n').contains(item_id)
        }

        @Synchronized
        fun claim_item_notification(context: Context, item_id: String): Boolean {
            if (item_id.isBlank()) return false
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val stored = prefs.getString(KEY_NOTIFIED_ITEM_IDS, "") ?: ""
            val ids = stored.split('\n').filter { it.isNotBlank() }
            if (ids.contains(item_id)) return false
            val updated = ids.toMutableList()
            updated.add(item_id)
            while (updated.size > NOTIFIED_ITEM_IDS_MAX) updated.removeAt(0)
            prefs.edit().putString(KEY_NOTIFIED_ITEM_IDS, updated.joinToString("\n")).commit()
            return true
        }

        @Synchronized
        fun release_item_notification(context: Context, item_id: String) {
            if (item_id.isBlank()) return
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val stored = prefs.getString(KEY_NOTIFIED_ITEM_IDS, "") ?: ""
            val ids = stored.split('\n').filter { it.isNotBlank() && it != item_id }
            prefs.edit().putString(KEY_NOTIFIED_ITEM_IDS, ids.joinToString("\n")).commit()
        }

        fun action_failed_title_res(action: String): Int? = when (action) {
            MailNotificationActionWorker.ACTION_ARCHIVE -> R.string.failed_to_archive
            MailNotificationActionWorker.ACTION_TRASH -> R.string.failed_to_trash
            MailNotificationActionWorker.ACTION_MARK_READ -> R.string.failed_mark_read
            MailNotificationActionWorker.ACTION_SPAM -> R.string.failed_report_spam
            else -> null
        }

        fun show_action_failed(
            context: Context,
            item_id: String,
            action: String,
            notified_account: String = "",
        ) {
            if (item_id.isBlank()) return
            if (!can_post(context)) return
            val title_res = action_failed_title_res(action) ?: return
            create_channel(context)
            val message_id = message_notification_id(item_id.hashCode())
            val open_intent = mail_open_intent(context, item_id).apply {
                if (notified_account.isNotBlank()) putExtra(EXTRA_NOTIFIED_ACCOUNT, notified_account)
            }
            val pending = PendingIntent.getActivity(
                context, message_id, open_intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = base_builder(context)
                .setContentTitle(localized(context).getString(title_res))
                .setContentIntent(pending)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setGroup(GROUP_KEY_NEW_MAIL)
                .setDeleteIntent(dismiss_intent(context, message_id))
                .build()
            val manager = NotificationManagerCompat.from(context)
            manager.notify(message_id, notification)
            post_group_summary(context, manager, message_id)
        }

        fun reaction_claim_key(thread_token: String?, item_id: String): String =
            REACTION_CLAIM_PREFIX + (thread_token?.takeIf { it.isNotBlank() } ?: item_id)

        fun unseen_reaction_groups(
            items: List<org.astermail.android.mail.InboxItem>,
        ): Map<String, List<org.astermail.android.mail.InboxItem>> =
            items.filter { it.has_unseen_reaction && !it.is_trashed && !it.is_spam }
                .groupBy { reaction_claim_key(it.thread_token, it.id) }

        fun reaction_notification_id(item_id: String): Int =
            message_notification_id((REACTION_CLAIM_PREFIX + item_id).hashCode())

        fun show_reaction(context: Context, target_item_id: String, opens_target: Boolean): Boolean {
            if (!can_post(context)) return false
            create_channel(context)
            val message_id = reaction_notification_id(target_item_id)
            val builder = base_builder(context)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setContentTitle(localized(context).getString(R.string.app_name))
                .setContentText(localized(context).getString(R.string.notification_new_reaction))
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setGroup(GROUP_KEY_NEW_MAIL)
                .setDeleteIntent(dismiss_intent(context, message_id))
            if (opens_target && target_item_id.isNotBlank()) {
                val open_intent = mail_open_intent(context, target_item_id)
                builder.setContentIntent(
                    PendingIntent.getActivity(
                        context, message_id, open_intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
            val manager = NotificationManagerCompat.from(context)
            return runCatching {
                manager.cancel(message_id)
                manager.notify(message_id, builder.build())
                post_group_summary(context, manager, message_id)
            }.isSuccess
        }

        fun clear_reaction_notifications(
            context: Context,
            thread_token: String?,
            item_ids: Collection<String>,
        ) {
            val ids = item_ids.filter { it.isNotBlank() }.distinct()
            val keys = (
                ids.map { reaction_claim_key(null, it) } +
                    listOfNotNull(thread_token?.takeIf { it.isNotBlank() }?.let { reaction_claim_key(it, "") })
                ).distinct()
            keys.forEach { key ->
                if (was_item_notified(context, key)) release_item_notification(context, key)
            }
            if (ids.isEmpty()) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val cancelled = ids.map { reaction_notification_id(it) }.toSet()
            cancelled.forEach { manager.cancel(it) }
            clear_summary_if_empty(manager, cancelled)
        }

        @Synchronized
        fun mark_item_notified(context: Context, item_id: String) {
            if (item_id.isBlank()) return
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val stored = prefs.getString(KEY_NOTIFIED_ITEM_IDS, "") ?: ""
            val ids = stored.split('\n')
                .filter { it.isNotBlank() && it != item_id }
                .toMutableList()
            ids.add(item_id)
            while (ids.size > NOTIFIED_ITEM_IDS_MAX) ids.removeAt(0)
            prefs.edit().putString(KEY_NOTIFIED_ITEM_IDS, ids.joinToString("\n")).apply()
        }

        fun cancel_message_notification(context: Context, item_id: String) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val cancelled = message_notification_id(item_id.hashCode())
            manager.cancel(cancelled)
            clear_summary_if_empty(manager, setOf(cancelled))
        }

        fun cancel_notification_id(context: Context, notification_id: Int) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            manager.cancel(notification_id)
            clear_summary_if_empty(manager, setOf(notification_id))
        }

        fun cancel_message_notifications(context: Context, item_ids: List<String>) {
            if (item_ids.isEmpty()) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val cancelled = item_ids.map { message_notification_id(it.hashCode()) }.toSet()
            cancelled.forEach { manager.cancel(it) }
            clear_summary_if_empty(manager, cancelled)
        }

        fun cancel_notification_ids(context: Context, notification_ids: Set<Int>) {
            if (notification_ids.isEmpty()) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            notification_ids.forEach { manager.cancel(it) }
            clear_summary_if_empty(manager, notification_ids)
        }

        const val GROUP_SUMMARY_VISIBILITY = NotificationCompat.VISIBILITY_PRIVATE

        private val NOTIFIED_ITEM_ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,128}$")

        fun is_valid_notified_item_id(item_id: String): Boolean =
            NOTIFIED_ITEM_ID_PATTERN.matches(item_id)

        fun is_notification_handled_elsewhere(
            is_read: Boolean?,
            is_trashed: Boolean?,
            is_spam: Boolean?,
            is_archived: Boolean?,
        ): Boolean = is_read == true || is_trashed == true || is_spam == true || is_archived == true

        fun should_reconcile_for_mutation(
            action: String,
            item_ids: Collection<String>,
            shown_item_ids: Set<String>,
        ): Boolean {
            if (shown_item_ids.isEmpty()) return false
            if (action !in RECONCILE_ACTIONS) return false
            if (action == "bulk" || item_ids.isEmpty()) return true
            return item_ids.any { it in shown_item_ids }
        }

        fun account_tag(account_id: String?): String {
            if (account_id.isNullOrBlank()) return ""
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(account_id.toByteArray(Charsets.UTF_8))
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }

        internal fun current_account_tag(context: Context): String = runCatching {
            account_tag(
                EntryPointAccessors.fromApplication(
                    context.applicationContext,
                    MailRepositoryEntryPoint::class.java,
                ).account_store().get_current_id(),
            )
        }.getOrDefault("")

        fun active_message_item_ids(context: Context): Map<String, Int> {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return emptyMap()
            val account = current_account_tag(context)
            return runCatching {
                manager.activeNotifications
                    .asSequence()
                    .filter { it.id >= MESSAGE_ID_BASE && it.packageName == context.packageName }
                    .mapNotNull { active ->
                        val extras = active.notification.extras
                        val item_id = extras?.getString(EXTRA_NOTIFIED_ITEM_ID)
                        if (item_id != null && is_valid_notified_item_id(item_id) &&
                            extras.getString(EXTRA_NOTIFIED_ACCOUNT) == account &&
                            active.id == message_notification_id(item_id.hashCode())
                        ) {
                            item_id to active.id
                        } else {
                            null
                        }
                    }
                    .toMap()
            }.getOrDefault(emptyMap())
        }

        fun enqueue_reconcile(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_PUSH_ENABLED, true)) return
            if (active_message_item_ids(context).isEmpty()) return
            val request = OneTimeWorkRequestBuilder<MailPollingWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
                )
                .setInitialDelay(RECONCILE_DEBOUNCE_MS, TimeUnit.MILLISECONDS)
                .setInputData(Data.Builder().putBoolean(KEY_RECONCILE_ONLY, true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_RECONCILE,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }

        fun clear_all_mail_notifications(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            manager.activeNotifications.forEach { active ->
                if (active.id >= MESSAGE_ID_BASE || active.id == SUMMARY_NOTIFICATION_ID || active.id == NOTIFICATION_ID) {
                    manager.cancel(active.id)
                }
            }
        }

        private fun clear_summary_if_empty(manager: NotificationManager, just_cancelled: Set<Int>) {
            val has_remaining_message = manager.activeNotifications.any {
                it.id >= MESSAGE_ID_BASE && it.id !in just_cancelled
            }
            if (!has_remaining_message) {
                manager.cancel(SUMMARY_NOTIFICATION_ID)
                manager.cancel(NOTIFICATION_ID)
                return
            }
            refresh_action_auth(manager, excluded = just_cancelled)
        }

        private fun can_post(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
            }
            return true
        }

        private fun base_builder(context: Context, silent: Boolean = false): NotificationCompat.Builder {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val sound = is_sound_enabled(context)
            val vibrate = is_vibrate_enabled(context)
            return NotificationCompat.Builder(context, active_channel_id(context))
                .setSilent(silent || (!sound && !vibrate))
                .setOnlyAlertOnce(true)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFF3B82F6.toInt())
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_EMAIL)
                .setContentIntent(pending)
                .setAutoCancel(true)
        }
    }
}

enum class FallbackAlert { None, Audible, Silent }

enum class GenericPost { Skip, Quiet, Audible }
