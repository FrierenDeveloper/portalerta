package cl.portaalerta.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cl.portaalerta.MainViewModel
import cl.portaalerta.Screen
import cl.portaalerta.data.AppSettings
import cl.portaalerta.data.Client
import cl.portaalerta.data.Contact
import cl.portaalerta.data.Dates
import cl.portaalerta.data.Followup
import cl.portaalerta.data.FollowupOutcome
import cl.portaalerta.data.FollowupStatus
import cl.portaalerta.data.FollowupType
import cl.portaalerta.data.PortabilityStage
import cl.portaalerta.data.Templates
import java.time.LocalDate

@Composable
fun AppRoot(vm: MainViewModel) {
    val screen = vm.stack.last()
    BackHandler(enabled = vm.stack.size > 1) { vm.pop() }
    if (vm.keysLost) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Se perdió la clave de cifrado") },
            text = {
                Text(
                    "Este teléfono ya no puede abrir los datos o fotos guardados antes (la clave de seguridad cambió o se perdió). " +
                        "Lo anterior no se puede recuperar. Si tienes un respaldo cifrado, restáuralo desde Ajustes > Respaldo.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.acknowledgeKeysLost() }) { Text("Entendido") } },
        )
    }
    vm.saveError?.let { msg ->
        AlertDialog(
            onDismissRequest = { vm.saveError = null },
            title = { Text("No se guardó") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { vm.saveError = null }) { Text("Entendido") } },
        )
    }
    vm.purgePrompt?.let { p ->
        AlertDialog(
            onDismissRequest = { vm.purgePrompt = null },
            title = { Text("Cliente rechazado") },
            text = {
                Text(
                    "${p.client.name} no quiso la oferta y tienes ${p.count} " +
                        "${if (p.count == 1) "foto suya guardada" else "fotos suyas guardadas"}. ¿Las eliminas ahora?",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.purgeClientPhotos(p.client.id)
                    vm.purgePrompt = null
                }) { Text("Eliminar fotos") }
            },
            dismissButton = { TextButton(onClick = { vm.purgePrompt = null }) { Text("Conservar") } },
        )
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        key(screen) {
            when (screen) {
                Screen.Home -> HomeScreen(vm)
                is Screen.ClientDetail -> ClientDetailScreen(vm, screen.id)
                is Screen.ClientEdit -> ClientEditScreen(vm, screen.id)
                Screen.NewClient -> NewClientScreen(remember { VmNewClientHost(vm) })
                is Screen.FollowupEdit -> FollowupEditScreen(vm, screen)
                Screen.Settings -> SettingsScreen(vm)
                Screen.Import -> ImportScreen(vm)
                is Screen.Scanner -> ScannerScreen(vm, screen.clientId, screen.forDraft)
                Screen.Photos -> PhotosScreen(vm)
                is Screen.ChipResult -> ChipResultScreen(vm, screen)
            }
        }
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun Stepper(label: String, value: Int, range: IntRange, suffix: String, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        OutlinedButton(
            onClick = { if (value > range.first) onChange(value - 1) },
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(40.dp),
        ) { Text("−") }
        Text("$value $suffix", Modifier.padding(horizontal = 12.dp))
        OutlinedButton(
            onClick = { if (value < range.last) onChange(value + 1) },
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(40.dp),
        ) { Text("+") }
    }
}

/**
 * Tarjeta de un recordatorio con acceso directo a WhatsApp (mensaje personalizado) y llamada.
 * Colores: rojo = atrasado, morado = dentro de la ventana de aviso, gris = aún falta.
 */
@Composable
fun FollowupCard(
    f: Followup,
    client: Client,
    settings: AppSettings,
    modifier: Modifier = Modifier,
    showClientName: Boolean = true,
    onClick: (() -> Unit)? = null,
    onDone: (() -> Unit)? = null,
    onStageChange: ((PortabilityStage) -> Unit)? = null,
    extraActions: @Composable RowScope.() -> Unit = {},
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val days = Dates.daysUntil(f.dueDate)
    val done = f.status == FollowupStatus.DONE
    val container = when {
        done -> cs.surfaceVariant
        days < 0 -> cs.errorContainer
        days <= f.leadDays -> cs.primaryContainer
        else -> cs.surfaceVariant.copy(alpha = 0.5f)
    }
    var stageMenu by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showClientName && client.currentCarrier.isNotBlank()) {
                    CarrierBadge(client.currentCarrier, 28.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    if (showClientName) client.name else f.type.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (showClientName) {
                    Text(f.type.label, style = MaterialTheme.typography.labelMedium, color = cs.primary)
                }
            }
            if (f.detail.isNotBlank()) Text(f.detail, style = MaterialTheme.typography.bodyMedium)
            val state = if (done) "Completado" else Dates.relative(days).replaceFirstChar { it.uppercase() }
            Text("${Dates.format(f.dueDate)} · $state", style = MaterialTheme.typography.bodyMedium)
            if (f.type == FollowupType.PORTABILITY && !done && onStageChange != null) {
                Box {
                    AssistChip(
                        onClick = { stageMenu = true },
                        label = { Text("Etapa: ${(f.stage ?: PortabilityStage.TO_CONTACT).label}") },
                    )
                    DropdownMenu(expanded = stageMenu, onDismissRequest = { stageMenu = false }) {
                        PortabilityStage.entries.forEach { st ->
                            DropdownMenuItem(
                                text = { Text(st.label) },
                                onClick = {
                                    stageMenu = false
                                    onStageChange(st)
                                },
                            )
                        }
                    }
                }
            } else if (f.stage != null && f.type == FollowupType.PORTABILITY) {
                Text("Etapa: ${f.stage.label}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            if (!done && days > f.leadDays && f.leadDays > 0) {
                Text(
                    "Te aviso desde el ${Dates.format(f.dueDate - f.leadDays)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (f.type == FollowupType.INSURANCE && !done) {
                val total = (f.dueDate - f.baseDate).coerceAtLeast(1L)
                val elapsed = (LocalDate.now().toEpochDay() - f.baseDate).coerceIn(0L, total)
                LinearProgressIndicator(
                    progress = { elapsed.toFloat() / total.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!done) {
                    Button(
                        onClick = {
                            Contact.openWhatsapp(ctx, client, Templates.messageFor(f, client, settings), settings)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen, contentColor = Color.White),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("WhatsApp")
                    }
                    OutlinedIconButton(onClick = { Contact.dial(ctx, client.phone) }) {
                        Icon(Icons.Default.Call, contentDescription = "Llamar")
                    }
                    if (onDone != null) {
                        TextButton(onClick = onDone) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Hecho")
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                extraActions()
            }
        }
    }
}

/** Pregunta cómo resultó el contacto. "Sin respuesta" no cierra el recordatorio: lo reprograma. */
@Composable
fun OutcomeDialog(
    target: Followup?,
    onPick: (FollowupOutcome) -> Unit,
    onRetry: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (target == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Cómo resultó?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(FollowupOutcome.CLOSED, FollowupOutcome.REJECTED).forEach { o ->
                    OutlinedButton(onClick = { onPick(o) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${o.label} · ${o.hint}")
                    }
                }
                OutlinedButton(onClick = { onRetry(1) }, modifier = Modifier.fillMaxWidth()) {
                    Text("No contestó · reintentar mañana")
                }
                OutlinedButton(onClick = { onRetry(3) }, modifier = Modifier.fillMaxWidth()) {
                    Text("No contestó · reintentar en 3 días")
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
