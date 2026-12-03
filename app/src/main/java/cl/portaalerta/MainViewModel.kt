package cl.portaalerta

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cl.portaalerta.data.AppDatabase
import cl.portaalerta.data.AppSettings
import cl.portaalerta.data.BackupBundle
import cl.portaalerta.data.BackupCodec
import cl.portaalerta.data.BackupCrypto
import cl.portaalerta.data.ChipScan
import cl.portaalerta.data.Client
import cl.portaalerta.data.Contact
import cl.portaalerta.data.Dates
import cl.portaalerta.data.Followup
import cl.portaalerta.data.FollowupOutcome
import cl.portaalerta.data.FollowupStatus
import cl.portaalerta.data.FollowupType
import cl.portaalerta.data.PhotoStore
import cl.portaalerta.data.PortabilityStage
import cl.portaalerta.data.SecureKeys
import cl.portaalerta.ui.clearPhotoCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

sealed interface Screen {
    data object Home : Screen
    data class ClientDetail(val id: Long) : Screen
    data class ClientEdit(val id: Long?) : Screen
    data object NewClient : Screen
    data object Settings : Screen
    data class Scanner(val clientId: Long?, val forDraft: Boolean = false) : Screen
    data object Photos : Screen
    data class ChipResult(val scanId: Long?, val tempPath: String?, val iccid: String, val clientId: Long?) : Screen
    data object Import : Screen
    data class FollowupEdit(val followupId: Long?, val clientId: Long?, val type: FollowupType) : Screen
}

data class AgendaItem(val followup: Followup, val client: Client)

