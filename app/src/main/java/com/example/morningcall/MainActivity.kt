package com.example.morningcall

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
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
        const val REQ_SOUND = 7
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
        alarms.filter { !it.dateOnly() }.forEach { root.addView(alarmCard(it)) }
        root.addView(pill("＋  ⏰  매주 반복 알람 추가", BLUE) {
            TimePickerDialog(this, { _, h, m ->
                Store.saveAlarms(this, Store.alarms(this) +
                    Alarm(Store.nextId(this), h, m, alwaysRing = h >= 18))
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

    /** 날짜만 지정한 1회성 알람(요일 없음) */
    private fun Alarm.dateOnly() = daysMask == 0 && dates.isNotEmpty()

    /** 앞으로 5주 달력: 칸을 눌러 그날 알람 시간 지정, 길게 눌러 울림↔건너뜀 */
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
                line.addView(dayCell(d, d == today, d < today, active.any { it.weeklyOn(d) },
                    alarms.firstOrNull { it.pinned(d) }, rows.filter { it.date == d }))
            }
            card.addView(line)
        }
        card.addView(label("⏰울림  📌지정  🇰🇷휴일  🌴휴가  💼출근  💤쉼", 12f, MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0)
        })
        card.addView(label("👆 날짜를 누르면 그날 알람 확인·수정", 11f, MUTED).apply {
            gravity = Gravity.CENTER
        })

        // 5주 밖까지 포함한 지정 알람 목록
        val pins = alarms.filter { it.dateOnly() }
            .flatMap { a -> a.dates.filter { !it.isBefore(today) }.map { d -> d to a } }
            .sortedBy { it.first }
        if (pins.isNotEmpty()) {
            val scroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false; setPadding(0, dp(10), 0, 0)
            }
            val chips = LinearLayout(this)
            pins.forEach { (d, a) ->
                chips.addView(chip("📌 ${d.format(dateFmt)} ${timeText(a.hour, a.minute)} ✕", C_WORK, INK) {
                    removePin(a, d)
                })
            }
            scroll.addView(chips)
            card.addView(scroll)
        }
        return card
    }

    private fun dayCell(
        d: LocalDate, isToday: Boolean, past: Boolean, alarmDay: Boolean, pin: Alarm?,
        rows: List<SkipResolver.Row>,
    ): View {
        val skip = rows.firstOrNull { !it.rings && it.kind == SkipResolver.Kind.VACATION }
            ?: rows.firstOrNull { !it.rings }
        val forced = rows.firstOrNull { it.rings && it.kind != SkipResolver.Kind.OTHER }
        val other = rows.firstOrNull { it.kind == SkipResolver.Kind.OTHER }
        val pinOn = pin != null && pin.enabled

        val (icon, bg) = when {
            pinOn -> "📌" to C_WORK          // 날짜 지정: 무조건 울림
            skip != null -> skip.flag to (if (skip.kind == SkipResolver.Kind.VACATION) C_VAC else C_HOLI)
            !alarmDay -> (other?.flag ?: "💤") to C_OFF
            forced != null -> "💼" to C_WORK
            other != null -> other.flag to C_RING   // 꺼 둔 나라의 휴일: 참고 표시만, 알람은 울림
            else -> "⏰" to C_RING
        }

        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(62), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat(); setColor(bg)
                if (isToday) setStroke(dp(2), BLUE)
            }
            alpha = if (past) 0.35f else 1f
        }
        cell.addView(label("${d.dayOfMonth}", 11f, INK).apply { gravity = Gravity.CENTER })
        cell.addView(label(icon, if (pinOn) 15f else 20f).apply { gravity = Gravity.CENTER })
        if (pinOn) {
            cell.addView(label("%d:%02d".format(pin!!.hour, pin.minute), 10f, INK, bold = true).apply {
                gravity = Gravity.CENTER
            })
        }
        if (past) return cell

        // 누르기: 그날 알람 시간 지정/수정
        // 누르기: 그날 설정된 알람을 보여주고 수정
        cell.setOnClickListener { dayDialog(d, rows) }

        // 길게 누르기: 공휴일·휴가 칸 울림↔건너뜀
        val info = rows.firstOrNull { it.kind != SkipResolver.Kind.OTHER && !it.rings }
            ?: rows.firstOrNull { it.kind != SkipResolver.Kind.OTHER }
        cell.setOnLongClickListener {
            if (info == null) {
                val why = other?.let { "${it.reason} · 참고(울림)" } ?: "바꿀 휴일·휴가가 없는 날이에요"
                Toast.makeText(this, "${d.format(dateFmt)} $why", Toast.LENGTH_SHORT).show()
            } else {
                Store.toggleForce(this, d)
                AlarmScheduler.rescheduleAll(this)
                val state = if (info.rings) "🔕 건너뜀" else "🔔 울림"
                Toast.makeText(this, "${d.format(dateFmt)} ${info.reason}\n→ $state", Toast.LENGTH_SHORT).show()
                render()
            }
            true
        }
        return cell
    }

    /** 날짜 칸을 눌렀을 때: 그날 울리는 알람 목록 + 수정/끄기/추가 */
    private fun dayDialog(d: LocalDate, rows: List<SkipResolver.Row>) {
        val alarms = Store.alarms(this).filter { it.enabled }
        val skipRow = rows.firstOrNull { !it.rings && it.kind != SkipResolver.Kind.OTHER }
        val dayInfo = rows.firstOrNull { it.kind != SkipResolver.Kind.OTHER }
        val items = mutableListOf<Pair<String, () -> Unit>>()

        alarms.filter { it.pinned(d) }.forEach { a ->
            items += "📌 ${timeText(a.hour, a.minute)}  ·  시간 바꾸기" to {
                pickTime(d, a.hour, a.minute) { h, m -> removePin(a, d, rerender = false); addPin(d, h, m) }
            }
            items += "🗑 ${timeText(a.hour, a.minute)} 삭제" to { removePin(a, d) }
        }
        alarms.filter { !it.dateOnly() && it.runsOn(d.dayOfWeek) }.forEach { a ->
            val t = timeText(a.hour, a.minute)
            when {
                d in a.excluded -> items += "↩ ⏰ $t  ·  이 날 다시 켜기" to {
                    a.excluded.remove(d); save(a)
                }
                skipRow != null && !a.alwaysRing && !alarms.any { it.pinned(d) } -> items += "🔕 ⏰ $t  ·  ${skipRow.flag} 쉬는 날이라 안 울림" to {
                    Store.toggleForce(this, d); AlarmScheduler.rescheduleAll(this); render()
                    Toast.makeText(this, "${d.format(dateFmt)} 🔔 울리게 바꿨어요", Toast.LENGTH_SHORT).show()
                }
                else -> {
                    val mark = if (a.alwaysRing) "🌙" else "⏰"
                    items += "$mark $t  ·  이 날만 시간 바꾸기" to {
                        pickTime(d, a.hour, a.minute) { h, m ->
                            a.excluded.add(d); Store.saveAlarms(this, Store.alarms(this).map { if (it.id == a.id) a else it })
                            addPin(d, h, m)
                        }
                    }
                    items += "🔕 $mark $t  ·  이 날만 끄기" to { a.excluded.add(d); save(a) }
                }
            }
        }
        if (dayInfo != null && !(skipRow != null && alarms.any { !it.dateOnly() && !it.alwaysRing && it.weeklyOn(d) })) {
            items += (if (dayInfo.rings) "🔕 ${dayInfo.flag} 쉬는 날로 되돌리기" else "🔔 ${dayInfo.flag} 그래도 울리기") to {
                Store.toggleForce(this, d); AlarmScheduler.rescheduleAll(this); render()
            }
        }
        items += "➕ 이 날 알람 추가" to { val base = alarms.filter { !it.dateOnly() && it.hour < 12 }.minByOrNull { it.hour * 60 + it.minute }
            pickTime(d, base?.hour ?: 6, base?.minute ?: 0) { h, m -> addPin(d, h, m) } }

        val title = "${d.format(dateFmt)}" + (dayInfo?.let { "\n${it.flag} ${it.reason}" } ?: "")
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun pickTime(d: LocalDate, h: Int, m: Int, onSet: (Int, Int) -> Unit) {
        TimePickerDialog(this, { _, hh, mm -> onSet(hh, mm) }, h, m, true).apply {
            setTitle("📌 ${d.format(dateFmt)}")
        }.show()
    }

    private fun addPin(d: LocalDate, h: Int, m: Int) {
        Store.saveAlarms(this, Store.alarms(this) +
            Alarm(Store.nextId(this), h, m, daysMask = 0, dates = sortedSetOf(d)))
        AlarmScheduler.rescheduleAll(this); render()
    }

    private fun removePin(a: Alarm, d: LocalDate, rerender: Boolean = true) {
        a.dates.remove(d)
        val list = Store.alarms(this).mapNotNull {
            when {
                it.id != a.id -> it
                a.daysMask == 0 && a.dates.isEmpty() -> { AlarmScheduler.cancel(this, a.id); null }
                else -> a
            }
        }
        Store.saveAlarms(this, list)
        AlarmScheduler.rescheduleAll(this)
        if (rerender) render()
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

        val restRow = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        restRow.addView(chip(
            if (a.alwaysRing) "🌙 쉬는 날에도 울림" else "☀️ 쉬는 날엔 안 울림",
            if (a.alwaysRing) Color.parseColor("#E0E7FF") else C_RING, INK,
        ) { a.alwaysRing = !a.alwaysRing; save(a) })
        card.addView(restRow)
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

        // 🔔 소리
        card.addView(label("🔔 알람 소리", 12f, MUTED).apply { setPadding(0, dp(14), 0, dp(4)) })
        val soundRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        soundRow.addView(label("🎵 ${soundName()}", 16f).apply { weighted() })
        soundRow.addView(chip(if (preview != null) "⏹" else "▶", C_OFF, INK) { togglePreview() })
        card.addView(soundRow)
        val pickRow = LinearLayout(this)
        pickRow.addView(chip("🎐 잔잔한 차임", if (Store.soundUri(this).isEmpty()) C_WORK else C_OFF, INK) {
            stopPreview(); Store.setSoundUri(this, ""); render()
        })
        pickRow.addView(chip("📱 폰 소리에서 고르기", C_OFF, INK) {
            stopPreview()
            startActivityForResult(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Store.resolvedSound(this)), REQ_SOUND)
        })
        card.addView(pickRow)
        card.addView(switchRow("🌅  점점 커지게 (1분)", Store.fadeIn(this)) { Store.setFadeIn(this, it) })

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

    // ───────────────────────── 소리 ─────────────────────────

    private var preview: MediaPlayer? = null

    private fun soundName(): String {
        if (Store.soundUri(this).isEmpty()) return "잔잔한 차임 (기본)"
        return try {
            RingtoneManager.getRingtone(this, Store.resolvedSound(this))?.getTitle(this) ?: "폰 알람 소리"
        } catch (e: Exception) { "폰 알람 소리" }
    }

    private fun togglePreview() {
        if (preview != null) { stopPreview(); render(); return }
        try {
            preview = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(this@MainActivity, Store.resolvedSound(this@MainActivity))
                prepare(); setVolume(0.5f, 0.5f); start()
                setOnCompletionListener { stopPreview(); render() }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "소리를 재생할 수 없어요", Toast.LENGTH_SHORT).show()
        }
        render()
    }

    private fun stopPreview() {
        preview?.run { try { stop() } catch (_: Exception) {}; release() }
        preview = null
    }

    override fun onPause() { stopPreview(); super.onPause() }

    @Deprecated("framework Activity API")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == REQ_SOUND && res == RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri: Uri? = data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            if (uri != null) Store.setSoundUri(this, uri.toString())
            render()
        }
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
