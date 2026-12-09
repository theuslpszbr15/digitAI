package com.harnessmobile.app.ui

import com.harnessmobile.app.agent.RunHistory
import com.harnessmobile.app.agent.RunSummary
import com.harnessmobile.app.agent.ScoreRow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/** The run history part of the JS bridge: methods named runs* and the "runs" push. */
class RunsApi(private val history: RunHistory, private val copy: (String) -> Unit, private val saveGif: (ByteArray, String) -> String = { _, _ -> "" }) {
    private val json = Json { encodeDefaults = true }

    fun json(): JsonObject = buildJsonObject {
        put("runs", json.encodeToJsonElement(ListSerializer(RunSummary.serializer()), history.runs.take(200)))
    }

    /** Returns null when [method] is not a history method. */
    fun call(method: String, a: JsonObject): JsonElement? {
        val id = (a["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        when (method) {
            "runsDelete" -> history.delete(id)
            "runsVerdict" -> history.setVerdict(id, (a["verdict"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() })
            "runsTrace" -> return history.raw(id)?.let { Json.parseToJsonElement(it) } ?: JsonNull
            "runsExport" -> copy(history.raw(id) ?: throw IllegalArgumentException("Execução não encontrada"))
            "runsScore" -> return json.encodeToJsonElement(ListSerializer(ScoreRow.serializer()), history.scoreboard())
            "runsFrames" -> return JsonPrimitive(com.harnessmobile.app.agent.RunFrames.count(history.store, id))
            "runsStepFrames" -> return buildJsonObject {
                com.harnessmobile.app.agent.RunFrames.byStep(history.store, id).forEach { (n, ba) ->
                    put(n.toString(), buildJsonObject { put("before", JsonPrimitive(ba.first)); put("after", JsonPrimitive(ba.second)) })
                }
            }
            "runsFrame" -> {
                val bytes = com.harnessmobile.app.agent.RunFrames.frame(history.store, id, (a["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()) ?: return JsonNull
                return JsonPrimitive("data:image/jpeg;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
            }
            "runsGif" -> {
                val bytes = com.harnessmobile.app.agent.RunFrames.gif(history.store, id) ?: throw IllegalArgumentException("Esta execução não tem prints gravados")
                return JsonPrimitive(saveGif(bytes, "digit-execucao-$id.gif"))
            }
            "runsRefresh" -> history.refresh()
            else -> return null
        }
        return JsonNull
    }
}
