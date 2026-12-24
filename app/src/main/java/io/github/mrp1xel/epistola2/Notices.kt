package io.github.mrp1xel.epistola2

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Annonces de nouveaux mails, retirées dès que le mail est lu ici ou ailleurs. */
object Notices {
    const val MAIL = "mail"
    const val WATCH = "surveillance"
    private const val GROUP = "mails"
    private const val SUMMARY = 1
    private const val TAG = "message"

    fun channels(context: Context) {
        val m = context.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(MAIL, "Nouveaux mails", NotificationManager.IMPORTANCE_HIGH).apply { setShowBadge(true) })
        m.createNotificationChannel(NotificationChannel(WATCH, "Surveillance immédiate", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
    }

    fun allowed(context: Context) =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // Vérifiée par `allowed`.
    fun arrived(context: Context, ids: List<Long>, reminder: Boolean) {
        if (!allowed(context)) return
        val notices = runCatching { Mailbox.core.notices(ids, reminder) }.getOrDefault(emptyList())
        if (notices.isEmpty()) return
        val m = NotificationManagerCompat.from(context)
        for (n in notices.takeLast(10)) {
            val text = if (n.snippet.isBlank()) n.subject else "${n.subject}\n${n.snippet}"
            m.notify(
                TAG, n.id.toInt(),
                NotificationCompat.Builder(context, MAIL)
                    .setSmallIcon(R.drawable.ic_unread_mail)
                    .setColor(0xFFB3312A.toInt())
                    .setContentTitle(if (reminder) "Rappel · ${n.who}" else n.who)
                    .setContentText(n.subject)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setCategory(NotificationCompat.CATEGORY_EMAIL)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setGroup(GROUP)
                    .setAutoCancel(true)
                    .setContentIntent(open(context, n.id))
                    .build(),
            )
        }
        summary(context)
    }

    @SuppressLint("MissingPermission")
    private fun summary(context: Context) {
        val m = NotificationManagerCompat.from(context)
        val count = shown(context).size
        if (count == 0) return m.cancel(SUMMARY)
        if (!allowed(context)) return
        m.notify(
            SUMMARY,
            NotificationCompat.Builder(context, MAIL)
                .setSmallIcon(R.drawable.ic_unread_mail)
                .setColor(0xFFB3312A.toInt())
                .setContentTitle(if (count > 1) "$count nouveaux mails" else "Nouveau mail")
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setNumber(count)
                .setAutoCancel(true)
                .setContentIntent(open(context, 0))
                .build(),
        )
    }

    private fun shown(context: Context) =
        context.getSystemService(NotificationManager::class.java).activeNotifications.filter { it.tag == TAG }.map { it.id.toLong() }

    private val tidying = AtomicBoolean()

    /** Retire ce qui a été lu. Groupé : la synchro peut annoncer cent changements d'affilée. */
    fun tidy(context: Context) {
        if (!tidying.compareAndSet(false, true)) return
        Mailbox.scope.launch {
            delay(700)
            tidying.set(false)
            val shown = shown(context).ifEmpty { return@launch }
            val gone = shown - Mailbox.core.stillUnread(shown).toSet()
            gone.forEach { NotificationManagerCompat.from(context).cancel(TAG, it.toInt()) }
            if (gone.isNotEmpty()) {
                delay(300)
                summary(context)
            }
        }
    }

    private fun open(context: Context, id: Long): PendingIntent {
        val i = Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN).putExtra(MainActivity.MESSAGE, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, id.toInt(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
