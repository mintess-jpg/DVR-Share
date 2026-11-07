package com.mintess.dvr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED || action == "android.intent.action.QUICKBOOT_POWERON") {
            if (Prefs(context).startOnBoot) {
                try {
                    ServerService.start(context)
                } catch (_: Exception) {
                }
            }
        }
    }
}
