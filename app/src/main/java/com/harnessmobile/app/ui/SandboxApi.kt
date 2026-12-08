package com.harnessmobile.app.ui

import com.harnessmobile.app.agent.ScoreRow
import com.harnessmobile.app.sandbox.SandboxSession
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The sandbox part of the JS bridge: methods named sandbox.* and the "sandbox" push. */
class SandboxApi(private val sb: SandboxSession, private val copy: (String) -> Unit) {
    private val json = Json { encodeDefaults = true }

    fun json(): JsonObject = buildJsonObject {
        put("enabled", sb.enabled.value)
        put("running", sb.running)
        put("paused", sb.paused)
        put("status", sb.liveStatus)
        put("batch", sb.batch)
        put("app", sb.world.appName)
        put("screen", sb.world.state.screen)
        put("elements", json.encodeToJsonElement(ListSerializer(com.harnessmobile.app.sandbox.El.serializer()), sb.world.elements()))
        put("live", sb.live?.let { Json.parseToJsonElement(it) } ?: JsonNull)
        val approval = sb.approval
        if (approval == null) put("approval", JsonNull) else putJsonObject("approval") {
            put("id", approval.id); put("tool", approval.tool); put("risk", approval.risk); put("reason", approval.reason); put("detail", approval.detail)
        }
        val question = sb.question
        if (question == null) put("question", JsonNull) else putJsonObject("question") {
            put("id", question.id); put("text", question.text)
            putJsonArray("options") { question.options.forEach { add(JsonPrimitive(it)) } }
        }
        val plan = sb.plan
        if (plan == null) put("plan", JsonNull) else putJsonObject("plan") {
            put("prompt", plan.prompt)
            putJsonArray("steps") { plan.steps.forEach { add(JsonPrimitive(it)) } }
        }
        putJsonArray("scenarios") {
            sb.scenarios.forEach { s ->
                addJsonObject { put("id", s.id); put("title", s.title); put("prompt", s.prompt); put("checks", s.asserts.size) }
            }
        }
        put("runs", json.encodeToJsonElement(ListSerializer(com.harnessmobile.app.agent.RunSummary.serializer()), sb.runs.take(200)))
    }

    /** Returns null when [method] is not a sandbox method. */
    fun call(method: String, a: JsonObject): JsonElement? {
        when (method) {
            "sandboxEnable" -> sb.setEnabled(a.b("on") == true)
            "sandboxReset" -> sb.reset()
            "sandboxRestore" -> sb.restoreBefore(a.s("id").orEmpty())
            "sandboxRun" -> sb.run(request(a))
            "sandboxRunAll" -> sb.runAll(request(a))
            "sandboxReplay" -> sb.replay(a.s("id").orEmpty(), a.s("providerId").orEmpty(), request(a))
            "sandboxStop" -> sb.stop()
            "sandboxPause" -> sb.pause(a.b("on") == true)
            "sandboxApprove" -> sb.resolveApproval((a["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0, a.b("allow") == true)
            "sandboxAnswer" -> sb.answerQuestion((a["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0, a.s("answer").orEmpty())
            "sandboxPlan" -> sb.decidePlan(a.s("mode") ?: "cancel")
            "sandboxDelete" -> sb.delete(a.s("id").orEmpty())
            "sandboxTrace" -> return sb.rawTrace(a.s("id").orEmpty())?.let { Json.parseToJsonElement(it) } ?: JsonNull
            "sandboxExport" -> copy(sb.rawTrace(a.s("id").orEmpty()) ?: throw IllegalArgumentException("Run não encontrado"))
            "sandboxScore" -> return json.encodeToJsonElement(ListSerializer(ScoreRow.serializer()), sb.scoreboard(a.s("scenarioId")?.takeIf { it.isNotBlank() }))
            "sandboxRefresh" -> sb.refreshRuns()
            else -> return null
        }
        return JsonNull
    }

    private fun request(a: JsonObject) = SandboxSession.Request(
        prompt = a.s("prompt").orEmpty(),
        scenarioId = a.s("scenarioId")?.takeIf { it.isNotBlank() },
        providerId = a.s("providerId").orEmpty(),
        planFirst = a.b("plan") == true,
        trustMedium = a.b("trustMedium") == true,
        trustHigh = a.b("trustHigh") == true,
        maxSteps = a.i("maxSteps") ?: 30,
        maxMinutes = a.i("maxMinutes") ?: 5,
        maxTokens = a.i("maxTokens") ?: 0,
    )
}

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
