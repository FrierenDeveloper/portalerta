package cl.portaalerta

import android.content.Context
import cl.portaalerta.data.AppDatabase
import cl.portaalerta.data.AppSettings
import cl.portaalerta.data.Followup
import cl.portaalerta.data.FollowupStatus
import java.time.LocalDate
import java.time.LocalTime

/** Registro de los avisos ya emitidos (por recordatorio y día), para no repetirlos al recuperar uno perdido. */
object NotifyLog {
    private const val PREFS = "notified"
    private const val KEEP_DAYS = 45

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun key(followupId: Long, day: Long) = "f$followupId:$day"

    fun mark(ctx: Context, followupId: Long, day: Long) {
        val p = prefs(ctx)
        val limit = LocalDate.now().toEpochDay() - KEEP_DAYS
        val edit = p.edit().putBoolean(key(followupId, day), true)
        // Se borran los registros viejos para que el archivo no crezca.
        p.all.keys.filter { it.substringAfter(':', "0").toLongOrNull()?.let { d -> d < limit } == true }.forEach { edit.remove(it) }
        edit.apply()
    }

    fun was(ctx: Context, followupId: Long, day: Long): Boolean = prefs(ctx).getBoolean(key(followupId, day), false)
}

/**
 * Red de seguridad de las alarmas: si el aviso de HOY no llegó (teléfono apagado a la hora, ahorro de batería agresivo,
 * una marca que cerró la app), se emite apenas la app vuelve a ejecutarse ese mismo día.
 */
object CatchUp {
    /** Margen para no chocar con la alarma normal que está por sonar. */
    private const val GRACE_MINUTES = 2L

    /** Recordatorios abiertos cuyo aviso de hoy (previo o del vencimiento) ya debió sonar y no consta como emitido. */
    fun pending(
        open: List<Followup>,
        today: LocalDate,
        now: LocalTime,
        hour: Int,
        wasNotified: (Long, Long) -> Boolean,
    ): List<Followup> {
        if (now.isBefore(LocalTime.of(hour, 0).plusMinutes(GRACE_MINUTES))) return emptyList()
        val day = today.toEpochDay()
        return open.filter { f ->
            f.status == FollowupStatus.OPEN &&
                (f.dueDate == day || (f.leadDays > 0 && f.dueDate - f.leadDays == day)) &&
                !wasNotified(f.id, day)
        }
    }

    suspend fun run(ctx: Context) {
        val app = ctx.applicationContext
        val settings = AppSettings(app)
        val today = LocalDate.now()
        val open = AppDatabase.get(app).dao().openFollowupsNow()
        pending(open, today, LocalTime.now(), settings.notifyHour) { id, day -> NotifyLog.was(app, id, day) }
            .forEach { Notifier.notifyFollowup(app, it.id, today.toEpochDay()) }
    }
}
