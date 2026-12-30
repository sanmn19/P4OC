package dev.blazelight.p4oc.domain.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * An agent-to-agent message delivered by OpenCode as a synthetic user message carrying
 * `metadata.source = "agent-message"` and a `[agent-message from=... session=...]` header.
 */
data class AgentMessage(
    val senderAgent: String,
    val senderSessionID: String? = null,
    val to: String? = null,
    val replyTo: String? = null,
    val urgent: Boolean = false,
    val text: String,
    val description: String? = null,
)

private const val AGENT_MESSAGE_SOURCE = "agent-message"
private const val AGENT_MESSAGE_HEADER_PREFIX = "[agent-message from="

fun MessageWithParts.agentMessage(): AgentMessage? {
    val user = message as? Message.User
    val metadata = user?.metadata
    if (user == null || metadata == null || metadata.stringValue("source") != AGENT_MESSAGE_SOURCE) {
        return null
    }

    val sender = metadata["sender"] as? JsonObject
    val senderAgent = sender?.stringValue("agent")?.takeIf(String::isNotBlank) ?: "agent"
    val senderSessionID = sender?.stringValue("sessionID")?.takeIf(String::isNotBlank)
    val rawText = parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }
    val description = user.description?.takeIf(String::isNotBlank)
    val body = stripAgentMessageHeader(rawText).trim()

    return AgentMessage(
        senderAgent = senderAgent,
        senderSessionID = senderSessionID,
        to = metadata.stringValue("to")?.takeIf(String::isNotBlank),
        replyTo = metadata.stringValue("replyTo")?.takeIf(String::isNotBlank),
        urgent = (metadata["urgent"] as? JsonPrimitive)?.booleanOrNull == true,
        text = body.ifBlank { description.orEmpty() },
        description = description,
    )
}

/** Removes OpenCode's `[agent-message from=... session=...]\n` wrapper from the payload body. */
fun stripAgentMessageHeader(text: String): String {
    if (!text.startsWith(AGENT_MESSAGE_HEADER_PREFIX)) return text
    val lineEnd = text.indexOf('\n')
    return if (lineEnd >= 0) text.substring(lineEnd + 1) else ""
}

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.contentOrNull
