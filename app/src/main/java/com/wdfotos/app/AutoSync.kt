package com.wdfotos.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

// Sincronización automática real sin librerías: JobScheduler del
// sistema (persistente tras reiniciar) sube las fotos nuevas a la
// nube seleccionada (Telegram o WebDAV), con condiciones de Wi-Fi y
// carga si Ángel las activa. También se ejecuta al abrir la app si
// toca por intervalo.
object AutoSync {

    private const val JOB_ID = 6001
    private const val PREFS = "wdfotos"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean("autoSync", false)

    fun wifiOnly(context: Context): Boolean =
        prefs(context).getBoolean("autoSyncWifi", true)

    fun chargingOnly(context: Context): Boolean =
        prefs(context).getBoolean("autoSyncCharging", false)

    fun intervalHours(context: Context): Int =
        prefs(context).getInt("autoSyncHours", 6).coerceIn(1, 48)

    fun lastRun(context: Context): Long =
        prefs(context).getLong("autoSyncLast", 0L)

    fun lastResult(context: Context): String =
        prefs(context).getString("autoSyncResult", "") ?: ""

    fun save(
        context: Context, enabled: Boolean, wifiOnly: Boolean,
        chargingOnly: Boolean, hours: Int
    ) {
        prefs(context).edit()
            .putBoolean("autoSync", enabled)
            .putBoolean("autoSyncWifi", wifiOnly)
            .putBoolean("autoSyncCharging", chargingOnly)
            .putInt("autoSyncHours", hours.coerceIn(1, 48))
            .apply()
        if (enabled) schedule(context) else cancel(context)
    }

    fun schedule(context: Context) {
        if (!enabled(context)) return
        val scheduler =
            context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        val builder = JobInfo.Builder(
            JOB_ID,
            ComponentName(context, AutoSyncJobService::class.java)
        )
            .setPeriodic(intervalHours(context) * 3600_000L)
            .setPersisted(true)
            .setRequiresBatteryNotLow(true)
        if (wifiOnly(context)) {
            builder.setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
        } else {
            builder.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        }
        if (chargingOnly(context)) builder.setRequiresCharging(true)
        scheduler.schedule(builder.build())
    }

    fun cancel(context: Context) {
        val scheduler =
            context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        scheduler.cancel(JOB_ID)
    }

    fun due(context: Context): Boolean {
        if (!enabled(context)) return false
        val last = lastRun(context)
        return last == 0L ||
            System.currentTimeMillis() - last >= intervalHours(context) * 3600_000L
    }

    private fun conditionsMet(context: Context): Boolean {
        if (wifiOnly(context)) {
            val cm = context.getSystemService(
                Context.CONNECTIVITY_SERVICE
            ) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            if (!wifi) return false
        }
        if (chargingOnly(context)) {
            val status = context.registerReceiver(
                null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            if (!charging) return false
        }
        return true
    }

    // Ejecuta una pasada completa. Devuelve un resumen para Ajustes.
    fun run(context: Context): String {
        val app = context.applicationContext
        if (!conditionsMet(app)) return "Condiciones no cumplidas (Wi-Fi/carga)"
        val storages = CloudStorages.load(app)
        val selected = CloudStorages.selected(app, storages)
            ?: return "Sin nube seleccionada"
        val items = try {
            MediaRepository.load(app)
        } catch (e: Exception) {
            return "Sin permiso de fotos: ${e.message}"
        }
        val summary = try {
            if (selected.isTelegram) {
                if (TelegramSettings.clientConfigured(app)) TdTelegram.start(app)
                val result = TelegramService.uploadItems(app, items, true) { _, _, _ -> }
                "Telegram: ${result.uploaded} subidas, ${result.skipped} ya estaban, " +
                    "${result.failed} fallos"
            } else {
                val result = WebDavService.uploadItems(app, selected, items, true) { _, _ -> }
                "${selected.name}: ${result.uploaded} subidas, " +
                    "${result.skipped} ya estaban, ${result.failed} fallos"
            }
        } catch (e: Exception) {
            "Error: ${e.message ?: e.toString()}"
        }
        try {
            WebDavService.syncReplicaQuietly(app)
        } catch (e: Exception) {
        }
        prefs(app).edit()
            .putLong("autoSyncLast", System.currentTimeMillis())
            .putString("autoSyncResult", summary)
            .apply()
        return summary
    }

    fun runIfDueAsync(context: Context) {
        if (!due(context)) return
        val app = context.applicationContext
        Executors.newSingleThreadExecutor().execute {
            try {
                run(app)
            } catch (e: Exception) {
            }
        }
    }

    fun lastText(context: Context): String {
        val last = lastRun(context)
        if (last == 0L) return context.getString(R.string.auto_sync_never)
        val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
            .format(Date(last))
        val result = lastResult(context)
        return if (result.isEmpty()) date else "$date · $result"
    }
}

class AutoSyncJobService : JobService() {

    @Volatile
    private var running = false

    override fun onStartJob(params: JobParameters?): Boolean {
        running = true
        Executors.newSingleThreadExecutor().execute {
            try {
                AutoSync.run(applicationContext)
            } catch (e: Exception) {
            }
            running = false
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = running
}
