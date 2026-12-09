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
    /** Time allowed before the first byte arrives: queues and "thinking" models are slow to start, then stream steadily. */
    private val firstByteMs: Long = stallMs * 3,
    /** Further reserves tried in order after [fallback] (other providers with a key), so a daily cap does not end the task. */
    private val more: List<LlmClient> = emptyList(),
    /** Called with the index that failed and the one taking over (0 = primary, 1 = [fallback], 2.. = [more]). */
    private val onChain: (from: Int, to: Int, reason: String) -> Unit = { _, _, _ -> },
    private val onSwitch: (String) -> Unit = {},
) : LlmClient {
    private val chain: List<LlmClient> = listOf(primary) + listOfNotNull(fallback) + more

    /** The model that answered last. A switch sticks for the rest of the run: the failed one is not asked again every step. */
    @Volatile var current = 0
        private set

    override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply =
        completeStreaming(system, messages, tools) {}

    override suspend fun completeStreaming(
        system: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): LlmReply {
        while (true) {
            val index = current
            var delivered = false
            try {
                return guarded { touch ->
                    chain[index].completeStreaming(system, messages, tools) { delivered = true; touch(); onText(it) }
                }
            } catch (e: LlmException) {
                if (index + 1 >= chain.size || delivered || !shouldFallBack(e)) throw e
                current = index + 1
                onChain(index, index + 1, e.message ?: "falha")
                onSwitch(e.message ?: "falha")
            }
        }
    }

    override suspend fun listModels(): List<String> = primary.listModels()

    private suspend fun <T> guarded(block: suspend (touch: () -> Unit) -> T): T = coroutineScope {
        val last = AtomicLong(clock())
        val started = AtomicBoolean(false)
        val stalled = AtomicLong(0)
        val touch = { last.set(clock()); started.set(true) }
        val work = async { withContext(StreamActivity(touch)) { block(touch) } }
        val dog = launch {
            while (true) {
                delay(watchIntervalMs)
                val limit = if (started.get()) stallMs else firstByteMs
                if (clock() - last.get() > limit) {
                    stalled.set(limit)
                    work.cancel()
                    return@launch
                }
            }
        }
        try {
            work.await()
        } catch (e: CancellationException) {
            if (stalled.get() > 0) {
                throw LlmException(
                    "O modelo ficou ${stalled.get() / 1000} s sem responder. Modelos de raciocínio e planos gratuitos podem demorar: " +
                        "aumente \"Esperar o modelo\" em Configurações › Agente.",
                    504,
                )
            }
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
            else -> code == 402 || code == 404 || code == 408 || code == 410 || code == 429 || code >= 500
        }
    }
}
