package dev.blazelight.p4oc.ui.screens.chat

import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.ModelRef
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.ui.components.chat.hasVisibleUserText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentMessagePresentationTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `agent message search text uses sender and clean body without the wire header`() {
        val message = agentMessage(
            text = "[agent-message from=build session=ses_build]\nTests are green.",
        )

        val searchable = message.searchableText()

        assertTrue(searchable.contains("build"))
        assertTrue(searchable.contains("Tests are green."))
        assertFalse(searchable.contains("[agent-message"))
    }

    @Test
    fun `agent message is not treated as visible user text or prompt history`() {
        val message = agentMessage(
            text = "[agent-message from=build session=ses_build]\nTests are green.",
        )

        assertFalse(message.hasVisibleUserText())
        assertEquals(emptyList<String>(), listOf(message).toPromptHistory())
    }

    @Test
    fun `agent message stays a standalone block between assistant messages`() {
        val message = agentMessage(
            text = "[agent-message from=build session=ses_build]\nTests are green.",
        )

        val blocks = groupMessagesIntoBlocks(listOf(message))

        assertEquals(1, blocks.size)
        assertTrue(blocks.single() is MessageBlock.UserBlock)
    }

    private fun agentMessage(text: String): MessageWithParts = MessageWithParts(
        message = Message.User(
            id = "msg_agent",
            sessionID = "ses_main",
            createdAt = 1L,
            agent = "",
            model = ModelRef("", ""),
            metadata = json.parseToJsonElement(
                """{"source":"agent-message","sender":{"sessionID":"ses_build","agent":"build"}}""",
            ) as JsonObject,
            description = "Agent message from build",
        ),
        parts = listOf(
            Part.Text(
                id = "part_1",
                sessionID = "ses_main",
                messageID = "msg_agent",
                text = text,
                synthetic = true,
            ),
        ),
    )
}
