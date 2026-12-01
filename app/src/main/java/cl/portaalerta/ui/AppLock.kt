package cl.portaalerta.ui

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Bloqueo de la app con lo que el teléfono ya tiene: huella, rostro, patrón, PIN o contraseña.
 * La app no guarda ninguna clave propia: delega todo en el sistema (BiometricPrompt).
 */
object AppLock {
    private const val AUTH = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    /** Segundos fuera de la app antes de pedir desbloqueo otra vez. */
    const val GRACE_MS = 30_000L

    /** False si el teléfono no tiene ningún bloqueo de pantalla configurado. */
    fun available(ctx: Context): Boolean =
        BiometricManager.from(ctx).canAuthenticate(AUTH) == BiometricManager.BIOMETRIC_SUCCESS
}

/** Se crea una vez en la actividad (BiometricPrompt debe registrarse antes de que la pantalla esté activa). */
class LockPrompter(activity: FragmentActivity) {
    companion object {
        /** True mientras el sistema muestra el cuadro de huella/patrón/PIN (la app pasa por onStop y no debe volver a bloquearse). */
        @Volatile
        var busy = false
    }

    private var onSuccess: () -> Unit = {}
    private var onFailure: () -> Unit = {}

    private val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                busy = false
                onSuccess()
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                busy = false
                onFailure()
            }
        },
    )

    fun authenticate(title: String, onSuccess: () -> Unit, onFailure: () -> Unit = {}) {
        busy = true
        this.onSuccess = onSuccess
        this.onFailure = onFailure
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle("Usa tu huella, patrón o PIN")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
    }
}

val LocalLockPrompter = staticCompositionLocalOf<LockPrompter?> { null }