/** Aviso al marcar "No le interesó": el cliente tiene fotos guardadas. */
data class PurgePrompt(val client: Client, val count: Int)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Application = app
    private val dao = AppDatabase.get(app).dao()
    val settings = AppSettings(app)

    // ---- estado de la pantalla principal (sobrevive a abrir una ficha y volver) ----
    var homeTab by mutableIntStateOf(0)
    var agendaMode by mutableIntStateOf(0)
    var calendarOffset by mutableIntStateOf(0)
    var calendarSelected by mutableLongStateOf(LocalDate.now().toEpochDay())
    var summaryOffset by mutableIntStateOf(0)
    var clientQuery by mutableStateOf("")

    var purgePrompt by mutableStateOf<PurgePrompt?>(null)

    /** App bloqueada: se pide huella, patrón o PIN. Empieza bloqueada si el bloqueo está activo y el teléfono lo permite. */
    var locked by mutableStateOf(settings.lockEnabled)
        private set

    private var stoppedAt = 0L

    fun unlock() {
        locked = false
        stoppedAt = 0L
    }

    /** La app salió de primer plano (se guarda aquí para que sobreviva a recrear la actividad). */
    fun markStopped(nowMs: Long) {
        stoppedAt = nowMs
    }

    /** Vuelve a primer plano: se bloquea si estuvo fuera más del tiempo de gracia (y no se está autenticando). */
    fun lockIfAway(nowMs: Long) {
        if (!settings.lockEnabled || stoppedAt == 0L || cl.portaalerta.ui.LockPrompter.busy) return
        if (nowMs - stoppedAt > cl.portaalerta.ui.AppLock.GRACE_MS) locked = true
    }

    /** Se perdió una clave de cifrado en este teléfono: los datos anteriores no se pueden recuperar. */
    var keysLost by mutableStateOf(SecureKeys.lostPending(app))
        private set

    /** Vuelve a leer la marca de claves perdidas (la de las fotos puede perderse con la app ya abierta). */
    fun refreshKeysLost() {
        keysLost = SecureKeys.lostPending(ctx)
    }

    fun acknowledgeKeysLost() {
        SecureKeys.acknowledgeLost(ctx)
        keysLost = false
    }

    /** El sistema deja programar alarmas exactas. Si no, la agenda muestra un aviso para activarlas. */
    var exactAlarmsOk by mutableStateOf(Scheduler.canExact(app))
        private set

    /** Se llama al volver a la app: si la persona acaba de dar el permiso, se reprograman las alarmas como exactas. */
    fun refreshExactAlarms() {
        val ok = Scheduler.canExact(ctx)
        if (ok && !exactAlarmsOk) viewModelScope.launch(Dispatchers.IO) { Scheduler.rescheduleAll(ctx) }
        exactAlarmsOk = ok
    }

    /** Mensaje cuando un guardado falla (para que la pantalla no se quede bloqueada sin explicación). */
    var saveError by mutableStateOf<String?>(null)

    private fun fail(e: Throwable, onError: () -> Unit) {
        if (e is CancellationException) throw e
        saveError = "No se pudo guardar. Revisa el espacio del teléfono e inténtalo de nuevo."
        onError()
    }

    // ---- alta de cliente en curso (sobrevive a la pantalla del lector de chips) ----
    var newClientDraft by mutableStateOf(NewClientDraft())

    private fun freshDraft() = NewClientDraft(leadDays = settings.leadDays(FollowupType.PORTABILITY))

    fun startNewClient() {
        newClientDraft.discardChip()
        newClientDraft = freshDraft()
        push(Screen.NewClient)
    }

    fun discardNewClient() {
        newClientDraft.discardChip()
        newClientDraft = freshDraft()
        pop()
    }

    /** El cliente ya se guardó: la foto del chip (si hay) pasa a su lugar definitivo en saveScan. */
    fun finishNewClient(clientId: Long) {
        newClientDraft.discardChip() // si la foto ya se promovió no hay nada que borrar; si no había ICCID, no queda huérfana
        newClientDraft = freshDraft()
        replaceTop(Screen.ClientDetail(clientId))
    }

    // ---- navegación mínima (pila de pantallas) ----
    val stack = mutableStateListOf<Screen>(Screen.Home)

    fun push(s: Screen) {
        stack.add(s)
    }

    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun replaceTop(s: Screen) {
        stack[stack.lastIndex] = s
    }

    fun openClientFromNotification(id: Long) {
        stack.clear()
        stack.add(Screen.Home)
        stack.add(Screen.ClientDetail(id))
    }

    // ---- datos ----
    val clients: StateFlow<List<Client>> =
        dao.clients().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val agenda: StateFlow<List<AgendaItem>> =
        combine(dao.clients(), dao.openFollowups()) { cs, fs ->
            val byId = cs.associateBy { it.id }
            fs.mapNotNull { f -> byId[f.clientId]?.let { AgendaItem(f, it) } }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Todos los recordatorios (abiertos y hechos) con su cliente, para el calendario. */
    val allItems: StateFlow<List<AgendaItem>> =
        combine(dao.clients(), dao.followupsFlow()) { cs, fs ->
            val byId = cs.associateBy { it.id }
            fs.mapNotNull { f -> byId[f.clientId]?.let { AgendaItem(f, it) } }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allFollowups: StateFlow<List<Followup>> =
        dao.followupsFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val scans: StateFlow<List<ChipScan>> =
        dao.scansFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Clientes que rechazaron (sin nada abierto ni cerrado) y todavía tienen fotos guardadas. */
    val rejectedWithPhotos: StateFlow<List<Pair<Client, Int>>> =
        combine(dao.clients(), dao.followupsFlow(), dao.scansFlow()) { cs, fs, ss ->
            val photos = ss.filter { it.clientId != null && it.photoPath != null }.groupBy { it.clientId!! }
            cs.mapNotNull { c ->
                val mine = fs.filter { it.clientId == c.id }
                val rejected = mine.any { it.outcome == FollowupOutcome.REJECTED }
                val active = mine.any { it.status == FollowupStatus.OPEN || it.outcome == FollowupOutcome.CLOSED }
                val n = photos[c.id]?.size ?: 0
                if (rejected && !active && n > 0) c to n else null
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun scansFor(clientId: Long): Flow<List<ChipScan>> = dao.scansFor(clientId)
    suspend fun getScan(id: Long): ChipScan? = dao.scan(id)
    suspend fun findScanByIccid(iccid: String): ChipScan? = dao.scanByIccid(iccid)

    /** Guarda la lectura. Si venía de una foto temporal, la pasa a su lugar definitivo. */
    fun saveScan(scan: ChipScan, tempPath: String?, onError: () -> Unit = {}, onSaved: () -> Unit) {
        viewModelScope.launch {
            var promoted: String? = null
            try {
                val path = withContext(Dispatchers.IO) {
                    if (tempPath != null) PhotoStore.promote(ctx, File(tempPath)).also { promoted = it } else scan.photoPath
                }
                val s = scan.copy(photoPath = path)
                if (s.id == 0L) dao.insertScan(s) else dao.updateScan(s)
            } catch (e: Throwable) {
                promoted?.let { PhotoStore.delete(it) }
                fail(e, onError)
                return@launch
            }
            onSaved()
        }
    }

    fun deleteScan(scan: ChipScan) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { PhotoStore.delete(scan.photoPath) }
            clearPhotoCache()
            dao.deleteScan(scan)
        }
    }

    /** Borra fotos y lecturas de chip de un cliente. */
    fun purgeClientPhotos(clientId: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dao.scansNow(clientId).forEach { PhotoStore.delete(it.photoPath) } }
            clearPhotoCache()
            dao.deleteScansFor(clientId)
        }
    }

    fun purgeAllRejected() {
        viewModelScope.launch {
            for ((client, _) in rejectedWithPhotos.value) {
                withContext(Dispatchers.IO) { dao.scansNow(client.id).forEach { PhotoStore.delete(it.photoPath) } }
                dao.deleteScansFor(client.id)
            }
            clearPhotoCache()
        }
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            PhotoStore.cleanTmp(ctx)
            // Reduce las fotos guardadas antes de que se comprimieran; si algo falla se reintenta en el próximo arranque.
            runCatching { PhotoStore.shrinkExistingOnce(ctx) }
        }
    }

    fun clientFlow(id: Long): Flow<Client?> = dao.clientFlow(id)
    fun followupsFor(clientId: Long): Flow<List<Followup>> = dao.followupsFor(clientId)
    suspend fun getClient(id: Long): Client? = dao.client(id)
    suspend fun getFollowup(id: Long): Followup? = dao.followup(id)

    fun saveClient(c: Client, onError: () -> Unit = {}, onSaved: (Long) -> Unit) {
        viewModelScope.launch {
            val id = try {
                if (c.id == 0L) {
                    dao.insertClient(c)
                } else {
                    dao.updateClient(c)
                    c.id
                }
            } catch (e: Throwable) {
                fail(e, onError)
                return@launch
            }
            onSaved(id)
        }
    }

    /** Otro cliente (distinto de [excludeId]) con el mismo teléfono, para avisar de duplicados. */
    fun findDuplicate(phone: String, excludeId: Long = 0L): Client? {
        val cc = settings.countryCode
        val key = Contact.waNumber(phone, cc)
        if (key.isEmpty()) return null
        return clients.value.firstOrNull { it.id != excludeId && Contact.waNumber(it.phone, cc) == key }
    }

    fun deleteClient(c: Client) {
        viewModelScope.launch {
            dao.followupsNow(c.id).forEach { Scheduler.cancel(ctx, it.id) }
            withContext(Dispatchers.IO) { dao.scansNow(c.id).forEach { PhotoStore.delete(it.photoPath) } }
            clearPhotoCache()
            dao.deleteClient(c)
        }
    }

    fun saveFollowup(f: Followup, onError: () -> Unit = {}, onSaved: () -> Unit) {
        viewModelScope.launch {
            try {
                val id = if (f.id == 0L) {
                    dao.insertFollowup(f)
                } else {
                    dao.updateFollowup(f)
                    f.id
                }
                Scheduler.schedule(ctx, f.copy(id = id))
            } catch (e: Throwable) {
                fail(e, onError)
                return@launch
            }
            onSaved()
        }
    }

    fun markDone(f: Followup, outcome: FollowupOutcome) {
        viewModelScope.launch {
            val stage = if (outcome == FollowupOutcome.CLOSED && f.type == FollowupType.PORTABILITY) {
                PortabilityStage.ACTIVATED
            } else {
                f.stage
            }
            dao.updateFollowup(
                f.copy(status = FollowupStatus.DONE, outcome = outcome, doneAt = System.currentTimeMillis(), stage = stage),
            )
            Scheduler.cancel(ctx, f.id)
            if (outcome == FollowupOutcome.REJECTED) {
                val n = dao.scansNow(f.clientId).count { it.photoPath != null }
                if (n > 0) dao.client(f.clientId)?.let { purgePrompt = PurgePrompt(it, n) }
            }
        }
    }

    fun updateStage(f: Followup, stage: PortabilityStage) {
        viewModelScope.launch { dao.updateFollowup(f.copy(stage = stage)) }
    }

    /** "Sin respuesta": el recordatorio NO se cierra, se reprograma para volver a intentar. */
    fun retryLater(f: Followup, days: Int) {
        viewModelScope.launch {
            val retry = f.copy(
                dueDate = LocalDate.now().plusDays(days.toLong()).toEpochDay(),
                leadDays = 0,
                status = FollowupStatus.OPEN,
            )
            dao.updateFollowup(retry)
            Scheduler.schedule(ctx, retry)
        }
    }

    fun reopen(f: Followup) {
        viewModelScope.launch {
            val reopened = f.copy(status = FollowupStatus.OPEN, outcome = null, doneAt = null)
            dao.updateFollowup(reopened)
            Scheduler.schedule(ctx, reopened)
        }
    }

    fun deleteFollowup(f: Followup) {
        viewModelScope.launch {
            Scheduler.cancel(ctx, f.id)
            dao.deleteFollowup(f)
        }
    }

    /** Crea un cliente por contacto y, si se pide, su recordatorio de portabilidad con los plazos de Ajustes. */
    fun importContacts(
        contacts: List<Pair<String, String>>,
        createPortability: Boolean,
        base: LocalDate,
        onDone: (Int) -> Unit,
    ) {
        viewModelScope.launch {
            val months = settings.months(FollowupType.PORTABILITY)
            val lead = settings.leadDays(FollowupType.PORTABILITY)
            val cc = settings.countryCode
            val known = dao.clientsNow().map { Contact.waNumber(it.phone, cc) }.toMutableSet()
            var imported = 0
            try {
            for ((name, phone) in contacts) {
                val key = Contact.waNumber(phone, cc)
                if (key.isEmpty() || !known.add(key)) continue
                val clientId = dao.insertClient(Client(name = name, phone = phone))
                imported++
                if (createPortability) {
                    val f = Followup(
                        clientId = clientId,
                        type = FollowupType.PORTABILITY,
                        baseDate = base.toEpochDay(),
                        months = months,
                        dueDate = Dates.dueFor(base, months).toEpochDay(),
                        leadDays = lead,
                    )
                    val id = dao.insertFollowup(f)
                    Scheduler.schedule(ctx, f.copy(id = id))
                }
            }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                saveError = "No se pudieron importar todos los contactos. Se importaron $imported."
            }
            onDone(imported)
        }
    }

    fun rescheduleAll() {
        viewModelScope.launch { Scheduler.rescheduleAll(ctx) }
    }

    data class ImportResult(
        val clients: Int,
        val skipped: Int,
        val followups: Int,
        val chips: Int,
        val settingsRestored: Boolean = false,
    )

    private inline fun <T> catching(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }

    data class ExportInfo(val clients: Int, val photosSkipped: Int)

    private companion object {
        /** Tope de fotos en un respaldo: evita quedarse sin memoria al armarlo (todo se cifra en RAM). */
        const val MAX_PHOTO_BYTES = 120L * 1024 * 1024
        const val MAX_BACKUP_FILE = 250L * 1024 * 1024
    }

    /** Guarda un respaldo cifrado con la contraseña elegida en el archivo [uri]. Devuelve cuántos clientes incluye. */
    suspend fun exportBackup(uri: Uri, password: CharArray, includePhotos: Boolean): Result<ExportInfo> =
        withContext(Dispatchers.IO) {
            catching {
                val clients = dao.clientsNow()
                val followups = dao.allFollowups()
                val scans = dao.scansAll()
                val photos = HashMap<Long, ByteArray>()
                var photoBytes = 0L
                var photosSkipped = 0
                if (includePhotos) {
                    for (s in scans) {
                        val path = s.photoPath ?: continue
                        if (photoBytes >= MAX_PHOTO_BYTES) {
                            photosSkipped++
                            continue
                        }
                        val bmp = PhotoStore.loadBitmap(ctx, path, 1280) ?: continue
                        val out = java.io.ByteArrayOutputStream()
                        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
                        bmp.recycle()
                        photos[s.id] = out.toByteArray()
                        photoBytes += photos.getValue(s.id).size
                    }
                }
                val payload = BackupCodec.encode(BackupBundle(clients, followups, scans, photos, settings.toJson()))
                val file = BackupCrypto.seal(password, payload)
                val stream = ctx.contentResolver.openOutputStream(uri, "w") ?: error("No se pudo crear el archivo")
                stream.use { it.write(file) }
                ExportInfo(clients.size, photosSkipped)
            }
        }

    /** Restaura un respaldo. Los clientes cuyo teléfono ya existe se omiten (no se duplican). */
    suspend fun importBackup(uri: Uri, password: CharArray): Result<ImportResult> =
        withContext(Dispatchers.IO) {
            catching {
                val size = ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                if (size > MAX_BACKUP_FILE) throw cl.portaalerta.data.InvalidBackupException("El archivo es demasiado grande para ser un respaldo")
                val file = ctx.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BACKUP_FILE) throw cl.portaalerta.data.InvalidBackupException("El archivo es demasiado grande para ser un respaldo")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: error("No se pudo leer el archivo")
                val bundle = BackupCodec.decode(BackupCrypto.open(password, file))
                val cc = settings.countryCode
                val known = dao.clientsNow().map { Contact.waNumber(it.phone, cc) }.toMutableSet()
                val idMap = HashMap<Long, Long>()
                var skipped = 0
                for (c in bundle.clients) {
                    val key = Contact.waNumber(c.phone, cc)
                    if (key in known) {
                        skipped++
                        continue
                    }
                    idMap[c.id] = dao.insertClient(c.copy(id = 0))
                    known += key
                }
                var nf = 0
                for (f in bundle.followups) {
                    val cid = idMap[f.clientId] ?: continue
                    val id = dao.insertFollowup(f.copy(id = 0, clientId = cid))
                    nf++
                    if (f.status == FollowupStatus.OPEN) Scheduler.schedule(ctx, f.copy(id = id, clientId = cid))
                }
                var nc = 0
                for (s in bundle.scans) {
                    val cid: Long? = if (s.clientId == null) null else (idMap[s.clientId] ?: continue)
                    val path = bundle.photos[s.id]?.let { PhotoStore.saveFinal(ctx, it) }
                    dao.insertScan(s.copy(id = 0, clientId = cid, photoPath = path))
                    nc++
                }
                // Los ajustes se restauran solo en un teléfono sin configurar, para no pisar los que ya hay.
                val restoreSettings = bundle.settings != null && settings.sellerName.isBlank() && settings.storeName.isBlank()
                if (restoreSettings) bundle.settings?.let { settings.applyJson(it); Scheduler.rescheduleAll(ctx) }
                clearPhotoCache()
                ImportResult(idMap.size, skipped, nf, nc, restoreSettings)
            }
        }

    // ---- privacidad (Ley 21.719): entrega, retención y borrado total ----

    private fun lastActivity(c: Client, fs: List<Followup>, ss: List<ChipScan>): Long =
        maxOf(c.createdAt, fs.maxOfOrNull { maxOf(it.doneAt ?: 0L, it.dueDate * 86_400_000L) } ?: 0L, ss.maxOfOrNull { it.createdAt } ?: 0L)

    /** Clientes sin recordatorios abiertos y sin actividad hace más de [months] meses. */
    suspend fun inactiveClients(months: Int): List<Client> = withContext(Dispatchers.IO) {
        val limit = LocalDate.now().minusMonths(months.toLong()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val fs = dao.allFollowups().groupBy { it.clientId }
        val ss = dao.scansAll().filter { it.clientId != null }.groupBy { it.clientId!! }
        dao.clientsNow().filter { c ->
            val mine = fs[c.id].orEmpty()
            mine.none { it.status == FollowupStatus.OPEN } && lastActivity(c, mine, ss[c.id].orEmpty()) < limit
        }
    }

    fun deleteClients(list: List<Client>, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            for (c in list) {
                dao.followupsNow(c.id).forEach { Scheduler.cancel(ctx, it.id) }
                withContext(Dispatchers.IO) { dao.scansNow(c.id).forEach { PhotoStore.delete(it.photoPath) } }
                dao.deleteClient(c)
            }
            clearPhotoCache()
            onDone()
        }
    }

    /** Borra TODOS los clientes, recordatorios, chips y fotos de este teléfono. No se puede deshacer. */
    fun deleteAllData(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                dao.allFollowups().forEach { Scheduler.cancel(ctx, it.id) }
                dao.clientsNow().forEach { dao.deleteClient(it) }
                dao.scansAll().forEach { dao.deleteScan(it) }
                withContext(Dispatchers.IO) { PhotoStore.deleteAll(ctx) }
                newClientDraft = freshDraft()
                clearPhotoCache()
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                saveError = "No se pudo borrar todo. Vuelve a intentarlo."
            } finally {
                onDone()
            }
        }
    }

    /** Texto con todo lo que la app guarda de un cliente, para entregárselo si lo pide. */
    suspend fun clientDataText(clientId: Long): String? {
        val c = dao.client(clientId) ?: return null
        val sb = StringBuilder()
        sb.appendLine("Datos de ${c.name} guardados en PortaAlerta")
        sb.appendLine("Teléfono: ${c.phone}")
        if (c.currentCarrier.isNotBlank()) sb.appendLine("Compañía: ${c.currentCarrier}")
        if (c.plan.isNotBlank()) sb.appendLine("Plan: ${c.plan}")
        if (c.notes.isNotBlank()) sb.appendLine("Notas: ${c.notes}")
        sb.appendLine("Registrado el: ${Dates.format(Instant.ofEpochMilli(c.createdAt).atZone(ZoneId.systemDefault()).toLocalDate())}")
        val fs = dao.followupsNow(clientId)
        if (fs.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("Recordatorios:")
            fs.forEach { f ->
                val estado = if (f.status == FollowupStatus.OPEN) "abierto" else "hecho"
                sb.appendLine(
                    "- ${f.type.label}: base ${Dates.format(f.baseDate)}, plazo ${f.months} meses, vence ${Dates.format(f.dueDate)}, " +
                        "aviso ${f.leadDays} días, estado $estado" +
                        (f.outcome?.let { ", resultado ${it.label}" } ?: "") +
                        (f.stage?.let { ", etapa ${it.label}" } ?: "") +
                        (if (f.detail.isNotBlank()) ", ${f.detail}" else ""),
                )
            }
        }
        val ss = dao.scansNow(clientId)
        if (ss.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("Chips (ICCID):")
            val zone = ZoneId.systemDefault()
            ss.forEach {
                val d = Dates.format(Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate())
                sb.appendLine("- ${it.iccid} ($d)" + (if (it.photoPath != null) " con foto" else "") + (if (it.note.isNotBlank()) " - ${it.note}" else ""))
            }
        }
        val who = settings.responsibleName.trim().ifBlank { "(sin definir)" }
        val contact = settings.responsibleContact.trim().ifBlank { "(sin definir)" }
        // El responsable va al principio: si la app que recibe el texto lo recorta, que no se pierda lo legal.
        sb.insert(0, "Responsable de los datos: $who\nContacto para corregir o borrar tus datos: $contact\n\n")
        return sb.toString()
    }

    /** Respaldo en CSV (clientes, recordatorios y chips entregados) para compartir por WhatsApp/correo. */
    suspend fun exportCsv(): String {
        fun esc(s: String) = "\"" + s.replace("\"", "\"\"").replace("\n", " ") + "\""
        val cs = dao.clientsNow()
        val byId = cs.associateBy { it.id }
        val sb = StringBuilder()
        sb.appendLine("CLIENTES")
        sb.appendLine("nombre,telefono,compania,plan,notas")
        cs.forEach { sb.appendLine(listOf(it.name, it.phone, it.currentCarrier, it.plan, it.notes).joinToString(",") { v -> esc(v) }) }
        sb.appendLine()
        sb.appendLine("RECORDATORIOS")
        sb.appendLine("cliente,telefono,tipo,etapa,fecha_base,meses,vencimiento,aviso_dias_antes,estado,resultado,detalle")
        dao.allFollowups().forEach { f ->
            val c = byId[f.clientId] ?: return@forEach
            sb.appendLine(
                listOf(
                    c.name, c.phone, f.type.label, f.stage?.label.orEmpty(), Dates.format(f.baseDate), f.months.toString(),
                    Dates.format(f.dueDate), f.leadDays.toString(), f.status.name, f.outcome?.label.orEmpty(), f.detail,
                ).joinToString(",") { v -> esc(v) },
            )
        }
        sb.appendLine()
        sb.appendLine("CHIPS")
        sb.appendLine("iccid,cliente,telefono,nota,fecha")
        val zone = ZoneId.systemDefault()
        dao.scansAll().forEach { s ->
            val c = s.clientId?.let { byId[it] }
            val date = Dates.format(Instant.ofEpochMilli(s.createdAt).atZone(zone).toLocalDate())
            sb.appendLine(
                listOf(
                    s.iccid, c?.name.orEmpty(), c?.phone.orEmpty(), s.note, date,
                ).joinToString(",") { v -> esc(v) },
            )
        }
        return sb.toString()
    }
}
