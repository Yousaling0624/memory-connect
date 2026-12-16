package com.memory.connect.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.memory.connect.data.AppPreferences

class SyncBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val preferences = AppPreferences(context)
        val config = preferences.syncConfig
        if (config.enabled) {
            MemorySyncScheduler.apply(context, config)
        }
    }
}
