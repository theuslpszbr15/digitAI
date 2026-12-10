package com.harnessmobile.app.data

import com.harnessmobile.app.agent.Conversation
import com.harnessmobile.app.agent.ConversationJson
import com.harnessmobile.app.agent.ConversationMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class CloudException(message: String, val status: Int = 0) : Exception(message)

data class RemoteMeta(val id: String, val title: String, val updatedAt: Long, val deleted: Boolean)

/** What one sync round must do; pure so it can be unit-tested. */
data class SyncPlan(val push: List<String>, val pull: List<String>, val deleteLocal: List<String>) {
    companion object {
        fun compute(local: List<ConversationMeta>, remote: List<RemoteMeta>): SyncPlan {
            val remoteById = remote.associateBy { it.id }
            val localById = local.associateBy { it.id }
            val push = mutableListOf<String>()
            val deleteLocal = mutableListOf<String>()
            for (l in local) {
                val r = remoteById[l.id]
                when {
                    r == null -> push += l.id
                    r.deleted -> if (r.updatedAt >= l.updatedAt) deleteLocal += l.id else push += l.id
                    l.updatedAt > r.updatedAt -> push += l.id
                }
            }
            val pull = remote.filter { r ->
                !r.deleted && (localById[r.id]?.let { r.updatedAt > it.updatedAt } ?: true)
            }.map { it.id }
            return SyncPlan(push, pull, deleteLocal)
        }
    }
}

/** Applies a [SyncPlan] between the local [store] and the server. */
class ConversationSync(private val store: com.harnessmobile.app.agent.ConversationStore, private val client: CloudClient) {
    suspend fun run(skip: String? = null): SyncPlan {
        val plan = SyncPlan.compute(store.list().filter { it.id != skip }, client.list().filter { it.id != skip })
        plan.push.forEach { id -> store.load(id)?.let { client.put(it) } }
        plan.pull.forEach { id -> store.save(client.get(id)) }
        plan.deleteLocal.forEach { store.delete(it) }
        return plan
    }
}

/** HTTP client for the digit-sync Cloudflare Worker (see /cloud). */
class CloudClient(baseUrl: String, private val token: String? = null, private val http: OkHttpClient = defaultClient) {
    private val base = baseUrl.trim().trimEnd('/')

    suspend fun register(email: String, password: String, inviteCode: String = "") = auth("register", email, password, inviteCode)
    suspend fun login(email: String, password: String) = auth("login", email, password)

    private suspend fun auth(kind: String, email: String, password: String, inviteCode: String = ""): String {
        val body = buildJsonObject {
            put("email", email); put("password", password)
            if (inviteCode.isNotBlank()) put("inviteCode", inviteCode.trim())
        }
        val res = request("POST", "/v1/auth/$kind", body) as JsonObject
        return (res["token"] as? JsonPrimitive)?.contentOrNull ?: throw CloudException("Resposta sem token")
    }

    suspend fun logout() { runCatching { request("POST", "/v1/auth/logout") } }

    /** Erases the account and everything stored for it on the server; errors are reported, not swallowed. */
    suspend fun deleteAccount() { request("DELETE", "/v1/me") }

    suspend fun list(): List<RemoteMeta> {
        val res = request("GET", "/v1/conversations") as JsonObject
        return res["items"]!!.jsonArray.map {
            val o = it.jsonObject
            RemoteMeta(
                id = (o["id"] as JsonPrimitive).content,
                title = (o["title"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                updatedAt = (o["updatedAt"] as JsonPrimitive).longOrNull ?: 0,
                deleted = (o["deleted"] as? JsonPrimitive)?.booleanOrNull == true,
            )
        }
    }

    suspend fun get(id: String): Conversation {
        val res = request("GET", "/v1/conversations/$id") as JsonObject
        return ConversationJson.decodeFromJsonElement(Conversation.serializer(), res["data"]!!)
    }

    suspend fun put(conversation: Conversation) {
        val data = ConversationJson.encodeToJsonElement(Conversation.serializer(), conversation.withoutImages())
        request(
            "PUT", "/v1/conversations/${conversation.id}",
            buildJsonObject { put("title", conversation.title); put("updatedAt", conversation.updatedAt); put("data", data) },
        )
    }

    suspend fun delete(id: String) { request("DELETE", "/v1/conversations/$id") }

    suspend fun getSettings(): JsonObject? = try {
        (request("GET", "/v1/settings") as JsonObject)["data"] as? JsonObject
    } catch (e: CloudException) {
        if (e.status == 404) null else throw e
    }

    suspend fun putSettings(data: JsonObject, updatedAt: Long) {
        request("PUT", "/v1/settings", buildJsonObject { put("data", data); put("updatedAt", updatedAt) })
    }

    /* Loja de Skills e atalhos */
    suspend fun storeList(kind: String?, query: String): JsonElement =
        request("GET", "/v1/store?" + listOfNotNull(kind?.let { "kind=$it" }, query.takeIf { it.isNotBlank() }?.let { "q=" + java.net.URLEncoder.encode(it, "UTF-8") }).joinToString("&"))!!
    suspend fun storeGet(id: String): JsonObject = request("GET", "/v1/store/${id.filter { it.isLetterOrDigit() || it in "_-" }}") as JsonObject
    suspend fun storePublish(item: JsonObject): String = ((request("POST", "/v1/store", item) as JsonObject)["id"] as JsonPrimitive).content
    suspend fun storeRate(id: String, stars: Int) { request("POST", "/v1/store/${id.filter { it.isLetterOrDigit() || it in "_-" }}/rate", buildJsonObject { put("stars", stars) }) }

    private suspend fun request(method: String, path: String, body: JsonElement? = null): JsonElement? = withContext(Dispatchers.IO) {
        if (!base.startsWith("https://") && !base.startsWith("http://")) throw CloudException("Endereço do servidor inválido")
        val builder = Request.Builder().url(base + path)
        token?.let { builder.header("Authorization", "Bearer $it") }
        val requestBody = body?.toString()?.toRequestBody(JSON)
        builder.method(method, requestBody ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody(JSON) else null)
        val response = try {
            http.newCall(builder.build()).execute()
        } catch (e: Exception) {
            throw CloudException("Sem conexão com o servidor: ${e.message}")
        }
        response.use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val message = runCatching {
                    (ConversationJson.parseToJsonElement(text).jsonObject["error"] as JsonPrimitive).content
                }.getOrNull() ?: "HTTP ${res.code}"
                throw CloudException(message, res.code)
            }
            if (text.isBlank()) null else ConversationJson.parseToJsonElement(text)
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val defaultClient by lazy {
            com.harnessmobile.app.net.CleartextGuard.install(OkHttpClient.Builder()).connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        }
    }
}
