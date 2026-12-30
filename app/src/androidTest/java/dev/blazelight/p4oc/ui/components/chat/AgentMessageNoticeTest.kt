package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.blazelight.p4oc.domain.model.AgentMessage
import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.ModelRef
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgentMessageNoticeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun agentMessageNoticeShowsSenderBodyAndUrgentMarker() {
        composeRule.setContent {
            PocketCodeTheme {
                AgentMessageNotice(
                    agentMessage = AgentMessage(
                        senderAgent = "build",
                        senderSessionID = "ses_build",
                        urgent = true,
                        text = "Tests are green.",
                        description = "Agent message from build",
                    ),
                    messageId = "msg_agent",
                )
            }
        }

        composeRule.onNodeWithTag("agent_message_msg_agent").assertIsDisplayed()
        composeRule.onNodeWithTag("agent_message_sender_msg_agent").assertIsDisplayed()
        composeRule.onNodeWithText("@build").assertIsDisplayed()
        composeRule.onNodeWithText("URGENT").assertIsDisplayed()
        composeRule.onNodeWithText("Tests are green.").assertIsDisplayed()
    }

    @Test
    fun chatMessageRendersSyntheticAgentMessageAsNotice() {
        val json = Json { ignoreUnknownKeys = true }
        val messageWithParts = MessageWithParts(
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
                    text = "[agent-message from=build session=ses_build]\nTests are green.",
                    synthetic = true,
                ),
            ),
        )

        composeRule.setContent {
            PocketCodeTheme {
                ChatMessage(
                    messageWithParts = messageWithParts,
                    onToolApprove = {},
                    onToolDeny = {},
                    onToolAlways = {},
                )
            }
        }

        composeRule.onNodeWithTag("agent_message_msg_agent").assertIsDisplayed()
        composeRule.onNodeWithText("@build").assertIsDisplayed()
        composeRule.onNodeWithText("Tests are green.").assertIsDisplayed()
        composeRule.onNodeWithText("[agent-message from=build session=ses_build]").assertDoesNotExist()
    }
}
