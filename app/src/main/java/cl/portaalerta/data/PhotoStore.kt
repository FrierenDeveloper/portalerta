package cl.portaalerta.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.File

/**
 * Fotos de chips. Todas se guardan CIFRADAS (AES-256-GCM) en la carpeta privada de la app:
 * no pasan por la galería (Google Fotos nunca las ve), solo viajan en un respaldo si lo eliges (dentro del archivo cifrado) y, aunque alguien copie
 * los archivos, sin la clave del Keystore de este teléfono no se pueden abrir.
 * La única copia sin cifrar es la que escribe la cámara en la caché privada durante un instante,
 * y se borra apenas se cifra.
 */
object PhotoStore {
    private fun dir(ctx: Context) = File(ctx.filesDir, "chips").apply { mkdirs() }
    private fun tmpDir(ctx: Context) = File(dir(ctx), "tmp").apply { mkdirs() }
    private fun key(ctx: Context): ByteArray = SecureKeys.secret(ctx, "photo")

    /** Donde la cámara escribe la foto cruda (caché privada), antes de cifrarla. */
    fun newRawFile(ctx: Context): File = File(ctx.cacheDir, "raw_${System.nanoTime()}.jpg")

    private fun newTempFile(ctx: Context): File = File(tmpDir(ctx), "tmp_${System.nanoTime()}.enc")

    /** Cifra la foto cruda de la cámara y borra la original. */
    fun sealRaw(ctx: Context, raw: File): File? = try {
        val out = newTempFile(ctx)
        val bytes = raw.readBytes()
        out.writeBytes(PhotoCrypto.encrypt(key(ctx), PhotoCodec.shrink(bytes) ?: bytes))
        out
    } catch (e: Exception) {
        null
    } finally {
        raw.delete()
    }

    /** Copia cifrada de una imagen elegida de la galería. La original no se toca ni se guarda sin cifrar. */
    fun copyToTemp(ctx: Context, uri: Uri): File? {
        return try {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            val out = newTempFile(ctx)
            out.writeBytes(PhotoCrypto.encrypt(key(ctx), PhotoCodec.shrink(bytes) ?: bytes))
            out
        } catch (e: Exception) {
            null
        }
    }

    /** Guarda directamente una foto (JPEG) ya en su lugar definitivo, cifrada. Se usa al restaurar un respaldo. */
    fun saveFinal(ctx: Context, jpeg: ByteArray): String? = try {
        val dest = File(dir(ctx), "chip_${System.nanoTime()}.enc")
        dest.writeBytes(PhotoCrypto.encrypt(key(ctx), jpeg))
        dest.path
    } catch (e: Exception) {
        null
    }

    /** Mueve una foto temporal a su lugar definitivo y devuelve la ruta nueva. */
    fun promote(ctx: Context, tmp: File): String {
        val dest = File(dir(ctx), "chip_${System.nanoTime()}.enc")
        if (tmp.renameTo(dest)) return dest.path
        return runCatching {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
            dest.path
        }.getOrElse { throw java.io.IOException("No se pudo guardar la foto", it) }
    }

    fun delete(path: String?) {
        if (path != null) runCatching { File(path).delete() }
    }

    /**
     * Reduce las fotos ya guardadas (de antes de que se comprimieran al capturarlas). Cada archivo se reemplaza
     * de forma atómica, así que una falla a medias no deja fotos dañadas. Devuelve (fotos reducidas, bytes ahorrados, fallas).
     */
    fun shrinkExisting(ctx: Context): Triple<Int, Long, Int> {
        val k = key(ctx)
        var done = 0
        var saved = 0L
        var failed = 0
        val files = dir(ctx).listFiles { f -> f.isFile && f.name.startsWith("chip_") && f.name.endsWith(".enc") } ?: return Triple(0, 0L, 0)
        for (file in files) {
            val tmp = File(file.parentFile, file.name + ".new")
            try {
                val encrypted = file.readBytes()
                val plain = PhotoCrypto.decrypt(k, encrypted)
                if (!PhotoCodec.needsShrink(plain)) continue
                val small = PhotoCodec.shrink(plain) ?: continue
                val sealed = PhotoCrypto.encrypt(k, small)
                if (sealed.size >= encrypted.size) continue
                tmp.writeBytes(sealed)
                java.nio.file.Files.move(
                    tmp.toPath(), file.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
                done++
                saved += encrypted.size - sealed.size
            } catch (e: Exception) {
                failed++
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
        return Triple(done, saved, failed)
    }

    /** Corre [shrinkExisting] una sola vez (o hasta que termine sin fallas). */
    fun shrinkExistingOnce(ctx: Context) {
        val prefs = ctx.applicationContext.getSharedPreferences("migrations", Context.MODE_PRIVATE)
        if (prefs.getBoolean("photos_shrunk_v1", false)) return
        val (_, _, failed) = shrinkExisting(ctx)
        if (failed == 0) prefs.edit().putBoolean("photos_shrunk_v1", true).apply()
    }

    /** Borra TODAS las fotos (también huérfanas y temporales). Se usa en "borrar todos los datos". */
    fun deleteAll(ctx: Context) {
        runCatching { dir(ctx).deleteRecursively() }
        ctx.cacheDir.listFiles { f -> f.name.startsWith("raw_") }?.forEach { it.delete() }
    }

    /** Borra temporales y fotos crudas abandonados (más de una hora). */
    fun cleanTmp(ctx: Context) {
        val limit = System.currentTimeMillis() - 60 * 60 * 1000
        tmpDir(ctx).listFiles()?.filter { it.lastModified() < limit }?.forEach { it.delete() }
        ctx.cacheDir.listFiles { f -> f.name.startsWith("raw_") && f.lastModified() < limit }?.forEach { it.delete() }
    }

    /** Descifra y carga la imagen reducida, ya girada según su orientación EXIF. */
    fun loadBitmap(ctx: Context, path: String, maxPx: Int): Bitmap? {
        val bytes = try {
            PhotoCrypto.decrypt(key(ctx), File(path).readBytes())
        } catch (e: Exception) {
            return null
        }
        return PhotoCodec.decode(bytes, maxPx)
    }
}
