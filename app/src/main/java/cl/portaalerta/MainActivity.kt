package cl.portaalerta

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.os.SystemClock
import android.view.WindowManager
import cl.portaalerta.ui.LocalLockPrompter
import cl.portaalerta.ui.LockPrompter
import cl.portaalerta.ui.LockScreen
import cl.portaalerta.ui.AppRoot
import cl.portaalerta.ui.PortaTheme

class MainActivity : FragmentActivity() {
    private val vm: MainViewModel by viewModels()
    private lateinit var prompter: LockPrompter
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        prompter = LockPrompter(this)
        Notifier.ensureChannel(this)
        Scheduler.scheduleDigest(this)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            PortaTheme {
                CompositionLocalProvider(LocalLockPrompter provides prompter) {
                    if (vm.locked) {
                        LockScreen(vm)
                    } else {
                        AskNotificationPermission()
                        AppRoot(vm)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Si algún aviso de hoy no llegó (ahorro de batería, teléfono apagado), se emite ahora.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) { CatchUp.run(this@MainActivity) }
        vm.lockIfAway(SystemClock.elapsedRealtime())
    }

    override fun onStop() {
        super.onStop()
        vm.markStopped(SystemClock.elapsedRealtime())
    }

    override fun onResume() {
        super.onResume()
        vm.refreshKeysLost()
        vm.refreshExactAlarms()
        // Con el bloqueo activo se oculta la app en recientes y se impiden las capturas.
        if (vm.settings.lockEnabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val id = i.getLongExtra(EXTRA_CLIENT_ID, -1L)
        if (id >= 0) {
            vm.openClientFromNotification(id)
            i.removeExtra(EXTRA_CLIENT_ID)
        }
    }
}

@Composable
private fun AskNotificationPermission() {
    if (Build.VERSION.SDK_INT < 33) return
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
