package com.muort.localbotapi.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.muort.localbotapi.config.ConfigStore

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val config = ConfigStore(context).load()
        if (!config.autoStart || !config.hasCredentials || config.chatId.isBlank()) return

        try {
            val serviceIntent = Intent(context, BotService::class.java)
                .setAction(BotService.ACTION_START)
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (e: Exception) {
            Log.w("BootReceiver", "Cannot start bot service: ${e.message}")
        }
    }
}
