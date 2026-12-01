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

private val PRIVACY_BODY = """
PortaAlerta guarda en ESTE teléfono los datos de tus clientes: nombre, teléfono, compañía, notas, recordatorios y, si tú lo decides, fotos de chips.

• Para qué: solo para recordarte cuándo contactarlos (portabilidad, seguros). No se usan para otra cosa.
• Dónde: nada sale del teléfono. La app no tiene permiso de internet. La base de datos y las fotos van cifradas.
• Quién los ve: solo tú. Si compartes un CSV o un respaldo, tú decides con quién.
• Tus clientes pueden pedirte ver, corregir o borrar sus datos: en la ficha de cada cliente tienes "Entregar sus datos" y "Eliminar".
• Retención: los clientes sin actividad por más de {MESES} meses se pueden revisar y borrar.
• Si pierdes o cambias el teléfono, tus datos quedan protegidos por el cifrado; restaura solo con tu respaldo y su contraseña.
• Si sospechas que alguien accedió a tus datos, borra el respaldo compartido, cambia la contraseña de futuros respaldos y avisa a tus clientes y a tu empleador según corresponda.
""".trimIndent()

/** Texto del aviso, con el responsable y su contacto al principio (o una advertencia si aún no están definidos). */
private fun privacyNotice(s: cl.portaalerta.data.AppSettings): String {
    val who = s.responsibleName.trim().ifBlank { "(sin definir: se configura en Ajustes > Privacidad)" }
    val contact = s.responsibleContact.trim().ifBlank { "(sin definir)" }
    return "Responsable de los datos: $who\nContacto para ver, corregir o borrar tus datos: $contact\n\n" + PRIVACY_BODY.replace("{MESES}", s.retentionMonths.toString())
}

/** Privacidad y datos: aviso, retención por inactividad y borrado total (Ley 21.719). */
@Composable
fun PrivacySection(vm: MainViewModel) {
    val scope = rememberCoroutineScope()
    var showNotice by remember { mutableStateOf(false) }
    var months by remember { mutableStateOf(vm.settings.retentionMonths.toString()) }
    var inactive by remember { mutableStateOf<List<Client>?>(null) }
    var confirmAll by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }

    var respName by remember(vm.settings.responsibleName) { mutableStateOf(vm.settings.responsibleName) }
    var respContact by remember(vm.settings.responsibleContact) { mutableStateOf(vm.settings.responsibleContact) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoNote(
            summary = "Quién figura en el aviso de privacidad",
            title = "Responsable de los datos",
            body = "El responsable es la empresa o persona que decide para qué se usan los datos de los clientes.\n\n" +
                "Su nombre y su contacto (un correo o un teléfono) aparecen al principio del aviso de privacidad y en los datos que entregas a un cliente, para que sepa a quién pedir ver, corregir o borrar su información.\n\n" +
                "Escribe aquí lo que defina tu empresa. Mientras esté vacío, el aviso dice “sin definir”.",
        )
        OutlinedTextField(
            respName,
            { respName = it.replace('\n', ' ').take(120); vm.settings.responsibleName = respName },
            label = { Text("Responsable (empresa o persona)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            respContact,
            { respContact = it.replace('\n', ' ').take(120); vm.settings.responsibleContact = respContact },
            label = { Text("Contacto (correo o teléfono)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(onClick = { showNotice = true }, modifier = Modifier.fillMaxWidth()) { Text("Aviso de privacidad") }
        InfoNote(
            summary = "Revisar clientes sin actividad",
            title = "Retención de datos",
            body = "No conviene guardar datos de clientes para siempre.\n\n" +
                "Esta opción lista a los clientes que no tienen recordatorios abiertos ni actividad hace más de los meses que indiques (24 por defecto). Antes de borrar verás la lista completa.\n\n" +
                "Al borrar un cliente se eliminan también sus recordatorios, chips y fotos. No se puede deshacer.",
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
            text = { Text(privacyNotice(vm.settings), Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) },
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
                        // Se muestran todos, con scroll: no se borra a nadie que el usuario no haya visto.
                        list.joinToString("\n") { "• ${it.name}" } +
                            "\n\nSe borrarán también sus recordatorios, chips y fotos. No se puede deshacer."
                    },
                    Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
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
