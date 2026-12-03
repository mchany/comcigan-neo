package io.github.mchany.comciganneo.notifications

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.*
import kotlinx.coroutines.*

/** Persist one dispatch request per minute. Fan-out and network access run outside the broadcast. */
class DailyAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val dispatch = action == "${context.packageName}.daily.minute"
        if (!dispatch && action !in systemActions) return
        val minutes = intent.getIntExtra("minutes", -1)
        val date = intent.getStringExtra("date")
        if (dispatch && (date == null || minutes !in 0..1439)) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(8_000) {
                    val builder = OneTimeWorkRequestBuilder<DailyNotificationWorker>()
                        .setInputData(workDataOf("operation" to if (dispatch) "dispatch" else "synchronize",
                            "minutes" to minutes, "date" to date, "clockChanged" to (action == Intent.ACTION_TIME_CHANGED)))
                    if (Build.VERSION.SDK_INT >= 31) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    val name = if (dispatch) "daily-minute-$date-$minutes" else "daily-sync-$action"
                    WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, builder.build()).await()
                }
            } catch (e: Exception) {
                Log.w("DailyAlarmReceiver", "Could not persist notification dispatch", e)
            } finally {
                result.finish()
            }
        }
    }

    private companion object {
        val systemActions = buildSet {
            add(Intent.ACTION_BOOT_COMPLETED)
            add(Intent.ACTION_MY_PACKAGE_REPLACED)
            add(Intent.ACTION_TIME_CHANGED)
            add(Intent.ACTION_TIMEZONE_CHANGED)
            if (Build.VERSION.SDK_INT >= 31) add(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
        }
    }
}
