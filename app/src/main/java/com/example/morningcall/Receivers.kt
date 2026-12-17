package com.example.morningcall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDate

object Notifs {
    const val CH_RING = "ring"
    const val CH_INFO = "info"

    fun ensureChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RING, "알람", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_INFO, "건너뜀 안내", NotificationManager.IMPORTANCE_LOW),
        )
    }

    fun skipped(c: Context, reason: String) {
        ensureChannels(c)
        val n = Notification.Builder(c, CH_INFO)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("오늘 모닝콜 건너뜀")
            .setContentText(reason)
            .setAutoCancel(true)
            .build()
        c.getSystemService(NotificationManager::class.java).notify(7001, n)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra(AlarmScheduler.EXTRA_ID, -1)
        val snooze = i.getBooleanExtra(AlarmScheduler.EXTRA_SNOOZE, false)
        val alarm = Store.alarms(c).firstOrNull { it.id == id }
        if (alarm == null || !alarm.enabled) return

        if (!snooze && !alarm.alwaysRing && !alarm.pinned(LocalDate.now())) {
            // 예약 이후 캘린더가 바뀌었을 수 있으므로 울리기 직전에 다시 확인
            val today = LocalDate.now()
            val reason = SkipResolver.load(c, today, today)[today]
            if (reason != null) {
                Notifs.skipped(c, reason)
                AlarmScheduler.rescheduleAll(c)
                return
            }
        }
        c.startForegroundService(
            Intent(c, AlarmService::class.java)
                .putExtra(AlarmScheduler.EXTRA_ID, id),
        )
        if (!snooze) AlarmScheduler.rescheduleAll(c)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        AlarmScheduler.rescheduleAll(c)
    }
}
