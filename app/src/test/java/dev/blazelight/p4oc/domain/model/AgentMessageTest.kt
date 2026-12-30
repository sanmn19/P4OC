package dev.blazelight.p4oc.domain.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentMessageTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `agent synthetic message parses sender metadata and strips the wrapped header`() {
        val message = message(
            metadata = """{"source":"agent-message","sender":{"sessionID":"ses_build","agent":"build"},
                "to":"ses_main","replyTo":"msg_reply","urgent":true}""",
            description = "Agent message from build",
            text = "[agent-message from=build session=ses_build]\nTests are green.\nReady to merge.",
        )

        val agent = message.agentMessage()

        assertEquals("build", agent?.senderAgent)
        assertEquals("ses_build", agent?.senderSessionID)
        assertEquals("ses_main", agent?.to)
        assertEquals("msg_reply", agent?.replyTo)
        assertTrue(agent?.urgent == true)
        assertEquals("Tests are green.\nReady to merge.", agent?.text)
        assertEquals("Agent message from build", agent?.description)
    }

    @Test
    fun `synthetic messages from other sources are not agent messages`() {
        val message = message(
            metadata = """{"source":"subagent","childID":"ses_child"}""",
            description = "Subagent finished",
            text = "Subagent report",
        )

        assertNull(message.agentMessage())
    }

    @Test
    fun `plain user messages and messages without metadata are not agent messages`() {
        val plain = message(metadata = null, description = null, text = "hello")
        val noSource = message(metadata = """{"other":"value"}""", description = null, text = "hello")

        assertNull(plain.agentMessage())
        assertNull(noSource.agentMessage())
    }

    @Test
    fun `agent message metadata without sender info degrades to safe defaults`() {
        val message = message(
            metadata = """{"source":"agent-message"}""",
            description = null,
            text = "[agent-message from=build session=ses_build]\nRun the tests",
        )

        val agent = message.agentMessage()

        assertEquals("agent", agent?.senderAgent)
        assertNull(agent?.senderSessionID)
        assertFalse(agent?.urgent == true)
        assertEquals("Run the tests", agent?.text)
    }

    @Test
    fun `body without header is kept and a header without newline leaves an empty body`() {
        val unwrapped = message(
            metadata = """{"source":"agent-message","sender":{"agent":"build"}}""",
            description = null,
            text = "Plain body",
        )
        val headerOnly = message(
            metadata = """{"source":"agent-message","sender":{"agent":"build"}}""",
            description = "Agent message from build",
            text = "[agent-message from=build session=ses_build]",
        )

        assertEquals("Plain body", unwrapped.agentMessage()?.text)
        assertEquals("Agent message from build", headerOnly.agentMessage()?.text)
    }

    private fun message(
        metadata: String?,
        description: String?,
        text: String,
    ): MessageWithParts = MessageWithParts(
        message = Message.User(
            id = "msg_1",
            sessionID = "ses_main",
            createdAt = 1L,
            agent = "",
            model = ModelRef("", ""),
            metadata = metadata?.let { json.parseToJsonElement(it) as JsonObject },
            description = description,
        ),
        parts = listOf(
            Part.Text(
                id = "part_1",
                sessionID = "ses_main",
                messageID = "msg_1",
                text = text,
                synthetic = true,
            ),
        ),
    )
}
