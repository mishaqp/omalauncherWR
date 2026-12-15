package dev.omalauncher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.ui.files.FilesScreen
import dev.omalauncher.ui.files.PhoneSources

class FilesActivity : InstantActivity() {
    private var startPath by mutableStateOf(DEFAULT_PATH)
    private var fromWindow by mutableStateOf(false)
    private var request by mutableIntStateOf(0)

    override fun create(savedInstanceState: Bundle?) {
        fromWindow = intent.getBooleanExtra(FROM_WINDOW, false)
        startPath = intent.getStringExtra(EXTRA_PATH) ?: DEFAULT_PATH
        if (!runtime.bootstrap.wanted && !(fromWindow && startPath.startsWith(PhoneSources))) {
            finishAndRemoveTask()
            return
        }
        setInstantContent {
            val phoneOnly = fromWindow && startPath.startsWith(PhoneSources) &&
                runtime.bootstrap.state.collectAsState().value != LinuxState.Installed
            key(request, phoneOnly) {
                FilesScreen(runtime, startPath, phoneOnly = phoneOnly, onExit = ::backInstantly)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_PATH)?.let {
            fromWindow = intent.getBooleanExtra(FROM_WINDOW, false)
            startPath = it
            if (fromWindow) request++
        }
    }

    companion object {
        const val EXTRA_PATH = "path"
        const val DEFAULT_PATH = "/root"
        private const val FROM_WINDOW = "from_window"

        internal fun openFromWindow(context: Context, path: String) {
            InstantActivity.startInstantly(
                context,
                Intent(context, FilesActivity::class.java).putExtra(EXTRA_PATH, path).putExtra(FROM_WINDOW, true),
            )
        }
    }
}
