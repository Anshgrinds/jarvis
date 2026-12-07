package com.agydroid.app.wakeword

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class JarvisTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val currentlyListening = JarvisWakeWordService.isListening.value
        if (currentlyListening) {
            JarvisWakeWordService.stop(this)
        } else {
            JarvisWakeWordService.start(this)
        }
        syncTileState()
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val active = JarvisWakeWordService.isListening.value
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (active) "Jarvis: On" else "Jarvis: Off"
        tile.updateTile()
    }
}
