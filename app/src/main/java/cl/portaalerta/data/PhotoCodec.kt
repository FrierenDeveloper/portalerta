package cl.portaalerta.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Reduce las fotos de chips antes de cifrarlas. Basta con leer el ICCID y reconocer el chip, así que se guardan
 * con lado mayor de [MAX_PX] px y JPEG de calidad [QUALITY]: unas decenas de veces menos espacio que la foto original.
 */
object PhotoCodec {
    const val MAX_PX = 1280
    const val QUALITY = 80

    /** Fotos que ya pesan menos que esto y caben en [MAX_PX] no se tocan. */
    private const val SMALL_ENOUGH_BYTES = 600 * 1024

    /** Potencia de 2 para submuestrear al decodificar: el resultado queda con lado mayor >= [maxPx]. */
    fun sampleSize(width: Int, height: Int, maxPx: Int): Int {
        var sample = 1
        while (max(width, height) / (sample * 2) >= maxPx) sample *= 2
        return sample
    }

    private fun degrees(bytes: ByteArray): Float = when (
        runCatching {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    ) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }

    /** Decodifica reducida y ya girada según su orientación EXIF. */
    fun decode(bytes: ByteArray, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxPx)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val deg = degrees(bytes)
        if (deg == 0f) return bmp
        val m = Matrix().apply { postRotate(deg) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also { if (it !== bmp) bmp.recycle() }
    }

    /** True si la foto es grande (en píxeles o en bytes) y conviene reducirla. */
    fun needsShrink(bytes: ByteArray): Boolean {
        if (bytes.size > SMALL_ENOUGH_BYTES) return true
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return max(bounds.outWidth, bounds.outHeight) > MAX_PX
    }

    /** JPEG reducido (orientación ya aplicada, sin EXIF), o null si la imagen no se puede leer. */
    fun shrink(bytes: ByteArray): ByteArray? {
        val decoded = decode(bytes, MAX_PX) ?: return null
        val longest = max(decoded.width, decoded.height)
        val bmp = if (longest > MAX_PX) {
            val scale = MAX_PX.toFloat() / longest
            Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true)
                .also { if (it !== decoded) decoded.recycle() }
        } else {
            decoded
        }
        val out = ByteArrayOutputStream()
        val ok = bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        bmp.recycle()
        return if (ok) out.toByteArray() else null
    }
}
