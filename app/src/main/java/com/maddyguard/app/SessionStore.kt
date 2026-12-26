package com.maddyguard.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

data class AppUsageItem(
    val packageName: String,
    val appName: String,
    val durationMs: Long
)

data class UnlockSession(
    val id: String,
    val unlockTime: Long,
    val lockTime: Long,
    val durationMs: Long,
    val photoUri: String?,
    val isWrongPin: Boolean,
    val batteryPct: Int,
    val apps: List<AppUsageItem>
)

object GuardPrefs {
    private const val NAME = "maddy_guard_prefs"
    private fun p(c: Context) = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun isGuardEnabled(c: Context): Boolean = p(c).getBoolean("guard_enabled", false)
    fun setGuardEnabled(c: Context, v: Boolean) = p(c).edit().putBoolean("guard_enabled", v).apply()

    // Unlock Voice Greeting
    fun isVoiceEnabled(c: Context): Boolean = p(c).getBoolean("voice_enabled", true)
    fun setVoiceEnabled(c: Context, v: Boolean) = p(c).edit().putBoolean("voice_enabled", v).apply()

    fun isSmartTimeGreeting(c: Context): Boolean = p(c).getBoolean("smart_time_greeting", true)
    fun setSmartTimeGreeting(c: Context, v: Boolean) = p(c).edit().putBoolean("smart_time_greeting", v).apply()

    fun getVoiceMessage(c: Context): String =
        p(c).getString("voice_message", "Welcome Kaushik Sanghani") ?: "Welcome Kaushik Sanghani"
    fun setVoiceMessage(c: Context, msg: String) =
        p(c).edit().putString("voice_message", msg.ifBlank { "Welcome Kaushik Sanghani" }).apply()

    fun getOwnerName(c: Context): String =
        p(c).getString("owner_name", "Kaushik Sanghani") ?: "Kaushik Sanghani"

    fun isLowBatteryVoice(c: Context): Boolean = p(c).getBoolean("low_battery_voice", true)
    fun setLowBatteryVoice(c: Context, v: Boolean) = p(c).edit().putBoolean("low_battery_voice", v).apply()

    fun isRespectSilent(c: Context): Boolean = p(c).getBoolean("respect_silent", true)
    fun setRespectSilent(c: Context, v: Boolean) = p(c).edit().putBoolean("respect_silent", v).apply()

    // Battery Full Charge Alarm (Gujarati Female Voice)
    fun isBatteryFullEnabled(c: Context): Boolean = p(c).getBoolean("battery_full_enabled", true)
    fun setBatteryFullEnabled(c: Context, v: Boolean) = p(c).edit().putBoolean("battery_full_enabled", v).apply()

    fun getBatteryTargetPct(c: Context): Int = p(c).getInt("battery_target_pct", 100)
    fun setBatteryTargetPct(c: Context, pct: Int) = p(c).edit().putInt("battery_target_pct", pct).apply()

    // "both", "voice", "alarm"
    fun getBatteryAlertMode(c: Context): String = p(c).getString("battery_alert_mode", "both") ?: "both"
    fun setBatteryAlertMode(c: Context, mode: String) = p(c).edit().putString("battery_alert_mode", mode).apply()

    fun getBatteryFullText(c: Context): String =
        p(c).getString("battery_full_text", "કૌશિકભાઈ બેટરી ફૂલ થઈ ગઈ છે") ?: "કૌશિકભાઈ બેટરી ફૂલ થઈ ગઈ છે"
    fun setBatteryFullText(c: Context, txt: String) =
        p(c).edit().putString("battery_full_text", txt.ifBlank { "કૌશિકભાઈ બેટરી ફૂલ થઈ ગઈ છે" }).apply()

    // Wrong PIN Siren + Gujarati Female Voice
    fun getWrongPinLimit(c: Context): Int = p(c).getInt("wrong_pin_limit", 2)
    fun setWrongPinLimit(c: Context, lim: Int) = p(c).edit().putInt("wrong_pin_limit", lim).apply()

    fun isWrongPinSirenEnabled(c: Context): Boolean = p(c).getBoolean("wrong_pin_siren", true)
    fun setWrongPinSirenEnabled(c: Context, v: Boolean) = p(c).edit().putBoolean("wrong_pin_siren", v).apply()

    fun getWrongPinText(c: Context): String =
        p(c).getString("wrong_pin_text", "ભાઈ મોબાઈલ ખોલવાની ખોટી મહેનત નહીં કરો")
            ?: "ભાઈ મોબાઈલ ખોલવાની ખોટી મહેનત નહીં કરો"
    fun setWrongPinText(c: Context, txt: String) =
        p(c).edit().putString("wrong_pin_text", txt.ifBlank { "ભાઈ મોબાઈલ ખોલવાની ખોટી મહેનત નહીં કરો" }).apply()

    // Privacy, Stamp, PIN & Storage
    fun isPrivateVault(c: Context): Boolean = p(c).getBoolean("private_vault", false)
    fun setPrivateVault(c: Context, v: Boolean) = p(c).edit().putBoolean("private_vault", v).apply()

    fun isCctvStampEnabled(c: Context): Boolean = p(c).getBoolean("cctv_stamp", true)
    fun setCctvStampEnabled(c: Context, v: Boolean) = p(c).edit().putBoolean("cctv_stamp", v).apply()

    fun getAppPin(c: Context): String = p(c).getString("app_pin", "") ?: ""
    fun setAppPin(c: Context, pin: String) = p(c).edit().putString("app_pin", pin).apply()

    fun getAutoCleanDays(c: Context): Int = p(c).getInt("auto_clean_days", 15)
    fun setAutoCleanDays(c: Context, days: Int) = p(c).edit().putInt("auto_clean_days", days).apply()
}

