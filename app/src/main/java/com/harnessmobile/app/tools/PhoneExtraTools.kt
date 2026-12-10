package com.harnessmobile.app.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import com.harnessmobile.app.device.HarnessAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** Extra device control: text-based taps, waiting, clipboard, torch, volume, media, settings pages, alarms. */
fun phoneExtraTools(context: Context): List<Tool> = listOf(
    FindAndTap, WaitForText, Clipboard(context), Flashlight(context), Volume(context), Media(context),
    OpenSettings(context), SetAlarm(context), SetTimer(context), ShareText(context),
) + appControlTools(context)

private fun launcher(context: Context): Context = HarnessAccessibilityService.instance ?: context

private object FindAndTap : Tool {
    override val name = "find_and_tap"
    override val baseRisk = Risk.MEDIUM
    override val description =
        "Toca no elemento visível cujo texto/descrição contém 'text' (sem precisar de read_screen). " +
            "Use nth para escolher entre várias ocorrências (0 = a mais alta na tela)."
    override val parameters = schema {
        string("text", "Texto a procurar", required = true)
        integer("nth", "Qual ocorrência (padrão 0)")
        boolean("long_press", "Toque longo")
    }

    private fun labels(args: JsonObject): List<String> = labelsOrEmpty { s ->
        val text = args.str("text").orEmpty()
        val hits = s.findText(text)
        val rect = hits.getOrNull((args.int("nth") ?: 0).coerceIn(0, maxOf(hits.size - 1, 0)))
        listOf(text) + if (rect != null) s.labelsForPoint(rect.centerX(), rect.centerY()) else emptyList()
    }
    override fun mustApprove(args: JsonObject) = SensitiveActions.anySensitive(labels(args))
    override fun approvalDetail(args: JsonObject) = tapApprovalDetail(labels(args))
    override fun targetLabel(args: JsonObject) =
        args.str("text")?.takeIf { t -> t.isNotBlank() && labelsOrEmpty { s -> if (s.findText(t).isEmpty()) emptyList() else listOf(t) }.isNotEmpty() }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val service = HarnessAccessibilityService.require()
        val text = args.reqStr("text")
        val hits = service.findText(text)
        if (hits.isEmpty()) throw ToolException("Nenhum elemento com \"$text\" na tela. Role ou use read_screen.")
        val nth = (args.int("nth") ?: 0).coerceIn(0, hits.size - 1)
        val r = hits[nth]
        val before = service.screenSignature()
        service.tap(r.centerX(), r.centerY(), if (args.bool("long_press") == true) 700 else 60)
        service.settle(before)
        return ToolOutput("Toquei em \"$text\" (${nth + 1} de ${hits.size}) em (${r.centerX()},${r.centerY()}).")
    }
}

private object WaitForText : Tool {
    override val name = "wait_for_text"
    override val description = "Espera até um texto aparecer (ou sumir, com gone=true) na tela. Bom para carregamentos."
    override val parameters = schema {
        string("text", "Texto esperado", required = true)
        integer("timeout_seconds", "Tempo máximo (padrão 10, máx 60)")
        boolean("gone", "Esperar o texto sumir")
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val service = HarnessAccessibilityService.require()
        val text = args.reqStr("text")
        val gone = args.bool("gone") == true
        val deadline = System.currentTimeMillis() + (args.int("timeout_seconds") ?: 10).coerceIn(1, 60) * 1000L
        while (System.currentTimeMillis() < deadline) {
            val present = service.findText(text).isNotEmpty()
            if (present != gone) return ToolOutput(if (gone) "\"$text\" sumiu." else "\"$text\" apareceu.")
            delay(700)
        }
        throw ToolException("Tempo esgotado esperando \"$text\" ${if (gone) "sumir" else "aparecer"}.")
    }
}

