package com.harnessmobile.app.ui

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.harnessmobile.app.agent.DigitActions

/** Quick Settings tile "O que é isso?": reads and explains the app in front without touching it. */
class ExplainTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "O que é isso?"
            if (Build.VERSION.SDK_INT >= 29) subtitle = "Digit lê a tela"
            updateTile()
        }
    }

    override fun onClick() = DigitActions.explainScreen(this)
}

/** Quick Settings tile "Falar com o Digit": opens the app already listening. */
class VoiceTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Falar com o Digit"
            if (Build.VERSION.SDK_INT >= 29) subtitle = "Já ouvindo"
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_VOICE, true)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
            val unused = startActivityAndCollapse(intent)
        }
    }
}
