package cl.portaalerta.ui

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cl.portaalerta.MainViewModel

/** Pantalla que tapa todo mientras la app está bloqueada. */
@Composable
fun LockScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val prompter = LocalLockPrompter.current
    // Si el teléfono ya no tiene bloqueo de pantalla no se abre sola: se explica y se deja elegir.
    val usable = remember { AppLock.available(ctx) && prompter != null }
    fun ask() {
        // Un error o una cancelación NUNCA desbloquea: solo se vuelve a intentar con el botón.
        prompter?.authenticate("Desbloquear PortaAlerta", onSuccess = { vm.unlock() })
    }
    LaunchedEffect(Unit) { if (usable) ask() }
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("PortaAlerta", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
            if (usable) {
                Text(
                    "La app está bloqueada. Usa tu huella, patrón o PIN para entrar.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onClick = { ask() }) { Text("Desbloquear") }
            } else {
                Text(
                    "El teléfono ya no tiene un bloqueo de pantalla (huella, patrón o PIN), así que la app no puede protegerse. " +
                        "Vuelve a configurarlo en los ajustes del teléfono, o desactiva el bloqueo de la app.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Abrir ajustes de seguridad") }
                TextButton(onClick = {
                    vm.settings.lockEnabled = false
                    vm.unlock()
                }) { Text("Desactivar el bloqueo de la app") }
            }
        }
    }
}

/** Interruptor del bloqueo. Al activarlo se pide autenticarse una vez, para comprobar que funciona. */
@Composable
fun SecuritySection(vm: MainViewModel) {
    val ctx = LocalContext.current
    val prompter = LocalLockPrompter.current
    var enabled by remember { mutableStateOf(vm.settings.lockEnabled) }
    var notAvailable by remember { mutableStateOf(false) }

    fun applySecureFlag(on: Boolean) {
        val w = (ctx as? Activity)?.window ?: return
        if (on) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Bloquear la app con huella, patrón o PIN", Modifier.weight(1f))
            Switch(
                checked = enabled,
                onCheckedChange = { want ->
                    if (!want) {
                        vm.settings.lockEnabled = false
                        enabled = false
                        applySecureFlag(false)
                    } else if (!AppLock.available(ctx) || prompter == null) {
                        notAvailable = true
                    } else {
                        prompter.authenticate("Activar el bloqueo", onSuccess = {
                            vm.settings.lockEnabled = true
                            enabled = true
                            applySecureFlag(true)
                        })
                    }
                },
            )
        }
        InfoNote(
            summary = "Se pide al abrir y tras 30 segundos fuera",
            title = "Bloqueo de la app",
            body = "La app se bloquea al abrirla y al volver después de 30 segundos fuera de ella.\n\n" +
                "Usa el bloqueo de pantalla que ya tiene tu teléfono (huella, patrón o PIN); PortaAlerta no guarda ninguna clave propia.\n\n" +
                "Con el bloqueo activo, la app no aparece en la vista de apps recientes, no permite capturas de pantalla y los avisos no muestran nombres ni botones de WhatsApp y Llamar.\n\n" +
                "El bloqueo no viaja en el respaldo: en un teléfono nuevo hay que activarlo de nuevo.",
        )
    }
    if (notAvailable) {
        AlertDialog(
            onDismissRequest = { notAvailable = false },
            title = { Text("Falta un bloqueo de pantalla") },
            text = { Text("Primero configura una huella, un patrón o un PIN en los ajustes de seguridad del teléfono. Después vuelve a activar esta opción.") },
            confirmButton = { TextButton(onClick = { notAvailable = false }) { Text("Entendido") } },
        )
    }
}

private val DAY_LABELS = listOf("L", "M", "X", "J", "V", "S", "D")
private val DAY_NAMES = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")

/** Modo no molestar: los días elegidos los avisos llegan sin sonido ni vibración. */
@Composable
fun QuietDaysSection(vm: MainViewModel) {
    var enabled by remember { mutableStateOf(vm.settings.quietEnabled) }
    var days by remember { mutableStateOf(vm.settings.quietDays) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Modo no molestar en días libres", Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = { enabled = it; vm.settings.quietEnabled = it })
        }
        InfoNote(
            summary = "Esos días los avisos llegan sin sonido",
            title = "Modo no molestar",
            body = "Los días que marques, los avisos llegan sin sonido ni vibración. Los ves igual en la barra de notificaciones.\n\n" +
                "Los demás días la alarma suena como siempre.\n\n" +
                "Si el teléfono está en No molestar de Android, ese modo manda.",
        )
        if (enabled) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (1..7).forEach { d ->
                    FilterChip(
                        selected = d in days,
                        onClick = {
                            days = if (d in days) days - d else days + d
                            vm.settings.quietDays = days
                        },
                        label = { Text(DAY_LABELS[d - 1], textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                        modifier = Modifier.weight(1f).padding(0.dp),
                    )
                }
            }
            Text(
                if (days.isEmpty()) "Elige al menos un día." else "Sin sonido: " + days.sorted().joinToString(", ") { DAY_NAMES[it - 1] } + ".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
