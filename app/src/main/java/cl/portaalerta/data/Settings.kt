package cl.portaalerta.data

import android.content.Context
import org.json.JSONObject

object DefaultTemplates {
    const val PORTABILITY =
        "Hola {nombre} 👋, soy {vendedor} de {tienda}. Ya cumpliste el plazo y puedes portarte a WOM " +
            "conservando tu mismo número 📲. ¿Te muestro las opciones de planes que tenemos hoy?"

    const val INSURANCE =
        "Hola {nombre} 👋, te escribe {vendedor} de {tienda}. Se está cumpliendo el plazo para el seguro " +
            "de tu equipo {detalle} 🛡️. ¿Lo revisamos hoy?"

    fun forType(type: FollowupType) = when (type) {
        FollowupType.PORTABILITY -> PORTABILITY
        FollowupType.INSURANCE -> INSURANCE
    }
}

/** Preferencias simples de la app (SharedPreferences). */
class AppSettings(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun str(key: String, def: String) = p.getString(key, def) ?: def

    var sellerName: String
        get() = str("seller", "")
        set(v) = p.edit().putString("seller", v).apply()

    var storeName: String
        get() = str("store", "")
        set(v) = p.edit().putString("store", v).apply()

    /** Código de país sin "+" para armar los links de WhatsApp (Chile = 56). */
    var countryCode: String
        get() = str("cc", "56")
        set(v) = p.edit().putString("cc", v.filter { it.isDigit() }.ifEmpty { "56" }).apply()

    /** Hora del día (0-23) a la que suenan las alarmas. */
    var notifyHour: Int
        get() = p.getInt("hour", 9)
        set(v) = p.edit().putInt("hour", v.coerceIn(0, 23)).apply()

    /** Meta de cierres (portabilidades + seguros) por mes, para el resumen. */
    var monthlyGoal: Int
        get() = p.getInt("goal", 15)
        set(v) = p.edit().putInt("goal", v.coerceIn(1, 500)).apply()

    fun leadDays(type: FollowupType): Int = p.getInt("lead_${type.name}", type.defaultLeadDays)
    fun setLeadDays(type: FollowupType, days: Int) =
        p.edit().putInt("lead_${type.name}", days.coerceIn(0, 60)).apply()

    fun months(type: FollowupType): Int = p.getInt("months_${type.name}", type.defaultMonths)
    fun setMonths(type: FollowupType, months: Int) =
        p.edit().putInt("months_${type.name}", months.coerceIn(1, 36)).apply()

    /** Bloqueo de la app con la huella, el patrón o el PIN del teléfono. No viaja en el respaldo. */
    var lockEnabled: Boolean
        get() = p.getBoolean("lock", false)
        set(v) = p.edit().putBoolean("lock", v).apply()

    /** Modo no molestar: días de la semana (1 = lunes ... 7 = domingo) en que los avisos llegan sin sonido. */
    var quietEnabled: Boolean
        get() = p.getBoolean("quiet", false)
        set(v) = p.edit().putBoolean("quiet", v).apply()

    var quietDays: Set<Int>
        get() = (p.getInt("quiet_days", 0)).let { mask -> (1..7).filter { mask and (1 shl (it - 1)) != 0 }.toSet() }
        set(v) = p.edit().putInt("quiet_days", v.filter { it in 1..7 }.fold(0) { acc, d -> acc or (1 shl (d - 1)) }).apply()

    /** True si hoy es un día en que los avisos deben llegar sin sonido. */
    fun isQuietToday(today: java.time.LocalDate = java.time.LocalDate.now()): Boolean =
        quietEnabled && today.dayOfWeek.value in quietDays

    /** Quién es el responsable de los datos y cómo contactarlo (se muestra en el aviso de privacidad). */
    var responsibleName: String
        get() = str("resp_name", "")
        set(v) = p.edit().putString("resp_name", v).apply()

    var responsibleContact: String
        get() = str("resp_contact", "")
        set(v) = p.edit().putString("resp_contact", v).apply()

    /** Meses sin actividad tras los que se ofrece borrar a un cliente (política de retención). */
    var retentionMonths: Int
        get() = p.getInt("retention", 24)
        set(v) = p.edit().putInt("retention", v.coerceIn(6, 120)).apply()

    /** Ajustes que viajan en el respaldo (nombre, tienda, plazos, plantillas...). */
    fun toJson(): JSONObject = JSONObject()
        .put("seller", sellerName).put("store", storeName).put("cc", countryCode)
        .put("hour", notifyHour).put("goal", monthlyGoal).put("retention", retentionMonths)
        .put("quiet", quietEnabled).put("quiet_days", quietDays.toList().sorted().joinToString(","))
        .put("resp_name", responsibleName).put("resp_contact", responsibleContact)
        .also { o ->
            FollowupType.values().forEach { t ->
                o.put("lead_${t.name}", leadDays(t)).put("months_${t.name}", months(t)).put("tpl_${t.name}", template(t))
            }
        }

    /** Aplica ajustes de un respaldo. Ignora lo que falte o no sea válido. */
    fun applyJson(o: JSONObject) {
        if (o.has("seller")) sellerName = o.optString("seller")
        if (o.has("store")) storeName = o.optString("store")
        o.optString("cc").takeIf { it.isNotBlank() }?.let { countryCode = it }
        if (o.has("hour")) notifyHour = o.optInt("hour", notifyHour)
        if (o.has("goal")) monthlyGoal = o.optInt("goal", monthlyGoal)
        if (o.has("retention")) retentionMonths = o.optInt("retention", retentionMonths)
        if (o.has("quiet")) quietEnabled = o.optBoolean("quiet", false)
        if (o.has("quiet_days")) quietDays = o.optString("quiet_days").split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
        if (o.has("resp_name")) responsibleName = o.optString("resp_name")
        if (o.has("resp_contact")) responsibleContact = o.optString("resp_contact")
        FollowupType.values().forEach { t ->
            if (o.has("lead_${t.name}")) setLeadDays(t, o.optInt("lead_${t.name}", leadDays(t)))
            if (o.has("months_${t.name}")) setMonths(t, o.optInt("months_${t.name}", months(t)))
            o.optString("tpl_${t.name}").takeIf { it.isNotBlank() }?.let { setTemplate(t, it) }
        }
    }

    fun template(type: FollowupType): String = str("tpl_${type.name}", DefaultTemplates.forType(type))
    fun setTemplate(type: FollowupType, text: String) =
        p.edit().putString("tpl_${type.name}", text).apply()
}
