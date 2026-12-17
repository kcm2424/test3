package com.example.morningcall

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.content.pm.ServiceInfo

class AlarmService : Service() {
    companion object {
        const val ACTION_DISMISS = "dismiss"
        const val ACTION_SNOOZE = "snooze"
        private const val NOTI_ID = 7000
        private const val AUTO_STOP_MS = 5 * 60_000L
    }

    private var player: MediaPlayer? = null
    private var alarmId = -1
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            ACTION_DISMISS -> { stopRinging(); return START_NOT_STICKY }
            ACTION_SNOOZE -> {
                AlarmScheduler.snooze(this, alarmId)
                stopRinging(); return START_NOT_STICKY
            }
        }
        alarmId = i?.getIntExtra(AlarmScheduler.EXTRA_ID, -1) ?: -1
        startRinging()
        return START_NOT_STICKY
    }

    private fun startRinging() {
        Notifs.ensureChannels(this)
        val ring = PendingIntent.getActivity(
            this, 0, Intent(this, RingActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val noti = Notification.Builder(this, Notifs.CH_RING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("모닝콜")
            .setContentText("일어날 시간입니다")
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(ring)
            .setFullScreenIntent(ring, true)
            .addAction(action("5분 후", ACTION_SNOOZE))
            .addAction(action("해제", ACTION_DISMISS))
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTI_ID, noti, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTI_ID, noti)
        }

        try {
            val fade = Store.fadeIn(this)
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                try {
                    setDataSource(this@AlarmService, Store.resolvedSound(this@AlarmService))
                } catch (e: Exception) {
                    reset()   // 고른 소리를 못 읽으면 내장 차임으로
                    setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                    )
                    setDataSource(this@AlarmService, Store.builtInSound(this@AlarmService))
                }
                isLooping = true
                prepare()
                if (fade) setVolume(0.05f, 0.05f)
                start()
            }
            if (fade) fadeStep(0)
        } catch (e: Exception) { /* 소리 실패 시에도 진동/화면은 유지 */ }

        // 점점 커지기 모드에선 진동도 30초 뒤에 시작
        handler.postDelayed({
            @Suppress("DEPRECATION")
            (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
                .vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 1500), 0))
        }, if (Store.fadeIn(this)) 30_000L else 0L)

        handler.postDelayed({ stopRinging() }, AUTO_STOP_MS)
    }

    /** 60초에 걸쳐 5% → 100% */
    private fun fadeStep(sec: Int) {
        val p = player ?: return
        val v = (0.05f + 0.95f * (sec / 60f)).coerceAtMost(1f)
        try { p.setVolume(v, v) } catch (_: Exception) { return }
        if (sec < 60) handler.postDelayed({ fadeStep(sec + 2) }, 2_000L)
    }

    private fun action(title: String, act: String): Notification.Action {
        val pi = PendingIntent.getService(
            this, act.hashCode(), Intent(this, AlarmService::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), title, pi,
        ).build()
    }

    private fun stopRinging() {
        handler.removeCallbacksAndMessages(null)
        player?.run { try { stop() } catch (_: Exception) {}; release() }
        player = null
        @Suppress("DEPRECATION")
        (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).cancel()
        sendBroadcast(Intent(RingActivity.ACTION_CLOSE).setPackage(packageName))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        player?.release(); player = null
        super.onDestroy()
    }
}
