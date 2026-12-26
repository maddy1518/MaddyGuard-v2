package com.maddyguard.app

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class GuardAdminReceiver : DeviceAdminReceiver() {
    override fun onPasswordFailed(context: Context, intent: Intent) {
        super.onPasswordFailed(context, intent)
        if (!GuardPrefs.isGuardEnabled(context)) return
        try {
            val svc = Intent(context, GuardService::class.java).apply {
                action = GuardService.ACTION_WRONG_PIN
            }
            ContextCompat.startForegroundService(context, svc)
        } catch (_: Exception) {}
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && GuardPrefs.isGuardEnabled(context)) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, GuardService::class.java))
            } catch (_: Exception) {}
        }
    }
}
