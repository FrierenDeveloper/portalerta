package cl.portaalerta

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import cl.portaalerta.data.AppDatabase
import cl.portaalerta.data.AppSettings
import cl.portaalerta.data.Contact
import cl.portaalerta.data.Dates
import cl.portaalerta.data.Followup
import cl.portaalerta.data.FollowupStatus
import cl.portaalerta.data.Templates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

const val EXTRA_FOLLOWUP_ID = "followup_id"
const val EXTRA_CLIENT_ID = "client_id"
const val EXTRA_DIGEST = "digest"
/** Día (epoch day) para el que se programó la alarma: el modo no molestar se decide con este día, no con el de entrega. */
const val EXTRA_DAY = "scheduled_day"

/** Programa dos alarmas por recordatorio: "aviso previo" (leadDays antes) y "día del vencimiento". */
object Scheduler {
    private const val KIND_LEAD = 0
    private const val KIND_DUE = 1

    private fun alarmManager(ctx: Context) = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun pendingIntent(ctx: Context, followupId: Long, kind: Int, create: Boolean, day: Long = -1L): PendingIntent? {
        val intent = Intent(ctx, AlarmReceiver::class.java).putExtra(EXTRA_FOLLOWUP_ID, followupId).putExtra(EXTRA_DAY, day)
        val flags = PendingIntent.FLAG_IMMUTABLE or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(ctx, (followupId * 2 + kind).toInt(), intent, flags)
    }

    fun cancel(ctx: Context, followupId: Long) {
        val am = alarmManager(ctx)
        for (kind in listOf(KIND_LEAD, KIND_DUE)) {
            pendingIntent(ctx, followupId, kind, create = false)?.let {
                am.cancel(it)
                it.cancel()
            }
        }
    }

    fun schedule(ctx: Context, f: Followup) {
        cancel(ctx, f.id)
        if (f.status != FollowupStatus.OPEN) return
        val hour = AppSettings(ctx).notifyHour
        val due = LocalDate.ofEpochDay(f.dueDate)
        if (f.leadDays > 0) {
            setAt(ctx, f.id, KIND_LEAD, millis(due.minusDays(f.leadDays.toLong()), hour))
        }
        setAt(ctx, f.id, KIND_DUE, millis(due, hour))
    }

    suspend fun rescheduleAll(ctx: Context) {
        AppDatabase.get(ctx).dao().openFollowupsNow().forEach { schedule(ctx, it) }
        scheduleDigest(ctx)
    }

    private fun millis(date: LocalDate, hour: Int): Long =
        date.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun setAt(ctx: Context, followupId: Long, kind: Int, atMillis: Long) {
        if (atMillis <= System.currentTimeMillis()) return
        val day = java.time.Instant.ofEpochMilli(atMillis).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
        val pi = pendingIntent(ctx, followupId, kind, create = true, day = day) ?: return
        arm(ctx, pi, atMillis)
    }

