package com.example.morningcall

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek

/** daysMask: bit0=월 … bit6=일 (DayOfWeek.value - 1) */
data class Alarm(
    val id: Int,
    var hour: Int,
    var minute: Int,
    var daysMask: Int = WEEKDAYS,
    var enabled: Boolean = true,
) {
    fun runsOn(d: DayOfWeek): Boolean = (daysMask and (1 shl (d.value - 1))) != 0

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("hour", hour).put("minute", minute)
        .put("days", daysMask).put("enabled", enabled)

    companion object {
        const val WEEKDAYS = 0b0011111
        fun fromJson(o: JSONObject) = Alarm(
            o.getInt("id"), o.getInt("hour"), o.getInt("minute"),
            o.optInt("days", WEEKDAYS), o.optBoolean("enabled", true),
        )
    }
}

data class SkipSettings(
    val holidays: Boolean,
    val vacation: Boolean,
    val keywords: List<String>,
)

object Store {
    const val DEFAULT_KEYWORDS =
        "휴가,연차,휴무,쉬는 날,대체휴일,vacation,day off,pto,ooo,out of office"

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
        )
    }

    fun keywordsRaw(c: Context): String = p(c).getString("keywords", DEFAULT_KEYWORDS)!!

    fun setHolidays(c: Context, v: Boolean) = p(c).edit().putBoolean("skip_holidays", v).apply()
    fun setVacation(c: Context, v: Boolean) = p(c).edit().putBoolean("skip_vacation", v).apply()
    fun setKeywords(c: Context, raw: String) = p(c).edit().putString("keywords", raw).apply()

    private fun parseKeywords(raw: String) =
        raw.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
}
