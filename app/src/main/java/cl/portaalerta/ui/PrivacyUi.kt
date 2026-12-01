package cl.portaalerta.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cl.portaalerta.MainViewModel
import cl.portaalerta.data.Client
import kotlinx.coroutines.launch

private val PRIVACY_NOTICE = """
PortaAlerta guarda en ESTE teléfono los datos de tus clientes: nombre, teléfono, compañía, notas, recordatorios y, si tú lo decides, fotos de chips.

• Para qué: solo para recordarte cuándo contactarlos (portabilidad, seguros). No se usan para otra cosa.
• Dónde: nada sale del teléfono. La app no tiene permiso de internet. La base de datos y las fotos van cifradas.
• Quién los ve: solo tú. Si compartes un CSV o un respaldo, tú decides con quién.
• Tus clientes pueden pedirte ver, corregir o borrar sus datos: en la ficha de cada cliente tienes "Entregar sus datos" y "Eliminar".
• Retención: los clientes sin actividad por el plazo que fijes aquí se pueden revisar y borrar.
• Si pierdes o cambias el teléfono, tus datos quedan protegidos por el cifrado; restaura solo con tu respaldo y su contraseña.
• Si sospechas que alguien accedió a tus datos, borra el respaldo compartido, cambia la contraseña de futuros respaldos y avisa a tus clientes y a tu empleador según corresponda.
""".trimIndent()

/** Privacidad y datos: aviso, retención por inactividad y borrado total (Ley 21.719). */
@Composable
fun PrivacySection(vm: MainViewModel) {
    val scope = rememberCoroutineScope()
    var showNotice by remember { mutableStateOf(false) }
    var months by remember { mutableStateOf(vm.settings.retentionMonths.toString()) }
    var inactive by remember { mutableStateOf<List<Client>?>(null) }
    var confirmAll by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { showNotice = true }, modifier = Modifier.fillMaxWidth()) { Text("Aviso de privacidad") }
        Text(
            "Retención: revisa los clientes sin actividad ni recordatorios abiertos hace más de este plazo.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            months,
            { months = it.filter(Char::isDigit).take(3) },
            label = { Text("Meses sin actividad") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = {
                val m = (months.toIntOrNull() ?: vm.settings.retentionMonths).coerceIn(6, 120)
                vm.settings.retentionMonths = m
                months = m.toString()
                scope.launch { inactive = vm.inactiveClients(m) }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Revisar clientes inactivos") }
        OutlinedButton(onClick = { typed = ""; confirmAll = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Borrar todos los datos de la app", color = MaterialTheme.colorScheme.error)
        }
    }

    if (showNotice) {
        AlertDialog(
            onDismissRequest = { showNotice = false },
            title = { Text("Aviso de privacidad") },
            text = { Text(PRIVACY_NOTICE, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { showNotice = false }) { Text("Cerrar") } },
        )
    }

    inactive?.let { list ->
        AlertDialog(
            onDismissRequest = { inactive = null },
            title = { Text(if (list.isEmpty()) "Nada que borrar" else "${list.size} clientes inactivos") },
            text = {
                Text(
                    if (list.isEmpty()) {
                        "Ningún cliente supera ese plazo sin actividad."
                    } else {
                        list.take(8).joinToString("\n") { "• ${it.name}" } +
                            (if (list.size > 8) "\n… y ${list.size - 8} más" else "") +
                            "\n\nSe borrarán también sus recordatorios, chips y fotos. No se puede deshacer."
                    },
                )
            },
            confirmButton = {
                if (list.isNotEmpty()) {
                    TextButton(onClick = { vm.deleteClients(list); inactive = null }) {
                        Text("Borrar ${list.size}", color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    TextButton(onClick = { inactive = null }) { Text("Cerrar") }
                }
            },
            dismissButton = { if (list.isNotEmpty()) TextButton(onClick = { inactive = null }) { Text("Cancelar") } },
        )
    }

    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("Borrar todo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Se borrarán TODOS los clientes, recordatorios, chips y fotos de este teléfono. No se puede deshacer. Escribe BORRAR para confirmar.")
                    OutlinedTextField(typed, { typed = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(
                    enabled = typed.trim().equals("BORRAR", ignoreCase = true),
                    onClick = { vm.deleteAllData(); confirmAll = false },
                ) { Text("Borrar todo", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancelar") } },
        )
    }
}
