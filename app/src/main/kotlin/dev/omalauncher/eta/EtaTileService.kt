package dev.omalauncher.eta

import android.app.PendingIntent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat

class EtaTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        if (isLocked) unlockAndRun(::openEta) else openEta()
    }

    private fun openEta() {
        val chat = etaTaskForShortcut()?.model ?: EtaTasks.current
        val launch = EtaChatActivity.intent(this, chat?.taskEntry ?: EtaLaunchContext.Settings, chat?.sessionId)
        val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_UPDATE_CURRENT
        TileServiceCompat.startActivityAndCollapse(this, PendingIntentActivityWrapper(this, 0, launch, flags, false))
    }
}
