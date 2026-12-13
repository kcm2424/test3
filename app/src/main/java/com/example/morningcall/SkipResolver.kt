package com.example.morningcall

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 기기에 동기화된 구글 캘린더(CalendarContract)를 읽어 "알람을 울리지 않을 날짜"를 계산한다.
 * - OAuth/네트워크 불필요, 오프라인에서도 동작.
 * - 공휴일: 구글 '대한민국의 휴일' 같은 휴일 캘린더의 종일 일정
 * - 휴가: 제목에 키워드(휴가·연차·부재 등)가 있는 종일 일정 또는 4시간 이상 일정(구글 '부재중')
 * - 출근 예외: 공휴일이라도 '출근' 키워드 일정이 있거나 앱에서 직접 지정한 날은 울림
 */
object SkipResolver {

    fun hasPermission(c: Context) =
        c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private data class Entry(val reason: String, val holiday: Boolean)

    data class Row(val date: LocalDate, val reason: String, val rings: Boolean, val why: String)

    /** from..to(포함) 범위에서 건너뛸 날짜 → 사유 (울림 강제 처리 반영됨) */
    fun load(c: Context, from: LocalDate, to: LocalDate): Map<LocalDate, String> =
        preview(c, from, to).filter { !it.rings }.associate { it.date to it.reason }

    /** 건너뛸 후보 날짜 전체. rings=true면 공휴일이지만 출근일이라 울림 */
    fun preview(c: Context, from: LocalDate, to: LocalDate): List<Row> {
        val (skips, workDays) = scan(c, from, to)
        val manual = Store.forceDates(c)
        return skips.toSortedMap().map { (d, e) ->
            when {
                d in manual -> Row(d, e.reason, true, "직접 지정")
                e.holiday && d in workDays -> Row(d, e.reason, true, "출근 일정")
                else -> Row(d, e.reason, false, "")
            }
        }
    }

    private fun scan(c: Context, from: LocalDate, to: LocalDate): Pair<Map<LocalDate, Entry>, Set<LocalDate>> {
        val s = Store.settings(c)
        if (!hasPermission(c) || !(s.holidays || s.vacation)) return emptyMap<LocalDate, Entry>() to emptySet()

        val zone = ZoneId.systemDefault()
        val holidayCals = holidayCalendarIds(c)
        val skips = linkedMapOf<LocalDate, Entry>()
        val workDays = mutableSetOf<LocalDate>()

        val qBegin = from.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val qEnd = to.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, qBegin)
            ContentUris.appendId(it, qEnd)
        }.build()

        val projection = arrayOf(
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
        )
        val cursor = try {
            c.contentResolver.query(
                uri, projection, "${CalendarContract.Instances.VISIBLE}=1", null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )
        } catch (e: Exception) { null } ?: return emptyMap<LocalDate, Entry>() to emptySet()

        cursor.use {
            while (it.moveToNext()) {
                val calId = it.getLong(0)
                val title = it.getString(1) ?: ""
                val desc = it.getString(2) ?: ""
                val begin = it.getLong(3)
                val end = it.getLong(4)
                val allDay = it.getInt(5) == 1
                val t = title.lowercase()
                val label = title.ifBlank { "(제목 없음)" }

                if (calId in holidayCals) {
                    if (s.holidays && allDay && !isObservanceOnly(desc)) {
                        for (d in touchedDates(begin, end, true, zone)) {
                            if (d in from..to) skips.putIfAbsent(d, Entry("공휴일: $label", true))
                        }
                    }
                    continue
                }

                // 공휴일이어도 출근하는 날 표시 (내 캘린더의 '출근' 등 일정)
                if (s.workKeywords.any { k -> t.contains(k) }) {
                    touchedDates(begin, end, allDay, zone).filterTo(workDays) { d -> d in from..to }
                }

                // 휴가/부재: 종일 일정, 또는 4시간 이상 시간 지정 일정(구글 '부재중' 포함)
                if (s.vacation && s.keywords.any { k -> t.contains(k) }) {
                    val longEnough = allDay || (end - begin) >= 4 * 3_600_000L
                    if (longEnough) {
                        for (d in touchedDates(begin, end, allDay, zone)) {
                            if (d in from..to) skips[d] = Entry("휴가: $label", false) // 휴가가 공휴일 표기보다 우선
                        }
                    }
                }
            }
        }
        return skips to workDays
    }

    /** 구글 휴일 캘린더의 '기념일(observance)'은 쉬는 날이 아니므로 제외 */
    private fun isObservanceOnly(desc: String): Boolean {
        val d = desc.lowercase()
        val observance = d.contains("기념일") || d.contains("observance")
        val publicHoliday = d.contains("공휴일") || d.contains("public holiday")
        return observance && !publicHoliday
    }

    /** 일정이 걸쳐 있는 로컬 날짜들. 종일 일정은 UTC 자정 기준으로 저장됨 */
    private fun touchedDates(begin: Long, end: Long, allDay: Boolean, zone: ZoneId): List<LocalDate> {
        val out = mutableListOf<LocalDate>()
        if (allDay) {
            var d = java.time.Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
            val last = java.time.Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate() // exclusive
            while (d < last) { out.add(d); d = d.plusDays(1) }
            if (out.isEmpty()) out.add(d)
        } else {
            var d = java.time.Instant.ofEpochMilli(begin).atZone(zone).toLocalDate()
            val lastDay = java.time.Instant.ofEpochMilli(maxOf(begin, end - 1)).atZone(zone).toLocalDate()
            while (d <= lastDay) { out.add(d); d = d.plusDays(1) }
        }
        return out
    }

    private fun holidayCalendarIds(c: Context): Set<Long> {
        val ids = mutableSetOf<Long>()
        val proj = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.OWNER_ACCOUNT,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        )
        val cur = try {
            c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, null, null, null)
        } catch (e: Exception) { null } ?: return ids
        cur.use {
            while (it.moveToNext()) {
                val name = (it.getString(1) ?: "").lowercase()
                val owner = (it.getString(2) ?: "").lowercase()
                val access = it.getInt(3)
                val byId = owner.contains("#holiday@group.v.calendar.google.com")
                // 이름 매칭은 읽기 전용(구독) 캘린더에만 적용해 내 캘린더 오탐 방지
                val byName = access <= CalendarContract.Calendars.CAL_ACCESS_READ &&
                    (name.contains("휴일") || name.contains("holiday"))
                if (byId || byName) ids.add(it.getLong(0))
            }
        }
        return ids
    }
}