private class Clipboard(private val context: Context) : Tool {
    override val name = "clipboard"
    override val description =
        "Lê ou define a área de transferência. Ler só funciona com o Digit aberto na tela (limite do Android)."
    override val parameters = schema {
        string("action", "Ação", required = true, enum = listOf("get", "set"))
        string("text", "Texto para set")
    }

    override suspend fun execute(args: JsonObject): ToolOutput = withContext(Dispatchers.Main) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        if (args.reqStr("action") == "set") {
            cm.setPrimaryClip(ClipData.newPlainText("Digit", args.str("text").orEmpty()))
            ToolOutput("Copiado para a área de transferência.")
        } else {
            val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
            ToolOutput(text ?: "Não consegui ler (vazia, ou o Android bloqueou porque o Digit não está na tela).")
        }
    }
}

private class Flashlight(private val context: Context) : Tool {
    override val name = "flashlight"
    override val description = "Liga ou desliga a lanterna."
    override val parameters = schema { boolean("on", "true liga, false desliga", required = true) }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: throw ToolException("Este aparelho não tem lanterna.")
        val on = args.bool("on") ?: throw ToolException("Informe on.")
        cm.setTorchMode(id, on)
        return ToolOutput(if (on) "Lanterna ligada." else "Lanterna desligada.")
    }
}

private class Volume(private val context: Context) : Tool {
    private val streams = mapOf(
        "music" to AudioManager.STREAM_MUSIC, "ring" to AudioManager.STREAM_RING,
        "alarm" to AudioManager.STREAM_ALARM, "notification" to AudioManager.STREAM_NOTIFICATION,
    )
    override val name = "volume"
    override val description = "Lê ou ajusta o volume (percent 0-100) de mídia, toque, alarme ou notificação."
    override val parameters = schema {
        string("stream", "Canal (padrão music)", enum = streams.keys.toList())
        integer("percent", "Novo volume 0-100; omita para só ler")
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val am = context.getSystemService(AudioManager::class.java)
        val key = args.str("stream") ?: "music"
        val stream = streams[key] ?: throw ToolException("Canal inválido.")
        val max = am.getStreamMaxVolume(stream)
        args.int("percent")?.let { p ->
            try {
                am.setStreamVolume(stream, (p.coerceIn(0, 100) * max + 50) / 100, AudioManager.FLAG_SHOW_UI)
            } catch (e: SecurityException) {
                throw ToolException("O Android bloqueou (modo Não perturbe ativo?).")
            }
        }
        return ToolOutput("Volume $key: ${am.getStreamVolume(stream) * 100 / max}%")
    }
}

private class Media(private val context: Context) : Tool {
    override val name = "media_control"
    override val description = "Controla a mídia (Spotify, YouTube Music…) por trás, sem abrir o app: play, pause, próxima, anterior. " +
        "Com 'app', manda o comando para esse player mesmo que ele não seja o último usado."
    override val parameters = schema {
        string("action", "Ação", required = true, enum = listOf("play_pause", "play", "pause", "next", "previous", "stop"))
        string("app", "Nome ou pacote do player (opcional)")
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val action = args.reqStr("action")
        val target = args.str("app")?.trim()?.takeIf { it.isNotEmpty() }?.let { q ->
            val apps = launchableApps(context)
            apps.firstOrNull { it.packageName.equals(q, true) } ?: apps.firstOrNull { it.label.equals(q, true) }
                ?: apps.firstOrNull { it.label.contains(q, true) } ?: throw ToolException("App \"$q\" não encontrado. Use list_apps.")
        }
        // The player's own media session: no screen, no focus change. Needs Digit's notification access.
        val controller = runCatching {
            context.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(context, com.harnessmobile.app.device.NotificationWatcher::class.java))
        }.getOrNull()?.let { sessions -> if (target != null) sessions.firstOrNull { it.packageName == target.packageName } else sessions.firstOrNull() }
        if (controller != null) {
            val t = controller.transportControls
            when (action) {
                "play" -> t.play()
                "pause" -> t.pause()
                "play_pause" -> if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
                "next" -> t.skipToNext()
                "previous" -> t.skipToPrevious()
                else -> t.stop()
            }
            return ToolOutput("Comando de mídia enviado ao ${target?.label ?: controller.packageName}, sem abrir o app.")
        }
        val code = when (action) {
            "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> KeyEvent.KEYCODE_MEDIA_STOP
        }
        if (target != null) {
            // No live session (player closed): its media button receiver wakes it in the background, like a headset button.
            listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach {
                context.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(target.packageName).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(it, code)))
            }
            return ToolOutput("Botão de mídia enviado ao ${target.label}, sem abrir o app.")
        }
        val am = context.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return ToolOutput("Comando de mídia enviado.")
    }
}

