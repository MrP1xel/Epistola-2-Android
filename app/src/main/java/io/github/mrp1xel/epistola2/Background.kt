package io.github.mrp1xel.epistola2

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.mrp1xel.epistola2.core.Link
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Relève quand l'application n'est pas à l'écran. */
object Background {
    /** `auto` : toutes les 15 minutes environ. `now` : connexion maintenue. `off` : seulement à l'écran. */
    fun mode() = Mailbox.core.setting("background", "auto")

    fun plan(context: Context) {
        if (App.testing) return
        val work = WorkManager.getInstance(context)
        val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val mode = mode()
        val accounts = Mailbox.core.navigation(0).accounts.isNotEmpty()
        if (accounts && mode != "off") {
            work.enqueueUniquePeriodicWork("releve", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build())
        } else {
            work.cancelUniqueWork("releve")
        }
        // Un envoi programmé, un rappel ou une action en attente part même sans relève régulière.
        val next = if (accounts) Mailbox.core.nextWake() else 0
        if (next > 0) {
            val wait = (next - System.currentTimeMillis() / 1000).coerceAtLeast(0)
            work.enqueueUniqueWork("reveil", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(wait, TimeUnit.SECONDS).setConstraints(online).build())
        } else {
            work.cancelUniqueWork("reveil")
        }
    }

    /** Démarre ou arrête la surveillance immédiate, selon le réglage. Seulement depuis l'écran. */
    fun watch(context: Context) {
        if (App.testing) return
        val i = Intent(context, WatchService::class.java)
        if (mode() == "now") runCatching { ContextCompat.startForegroundService(context, i) } else context.stopService(i)
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val core = Mailbox.core
        val who = "tâche $id"
        try {
            val due = core.wakeReminders()
            if (due.isNotEmpty()) Notices.arrived(applicationContext, due, reminder = true)
            val accounts = core.navigation(0).accounts.map { it.id }
            if (accounts.isEmpty()) return Result.success()
            Mailbox.hold(who)
            core.syncNow()
            // Une relève prend quelques secondes ; Android accorde dix minutes au plus.
            withTimeoutOrNull(8 * 60_000L) {
                Mailbox.links.first { l -> accounts.all { l[it]?.first in SETTLED } }
                // La file d'envoi se vide après la connexion.
                withTimeoutOrNull(60_000) {
                    while (core.nextWake().let { it > 0 && it <= System.currentTimeMillis() / 1000 }) delay(1000)
                }
                delay(1500)
            }
            return Result.success()
        } catch (e: io.github.mrp1xel.epistola2.core.Failure) {
            return Result.retry()
        } finally {
            Mailbox.release(who)
            // Se replanifier depuis soi-même annulerait cette tâche avant sa fin.
            if (!Mailbox.visible) Mailbox.scope.launch {
                delay(2000)
                Background.plan(applicationContext)
            }
        }
    }

    private companion object {
        val SETTLED = setOf(Link.CONNECTED, Link.OFFLINE, Link.AUTH_ERROR)
    }
}

/** Garde la connexion ouverte pour annoncer les mails dès leur arrivée. */
class WatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, 2, notice(), type)
        scope.launch {
            Mailbox.hold("surveillance")
            while (isActive) {
                val due = runCatching { Mailbox.core.wakeReminders() }.getOrDefault(emptyList())
                if (due.isNotEmpty()) Notices.arrived(this@WatchService, due, reminder = true)
                delay(60_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        scope.cancel()
        Mailbox.scope.launch { Mailbox.release("surveillance") }
        super.onDestroy()
    }

    private fun notice(): Notification = NotificationCompat.Builder(this, Notices.WATCH)
        .setSmallIcon(R.drawable.ic_unread_mail)
        .setContentTitle("Epistola attend tes mails")
        .setContentText("Se change dans Réglages, « En arrière-plan »")
        .setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()
}
