package com.harnessmobile.app.data

import com.harnessmobile.app.agent.Conversation
import com.harnessmobile.app.agent.ConversationStore
import com.harnessmobile.app.agent.UiItem
import com.harnessmobile.app.llm.ChatMessage
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Talks to a real digit-sync worker. Runs only when DIGIT_SYNC_URL is set, e.g.
 * `cd cloud; npm run dev` and then `DIGIT_SYNC_URL=http://127.0.0.1:8787 ./gradlew testDebugUnitTest`.
 */
class CloudSyncIntegrationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val url = System.getenv("DIGIT_SYNC_URL")

    @Test
    fun `two devices converge through the worker`() = runTest {
        assumeTrue(!url.isNullOrBlank())
        val email = "kotlin+${System.nanoTime()}@digit.dev"
        val tokenA = CloudClient(url!!).register(email, "senha-forte-123")
        val tokenB = CloudClient(url).login(email, "senha-forte-123")
        val phoneA = ConversationStore(tmp.newFolder("a"))
        val phoneB = ConversationStore(tmp.newFolder("b"))
        val cloudA = CloudClient(url, tokenA)
        val cloudB = CloudClient(url, tokenB)

        phoneA.save(
            Conversation(
                "c1", "Abrir YouTube", 1, 1000,
                history = listOf(ChatMessage.User("abra o youtube")),
                items = listOf(UiItem.User(1, "abra o youtube")),
            ),
        )
        assertEquals(listOf("c1"), ConversationSync(phoneA, cloudA).run().push)
        assertEquals(listOf("c1"), ConversationSync(phoneB, cloudB).run().pull)
        assertEquals("abra o youtube", (phoneB.load("c1")!!.items.single() as UiItem.User).text)

        // B renames later; A picks it up.
        phoneB.save(phoneB.load("c1")!!.copy(title = "YouTube lo-fi", updatedAt = 2000))
        ConversationSync(phoneB, cloudB).run()
        ConversationSync(phoneA, cloudA).run()
        assertEquals("YouTube lo-fi", phoneA.load("c1")!!.title)

        // A deletes; B's copy goes away on its next sync.
        cloudA.delete("c1")
        phoneA.delete("c1")
        assertEquals(listOf("c1"), ConversationSync(phoneB, cloudB).run().deleteLocal)
        assertNull(phoneB.load("c1"))

        cloudA.putSettings(buildJsonObject { put("updatedAt", JsonPrimitive(5)) }, 5)
        assertEquals(JsonPrimitive(5), cloudB.getSettings()!!["updatedAt"])

        cloudA.logout()
        val error = runCatching { cloudA.list() }.exceptionOrNull() as CloudException
        assertEquals(401, error.status)
    }
}
