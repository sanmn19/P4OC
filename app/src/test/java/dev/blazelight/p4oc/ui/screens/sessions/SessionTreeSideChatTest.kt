package dev.blazelight.p4oc.ui.screens.sessions

import dev.blazelight.p4oc.domain.model.Session
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTreeSideChatTest {

    @Test
    fun `nested subagent child is styled as subagent`() {
        assertTrue(sessionTreeIsSubagent(1, session(parentID = "main", metadata = null)))
    }

    @Test
    fun `nested side chat is styled as a normal chat`() {
        val sidechat = session(
            parentID = "main",
            metadata = buildJsonObject { put("sidechat", true) },
        )

        assertFalse(sessionTreeIsSubagent(1, sidechat))
    }

    @Test
    fun `root sessions are never styled as subagents`() {
        val subagentLike = session(parentID = null, metadata = null)
        val sidechat = session(
            parentID = null,
            metadata = buildJsonObject { put("sidechat", true) },
        )

        assertFalse(sessionTreeIsSubagent(0, subagentLike))
        assertFalse(sessionTreeIsSubagent(0, sidechat))
    }

    private fun session(parentID: String?, metadata: JsonObject?): Session = Session(
        id = "ses_1",
        projectID = "proj",
        directory = "/repo",
        parentID = parentID,
        title = "Session",
        createdAt = 1L,
        updatedAt = 1L,
        metadata = metadata,
    )
}
