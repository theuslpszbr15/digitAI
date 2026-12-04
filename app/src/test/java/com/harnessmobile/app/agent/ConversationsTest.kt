package com.harnessmobile.app.agent

import com.harnessmobile.app.data.RemoteMeta
import com.harnessmobile.app.data.SyncPlan
import com.harnessmobile.app.data.cleanSecret
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.llm.ToolCall
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `conversation survives a save and load without its screenshots`() {
        val store = ConversationStore(tmp.newFolder())
        val conversation = Conversation(
            id = "abc", title = "Abrir YouTube", createdAt = 1, updatedAt = 2,
            history = listOf(
                ChatMessage.User("abra", listOf(ImageData("AAA"))),
                ChatMessage.Assistant(null, listOf(ToolCall("c1", "open_app", JsonObject(mapOf("app" to JsonPrimitive("YouTube")))))),
                ChatMessage.ToolResult("c1", "open_app", "ok", ImageData("BBB")),
            ),
            items = listOf(UiItem.User(1, "abra"), UiItem.Tool(2, "c1", "open_app", "{}", "ok")),
        )
        store.save(conversation)

        val loaded = store.load("abc")!!
        assertEquals(conversation.items, loaded.items)
        assertEquals(conversation.history[1], loaded.history[1])
        assertNull((loaded.history[2] as ChatMessage.ToolResult).image)
        assertEquals(emptyList<ImageData>(), (loaded.history[0] as ChatMessage.User).images)
        assertEquals(listOf("abc"), store.list().map { it.id })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `ids cannot escape the conversations folder`() {
        ConversationStore(tmp.newFolder()).load("../settings")
    }

    @Test
    fun `pasted keys are cleaned of whitespace, quotes, bearer prefix and invisible characters`() {
        assertEquals("gsk_abc123", cleanSecret("gsk_abc123\n"))
        assertEquals("gsk_abc123", cleanSecret("  \"gsk_abc123\"  "))
        assertEquals("gsk_abc123", cleanSecret("Bearer gsk_abc123"))
        assertEquals("AQ.Ab8RN6", cleanSecret("AQ.Ab8\u200BRN6\u00A0"))
        assertEquals("gsk_abc123def", cleanSecret("gsk_abc123\ndef"))
    }

    @Test
    fun `sync plan pushes newer local, pulls newer remote and honours deletions`() {
        val local = listOf(
            meta("only-local", 5),
            meta("local-newer", 9),
            meta("remote-newer", 3),
            meta("deleted-later", 4),
            meta("edited-after-delete", 8),
            meta("same", 7),
        )
        val remote = listOf(
            RemoteMeta("local-newer", "", 6, false),
            RemoteMeta("remote-newer", "", 6, false),
            RemoteMeta("deleted-later", "", 6, true),
            RemoteMeta("edited-after-delete", "", 6, true),
            RemoteMeta("same", "", 7, false),
            RemoteMeta("only-remote", "", 1, false),
            RemoteMeta("gone", "", 1, true),
        )
        val plan = SyncPlan.compute(local, remote)
        assertEquals(listOf("only-local", "local-newer", "edited-after-delete"), plan.push)
        assertEquals(listOf("remote-newer", "only-remote"), plan.pull)
        assertEquals(listOf("deleted-later"), plan.deleteLocal)
    }

    private fun meta(id: String, updatedAt: Long) = ConversationMeta(id, id, 0, updatedAt)
}