    /** true si el sistema deja programar alarmas exactas (en Android 12+ depende de un permiso especial). */
    fun canExact(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager(ctx).canScheduleExactAlarms()

    /** Pantalla del sistema para permitir alarmas exactas a esta app (null antes de Android 12). */
    fun exactAlarmSettings(ctx: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName))
        } else {
            null
        }

    /**
     * Las alarmas se programan como "alarma de reloj" (setAlarmClock): Android las trata como una alarma que la persona
     * espera, así que suenan a su hora incluso en modo ahorro de batería y con el teléfono en reposo profundo (Doze).
     * Es una alarma exacta: en Android 12+ necesita el permiso de alarmas exactas (USE_EXACT_ALARM en 13+, que se
     * concede al instalar; SCHEDULE_EXACT_ALARM en 12, que se puede quitar). Sin permiso se usa una alarma normal,
     * que puede llegar con atraso; la agenda muestra un aviso para activarlo y AlarmCatchUp cubre lo que falte.
     */
    private fun arm(ctx: Context, pi: PendingIntent, atMillis: Long) {
        val am = alarmManager(ctx)
        val show = PendingIntent.getActivity(
            ctx, SHOW_CODE,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (!canExact(ctx)) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            return
        }
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(atMillis, show), pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
        }
    }

    /** Aviso diario (30 min después de la hora de alarma) si quedan recordatorios atrasados sin actualizar. */
    fun scheduleDigest(ctx: Context) {
        val hour = AppSettings(ctx).notifyHour
        var at = LocalDate.now().atTime(hour, 30)
        if (!at.isAfter(LocalDateTime.now())) at = at.plusDays(1)
        val intent = Intent(ctx, AlarmReceiver::class.java).putExtra(EXTRA_DIGEST, true).putExtra(EXTRA_DAY, at.toLocalDate().toEpochDay())
        val pi = PendingIntent.getBroadcast(
            ctx, DIGEST_CODE, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        arm(ctx, pi, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    }

    private const val DIGEST_CODE = Int.MAX_VALUE - 1
    private const val SHOW_CODE = Int.MAX_VALUE - 2
}

object Notifier {
    private const val LOUD = "recordatorios"
    private const val QUIET = "recordatorios_silenciosos"

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(LOUD) == null) {
            nm.createNotificationChannel(
                NotificationChannel(LOUD, "Recordatorios de clientes", NotificationManager.IMPORTANCE_HIGH)
                    .apply { lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE },
            )
        }
        if (nm.getNotificationChannel(QUIET) == null) {
            // Modo no molestar: aparece en la barra de notificaciones, sin sonido, vibración ni ventana emergente.
            nm.createNotificationChannel(
                NotificationChannel(QUIET, "Recordatorios (sin sonido, días libres)", NotificationManager.IMPORTANCE_LOW)
                    .apply { lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE },
            )
        }
    }

    /** El canal con sonido, o el silencioso si hoy es un día libre del modo no molestar. */
    private fun channelFor(ctx: Context, day: Long): String {
        val date = if (day >= 0) LocalDate.ofEpochDay(day) else LocalDate.now()
        return if (AppSettings(ctx).isQuietToday(date)) QUIET else LOUD
    }

    private fun priorityFor(channel: String) =
        if (channel == QUIET) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH

    /** Lo que se ve con el teléfono bloqueado: sin nombres de clientes. */
    private fun publicVersion(ctx: Context, channel: String) = NotificationCompat.Builder(ctx, channel)
        .setSmallIcon(R.drawable.ic_bell)
        .setContentTitle("PortaAlerta")
        .setContentText("Tienes un recordatorio")
        .build()

    private fun canNotify(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** Resumen diario: cuántos recordatorios siguen abiertos después de su fecha. */
    @SuppressLint("MissingPermission") // canNotify() comprueba POST_NOTIFICATIONS
    suspend fun notifyDigest(ctx: Context, day: Long = -1L) {
        val today = LocalDate.now().toEpochDay()
        val overdue = AppDatabase.get(ctx).dao().openFollowupsNow().count { it.dueDate < today }
        if (overdue == 0 || !canNotify(ctx)) return
        ensureChannel(ctx)
        val channel = channelFor(ctx, day)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = if (overdue == 1) "Tienes 1 recordatorio atrasado" else "Tienes $overdue recordatorios atrasados"
        val notification = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_bell)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(ctx, channel))
            .setContentTitle(title)
            .setContentText("Márcalos como hechos o cambia la fecha para dejar el estado al día.")
            .setPriority(priorityFor(channel))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        NotificationManagerCompat.from(ctx).notify(0, notification)
    }

    @SuppressLint("MissingPermission") // canNotify() comprueba POST_NOTIFICATIONS
    suspend fun notifyFollowup(ctx: Context, followupId: Long, day: Long = -1L) {
        val dao = AppDatabase.get(ctx).dao()
        val f = dao.followup(followupId) ?: return
        if (f.status != FollowupStatus.OPEN) return
        val client = dao.client(f.clientId) ?: return
        if (!canNotify(ctx)) return
        ensureChannel(ctx)
        val channel = channelFor(ctx, day)

        val settings = AppSettings(ctx)
        val locked = settings.lockEnabled
        val days = Dates.daysUntil(f.dueDate)
        val whenText = when {
            days > 0 -> "Disponible en $days días (${Dates.format(f.dueDate)})"
            days == 0L -> "¡Es hoy!"
            else -> "Vencido ${Dates.relative(days)}"
        }
        val message = Templates.messageFor(f, client, settings)
        val immutableUpdate = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val base = (f.id * 10).toInt()

        val open = PendingIntent.getActivity(
            ctx, base,
            Intent(ctx, MainActivity::class.java)
                .putExtra(EXTRA_CLIENT_ID, client.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            immutableUpdate,
        )
        val whatsapp = PendingIntent.getActivity(
            ctx, base + 1,
            Contact.whatsappIntent(client.phone, message, settings.countryCode),
            immutableUpdate,
        )
        val call = PendingIntent.getActivity(ctx, base + 2, Contact.dialIntent(client.phone), immutableUpdate)

        val notification = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_bell)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(ctx, channel))
            .setContentTitle(if (locked) "PortaAlerta" else "${client.name} · ${f.type.label}")
            .setContentText(if (locked) "Tienes un recordatorio" else whenText)
            .setStyle(if (locked) null else NotificationCompat.BigTextStyle().bigText("$whenText\n${f.detail}".trim()))
            .setPriority(priorityFor(channel))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .apply {
                // Con el bloqueo de la app activo no se ofrecen atajos que se salten la huella, el patrón o el PIN.
                if (!locked) {
                    addAction(0, "WhatsApp", whatsapp)
                    addAction(0, "Llamar", call)
                }
            }
            .build()

        NotificationManagerCompat.from(ctx).notify(f.id.toInt(), notification)
        NotifyLog.mark(ctx, f.id, if (day >= 0) day else LocalDate.now().toEpochDay())
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_FOLLOWUP_ID, -1L)
        val digest = intent.getBooleanExtra(EXTRA_DIGEST, false)
        if (id < 0 && !digest) return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val day = intent.getLongExtra(EXTRA_DAY, -1L)
                if (digest) {
                    CatchUp.run(app)
                    Notifier.notifyDigest(app, day)
                    Scheduler.scheduleDigest(app)
                } else {
                    Notifier.notifyFollowup(app, id, day)
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Re-programa las alarmas tras reiniciar el teléfono, actualizar la app o cambiar la hora/zona. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Scheduler.rescheduleAll(app)
                CatchUp.run(app)
            } finally {
                pending.finish()
            }
        }
    }
}
