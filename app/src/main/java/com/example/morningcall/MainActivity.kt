package com.example.morningcall

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private var advancedOpen = false
    private val dayLabels = listOf("월", "화", "수", "목", "금", "토", "일")
    private val dateFmt = DateTimeFormatter.ofPattern("M/d(E)", Locale.KOREAN)

    private companion object {
        val BG = Color.parseColor("#F3F4F6")
        val INK = Color.parseColor("#111827")
        val MUTED = Color.parseColor("#6B7280")
        val BLUE = Color.parseColor("#2563EB")
        val C_RING = Color.parseColor("#DCFCE7")
        val C_WORK = Color.parseColor("#86EFAC")
        val C_HOLI = Color.parseColor("#FECACA")
        val C_VAC = Color.parseColor("#FDE68A")
        val C_OFF = Color.parseColor("#E5E7EB")
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(18), dp(14), dp(40))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(root) })
        requestNeededPermissions()
    }

    override fun onResume() {
        super.onResume()
        AlarmScheduler.rescheduleAll(this)
        render()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        AlarmScheduler.rescheduleAll(this)
        render()
    }

    private fun requestNeededPermissions() {
        val need = mutableListOf<String>()
        if (!SkipResolver.hasPermission(this)) need.add(Manifest.permission.READ_CALENDAR)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)

        if (Build.VERSION.SDK_INT in 31..32) {
            val am = getSystemService(AlarmManager::class.java)
            if (!am.canScheduleExactAlarms()) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")),
                )
            }
        }
    }

    // ───────────────────────── 화면 ─────────────────────────

    private fun render() {
        root.removeAllViews()
        val alarms = Store.alarms(this)

        root.addView(header(alarms))

        if (!SkipResolver.hasPermission(this)) {
            root.addView(card().apply {
                addView(label("🔒 캘린더 권한이 필요해요", 16f, Color.RED, bold = true))
                addView(pill("허용하기", BLUE) {
                    requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1)
                })
            })
        }

        root.addView(calendarCard(alarms))
        alarms.forEach { root.addView(alarmCard(it)) }
        root.addView(pill("＋  ⏰  알람 추가", BLUE) {
            TimePickerDialog(this, { _, h, m ->
                Store.saveAlarms(this, Store.alarms(this) + Alarm(Store.nextId(this), h, m))
                AlarmScheduler.rescheduleAll(this); render()
            }, 7, 0, true).show()
        }.also { (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10) })

        root.addView(settingsCard())
    }

    private fun header(alarms: List<Alarm>): View {
        val next = alarms.filter { it.enabled }
            .mapNotNull { AlarmScheduler.nextTrigger(this, it) }.minOrNull()
        return card(INK).apply {
            gravity = Gravity.CENTER
            addView(label("☀️", 44f))
            if (next != null) {
                addView(label(timeText(next.hour, next.minute), 40f, Color.WHITE, bold = true))
                addView(label(next.format(dateFmt), 16f, Color.parseColor("#9CA3AF")))
            } else {
                addView(label("😴", 32f))
            }
        }
    }

    /** 앞으로 5주 달력: 아이콘만 보고 어느 날 울리는지 확인 */
    private fun calendarCard(alarms: List<Alarm>): View {
        val today = LocalDate.now()
        val start = today.minusDays((today.dayOfWeek.value - 1).toLong())
        val rows = SkipResolver.preview(this, start, start.plusDays(34))
        val active = alarms.filter { it.enabled }

        val card = card()
        val head = LinearLayout(this)
        dayLabels.forEach { head.addView(label(it, 12f, MUTED).apply { gravity = Gravity.CENTER; weighted() }) }
        card.addView(head)

        for (w in 0 until 5) {
            val line = LinearLayout(this)
            for (i in 0 until 7) {
                val d = start.plusDays((w * 7 + i).toLong())
                line.addView(dayCell(d, d == today, d < today, active.any { it.runsOn(d.dayOfWeek) },
                    active.any { it.pinned(d) }, rows.filter { it.date == d }))
            }
            card.addView(line)
        }
        card.addView(label("⏰울림  📌특정일  🇰🇷휴일  🌴휴가  💼출근  💤쉼", 12f, MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0)
        })
        card.addView(label("🇰🇷·🌴·💼 칸을 누르면 울림 ↔ 건너뜀", 11f, MUTED).apply { gravity = Gravity.CENTER })
        return card
    }

    private fun dayCell(
        d: LocalDate, isToday: Boolean, past: Boolean, alarmDay: Boolean, pinned: Boolean,
        rows: List<SkipResolver.Row>,
    ): View {
        val skip = rows.firstOrNull { !it.rings && it.kind == SkipResolver.Kind.VACATION }
            ?: rows.firstOrNull { !it.rings }
        val forced = rows.firstOrNull { it.rings && it.kind != SkipResolver.Kind.OTHER }
        val other = rows.firstOrNull { it.kind == SkipResolver.Kind.OTHER }

        val (icon, bg) = when {
            pinned -> "📌" to C_WORK          // 특정일 지정: 무조건 울림
            skip != null -> skip.flag to (if (skip.kind == SkipResolver.Kind.VACATION) C_VAC else C_HOLI)
            !alarmDay -> (other?.flag ?: "💤") to C_OFF
            forced != null -> "💼" to C_WORK
            other != null -> other.flag to C_RING   // 꺼 둔 나라의 휴일: 참고 표시만, 알람은 울림
            else -> "⏰" to C_RING
        }

        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat(); setColor(bg)
                if (isToday) setStroke(dp(2), BLUE)
            }
            alpha = if (past) 0.35f else 1f
        }
        cell.addView(label("${d.dayOfMonth}", 11f, INK).apply { gravity = Gravity.CENTER })
        cell.addView(label(icon, 20f).apply { gravity = Gravity.CENTER })

        val info = rows.firstOrNull { it.kind != SkipResolver.Kind.OTHER && !it.rings } ?: rows.firstOrNull()
        cell.setOnClickListener {
            if (pinned) {
                Toast.makeText(this, "${d.format(dateFmt)} 📌 특정일 지정 — 울림", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (info == null) return@setOnClickListener
            val changeable = info.kind != SkipResolver.Kind.OTHER
            if (changeable) {
                Store.toggleForce(this, d)
                AlarmScheduler.rescheduleAll(this)
            }
            val state = when {
                info.kind == SkipResolver.Kind.OTHER -> "참고(울림)"
                info.rings -> "→ 건너뜀으로 바꿨어요"   // 방금 누른 결과가 아니라 직전 상태 기준
                else -> "→ 울림으로 바꿨어요"
            }
            Toast.makeText(this, "${d.format(dateFmt)} ${info.reason}\n$state", Toast.LENGTH_SHORT).show()
            if (changeable) render()
        }
        return cell
    }

    private fun alarmCard(a: Alarm): View {
        val card = card()
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(label(timeText(a.hour, a.minute), 34f, if (a.enabled) INK else MUTED, bold = true).apply {
            weighted()
            setOnClickListener {
                TimePickerDialog(this@MainActivity, { _, h, m -> a.hour = h; a.minute = m; save(a) },
                    a.hour, a.minute, true).show()
            }
        })
        top.addView(Switch(this).apply {
            isChecked = a.enabled
            setOnCheckedChangeListener { _, v -> a.enabled = v; save(a) }
        })
        top.addView(label("🗑", 24f).apply {
            setPadding(dp(16), dp(4), dp(4), dp(4))
            setOnClickListener {
                AlarmScheduler.cancel(this@MainActivity, a.id)
                Store.saveAlarms(this@MainActivity, Store.alarms(this@MainActivity).filter { it.id != a.id })
                render()
            }
        })
        card.addView(top)

        val days = LinearLayout(this).apply { setPadding(0, dp(8), 0, 0) }
        dayLabels.forEachIndexed { idx, name ->
            val on = (a.daysMask and (1 shl idx)) != 0
            days.addView(label(name, 14f, if (on) Color.WHITE else MUTED, bold = on).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(if (on) BLUE else C_OFF)
                }
                setOnClickListener {
                    a.daysMask = if (on) a.daysMask and (1 shl idx).inv() else a.daysMask or (1 shl idx)
                    save(a)
                }
            })
        }
        card.addView(days)

        // 📌 특정일 지정
        val pins = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0) }
        pins.addView(chip("📌 ＋", BLUE, Color.WHITE) {
            val t = LocalDate.now()
            DatePickerDialog(this, { _, y, mo, day ->
                a.dates.add(LocalDate.of(y, mo + 1, day)); save(a)
            }, t.year, t.monthValue - 1, t.dayOfMonth).apply {
                datePicker.minDate = System.currentTimeMillis() - 1000
            }.show()
        })
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chips = LinearLayout(this)
        a.dates.forEach { d ->
            chips.addView(chip("${d.format(dateFmt)} ✕", C_WORK, INK) { a.dates.remove(d); save(a) })
        }
        scroll.addView(chips)
        pins.addView(scroll)
        card.addView(pins)
        if (a.daysMask == 0 && a.dates.isNotEmpty()) {
            card.addView(label("📌 지정한 날에만 울려요", 12f, MUTED).apply { setPadding(0, dp(6), 0, 0) })
        }
        return card
    }

    private fun chip(text: String, bg: Int, fg: Int, onClick: () -> Unit) =
        label(text, 13f, fg, bold = true).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(bg) }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(6) }
            setOnClickListener { onClick() }
        }

    private fun settingsCard(): View {
        val s = Store.settings(this)
        val card = card()
        card.addView(switchRow("🇰🇷  공휴일엔 쉬기", s.holidays) {
            Store.setHolidays(this, it); AlarmScheduler.rescheduleAll(this); render()
        })
        card.addView(switchRow("🌴  휴가·부재엔 쉬기", s.vacation) {
            Store.setVacation(this, it); AlarmScheduler.rescheduleAll(this); render()
        })

        // 같은 나라 캘린더(예: 구글 '대한민국의 휴일' + 삼성 '공휴일')는 한 줄로 합침
        val cals = SkipResolver.holidayCalendars(this).distinctBy { it.group }
        if (cals.isNotEmpty()) {
            card.addView(label("휴일 캘린더 (켠 나라만 건너뜀)", 12f, MUTED).apply { setPadding(0, dp(12), 0, 0) })
            cals.forEach { hc ->
                card.addView(switchRow("${hc.flag}  ${hc.name}", hc.enabled) {
                    Store.setHolidayOn(this, hc.group, it); AlarmScheduler.rescheduleAll(this); render()
                })
            }
        }

        card.addView(label(if (advancedOpen) "⚙️ 고급 설정 ▲" else "⚙️ 고급 설정 ▼", 14f, BLUE).apply {
            setPadding(0, dp(14), 0, dp(4))
            setOnClickListener { advancedOpen = !advancedOpen; render() }
        })
        if (advancedOpen) {
            val kw = EditText(this).apply { setText(Store.keywordsRaw(this@MainActivity)); textSize = 14f }
            val wk = EditText(this).apply { setText(Store.workKeywordsRaw(this@MainActivity)); textSize = 14f }
            card.addView(label("🌴 휴가·부재 키워드 (쉼표 구분)", 12f, MUTED))
            card.addView(kw)
            card.addView(label("💼 출근 키워드 (공휴일에도 울림)", 12f, MUTED).apply { setPadding(0, dp(8), 0, 0) })
            card.addView(wk)
            card.addView(pill("저장", BLUE) {
                Store.setKeywords(this, kw.text.toString())
                Store.setWorkKeywords(this, wk.text.toString())
                AlarmScheduler.rescheduleAll(this); render()
            })
        }
        return card
    }

    // ───────────────────────── 헬퍼 ─────────────────────────

    private fun save(a: Alarm) {
        Store.saveAlarms(this, Store.alarms(this).map { if (it.id == a.id) a else it })
        AlarmScheduler.rescheduleAll(this)
        render()
    }

    private fun timeText(h: Int, m: Int) =
        "%s %d:%02d".format(if (h < 12) "오전" else "오후", if (h % 12 == 0) 12 else h % 12, m)

    private fun timeText(z: ZonedDateTime) = timeText(z.hour, z.minute)

    private fun label(t: String, size: Float, color: Int = INK, bold: Boolean = false) =
        TextView(this).apply {
            text = t; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun View.weighted() {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun card(color: Int = Color.WHITE) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(color) }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(10) }
    }

    private fun pill(text: String, color: Int, onClick: () -> Unit) =
        label(text, 17f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(color) }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
            setOnClickListener { onClick() }
        }

    private fun switchRow(text: String, on: Boolean, onChange: (Boolean) -> Unit) =
        Switch(this).apply {
            this.text = text; textSize = 16f; isChecked = on
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
