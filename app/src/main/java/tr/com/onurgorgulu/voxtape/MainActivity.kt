package tr.com.onurgorgulu.voxtape

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as App
    private val micDenied = mutableStateOf(false)

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted(Manifest.permission.RECORD_AUDIO)) record() else micDenied.value = true
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent {
            val theme by app.prefs.theme.collectAsStateWithLifecycle()
            val keep by app.prefs.keepScreen.collectAsStateWithLifecycle()
            val rec by Recorder.state.collectAsStateWithLifecycle()
            AppTheme(theme) {
                val dark = LocalSkin.current.dark
                LaunchedEffect(dark) {
                    val s = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                    enableEdgeToEdge(s, s)
                }
                LaunchedEffect(keep, rec.status) {
                    val f = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    if (keep && rec.status == Status.RECORDING) window.addFlags(f) else window.clearFlags(f)
                }
                Root(app, micDenied, onRecord = ::record)
            }
        }
        if (b == null) {
            app.scope.launch { app.updater.check(quiet = true) }
            handle(intent)
        }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handle(i) }

    private fun handle(i: Intent?) {
        if (i?.action == "tr.com.onurgorgulu.voxtape.RECORD") { i.action = Intent.ACTION_MAIN; record() }
    }

    private fun record() {
        if (Recorder.state.value.status != Status.IDLE) return
        if (!granted(Manifest.permission.RECORD_AUDIO)) {
            ask.launch(
                if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
                else arrayOf(Manifest.permission.RECORD_AUDIO)
            )
            return
        }
        app.player.pause()
        app.transcriber.cancel()
        val m = app.prefs.mode.value
        Recorder.start(this, m, m.skipSilence || app.prefs.skipAlways.value)
    }

    fun openAppSettings() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
}
