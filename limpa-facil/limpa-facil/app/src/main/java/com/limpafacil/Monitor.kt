package com.limpafacil

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import kotlin.concurrent.thread

class MonitorJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        thread {
            try {
                Monitor.check(applicationContext)
            } catch (e: Exception) {
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}

object Monitor {
    private const val CHANNEL = "limpa_facil_alertas"
    private const val JOB_ID = 42
    private const val PREFS = "monitor"

    fun isOn(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)

    private fun setOn(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
    }

    fun start(ctx: Context) {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, MonitorJob::class.java))
            .setPeriodic(15 * 60 * 1000L)
            .setPersisted(true)
            .build()
        js.schedule(job)
        setOn(ctx, true)
    }

    fun stop(ctx: Context) {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        js.cancel(JOB_ID)
        setOn(ctx, false)
    }

    fun check(ctx: Context) {
        val msgs = mutableListOf<String>()

        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (b != null) {
            val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
            val charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (temp >= 42.0) msgs.add("Bateria quente: ${"%.1f".format(temp)} °C. Feche apps pesados ou deixe o celular descansar.")
            if (level in 0..15 && !charging) msgs.add("Bateria baixa: $level%.")
        }

        val stat = StatFs(Environment.getDataDirectory().path)
        val freePct = stat.availableBytes * 100 / stat.totalBytes
        if (freePct < 10) msgs.add("Pouco espaço livre: só $freePct% restante. Abra o app e faça uma limpeza.")

        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val known = HashSet(prefs.getStringSet("known", emptySet()) ?: emptySet())
        val apps = Scanner.listApps(ctx).filter { !it.system }
        val current = apps.map { it.pkg }.toSet()
        if (known.isNotEmpty()) {
            for (a in apps) {
                if (a.pkg !in known) {
                    val why = if (a.reasons.isEmpty()) "sem sinais de risco" else a.reasons.joinToString("; ")
                    msgs.add("Novo app instalado: ${a.label} ($why).")
                }
            }
        }
        prefs.edit().putStringSet("known", current).apply()

        if (msgs.isEmpty()) return

        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Alertas do Limpa Fácil", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Limpa Fácil")
            .setContentText(msgs[0])
            .setStyle(Notification.BigTextStyle().bigText(msgs.joinToString("\n")))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(1, n)
    }
}
