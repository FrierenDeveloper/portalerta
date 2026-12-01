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

    /** Meses sin actividad tras los que se ofrece borrar a un cliente (política de retención). */
    var retentionMonths: Int
        get() = p.getInt("retention", 24)
        set(v) = p.edit().putInt("retention", v.coerceIn(6, 120)).apply()

    /** Ajustes que viajan en el respaldo (nombre, tienda, plazos, plantillas...). */
    fun toJson(): JSONObject = JSONObject()
        .put("seller", sellerName).put("store", storeName).put("cc", countryCode)
        .put("hour", notifyHour).put("goal", monthlyGoal).put("retention", retentionMonths)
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
