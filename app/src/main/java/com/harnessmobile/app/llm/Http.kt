package com.harnessmobile.app.llm

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal val LlmJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

internal val defaultHttpClient: OkHttpClient by lazy {
    com.harnessmobile.app.net.CleartextGuard.install(OkHttpClient.Builder())
        .addInterceptor(QuotaMeter.interceptor)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
}

private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

/** POSTs JSON and returns the parsed object; cancelling the coroutine cancels the HTTP call. */
internal suspend fun OkHttpClient.postJson(url: String, headers: Map<String, String>, body: JsonObject, maxRetries: Int = Int.MAX_VALUE): JsonObject {
    // Providers return 429/5xx during demand spikes; a short backoff usually clears it.
    var attempt = 0
    val limit = minOf(RETRY_DELAYS_MS.size, maxRetries)
    while (true) {
        try {
            return postJsonOnce(url, headers, body)
        } catch (e: LlmException) {
            if (e.statusCode !in RETRYABLE || attempt >= limit || QuotaCap.isLongCap(e.message.orEmpty())) throw e
            kotlinx.coroutines.delay(RETRY_DELAYS_MS[attempt++])
        }
    }
}

private val RETRYABLE = setOf(429, 500, 502, 503, 504)
internal var RETRY_DELAYS_MS = longArrayOf(2_000, 5_000, 10_000)

/**
 * POSTs and reads a server-sent-events stream, calling [onData] with each `data:` payload.
 * If the server ignores `stream` and answers plain JSON, the whole body goes to [onBody].
 * Retries (as [postJson] does) only while nothing has been delivered yet, so text is never duplicated.
 */
internal suspend fun OkHttpClient.streamSse(
    url: String,
    headers: Map<String, String>,
    body: JsonObject,
    onData: (String) -> Unit,
    onBody: (String) -> Unit,
    maxRetries: Int = Int.MAX_VALUE,
) {
    var attempt = 0
    val limit = minOf(RETRY_DELAYS_MS.size, maxRetries)
    while (true) {
        var delivered = false
        try {
            streamSseOnce(url, headers, body, { delivered = true; onData(it) }, { delivered = true; onBody(it) })
            return
        } catch (e: LlmException) {
            if (delivered || e.statusCode !in RETRYABLE || attempt >= limit || QuotaCap.isLongCap(e.message.orEmpty())) throw e
            kotlinx.coroutines.delay(RETRY_DELAYS_MS[attempt++])
        }
    }
}

private suspend fun OkHttpClient.streamSseOnce(
    url: String,
    headers: Map<String, String>,
    body: JsonObject,
    onData: (String) -> Unit,
    onBody: (String) -> Unit,
) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val builder = Request.Builder().url(url).header("Accept", "text/event-stream").post(body.toString().toRequestBody(JSON_MEDIA))
    headers.forEach { (k, v) -> builder.header(k, v) }
    val call = newCall(builder.build())
    // Reads block a thread on the socket, so cancelling the coroutine is not enough: a child coroutine watches for the
    // cancellation and cancels the call, which unblocks the read at once (Stop button, watchdog, fallback).
    val finished = java.util.concurrent.atomic.AtomicBoolean(false)
    val watcher = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            if (!finished.get()) call.cancel()
        }
    }
    try {
        val response = try {
            call.execute()
        } catch (e: IOException) {
            if (call.isCanceled()) throw kotlinx.coroutines.CancellationException("cancelado")
            throw LlmException("Falha de rede: ${e.message}")
        }
        response.use { res ->
            if (!res.isSuccessful) throw LlmException("HTTP ${res.code}: ${res.body?.string().orEmpty().take(500)}", res.code)
            val source = res.body?.source() ?: throw LlmException("Resposta vazia do provedor")
            if (res.header("Content-Type").orEmpty().contains("text/event-stream").not()) {
                onBody(source.readUtf8())
                return@use
            }
            val activity = coroutineContext[StreamActivity]
            activity?.touch?.invoke()
            while (true) {
                ensureActive()
                val line = try {
                    source.readUtf8Line()
                } catch (e: IOException) {
                    if (call.isCanceled()) throw kotlinx.coroutines.CancellationException("cancelado")
                    throw LlmException("Conexão interrompida: ${e.message}")
                } ?: break
                activity?.touch?.invoke()
                if (line.startsWith("data:")) onData(line.removePrefix("data:").trim())
            }
        }
    } finally {
        finished.set(true)
        watcher.cancel()
    }
}

private suspend fun OkHttpClient.postJsonOnce(url: String, headers: Map<String, String>, body: JsonObject): JsonObject {
    val builder = Request.Builder().url(url).post(body.toString().toRequestBody(JSON_MEDIA))
    headers.forEach { (k, v) -> builder.header(k, v) }
    val call = newCall(builder.build())
    val text = call.await()
    return try {
        LlmJson.parseToJsonElement(text).jsonObject
    } catch (e: Exception) {
        throw LlmException("Resposta inválida do provedor: ${text.take(300)}")
    }
}

internal suspend fun OkHttpClient.getJson(url: String, headers: Map<String, String>): JsonObject {
    val builder = Request.Builder().url(url).get()
    headers.forEach { (k, v) -> builder.header(k, v) }
    val text = newCall(builder.build()).await()
    return try {
        when (val el = LlmJson.parseToJsonElement(text)) {
            is JsonObject -> el
            else -> JsonObject(mapOf("data" to el))
        }
    } catch (e: Exception) {
        throw LlmException("Resposta inválida do provedor: ${text.take(300)}")
    }
}

private val nonChatModel = Regex("embed|tts|whisper|transcribe|moderation|dall-e|imagen|veo|aqa|-image|audio|rerank", RegexOption.IGNORE_CASE)

/** Reads `data[].id` (OpenAI/Anthropic) or `models[].name` lists, without the `models/` prefix Gemini adds. */
internal fun parseModelIds(response: JsonObject): List<String> {
    val list = (response["data"] ?: response["models"]) as? kotlinx.serialization.json.JsonArray ?: return emptyList()
    return list.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull (el as? kotlinx.serialization.json.JsonPrimitive)?.content
        ((o["id"] ?: o["name"]) as? kotlinx.serialization.json.JsonPrimitive)?.content
    }.map { it.removePrefix("models/") }.filterNot { nonChatModel.containsMatchIn(it) }.distinct().sorted()
}

private suspend fun Call.await(): String = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(LlmException("Falha de rede: ${e.message}"))
        }

        override fun onResponse(call: Call, response: Response) {
            response.use {
                val body = it.body?.string().orEmpty()
                if (!it.isSuccessful) {
                    cont.resumeWithException(LlmException("HTTP ${it.code}: ${body.take(500)}", it.code))
                } else {
                    cont.resume(body)
                }
            }
        }
    })
}

internal fun parseArguments(raw: String?): JsonObject {
    if (raw.isNullOrBlank()) return JsonObject(emptyMap())
    return try {
        LlmJson.parseToJsonElement(raw).jsonObject
    } catch (e: Exception) {
        JsonObject(mapOf("_raw" to kotlinx.serialization.json.JsonPrimitive(raw)))
    }
}
