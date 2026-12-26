package com.maddyguard.app

import android.app.*
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Calendar
import java.util.Locale

class GuardService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "maddy_guard_channel"
        const val ALERT_CHANNEL_ID = "maddy_guard_alerts"
        const val NOTIF_ID = 7001
        const val ALERT_NOTIF_ID = 7002
        const val ACTION_WRONG_PIN = "com.maddyguard.app.ACTION_WRONG_PIN"
        const val ACTION_STOP_ALARM = "com.maddyguard.app.ACTION_STOP_ALARM"
        const val ACTION_TEST_GREETING = "com.maddyguard.app.ACTION_TEST_GREETING"
        const val ACTION_TEST_BATTERY_GUJ = "com.maddyguard.app.ACTION_TEST_BATTERY_GUJ"
        const val ACTION_TEST_WRONGPIN_GUJ = "com.maddyguard.app.ACTION_TEST_WRONGPIN_GUJ"
        const val BROADCAST_SESSION_UPDATED = "com.maddyguard.app.SESSION_UPDATED"
    }

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeSessionId: String? = null
    private var activeUnlockTime: Long = 0L
    private var activePhotoUri: String? = null
    private var consecutiveWrongPins = 0
    private var batteryAlarmFiredThisCharge = false
    private var lastBatteryPct = -1
    private var activeRingtone: Ringtone? = null
    private var isReceiverRegistered = false

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_USER_PRESENT -> handlePhoneUnlocked()
                Intent.ACTION_SCREEN_OFF -> handlePhoneLocked()
                Intent.ACTION_BATTERY_CHANGED -> handleBatteryChanged(intent)
                Intent.ACTION_POWER_DISCONNECTED -> {
                    batteryAlarmFiredThisCharge = false
                    stopAlarmAndAlertNotif()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startForegroundSafely()
        tts = TextToSpeech(this, this)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        registerReceiver(systemReceiver, filter)
        isReceiverRegistered = true
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts?.setSpeechRate(0.96f)
            tts?.setPitch(1.06f)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafely()
        when (intent?.action) {
            ACTION_WRONG_PIN -> handleWrongPinAttempt()
            ACTION_STOP_ALARM -> stopAlarmAndAlertNotif()
            ACTION_TEST_GREETING -> speakUnlockGreeting(force = true, batPct = currentBatteryPct())
            ACTION_TEST_BATTERY_GUJ -> speakGujaratiFemale(GuardPrefs.getBatteryFullText(this), overrideSilent = true)
            ACTION_TEST_WRONGPIN_GUJ -> speakGujaratiFemale(GuardPrefs.getWrongPinText(this), overrideSilent = true)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAlarmAndAlertNotif()
        if (isReceiverRegistered) {
            try { unregisterReceiver(systemReceiver) } catch (_: Exception) {}
            isReceiverRegistered = false
        }
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val quiet = NotificationChannel(CHANNEL_ID, "Maddy Guard Active", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Background protection status"
                setShowBadge(false)
            }
            val alerts = NotificationChannel(ALERT_CHANNEL_ID, "Maddy Guard Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Battery full & wrong PIN security alerts"
            }
            nm?.createNotificationChannel(quiet)
            nm?.createNotificationChannel(alerts)
        }
    }

    private fun startForegroundSafely() {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Maddy Guard Active")
            .setContentText("Unlock log, voice greeting & battery guard ON")
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try { startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) }
            catch (_: Exception) { startForeground(NOTIF_ID, notif) }
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun currentBatteryPct(): Int {
        return try {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (pct in 0..100) pct else lastBatteryPct
        } catch (_: Exception) { lastBatteryPct }
    }

    private fun handleBatteryChanged(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100 / scale) else return
        lastBatteryPct = pct

        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (!isCharging) {
            batteryAlarmFiredThisCharge = false
            return
        }

        if (!GuardPrefs.isGuardEnabled(this) || !GuardPrefs.isBatteryFullEnabled(this)) return
        val target = GuardPrefs.getBatteryTargetPct(this)
        if (pct >= target && !batteryAlarmFiredThisCharge) {
            batteryAlarmFiredThisCharge = true
            triggerBatteryFullAlert(pct)
        }
    }

    private fun triggerBatteryFullAlert(pct: Int) {
        val mode = GuardPrefs.getBatteryAlertMode(this)
        showAlertNotification(
            title = "🔋 Battery $pct% Charged!",
            body = "Tap Stop or unplug charger to silence alert."
        )
        if (mode == "alarm" || mode == "both") {
            startAlarmRingtone(autoStopMs = 20_000L)
        }
        if (mode == "voice" || mode == "both") {
            val delay = if (mode == "both") 1200L else 0L
            mainHandler.postDelayed({
                speakGujaratiFemale(GuardPrefs.getBatteryFullText(this), overrideSilent = false)
            }, delay)
        }
    }

    private fun handlePhoneUnlocked() {
        consecutiveWrongPins = 0
        stopAlarmAndAlertNotif()
        if (!GuardPrefs.isGuardEnabled(this)) return

        val now = System.currentTimeMillis()
        val id = "s_$now"
        val bat = currentBatteryPct()
        activeSessionId = id
        activeUnlockTime = now
        activePhotoUri = null

        speakUnlockGreeting(force = false, batPct = bat)

        SessionStore.upsert(
            this,
            UnlockSession(id, now, 0L, 0L, null, false, bat, emptyList())
        )
        notifyUi()

        FrontCameraCapturer(this).captureToMaddyFolder(isAlert = false, batteryPct = bat) { uri ->
            activePhotoUri = uri
            val current = SessionStore.loadAll(this).find { it.id == id }
            if (current != null) {
                SessionStore.upsert(this, current.copy(photoUri = uri))
            }
            SessionStore.runAutoClean(this)
            notifyUi()
        }
    }

    private fun handlePhoneLocked() {
        val id = activeSessionId ?: return
        val start = activeUnlockTime
        if (start <= 0L) return
        val end = System.currentTimeMillis()
        val dur = (end - start).coerceAtLeast(1000L)

        val usedApps = collectSessionApps(start, end)
        val existing = SessionStore.loadAll(this).find { it.id == id }
        SessionStore.upsert(
            this,
            UnlockSession(
                id = id,
                unlockTime = start,
                lockTime = end,
                durationMs = dur,
                photoUri = existing?.photoUri ?: activePhotoUri,
                isWrongPin = false,
                batteryPct = existing?.batteryPct ?: currentBatteryPct(),
                apps = usedApps
            )
        )
        activeSessionId = null
        activeUnlockTime = 0L
        notifyUi()
    }

    private fun handleWrongPinAttempt() {
        if (!GuardPrefs.isGuardEnabled(this)) return
        consecutiveWrongPins++
        val now = System.currentTimeMillis()
        val id = "alert_$now"
        val bat = currentBatteryPct()

        SessionStore.upsert(
            this,
            UnlockSession(id, now, now, 0L, null, true, bat, emptyList())
        )
        notifyUi()

        FrontCameraCapturer(this).captureToMaddyFolder(isAlert = true, batteryPct = bat) { uri ->
            val current = SessionStore.loadAll(this).find { it.id == id }
            if (current != null) {
                SessionStore.upsert(this, current.copy(photoUri = uri))
            }
            notifyUi()
        }

        val limit = GuardPrefs.getWrongPinLimit(this)
        if (consecutiveWrongPins >= limit) {
            showAlertNotification(
                title = "🚨 Wrong Password Alert ($consecutiveWrongPins attempts)",
                body = "Front camera photo saved. Unlock phone or tap Stop."
            )
            // Speak Gujarati Female warning immediately!
            speakGujaratiFemale(GuardPrefs.getWrongPinText(this), overrideSilent = true)
            if (GuardPrefs.isWrongPinSirenEnabled(this)) {
                mainHandler.postDelayed({
                    if (consecutiveWrongPins >= limit) startAlarmRingtone(autoStopMs = 25_000L)
                }, 2600L)
            }
        }
    }

    private fun speakUnlockGreeting(force: Boolean, batPct: Int) {
        if (!force && !GuardPrefs.isVoiceEnabled(this)) return
        if (!force && GuardPrefs.isRespectSilent(this) && isDeviceSilent()) return
        if (!ttsReady) return

        val msg = if (GuardPrefs.isSmartTimeGreeting(this)) {
            val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val part = when {
                hr in 5..11 -> "Good Morning"
                hr in 12..16 -> "Good Afternoon"
                else -> "Good Evening"
            }
            "$part ${GuardPrefs.getOwnerName(this)}"
        } else {
            GuardPrefs.getVoiceMessage(this)
        }

        val fullMsg = if (!force && GuardPrefs.isLowBatteryVoice(this) && batPct in 1..20) {
            "$msg. Battery is low at $batPct percent, please charge."
        } else msg

        selectBestVoice(Locale("en", "IN"), preferFemale = true)
        tts?.speak(fullMsg, TextToSpeech.QUEUE_FLUSH, null, "unlock_greet")
    }

    private fun speakGujaratiFemale(text: String, overrideSilent: Boolean) {
        if (!ttsReady) return
        if (!overrideSilent && GuardPrefs.isRespectSilent(this) && isDeviceSilent()) return

        if (overrideSilent) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.85).toInt().coerceAtLeast(1), 0)
            } catch (_: Exception) {}
        }

        selectBestVoice(Locale("gu", "IN"), preferFemale = true)
        tts?.setPitch(1.08f)
        tts?.setSpeechRate(0.95f)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "guj_alert")
    }

    private fun selectBestVoice(locale: Locale, preferFemale: Boolean) {
        try {
            tts?.language = locale
            val voices = tts?.voices ?: return
            val matching = voices.filter {
                it.locale.language.equals(locale.language, ignoreCase = true)
            }
            if (matching.isNotEmpty()) {
                val female = if (preferFemale) {
                    matching.firstOrNull { v ->
                        val n = v.name.lowercase(Locale.US)
                        n.contains("female") || n.contains("-f-") || n.contains("guj") || n.endsWith("-a") || n.endsWith("-c")
                    }
                } else null
                tts?.voice = female ?: matching.first()
            }
        } catch (_: Exception) {}
    }

    private fun isDeviceSilent(): Boolean {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return am.ringerMode != AudioManager.RINGER_MODE_NORMAL
    }

    private fun startAlarmRingtone(autoStopMs: Long) {
        stopAlarmRingtoneOnly()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val rt = RingtoneManager.getRingtone(applicationContext, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                rt.isLooping = true
            }
            rt.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            rt.play()
            activeRingtone = rt
            mainHandler.postDelayed({ stopAlarmRingtoneOnly() }, autoStopMs)
        } catch (_: Exception) {}
    }

    private fun stopAlarmRingtoneOnly() {
        try {
            activeRingtone?.stop()
            activeRingtone = null
        } catch (_: Exception) {}
    }

    private fun stopAlarmAndAlertNotif() {
        stopAlarmRingtoneOnly()
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.cancel(ALERT_NOTIF_ID)
        } catch (_: Exception) {}
    }

    private fun showAlertNotification(title: String, body: String) {
        val stopPi = PendingIntent.getService(
            this, 10,
            Intent(this, GuardService::class.java).apply { action = ACTION_STOP_ALARM },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 11, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(body)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_media_pause, "Stop Alarm", stopPi)
            .build()
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(ALERT_NOTIF_ID, notif)
    }

    private fun collectSessionApps(startMs: Long, endMs: Long): List<AppUsageItem> {
        return try {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val events = usm.queryEvents((startMs - 5000L).coerceAtLeast(0L), endMs + 1000L)
            val ev = UsageEvents.Event()
            val activeStart = HashMap<String, Long>()
            val totals = HashMap<String, Long>()

            while (events.hasNextEvent()) {
                events.getNextEvent(ev)
                val pkg = ev.packageName ?: continue
                if (isSystemNoise(pkg)) continue
                val t = ev.timeStamp.coerceIn(startMs, endMs)
                @Suppress("DEPRECATION")
                when (ev.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED,
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> activeStart[pkg] = t
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                        val s = activeStart.remove(pkg) ?: startMs
                        if (t > s) totals[pkg] = (totals[pkg] ?: 0L) + (t - s)
                    }
                }
            }
            activeStart.forEach { (pkg, s) ->
                if (endMs > s) totals[pkg] = (totals[pkg] ?: 0L) + (endMs - s)
            }
            totals.entries
                .filter { it.value >= 1000L }
                .sortedByDescending { it.value }
                .take(8)
                .map { (pkg, ms) -> AppUsageItem(pkg, resolveAppName(pkg), ms) }
        } catch (_: Exception) { emptyList() }
    }

    private fun isSystemNoise(pkg: String): Boolean {
        val l = pkg.lowercase(Locale.getDefault())
        return l == "com.android.systemui" || l.contains("launcher") || l == "android" || l.contains("keyguard")
    }

    private fun resolveAppName(pkg: String): String {
        return try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun notifyUi() {
        try { sendBroadcast(Intent(BROADCAST_SESSION_UPDATED).setPackage(packageName)) } catch (_: Exception) {}
    }
}
