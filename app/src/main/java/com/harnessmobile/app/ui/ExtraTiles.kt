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

/** Quick Settings tile "Circular": draw around something on screen and ask Digit about it. */
class CircleTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Circular"
            if (Build.VERSION.SDK_INT >= 29) subtitle = "Perguntar sobre a tela"
            updateTile()
        }
    }

    override fun onClick() {
        val service = com.harnessmobile.app.device.HarnessAccessibilityService.instance
        if (service == null) {
            com.harnessmobile.app.agent.AgentService.postMessage(this, "Digit", "Ligue a Acessibilidade do Digit para circular coisas na tela.")
            return
        }
        service.startCircle()
    }
}

/** Quick Settings tile "Traduzir a tela": the app in front, translated over itself. */
class TranslateTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Traduzir a tela"
            if (Build.VERSION.SDK_INT >= 29) subtitle = "Digit"
            updateTile()
        }
    }

    override fun onClick() {
        com.harnessmobile.app.device.HarnessAccessibilityService.instance
            ?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        android.os.Handler(mainLooper).postDelayed({ com.harnessmobile.app.device.ScreenText.translateFromOutside(applicationContext) }, 600)
    }
}

/** Quick Settings tile "Ler em voz alta": reads the app in front with the phone's voice. */
class ReadAloudTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Ler em voz alta"
            if (Build.VERSION.SDK_INT >= 29) subtitle = "Digit"
            updateTile()
        }
    }

    override fun onClick() {
        com.harnessmobile.app.device.HarnessAccessibilityService.instance
            ?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        android.os.Handler(mainLooper).postDelayed({
            val msg = com.harnessmobile.app.device.ScreenText.readAloud(applicationContext)
            if (!msg.startsWith("Lendo")) com.harnessmobile.app.agent.AgentService.postMessage(applicationContext, "Ler em voz alta", msg)
        }, 600)
    }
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
