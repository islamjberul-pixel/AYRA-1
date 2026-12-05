package com.example.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.local.LocalDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            return
        }
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = LocalDatabase.getInstance(context)
                val manager = ReminderManager(context)
                val active = db.reminderDao().getActiveFutureReminders(System.currentTimeMillis())
                active.forEach { reminder ->
                    manager.scheduleReminder(reminder)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
