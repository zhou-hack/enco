package xyz.her3.enco.campus

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusReminder
import xyz.her3.enco.core.campus.upcomingCampusReminders
import xyz.her3.enco.ui.MainActivity
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal object CampusReminders {
    const val ACTION_ALARM = "xyz.her3.enco.action.CAMPUS_REMINDERS"
    const val ACTION_OPEN_EVENT = "xyz.her3.enco.action.OPEN_EVENT_REMINDER"
    const val ACTION_OPEN_COURSE = "xyz.her3.enco.action.OPEN_COURSE_REMINDER"

    private const val EVENTS = "campus_event_reminders"
    private const val COURSES = "campus_course_reminders"
    private const val TAG = "enco.campus.reminders"
    private val gate = Mutex()

    fun canScheduleExactly(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    suspend fun refresh(
        context: Context,
        fire: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        gate.withLock {
            try {
                reconcile(context.applicationContext, fire)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "更新校园提醒失败：${error.javaClass.simpleName}")
            }
        }
    }

    private suspend fun reconcile(
        app: Context,
        fire: Boolean,
    ) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        val manager = app.getSystemService(NotificationManager::class.java)
        val operation =
            PendingIntent.getBroadcast(
                app,
                0,
                Intent(app, CampusReminderReceiver::class.java).setAction(ACTION_ALARM),
                PendingIntent.FLAG_IMMUTABLE,
            )
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(EVENTS, app.getString(R.string.campus_reminder_events), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(COURSES, app.getString(R.string.campus_reminder_courses), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
        if (!manager.areNotificationsEnabled()) {
            alarms.cancel(operation)
            return
        }
        val enabledChannels =
            listOf(EVENTS, COURSES)
                .filter { manager.getNotificationChannel(it)?.importance != NotificationManager.IMPORTANCE_NONE }
                .toSet()
        val store = CampusCardStore(app)
        val now = ZonedDateTime.now()
        val cards = store.cards.first()
        val delivered = store.deliveredReminders().filterValues { it >= now.minusDays(2).toInstant().toEpochMilli() }
        val shown = mutableMapOf<String, Long>()
        if (fire) {
            upcomingCampusReminders(cards, now, delivered.keys)
                .filter { channel(it) in enabledChannels && !it.alertAt.isAfter(now) }
                .forEach {
                    if (post(app, manager, it)) shown[it.key] = now.toInstant().toEpochMilli()
                }
            if (shown.isNotEmpty()) store.recordDeliveredReminders(delivered + shown)
        }
        val next =
            upcomingCampusReminders(cards, now, delivered.keys + shown.keys)
                .filter { channel(it) in enabledChannels }
                .minOfOrNull { it.alertAt.toInstant().toEpochMilli() }
        if (next == null) {
            alarms.cancel(operation)
            return
        }
        val trigger = maxOf(next, System.currentTimeMillis() + 1_000)
        if (canScheduleExactly(app)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, operation)
                return
            } catch (error: SecurityException) {
                Log.w(TAG, "准时提醒权限已变更，改用普通提醒", error)
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, operation)
    }

    private fun post(
        app: Context,
        manager: NotificationManager,
        reminder: CampusReminder,
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val time =
            if (reminder.allDay) {
                app.getString(R.string.campus_reminder_all_day)
            } else {
                val format = DateTimeFormatter.ofPattern(app.getString(R.string.campus_reminder_time_format))
                app.getString(R.string.campus_reminder_starts, reminder.start.format(format))
            }
        val text =
            if (reminder.location.isBlank()) time else app.getString(R.string.campus_reminder_with_place, time, reminder.location)
        val target = if (reminder.isCourse) ACTION_OPEN_COURSE else ACTION_OPEN_EVENT
        val intent =
            Intent(app, MainActivity::class.java)
                .setAction(target)
                .setData(
                    Uri
                        .Builder()
                        .scheme("enco")
                        .authority("reminder")
                        .appendPath(reminder.key)
                        .build(),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(app, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val notification =
            Notification
                .Builder(app, channel(reminder))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(reminder.card.title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
        return try {
            manager.notify(reminder.key, 0, notification)
            true
        } catch (error: SecurityException) {
            Log.w(TAG, "通知权限已变更", error)
            false
        }
    }

    private fun channel(reminder: CampusReminder): String = if (reminder.isCourse) COURSES else EVENTS
}
