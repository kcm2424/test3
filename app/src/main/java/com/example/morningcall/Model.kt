package com.example.morningcall

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate

/** daysMask: bit0=월 … bit6=일 (DayOfWeek.value - 1) */
data class Alarm(
    val id: Int,
    var hour: Int,
    var minute: Int,
    var daysMask: Int = WEEKDAYS,
    var enabled: Boolean = true,
    /** 특정일 지정: 이 날짜엔 요일·공휴일·휴가와 상관없이 반드시 울림 */
    val dates: MutableSet<LocalDate> = sortedSetOf(),
    /** 매주 반복이지만 이 날만 끈 날짜 */
    val excluded: MutableSet<LocalDate> = sortedSetOf(),
    /** 🌙 쉬는 날(공휴일·휴가)에도 울림 */
    var alwaysRing: Boolean = false,
) {
    fun runsOn(d: DayOfWeek): Boolean = (daysMask and (1 shl (d.value - 1))) != 0
    fun pinned(d: LocalDate): Boolean = d in dates
    /** 매주 반복으로 이 날 울릴 차례인지 (휴일 판단 전) */
    fun weeklyOn(d: LocalDate): Boolean = runsOn(d.dayOfWeek) && d !in excluded

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("hour", hour).put("minute", minute)
        .put("days", daysMask).put("enabled", enabled)
        .put("dates", JSONArray().also { arr -> dates.forEach { arr.put(it.toString()) } })
        .put("always", alwaysRing)
        .put("excluded", JSONArray().also { arr -> excluded.forEach { arr.put(it.toString()) } })

    companion object {
        const val WEEKDAYS = 0b0011111
        fun fromJson(o: JSONObject) = Alarm(
            o.getInt("id"), o.getInt("hour"), o.getInt("minute"),
            o.optInt("days", WEEKDAYS), o.optBoolean("enabled", true),
            o.optJSONArray("dates")?.let { arr ->
                (0 until arr.length()).map { LocalDate.parse(arr.getString(it)) }
                    .filter { !it.isBefore(LocalDate.now()) }   // 지난 날짜는 자동 정리
                    .toSortedSet()
            } ?: sortedSetOf(),
            parseDates(o.optJSONArray("excluded")),
            // 저녁(18시 이후) 알람은 기본으로 쉬는 날에도 울림
            o.optBoolean("always", o.getInt("hour") >= 18),
        )

        private fun parseDates(arr: JSONArray?) = arr?.let {
            (0 until it.length()).map { i -> LocalDate.parse(it.getString(i)) }
                .filter { d -> !d.isBefore(LocalDate.now()) }.toSortedSet()
        } ?: sortedSetOf()
    }
}

data class SkipSettings(
    val holidays: Boolean,
    val vacation: Boolean,
    val keywords: List<String>,
    val workKeywords: List<String>,
)

object Store {
    const val DEFAULT_KEYWORDS =
        "휴가,연차,휴무,쉬는 날,대체휴일,부재,vacation,day off,pto,ooo,out of office"
    /** 공휴일이어도 이 단어가 제목에 있는 일정이 그날 있으면 알람을 울린다 */
    const val DEFAULT_WORK_KEYWORDS = "출근,특근,정상근무,workday"

    private fun p(c: Context) = c.getSharedPreferences("morningcall", Context.MODE_PRIVATE)

    fun alarms(c: Context): List<Alarm> {
        val arr = JSONArray(p(c).getString("alarms", "[]"))
        return (0 until arr.length()).map { Alarm.fromJson(arr.getJSONObject(it)) }
    }

    fun saveAlarms(c: Context, list: List<Alarm>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        p(c).edit().putString("alarms", arr.toString()).apply()
    }

    fun nextId(c: Context): Int = (alarms(c).maxOfOrNull { it.id } ?: 0) + 1

    fun settings(c: Context): SkipSettings {
        val sp = p(c)
        return SkipSettings(
            sp.getBoolean("skip_holidays", true),
            sp.getBoolean("skip_vacation", true),
            parseKeywords(sp.getString("keywords", DEFAULT_KEYWORDS)!!),
            parseKeywords(sp.getString("work_keywords", DEFAULT_WORK_KEYWORDS)!!),
        )
    }

    fun keywordsRaw(c: Context): String = p(c).getString("keywords", DEFAULT_KEYWORDS)!!

    fun workKeywordsRaw(c: Context): String = p(c).getString("work_keywords", DEFAULT_WORK_KEYWORDS)!!
    fun setWorkKeywords(c: Context, raw: String) = p(c).edit().putString("work_keywords", raw).apply()

    /** 수동으로 "이 날은 꼭 울림"으로 지정한 날짜 */
    fun forceDates(c: Context): Set<java.time.LocalDate> =
        (p(c).getStringSet("force_dates", emptySet()) ?: emptySet()).map { java.time.LocalDate.parse(it) }.toSet()

    fun toggleForce(c: Context, d: java.time.LocalDate) {
        val cur = (p(c).getStringSet("force_dates", emptySet()) ?: emptySet()).toMutableSet()
        if (!cur.add(d.toString())) cur.remove(d.toString())
        p(c).edit().putStringSet("force_dates", cur).apply()
    }

    /** 휴일 캘린더별 사용 여부. 지정한 적 없으면 기본값(한국만 켬) */
    fun holidayOn(c: Context, key: String, default: Boolean): Boolean {
        val sp = p(c)
        return when {
            key in (sp.getStringSet("hol_on", emptySet()) ?: emptySet()) -> true
            key in (sp.getStringSet("hol_off", emptySet()) ?: emptySet()) -> false
            else -> default
        }
    }

    fun setHolidayOn(c: Context, key: String, on: Boolean) {
        val sp = p(c)
        val onSet = (sp.getStringSet("hol_on", emptySet()) ?: emptySet()).toMutableSet()
        val offSet = (sp.getStringSet("hol_off", emptySet()) ?: emptySet()).toMutableSet()
        onSet.remove(key); offSet.remove(key)
        (if (on) onSet else offSet).add(key)
        sp.edit().putStringSet("hol_on", onSet).putStringSet("hol_off", offSet).apply()
    }

    /** 알람 소리: 빈 값이면 내장 '잔잔한 차임' */
    fun soundUri(c: Context): String = p(c).getString("sound_uri", "")!!
    fun setSoundUri(c: Context, v: String) = p(c).edit().putString("sound_uri", v).apply()
    /** 처음엔 작게 시작해 1분에 걸쳐 커지기 */
    fun fadeIn(c: Context): Boolean = p(c).getBoolean("fade_in", true)
    fun setFadeIn(c: Context, v: Boolean) = p(c).edit().putBoolean("fade_in", v).apply()

    fun builtInSound(c: Context): android.net.Uri =
        android.net.Uri.parse("android.resource://${c.packageName}/${R.raw.gentle_chime}")

    fun resolvedSound(c: Context): android.net.Uri =
        soundUri(c).takeIf { it.isNotEmpty() }?.let { android.net.Uri.parse(it) } ?: builtInSound(c)

    fun setHolidays(c: Context, v: Boolean) = p(c).edit().putBoolean("skip_holidays", v).apply()
    fun setVacation(c: Context, v: Boolean) = p(c).edit().putBoolean("skip_vacation", v).apply()
    fun setKeywords(c: Context, raw: String) = p(c).edit().putString("keywords", raw).apply()

    private fun parseKeywords(raw: String) =
        raw.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
}
