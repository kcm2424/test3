package com.example.morningcall

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.ToggleButton
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private val dayLabels = listOf("월", "화", "수", "목", "금", "토", "일")
    private val dateFmt = DateTimeFormatter.ofPattern("M/d(E)", Locale.KOREAN)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(40))
        }
        setContentView(ScrollView(this).apply { addView(root) })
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

    private fun render() {
        root.removeAllViews()
        root.addView(text("☀ 모닝콜", 28f, bold = true))
        root.addView(text("공휴일·휴가(구글 캘린더 기준)에는 울리지 않습니다", 14f, Color.GRAY))

        // ── 알람 목록
        val alarms = Store.alarms(this)
        alarms.forEach { root.addView(alarmRow(it)) }
        root.addView(Button(this).apply {
            text = "+ 알람 추가"
            setOnClickListener {
                TimePickerDialog(this@MainActivity, { _, h, m ->
                    val list = Store.alarms(this@MainActivity) + Alarm(Store.nextId(this@MainActivity), h, m)
                    Store.saveAlarms(this@MainActivity, list)
                    AlarmScheduler.rescheduleAll(this@MainActivity)
                    render()
                }, 7, 0, true).show()
            }
        })

        // ── 건너뛰기 설정
        root.addView(text("건너뛰기 설정", 20f, bold = true).also { pad(it, top = 32) })
        if (!SkipResolver.hasPermission(this)) {
            root.addView(text("⚠ 캘린더 권한이 없어 건너뛰기가 동작하지 않습니다", 14f, Color.RED))
            root.addView(Button(this).apply {
                text = "캘린더 권한 허용"
                setOnClickListener { requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1) }
            })
        }
        val s = Store.settings(this)
        root.addView(switch("공휴일에는 울리지 않기 (휴일 캘린더)", s.holidays) {
            Store.setHolidays(this, it); AlarmScheduler.rescheduleAll(this); render()
        })
        root.addView(switch("휴가 일정에는 울리지 않기 (제목 키워드)", s.vacation) {
            Store.setVacation(this, it); AlarmScheduler.rescheduleAll(this); render()
        })
        val kw = EditText(this).apply { setText(Store.keywordsRaw(this@MainActivity)); textSize = 14f }
        root.addView(text("휴가·부재 키워드 (쉼표 구분, 대소문자 무시)", 12f, Color.GRAY))
        root.addView(kw)
        val wk = EditText(this).apply { setText(Store.workKeywordsRaw(this@MainActivity)); textSize = 14f }
        root.addView(text("공휴일에도 울릴 '출근' 키워드 (이 단어가 제목에 든 일정이 있는 날은 울림)", 12f, Color.GRAY))
        root.addView(wk)
        root.addView(Button(this).apply {
            text = "키워드 저장"
            setOnClickListener {
                Store.setKeywords(this@MainActivity, kw.text.toString())
                Store.setWorkKeywords(this@MainActivity, wk.text.toString())
                AlarmScheduler.rescheduleAll(this@MainActivity); render()
            }
        })

        // ── 건너뛸 날짜 미리보기
        root.addView(text("앞으로 30일 중 건너뛰는 날", 20f, bold = true).also { pad(it, top = 32) })
        val today = LocalDate.now()
        val rows = SkipResolver.preview(this, today, today.plusDays(30))
        if (rows.isEmpty()) {
            root.addView(text("없음 (또는 캘린더에 해당 일정이 아직 동기화되지 않음)", 14f, Color.GRAY))
        } else {
            root.addView(text("줄을 누르면 '꼭 울림'↔'건너뜀'을 직접 바꿀 수 있어요", 12f, Color.GRAY))
            rows.forEach { r ->
                val label = if (r.rings) "🔔 울림(${r.why})" else "🔕 건너뜀"
                root.addView(text("${r.date.format(dateFmt)}  ${r.reason}  →  $label", 15f,
                    if (r.rings) Color.parseColor("#047857") else Color.BLACK).apply {
                    setPadding(0, dp(8), 0, dp(8))
                    setOnClickListener {
                        Store.toggleForce(this@MainActivity, r.date)
                        AlarmScheduler.rescheduleAll(this@MainActivity); render()
                    }
                })
            }
        }
    }

    private fun alarmRow(a: Alarm): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, dp(8))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val time = text(fmt(a), 36f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                TimePickerDialog(this@MainActivity, { _, h, m ->
                    a.hour = h; a.minute = m; save(a)
                }, a.hour, a.minute, true).show()
            }
        }
        top.addView(time)
        top.addView(Switch(this).apply {
            isChecked = a.enabled
            setOnCheckedChangeListener { _, v -> a.enabled = v; save(a) }
        })
        top.addView(Button(this).apply {
            text = "삭제"
            setOnClickListener {
                AlarmScheduler.cancel(this@MainActivity, a.id)
                Store.saveAlarms(this@MainActivity, Store.alarms(this@MainActivity).filter { it.id != a.id })
                render()
            }
        })
        box.addView(top)

        val days = LinearLayout(this)
        dayLabels.forEachIndexed { idx, label ->
            days.addView(ToggleButton(this).apply {
                textOn = label; textOff = label; text = label
                isChecked = (a.daysMask and (1 shl idx)) != 0
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnCheckedChangeListener { _, v ->
                    a.daysMask = if (v) a.daysMask or (1 shl idx) else a.daysMask and (1 shl idx).inv()
                    save(a, rerender = false)
                }
            })
        }
        box.addView(days)

        val next = if (a.enabled) AlarmScheduler.nextTrigger(this, a) else null
        box.addView(text(
            if (next != null) "다음 알람: ${next.format(DateTimeFormatter.ofPattern("M/d(E) HH:mm", Locale.KOREAN))}"
            else if (a.enabled) "예정된 알람 없음 (요일을 선택하세요)" else "꺼짐",
            13f, Color.GRAY,
        ))
        return box
    }

    private fun save(a: Alarm, rerender: Boolean = true) {
        Store.saveAlarms(this, Store.alarms(this).map { if (it.id == a.id) a else it })
        AlarmScheduler.rescheduleAll(this)
        if (rerender) render()
    }

    private fun fmt(a: Alarm) =
        "%s %d:%02d".format(if (a.hour < 12) "오전" else "오후", if (a.hour % 12 == 0) 12 else a.hour % 12, a.minute)

    private fun text(t: String, size: Float, color: Int = Color.BLACK, bold: Boolean = false) =
        TextView(this).apply {
            text = t; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun switch(label: String, on: Boolean, onChange: (Boolean) -> Unit) =
        Switch(this).apply {
            text = label; isChecked = on
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }

    private fun pad(v: TextView, top: Int) = v.setPadding(0, dp(top), 0, dp(8))
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
