package dev.blazelight.p4oc.domain.model

import dev.blazelight.p4oc.data.remote.dto.CreateSessionRequest
import dev.blazelight.p4oc.data.remote.dto.SessionDto
import dev.blazelight.p4oc.data.remote.dto.SessionModelDto
import dev.blazelight.p4oc.data.remote.dto.TimeDto
import dev.blazelight.p4oc.data.remote.mapper.SessionMapper
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionSidechatTest {

    @Test
    fun `root session is neither side chat nor subagent`() {
        val session = session(parentID = null, metadata = null)

        assertFalse(session.isSidechat)
        assertFalse(session.isSubagent)
    }

    @Test
    fun `child with sidechat metadata is a side chat not a subagent`() {
        val session = session(
            parentID = "ses_main",
            metadata = buildJsonObject { put("sidechat", true) },
        )

        assertTrue(session.isSidechat)
        assertFalse(session.isSubagent)
    }

    @Test
    fun `ask thread is a hidden side chat child and not a subagent`() {
        val session = session(
            parentID = "ses_main",
            metadata = buildJsonObject {
                put("sidechat", true)
                put("askThread", true)
            },
        )

        assertTrue(session.isSidechat)
        assertTrue(session.isAskThread)
        assertFalse(session.isSubagent)
        assertFalse(session(parentID = "ses_main", metadata = buildJsonObject { put("sidechat", true) }).isAskThread)
    }

    @Test
    fun `child without metadata is a subagent`() {
        val session = session(parentID = "ses_main", metadata = null)

        assertFalse(session.isSidechat)
        assertTrue(session.isSubagent)
    }

    @Test
    fun `SessionMapper preserves metadata object`() {
        val metadata = buildJsonObject {
            put("sidechat", true)
            put("source", "btw")
        }
        val dto = SessionDto(
            id = "ses_side",
            projectID = "proj",
            directory = "/repo",
            parentID = "ses_main",
            title = "Side chat",
            time = TimeDto(created = 1L),
            metadata = metadata,
        )

        val mapped = SessionMapper.mapToDomain(dto)

        assertEquals(metadata, mapped.metadata)
        assertTrue(mapped.isSidechat)
        assertFalse(mapped.isSubagent)
    }

    @Test
    fun `legacy create session request serializes side chat fields and omits nulls`() {
        val json = Json {
            explicitNulls = false
            encodeDefaults = false
        }
        val encoded = json.encodeToString(
            CreateSessionRequest(
                parentID = "p",
                metadata = buildJsonObject { put("sidechat", true) },
                agent = "build",
                model = SessionModelDto("m", "prov"),
            ),
        )
        val payload = json.parseToJsonElement(encoded).jsonObject

        assertEquals("p", payload["parentID"]?.jsonPrimitive?.content)
        assertTrue(payload["metadata"]?.jsonObject?.get("sidechat")?.jsonPrimitive?.content == "true")
        assertEquals("build", payload["agent"]?.jsonPrimitive?.content)
        val model = payload["model"]?.jsonObject
        assertEquals("m", model?.get("id")?.jsonPrimitive?.content)
        assertEquals("prov", model?.get("providerID")?.jsonPrimitive?.content)
        assertFalse(payload.containsKey("title"))
        assertFalse(model?.containsKey("variant") == true)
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
