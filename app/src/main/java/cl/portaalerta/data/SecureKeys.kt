package cl.portaalerta.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Claves de la app. Hay una llave maestra dentro del Android Keystore (no se puede extraer del teléfono)
 * que protege dos secretos aleatorios: la clave de la base de datos y la clave de las fotos.
 * Los secretos se guardan cifrados con esa llave maestra; sin este teléfono y esta app no se pueden leer.
 */
object SecureKeys {
    private const val ALIAS = "portaalerta_master"
    private const val PREFS = "secure"
    private const val IV_LEN = 12
    private const val LOST_FLAG = "keys_lost"

    /** True si en algún momento se perdió una clave y los datos cifrados con ella ya no se pueden abrir. */
    fun lostPending(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(LOST_FLAG, false)

    fun acknowledgeLost(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(LOST_FLAG, false).apply()
    }

    private fun masterKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun wrap(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, masterKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun unwrap(blob: ByteArray): ByteArray {
        require(blob.size > IV_LEN + 16) { "Secreto corrupto" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(128, blob.copyOfRange(0, IV_LEN)))
        return cipher.doFinal(blob, IV_LEN, blob.size - IV_LEN)
    }

    /**
     * Devuelve el secreto [name] de 32 bytes. Si no existe se crea.
     * Solo regenera (y llama a [onRegenerated]) si la llave fue invalidada de forma permanente
     * o el secreto guardado está corrupto. Ante fallos transitorios del Keystore reintenta y,
     * si persiste, propaga el error sin borrar los datos del usuario.
     */
    @Synchronized
    fun secret(ctx: Context, name: String, onRegenerated: () -> Unit = {}): ByteArray {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(name, null)
        if (stored != null) {
            val raw = try {
                Base64.decode(stored, Base64.NO_WRAP)
            } catch (e: IllegalArgumentException) {
                null
            }
            var masterDead = false
            if (raw != null) {
                repeat(2) { attempt ->
                    try {
                        return unwrap(raw)
                    } catch (e: KeyPermanentlyInvalidatedException) {
                        masterDead = true
                        return@repeat
                    } catch (e: UnrecoverableKeyException) {
                        masterDead = true
                        return@repeat
                    } catch (e: AEADBadTagException) {
                        return@repeat
                    } catch (e: IllegalArgumentException) {
                        return@repeat
                    } catch (e: Exception) {
                        if (attempt == 0) Thread.sleep(50) else throw e
                    }
                }
            }
            // Había un secreto guardado y no se pudo recuperar: lo cifrado con él se perdió. Se avisa al usuario.
            prefs.edit().putBoolean(LOST_FLAG, true).apply()
            // Si la llave maestra quedó invalidada hay que crear otra, o wrap() fallaría con la misma llave muerta.
            if (masterDead) runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
            onRegenerated()
        }
        val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString(name, Base64.encodeToString(wrap(fresh), Base64.NO_WRAP)).apply()
        return fresh
    }
}