private class OpenSettings(private val context: Context) : Tool {
    private val pages = mapOf(
        "settings" to Settings.ACTION_SETTINGS, "wifi" to Settings.ACTION_WIFI_SETTINGS,
        "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS, "display" to Settings.ACTION_DISPLAY_SETTINGS,
        "sound" to Settings.ACTION_SOUND_SETTINGS, "battery" to Intent.ACTION_POWER_USAGE_SUMMARY,
        "apps" to Settings.ACTION_APPLICATION_SETTINGS, "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        "notifications" to Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS, "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
        "mobile_data" to Settings.ACTION_DATA_ROAMING_SETTINGS, "airplane" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
        "nfc" to Settings.ACTION_NFC_SETTINGS, "do_not_disturb" to Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS,
        "date" to Settings.ACTION_DATE_SETTINGS, "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
        "hotspot" to "android.settings.TETHER_SETTINGS",
    )
    override val name = "open_settings"
    override val description = "Abre direto uma página das Configurações do Android (depois use read_screen para operar)."
    override val parameters = schema { string("page", "Página", required = true, enum = pages.keys.toList()) }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val action = pages[args.reqStr("page")] ?: throw ToolException("Página desconhecida.")
        try {
            launcher(context).startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            launcher(context).startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return ToolOutput("Essa página não existe neste aparelho; abri as Configurações gerais.")
        }
        delay(1200)
        return ToolOutput("Configurações abertas. Use read_screen.")
    }
}

private class SetAlarm(private val context: Context) : Tool {
    override val name = "set_alarm"
    override val description = "Cria um alarme no app Relógio."
    override val parameters = schema {
        integer("hour", "Hora 0-23", required = true)
        integer("minute", "Minuto 0-59", required = true)
        string("label", "Nome do alarme")
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val h = args.reqInt("hour").coerceIn(0, 23)
        val m = args.reqInt("minute").coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        args.str("label")?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        try {
            launcher(context).startActivity(intent)
        } catch (e: Exception) {
            throw ToolException("Nenhum app de relógio aceitou o alarme.")
        }
        return ToolOutput("Alarme criado para %02d:%02d.".format(h, m))
    }
}

private class SetTimer(private val context: Context) : Tool {
    override val name = "set_timer"
    override val description = "Inicia um timer no app Relógio."
    override val parameters = schema {
        integer("seconds", "Duração em segundos", required = true)
        string("label", "Nome do timer")
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val s = args.reqInt("seconds").coerceIn(1, 86_400)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        args.str("label")?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        try {
            launcher(context).startActivity(intent)
        } catch (e: Exception) {
            throw ToolException("Nenhum app de relógio aceitou o timer.")
        }
        return ToolOutput("Timer de ${s / 60} min ${s % 60} s iniciado.")
    }
}

private class ShareText(private val context: Context) : Tool {
    override val name = "share_text"
    override val description = "Abre a folha de compartilhar do Android com um texto (o usuário escolhe o app)."
    override val parameters = schema { string("text", "Texto", required = true) }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, args.reqStr("text"))
        launcher(context).startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        delay(1000)
        return ToolOutput("Folha de compartilhar aberta. Use read_screen para escolher o app.")
    }
}