object SessionStore {
    private const val FILE_NAME = "maddy_sessions.json"
    private val lock = Any()

    fun loadAll(c: Context): MutableList<UnlockSession> = synchronized(lock) {
        val f = File(c.filesDir, FILE_NAME)
        if (!f.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(f.readText())
            val out = mutableListOf<UnlockSession>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val appsArr = o.optJSONArray("apps") ?: JSONArray()
                val apps = mutableListOf<AppUsageItem>()
                for (j in 0 until appsArr.length()) {
                    val ao = appsArr.getJSONObject(j)
                    apps.add(
                        AppUsageItem(
                            packageName = ao.optString("pkg", ""),
                            appName = ao.optString("name", "App"),
                            durationMs = ao.optLong("ms", 0L)
                        )
                    )
                }
                out.add(
                    UnlockSession(
                        id = o.optString("id", System.currentTimeMillis().toString()),
                        unlockTime = o.optLong("unlockTime", 0L),
                        lockTime = o.optLong("lockTime", 0L),
                        durationMs = o.optLong("durationMs", 0L),
                        photoUri = o.optString("photoUri", "").ifBlank { null },
                        isWrongPin = o.optBoolean("isWrongPin", false),
                        batteryPct = o.optInt("batteryPct", -1),
                        apps = apps
                    )
                )
            }
            out.sortedByDescending { it.unlockTime }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun saveAllLocked(c: Context, list: List<UnlockSession>) {
        val arr = JSONArray()
        list.take(400).forEach { s ->
            val o = JSONObject()
            o.put("id", s.id)
            o.put("unlockTime", s.unlockTime)
            o.put("lockTime", s.lockTime)
            o.put("durationMs", s.durationMs)
            o.put("photoUri", s.photoUri ?: "")
            o.put("isWrongPin", s.isWrongPin)
            o.put("batteryPct", s.batteryPct)
            val appsArr = JSONArray()
            s.apps.forEach { a ->
                val ao = JSONObject()
                ao.put("pkg", a.packageName)
                ao.put("name", a.appName)
                ao.put("ms", a.durationMs)
                appsArr.put(ao)
            }
            o.put("apps", appsArr)
            arr.put(o)
        }
        File(c.filesDir, FILE_NAME).writeText(arr.toString())
    }

    fun upsert(c: Context, session: UnlockSession) = synchronized(lock) {
        val list = loadAll(c)
        val idx = list.indexOfFirst { it.id == session.id }
        if (idx >= 0) list[idx] = session else list.add(0, session)
        saveAllLocked(c, list)
    }

    fun deleteSession(c: Context, id: String, deletePhoto: Boolean = true) = synchronized(lock) {
        val list = loadAll(c)
        val item = list.find { it.id == id }
        if (item != null && deletePhoto && !item.photoUri.isNullOrBlank()) {
            deletePhotoQuietly(c, item.photoUri)
        }
        saveAllLocked(c, list.filter { it.id != id })
    }

    fun clearAll(c: Context, alertsOnly: Boolean = false) = synchronized(lock) {
        val list = loadAll(c)
        val toRemove = if (alertsOnly) list.filter { it.isWrongPin } else list
        toRemove.forEach { s ->
            if (!s.photoUri.isNullOrBlank()) deletePhotoQuietly(c, s.photoUri)
        }
        val keep = if (alertsOnly) list.filter { !it.isWrongPin } else emptyList()
        saveAllLocked(c, keep)
    }

    fun runAutoClean(c: Context) = synchronized(lock) {
        val days = GuardPrefs.getAutoCleanDays(c)
        if (days <= 0) return
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val list = loadAll(c)
        val keep = mutableListOf<UnlockSession>()
        var changed = false
        for (s in list) {
            if (!s.isWrongPin && s.unlockTime < cutoff) {
                if (!s.photoUri.isNullOrBlank()) deletePhotoQuietly(c, s.photoUri)
                changed = true
            } else {
                keep.add(s)
            }
        }
        if (changed) saveAllLocked(c, keep)
    }

    private fun deletePhotoQuietly(c: Context, uriStr: String) {
        try {
            if (uriStr.startsWith("content://")) {
                c.contentResolver.delete(Uri.parse(uriStr), null, null)
            } else {
                val f = File(uriStr)
                if (f.exists()) f.delete()
            }
        } catch (_: Exception) {}
    }

    fun startOfTodayMs(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    // Returns list of 7 pairs: (DayLabel e.g. "Mon", unlockCount) oldest -> today
    fun getLast7DaysCounts(all: List<UnlockSession>): List<Pair<String, Int>> {
        val labels = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val todayStart = cal.timeInMillis

        val out = mutableListOf<Pair<String, Int>>()
        for (i in 6 downTo 0) {
            val dayStart = todayStart - i * 86_400_000L
            val dayEnd = dayStart + 86_400_000L
            val c = Calendar.getInstance().apply { timeInMillis = dayStart }
            val lbl = if (i == 0) "Today" else labels[c.get(Calendar.DAY_OF_WEEK) - 1]
            val cnt = all.count { !it.isWrongPin && it.unlockTime in dayStart until dayEnd }
            out.add(lbl to cnt)
        }
        return out
    }

    fun getTopAppsLast7Days(all: List<UnlockSession>): List<Pair<String, Long>> {
        val cutoff = startOfTodayMs() - 6 * 86_400_000L
        val map = HashMap<String, Long>()
        all.filter { it.unlockTime >= cutoff }.forEach { s ->
            s.apps.forEach { a ->
                map[a.appName] = (map[a.appName] ?: 0L) + a.durationMs
            }
        }
        return map.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value }
    }
}
