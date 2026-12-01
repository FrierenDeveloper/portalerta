@file:OptIn(ExperimentalMaterial3Api::class)

package cl.portaalerta.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.material.icons.filled.Share
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cl.portaalerta.MainViewModel
import cl.portaalerta.Screen
import cl.portaalerta.data.Client
import cl.portaalerta.data.Contact
import cl.portaalerta.data.Followup
import cl.portaalerta.data.FollowupStatus
import cl.portaalerta.data.FollowupType
import cl.portaalerta.data.Templates

@Composable
fun ClientEditScreen(vm: MainViewModel, id: Long?) {
    var initial by remember { mutableStateOf<Client?>(null) }
    var ready by remember { mutableStateOf(id == null) }
    LaunchedEffect(id) {
        if (id != null) {
            initial = vm.getClient(id)
            ready = true
        }
    }
    if (!ready) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    } else {
        ClientForm(vm, initial)
    }
}

@Composable
private fun ClientForm(vm: MainViewModel, initial: Client?) {
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var phone by rememberSaveable { mutableStateOf(initial?.phone.orEmpty()) }
    var carrier by rememberSaveable { mutableStateOf(initial?.currentCarrier.orEmpty()) }
    var otherCarrier by remember {
        mutableStateOf(initial?.currentCarrier.orEmpty().isNotBlank() && Carriers.find(initial?.currentCarrier.orEmpty()) == null)
    }
    var plan by rememberSaveable { mutableStateOf(initial?.plan.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(initial?.notes.orEmpty()) }
    val cc = vm.settings.countryCode
    val duplicate = remember(phone) { vm.findDuplicate(phone, initial?.id ?: 0L) }
    var saving by remember { mutableStateOf(false) }
    val valid = name.isNotBlank() && phone.count { it.isDigit() } >= 8 && duplicate == null && !saving

    Scaffold(
        topBar = {
            TopAppBar(
                colors = appBarColors(),
                title = { Text(if (initial == null) "Nuevo cliente" else "Editar cliente") },
                navigationIcon = {
                    IconButton(onClick = { vm.pop() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

            OutlinedTextField(name, { name = it }, label = { Text("Nombre *") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            OutlinedTextField(
                phone, { phone = it }, label = { Text("Teléfono / WhatsApp *") },
                placeholder = { Text("9 1234 5678") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                isError = duplicate != null,
                supportingText = { duplicate?.let { Text("Ya existe ${it.name} con este número") } },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Text("Compañía actual", style = MaterialTheme.typography.titleSmall)
            CarrierGrid(
                selected = if (otherCarrier) Carriers.OTHER else carrier,
                onPick = { picked ->
                    if (picked == Carriers.OTHER) {
                        otherCarrier = true
                        if (Carriers.find(carrier) != null) carrier = ""
                    } else {
                        otherCarrier = false
                        carrier = picked
                    }
                },
            )
            if (otherCarrier) {
    
            OutlinedTextField(
                    carrier, { carrier = it }, label = { Text("Nombre de la compañía") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedTextField(plan, { plan = it }, label = { Text("Plan actual / ofrecido") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(notes, { notes = it }, label = { Text("Notas") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            Button(
                enabled = valid,
                onClick = {
                    val local = Contact.normalizeLocal(phone, cc)
                    val cleanPhone = if (Contact.isCompleteLocal(local, cc)) Contact.pretty(local, cc) else phone.trim()
                    val c = (initial ?: Client(name = "", phone = "")).copy(
                        name = name.trim(), phone = cleanPhone, currentCarrier = carrier.trim(), plan = plan.trim(),
                        notes = notes.trim(),
                    )
                    saving = true
                    vm.saveClient(c, onError = { saving = false }) { savedId ->
                        if (initial == null) vm.replaceTop(Screen.ClientDetail(savedId)) else vm.pop()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Guardar") }
        }
    }
}

@Composable
fun ClientDetailScreen(vm: MainViewModel, id: Long) {
    val ctx = LocalContext.current
    val clientState by produceState<Pair<Boolean, Client?>>(false to null, id) {
        vm.clientFlow(id).collect { value = true to it }
    }
    val client = clientState.second
    val clientLoaded = clientState.first
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Ficha de un cliente que ya no existe (borrado, notificación antigua): se vuelve atrás en vez de girar para siempre.
    LaunchedEffect(clientLoaded, client) { if (clientLoaded && client == null) vm.pop() }
    val followups by remember(id) { vm.followupsFor(id) }.collectAsState(initial = emptyList())
    var confirmDelete by remember { mutableStateOf(false) }
    var followupToDelete by remember { mutableStateOf<Followup?>(null) }
    var doneTarget by remember { mutableStateOf<Followup?>(null) }
    val scans by remember(id) { vm.scansFor(id) }.collectAsState(initial = emptyList())
    var confirmPurge by remember { mutableStateOf(false) }

    val c = client
    Scaffold(
        topBar = {
            TopAppBar(
                colors = appBarColors(),
                title = { Text(c?.name ?: "") },
                navigationIcon = {
                    IconButton(onClick = { vm.pop() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        scope.launch {
                            val text = vm.clientDataText(id) ?: return@launch
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(android.content.Intent.EXTRA_TEXT, text)
                            ctx.startActivity(
                                android.content.Intent.createChooser(send, "Entregar datos del cliente")
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }) {
                        Icon(Icons.Default.Share, contentDescription = "Entregar sus datos")
                    }
                    IconButton(onClick = { vm.push(Screen.ClientEdit(id)) }) {
                        Icon(Icons.Default.Edit, contentDescription = "Editar")
                    }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.Delete, contentDescription = "Eliminar")
                    }
                },
            )
        },
    ) { padding ->
        if (c == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(c.phone, style = MaterialTheme.typography.titleMedium)
                        if (c.currentCarrier.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CarrierBadge(c.currentCarrier, 32.dp)
                                Text(c.currentCarrier)
                            }
                        }
                        if (c.plan.isNotBlank()) Text("Plan: ${c.plan}", style = MaterialTheme.typography.bodyMedium)
                        if (c.notes.isNotBlank()) Text(c.notes, style = MaterialTheme.typography.bodySmall)
                        Row(
                            Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = {
                                    val hi = Templates.render("Hola {nombre} 👋", c, null, vm.settings)
                                    Contact.openWhatsapp(ctx, c, hi, vm.settings)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen, contentColor = Color.White),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("WhatsApp")
                            }
                            OutlinedButton(onClick = { Contact.dial(ctx, c.phone) }) {
                                Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Llamar")
                            }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.push(Screen.FollowupEdit(null, id, FollowupType.PORTABILITY)) }) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" Portabilidad")
                    }
                    OutlinedButton(onClick = { vm.push(Screen.FollowupEdit(null, id, FollowupType.INSURANCE)) }) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" Seguro")
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (scans.isEmpty()) "Chips y fotos" else "Chips y fotos (${scans.size})",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        scans.forEach { s ->
                            Row(
                                Modifier.fillMaxWidth().clickable { vm.push(Screen.ChipResult(s.id, null, s.iccid, id)) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                PhotoThumb(s.photoPath, 48.dp)
                                Text(cl.portaalerta.data.Iccid.pretty(s.iccid), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { vm.push(Screen.Scanner(id)) }) { Text("Leer chip") }
                            if (scans.isNotEmpty()) {
                                TextButton(onClick = { confirmPurge = true }) {
                                    Text("Purgar fotos", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
            if (followups.isEmpty()) {
                item {
                    InfoNote(
                        summary = "Sin recordatorios todavía",
                        title = "Portabilidad o seguro",
                        body = "Agrega una portabilidad o un seguro con los botones de arriba.\n\nEn una portabilidad eliges el día en que el cliente puede portarse; si no lo sabes, puedes calcularlo desde la fecha de contrato (4 meses por defecto).\n\nEn un seguro eliges la fecha de compra o inicio y el plazo es de 1 mes por defecto. Los plazos se cambian en Ajustes.",
                    )
                }
            }
            items(followups, key = { it.id }) { f ->
                FollowupCard(
                    f = f,
                    client = c,
                    settings = vm.settings,
                    showClientName = false,
                    onDone = { doneTarget = f },
                    onStageChange = { stage -> vm.updateStage(f, stage) },
                    extraActions = {
                        if (f.status == FollowupStatus.DONE) {
                            TextButton(onClick = { vm.reopen(f) }) { Text("Reabrir") }
                        }
                        IconButton(onClick = { vm.push(Screen.FollowupEdit(f.id, id, f.type)) }) {
                            Icon(Icons.Default.Edit, contentDescription = "Editar")
                        }
                        IconButton(onClick = { followupToDelete = f }) {
                            Icon(Icons.Default.Delete, contentDescription = "Eliminar")
                        }
                    },
                )
            }
        }
    }

    OutcomeDialog(
        target = doneTarget,
        onPick = { outcome ->
            doneTarget?.let { vm.markDone(it, outcome) }
            doneTarget = null
        },
        onRetry = { days ->
            doneTarget?.let { vm.retryLater(it, days) }
            doneTarget = null
        },
        onDismiss = { doneTarget = null },
    )
    if (confirmPurge) {
        AlertDialog(
            onDismissRequest = { confirmPurge = false },
            title = { Text("Purgar fotos") },
            text = { Text("Se borrarán para siempre las fotos y lecturas de chip de este cliente.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmPurge = false
                    vm.purgeClientPhotos(id)
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { confirmPurge = false }) { Text("Cancelar") } },
        )
    }
    if (confirmDelete && c != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Eliminar cliente") },
            text = { Text("Se eliminarán ${c.name} y todos sus recordatorios.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteClient(c)
                    vm.pop()
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
    followupToDelete?.let { f ->
        AlertDialog(
            onDismissRequest = { followupToDelete = null },
            title = { Text("Eliminar recordatorio") },
            text = { Text("¿Eliminar “${f.type.label}”?") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteFollowup(f)
                    followupToDelete = null
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { followupToDelete = null }) { Text("Cancelar") } },
        )
    }
}
