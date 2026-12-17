package com.example.morningcall

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.time.ZonedDateTime

object AlarmScheduler {
    const val EXTRA_ID = "alarm_id"
    const val EXTRA_SNOOZE = "snooze"
    private const val SNOOZE_CODE = 900_000

    /** 앞으로 60일 내에서 요일 조건을 만족하고 건너뛰는 날이 아닌 가장 빠른 시각 */
    fun nextTrigger(c: Context, a: Alarm, now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime? {
        val zone = now.zone
        val today = now.toLocalDate()
        val skips = SkipResolver.load(c, today, today.plusDays(400))
        for (i in 0..400L) {
            val d = today.plusDays(i)
            val pinned = a.pinned(d)
            if (!pinned && !a.weeklyOn(d)) continue
            val t = d.atTime(a.hour, a.minute).atZone(zone)
            if (!t.isAfter(now)) continue
            if (!pinned && !a.alwaysRing && skips.containsKey(d)) continue
            return t
        }
        return null
    }

    fun rescheduleAll(c: Context) {
        Store.alarms(c).forEach { a ->
            cancel(c, a.id)
            if (a.enabled) nextTrigger(c, a)?.let { setAt(c, a.id, it.toInstant().toEpochMilli(), false) }
        }
    }

    fun cancel(c: Context, id: Int) {
        alarmManager(c).cancel(pending(c, id, id, false))
    }

    fun snooze(c: Context, id: Int, minutes: Int = 5) {
        setAt(c, id, System.currentTimeMillis() + minutes * 60_000L, true)
    }

    private fun setAt(c: Context, id: Int, millis: Long, snooze: Boolean) {
        val show = PendingIntent.getActivity(
            c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val code = if (snooze) SNOOZE_CODE + id else id
        try {
            alarmManager(c).setAlarmClock(
                AlarmManager.AlarmClockInfo(millis, show), pending(c, code, id, snooze),
            )
        } catch (e: SecurityException) {
            // Android 12~12L: 정확한 알람 권한 미허용. MainActivity가 설정 화면으로 안내함
        }
    }

    private fun pending(c: Context, code: Int, id: Int, snooze: Boolean): PendingIntent {
        val i = Intent(c, AlarmReceiver::class.java)
            .putExtra(EXTRA_ID, id).putExtra(EXTRA_SNOOZE, snooze)
        return PendingIntent.getBroadcast(
            c, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun alarmManager(c: Context) = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
}
