package com.example.morningcall

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView

class RingActivity : Activity() {
    companion object { const val ACTION_CLOSE = "com.example.morningcall.CLOSE_RING" }

    private val closer = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = finish()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(48, 48, 48, 48)
        }
        root.addView(TextView(this).apply {
            text = "☀ 모닝콜"; textSize = 22f; setTextColor(Color.parseColor("#9CA3AF"))
            gravity = Gravity.CENTER
        })
        root.addView(TextClock(this).apply {
            format12Hour = "a h:mm"; format24Hour = "a h:mm"
            textSize = 64f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        })
        root.addView(button("해제") { send(AlarmService.ACTION_DISMISS) })
        root.addView(button("5분 후 다시") { send(AlarmService.ACTION_SNOOZE) })
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(closer, IntentFilter(ACTION_CLOSE), Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(closer, IntentFilter(ACTION_CLOSE))
        }
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; textSize = 20f
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 180,
        ).apply { topMargin = 40 }
        setOnClickListener { onClick() }
    }

    private fun send(action: String) {
        startService(Intent(this, AlarmService::class.java).setAction(action))
        finish()
    }

    override fun onDestroy() {
        unregisterReceiver(closer)
        super.onDestroy()
    }
}
