package com.agydroid.app.wakeword

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.agydroid.app.AgyDroidApplication

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as AgyDroidApplication
        val cfg = app.container.configStore.config.value
        if (cfg.wakeWordEnabled && cfg.autoStartOnBoot) {
            JarvisWakeWordService.start(context)
        }
    }
}
