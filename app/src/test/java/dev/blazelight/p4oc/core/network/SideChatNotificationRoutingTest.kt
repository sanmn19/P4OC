package dev.blazelight.p4oc.core.network

import dev.blazelight.p4oc.data.remote.dto.SessionDto
import dev.blazelight.p4oc.data.remote.dto.TimeDto
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SideChatNotificationRoutingTest {

    @Test
    fun `side chat child does not route completion to its parent`() {
        val dto = dto(
            parentID = "main",
            metadata = buildJsonObject { put("sidechat", true) },
        )

        assertNull(notificationParentId(dto))
    }

    @Test
    fun `subagent child returns its parent id`() {
        val dto = dto(parentID = "main", metadata = null)

        assertEquals("main", notificationParentId(dto))
    }

    @Test
    fun `root session has no notification parent`() {
        val dto = dto(parentID = null, metadata = null)

        assertNull(notificationParentId(dto))
    }

    private fun dto(parentID: String?, metadata: JsonObject?): SessionDto = SessionDto(
        id = "ses_child",
        projectID = "proj",
        directory = "/repo",
        parentID = parentID,
        title = "Child",
        time = TimeDto(created = 1L),
        metadata = metadata,
    )
}
