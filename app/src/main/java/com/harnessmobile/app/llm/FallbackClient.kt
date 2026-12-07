package com.harnessmobile.app.llm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Lets the HTTP layer tell a watchdog that bytes are still arriving, without changing every client's signature. */
internal class StreamActivity(val touch: () -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<StreamActivity>
}

/**
 * Runs [primary] with an inactivity watchdog and, if it fails in a way another model could fix
 * (stall, overload, rate limit, retired model, network), retries the same request on [fallback].
 * A switch only happens before any text reached the user, so an answer is never duplicated.
 */
class FallbackClient(
    private val primary: LlmClient,
    private val fallback: LlmClient?,
    private val stallMs: Long = 60_000,
    private val watchIntervalMs: Long = 1_000,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onSwitch: (String) -> Unit = {},
) : LlmClient {

    override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply =
        completeStreaming(system, messages, tools) {}

    override suspend fun completeStreaming(
        system: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): LlmReply {
        var delivered = false
        try {
            return guarded { touch ->
                primary.completeStreaming(system, messages, tools) { delivered = true; touch(); onText(it) }
            }
        } catch (e: LlmException) {
            val other = fallback
            if (other == null || delivered || !shouldFallBack(e)) throw e
            onSwitch(e.message ?: "falha")
            return guarded { touch -> other.completeStreaming(system, messages, tools) { touch(); onText(it) } }
        }
    }

    override suspend fun listModels(): List<String> = primary.listModels()

    private suspend fun <T> guarded(block: suspend (touch: () -> Unit) -> T): T = coroutineScope {
        val last = AtomicLong(clock())
        val stalled = AtomicBoolean(false)
        val touch = { last.set(clock()) }
        val work = async { withContext(StreamActivity(touch)) { block(touch) } }
        val dog = launch {
            while (true) {
                delay(watchIntervalMs)
                if (clock() - last.get() > stallMs) {
                    stalled.set(true)
                    work.cancel()
                    return@launch
                }
            }
        }
        try {
            work.await()
        } catch (e: CancellationException) {
            if (stalled.get()) throw LlmException("O modelo ficou ${stallMs / 1000} s sem responder", 504)
            throw e
        } finally {
            dog.cancel()
        }
    }

    companion object {
        /** Auth problems on the primary are not something another provider hides: say so instead of silently switching. */
        fun shouldFallBack(e: LlmException): Boolean = when (val code = e.statusCode) {
            null -> true
            401, 403 -> false
            400, 413, 422 -> false
            else -> code == 404 || code == 408 || code == 429 || code >= 500
        }
    }
}
