package com.example.morningcall

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 기기에 동기화된 구글 캘린더(CalendarContract)를 읽어 "알람을 울리지 않을 날짜"를 계산한다.
 * - 휴일 캘린더는 나라별로 구분(🇰🇷/🇯🇵…)하고, 켜 둔 캘린더(기본: 한국만)의 공휴일만 건너뜀.
 * - 휴가: 제목에 키워드(휴가·연차·부재 등)가 있는 종일 일정 또는 4시간 이상 일정(구글 '부재중').
 * - 출근 예외: 공휴일이라도 '출근' 키워드 일정이 있거나 앱에서 직접 지정한 날은 울림.
 */
object SkipResolver {

    enum class Kind { HOLIDAY, VACATION, OTHER }

    data class Row(
        val date: LocalDate,
        val reason: String,
        val rings: Boolean,
        val why: String,
        val kind: Kind,
        val flag: String,
    )

    /** group: 같은 나라 캘린더는 하나로 묶음(KR/JP). 구글·삼성 등 출처가 달라도 중복 없이 한 스위치 */
    data class HolCal(val id: Long, val group: String, val name: String, val flag: String, val enabled: Boolean)

    private data class Entry(val reason: String, val kind: Kind, val flag: String)
    private data class Scan(
        val skips: Map<LocalDate, Entry>,
        val workDays: Set<LocalDate>,
        val others: List<Pair<LocalDate, Entry>>,
    )

    fun hasPermission(c: Context) =
        c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** from..to(포함) 범위에서 건너뛸 날짜 → 사유 (울림 강제 처리 반영) */
    fun load(c: Context, from: LocalDate, to: LocalDate): Map<LocalDate, String> =
        preview(c, from, to).filter { !it.rings }.associate { it.date to it.reason }

    /** 건너뛸 후보 + 참고용(꺼 둔 나라의 휴일) 전체 */
    fun preview(c: Context, from: LocalDate, to: LocalDate): List<Row> {
        val sc = scan(c, from, to)
        val manual = Store.forceDates(c)
        val rows = sc.skips.map { (d, e) ->
            when {
                d in manual -> Row(d, e.reason, true, "직접 지정", e.kind, e.flag)
                e.kind == Kind.HOLIDAY && d in sc.workDays -> Row(d, e.reason, true, "출근 일정", e.kind, e.flag)
                else -> Row(d, e.reason, false, "", e.kind, e.flag)
            }
        }.toMutableList()
        sc.others.distinctBy { (d, e) -> d to e.flag }
            .forEach { (d, e) -> rows.add(Row(d, e.reason, true, "", Kind.OTHER, e.flag)) }
        return rows.sortedBy { it.date }
    }

    /** 기기에 있는 휴일 캘린더 목록(나라 구분 포함) */
    fun holidayCalendars(c: Context): List<HolCal> {
        if (!hasPermission(c)) return emptyList()
        val out = mutableListOf<HolCal>()
        val proj = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.OWNER_ACCOUNT,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        )
        val cur = try {
            c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, null, null, null)
        } catch (e: Exception) { null } ?: return out
        cur.use {
            while (it.moveToNext()) {
                val rawName = it.getString(1) ?: ""
                val name = rawName.lowercase()
                val owner = (it.getString(2) ?: "").lowercase()
                val access = it.getInt(3)
                val byId = owner.contains("#holiday@group.v.calendar.google.com")
                // 이름 매칭은 읽기 전용(구독) 캘린더에만 적용해 내 캘린더 오탐 방지
                val byName = access <= CalendarContract.Calendars.CAL_ACCESS_READ &&
                    (name.contains("휴일") || name.contains("holiday"))
                if (!(byId || byName)) continue

                val jp = owner.startsWith("ja.japanese") || name.contains("일본") || name.contains("japan")
                // 삼성 캘린더의 '공휴일'처럼 나라 이름 없는 한국어 휴일 캘린더도 한국으로 봄
                val kr = !jp && (owner.startsWith("ko.south_korea") || name.contains("대한민국") ||
                    name.contains("south korea") || name.contains("한국") || name.trim() == "공휴일")
                if (!kr && !jp) continue   // 한국·일본 외 나라는 사용하지 않음
                val (group, flag, display) = when {
                    kr -> Triple("KR", "🇰🇷", "대한민국 공휴일")
                    else -> Triple("JP", "🇯🇵", "일본 공휴일")
                }
                out.add(HolCal(it.getLong(0), group, display, flag, Store.holidayOn(c, group, kr)))
            }
        }
        return out
    }

    private fun scan(c: Context, from: LocalDate, to: LocalDate): Scan {
        val empty = Scan(emptyMap(), emptySet(), emptyList())
        val s = Store.settings(c)
        if (!hasPermission(c)) return empty

        val zone = ZoneId.systemDefault()
        val cals = holidayCalendars(c).associateBy { it.id }
        val skips = linkedMapOf<LocalDate, Entry>()
        val others = mutableListOf<Pair<LocalDate, Entry>>()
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
        } catch (e: Exception) { null } ?: return empty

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

                val hc = cals[calId]
                if (hc != null) {
                    if (allDay && !isObservanceOnly(desc)) {
                        for (d in touchedDates(begin, end, true, zone)) {
                            if (d !in from..to) continue
                            val e = Entry("${hc.name}: $label", Kind.HOLIDAY, hc.flag)
                            if (hc.enabled && s.holidays) skips.putIfAbsent(d, e)
                            else if (!hc.enabled) others.add(d to e)
                        }
                    }
                    continue
                }

                // 공휴일이어도 출근하는 날 표시
                if (s.workKeywords.any { k -> t.contains(k) }) {
                    touchedDates(begin, end, allDay, zone).filterTo(workDays) { d -> d in from..to }
                }

                // 휴가/부재: 종일 일정, 또는 4시간 이상 시간 지정 일정(구글 '부재중' 포함)
                if (s.vacation && s.keywords.any { k -> t.contains(k) }) {
                    if (allDay || (end - begin) >= 4 * 3_600_000L) {
                        for (d in touchedDates(begin, end, allDay, zone)) {
                            if (d in from..to) skips[d] = Entry("휴가: $label", Kind.VACATION, "🌴")
                        }
                    }
                }
            }
        }
        return Scan(skips, workDays, others)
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
            var d = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
            val last = Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate() // exclusive
            while (d < last) { out.add(d); d = d.plusDays(1) }
            if (out.isEmpty()) out.add(d)
        } else {
            var d = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate()
            val lastDay = Instant.ofEpochMilli(maxOf(begin, end - 1)).atZone(zone).toLocalDate()
            while (d <= lastDay) { out.add(d); d = d.plusDays(1) }
        }
        return out
    }
}
