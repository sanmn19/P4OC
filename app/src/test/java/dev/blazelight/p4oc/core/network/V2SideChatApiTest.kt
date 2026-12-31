package dev.blazelight.p4oc.core.network

import dev.blazelight.p4oc.data.remote.dto.CreateSessionRequest
import dev.blazelight.p4oc.data.remote.dto.SessionModelDto
import dev.blazelight.p4oc.data.remote.dto.UpdateSessionRequest
import dev.blazelight.p4oc.data.remote.mapper.SessionMapper
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class V2SideChatApiTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `create session posts parent metadata agent and model without location`() = runTest {
        var captured: Request? = null
        val api = api { request ->
            captured = request
            sessionEnvelope(id = "ses_side", parentID = "ses_main", metadata = """{"sidechat":true}""")
        }

        val created = api.createSession(
            directory = "/repo",
            workspace = null,
            request = CreateSessionRequest(
                parentID = "ses_main",
                metadata = buildJsonObject { put("sidechat", true) },
                agent = "build",
                model = SessionModelDto(id = "m1", providerID = "p1", variant = "high"),
            ),
        )

        assertEquals("POST", captured?.method)
        assertEquals("/api/session", captured?.url?.encodedPath)
        val payload = captured!!.bodyJson()
        assertEquals("ses_main", payload["parentID"]?.jsonPrimitive?.content)
        assertTrue(payload["metadata"]?.jsonObject?.get("sidechat")?.jsonPrimitive?.boolean == true)
        assertEquals("build", payload["agent"]?.jsonPrimitive?.content)
        val model = payload["model"]?.jsonObject
        assertEquals("m1", model?.get("id")?.jsonPrimitive?.content)
        assertEquals("p1", model?.get("providerID")?.jsonPrimitive?.content)
        assertEquals("high", model?.get("variant")?.jsonPrimitive?.content)
        assertFalse(payload.containsKey("location"))
        assertFalse(payload.containsKey("title"))

        assertEquals("ses_main", created.parentID)
        assertTrue(created.metadata?.get("sidechat")?.jsonPrimitive?.boolean == true)
        val domain = SessionMapper.mapToDomain(created)
        assertTrue(domain.isSidechat)
        assertFalse(domain.isSubagent)
    }

    @Test
    fun `update session with empty title patches title then reads the session`() = runTest {
        val requests = mutableListOf<Request>()
        val api = api { request ->
            requests += request
            if (request.method == "PATCH") {
                "{}"
            } else {
                sessionEnvelope(id = "ses_side", parentID = "ses_main", title = "Generated")
            }
        }

        val updated = api.updateSession(
            id = "ses_side",
            request = UpdateSessionRequest(title = ""),
            directory = "/repo",
            workspace = null,
        )

        assertEquals(2, requests.size)
        val patch = requests[0]
        assertEquals("PATCH", patch.method)
        assertEquals("/api/session/ses_side", patch.url.encodedPath)
        assertEquals(buildJsonObject { put("title", "") }, patch.bodyJson())
        val get = requests[1]
        assertEquals("GET", get.method)
        assertEquals("/api/session/ses_side", get.url.encodedPath)
        assertEquals("Generated", updated.title)
    }

    @Test
    fun `update session allows metadata-only updates`() = runTest {
        val requests = mutableListOf<Request>()
        val api = api { request ->
            requests += request
            if (request.method == "PATCH") {
                "{}"
            } else {
                sessionEnvelope(id = "ses_side", parentID = "ses_main", metadata = """{"sidechat":true}""")
            }
        }
        val metadata = buildJsonObject { put("sidechat", true) }

        val updated = api.updateSession(
            id = "ses_side",
            request = UpdateSessionRequest(metadata = metadata),
            directory = "/repo",
            workspace = null,
        )

        assertEquals(2, requests.size)
        assertEquals("PATCH", requests[0].method)
        assertEquals(buildJsonObject { put("metadata", metadata) }, requests[0].bodyJson())
        assertEquals("GET", requests[1].method)
        assertEquals(metadata, updated.metadata)
    }

    @Test
    fun `update session rejects a request with no update fields`() = runTest {
        var calls = 0
        val api = api {
            calls++
            "{}"
        }

        var failure: IOException? = null
        try {
            api.updateSession(
                id = "ses_side",
                request = UpdateSessionRequest(),
                directory = "/repo",
                workspace = null,
            )
        } catch (e: IOException) {
            failure = e
        }

        assertTrue(failure != null)
        assertEquals(0, calls)
    }

    @Test
    fun `update session rejects archived updates as unsupported`() = runTest {
        var calls = 0
        val api = api {
            calls++
            "{}"
        }

        var failure: IOException? = null
        try {
            api.updateSession(
                id = "ses_side",
                request = UpdateSessionRequest(archived = true),
                directory = "/repo",
                workspace = null,
            )
        } catch (e: IOException) {
            failure = e
        }

        assertTrue(failure != null)
        assertTrue(failure?.message.orEmpty().contains("archival"))
        assertEquals(0, calls)
    }

    @Test
    fun `get session children queries location and parentID filter`() = runTest {
        val requests = mutableListOf<Request>()
        val child = json.parseToJsonElement(
            sessionEnvelope(id = "ses_child", parentID = "ses_main", metadata = """{"sidechat":true}"""),
        ).jsonObject.getValue("data")
        val api = api { request ->
            requests += request
            if (request.url.encodedPath == "/api/session/ses_main") {
                sessionEnvelope(id = "ses_main", parentID = null)
            } else {
                buildJsonObject {
                    put("data", JsonArray(listOf(child)))
                    put(
                        "cursor",
                        buildJsonObject {
                            put("previous", kotlinx.serialization.json.JsonNull)
                            put("next", kotlinx.serialization.json.JsonNull)
                        },
                    )
                }.toString()
            }
        }

        val children = api.getSessionChildren("ses_main", "/repo", null)

        assertEquals(2, requests.size)
        assertEquals("/api/session/ses_main", requests[0].url.encodedPath)
        assertEquals("/api/session", requests[1].url.encodedPath)
        assertEquals("ses_main", requests[1].url.queryParameter("parentID"))
        assertEquals("/repo", requests[1].url.queryParameter("directory"))
        assertEquals(listOf("ses_child"), children.map { it.id })
        assertTrue(children.single().metadata?.get("sidechat")?.jsonPrimitive?.boolean == true)
    }

    @Test
    fun `create session without parent still sends location`() = runTest {
        var captured: Request? = null
        val api = api { request ->
            captured = request
            sessionEnvelope(id = "ses_root", parentID = null)
        }

        api.createSession(
            directory = "/repo",
            workspace = null,
            request = CreateSessionRequest(title = "Root"),
        )

        val payload = captured!!.bodyJson()
        assertEquals("/repo", payload["location"]?.jsonObject?.get("directory")?.jsonPrimitive?.content)
        assertEquals("Root", payload["title"]?.jsonPrimitive?.content)
        assertNull(payload["parentID"])
        assertFalse(payload.containsKey("metadata"))
    }

    private fun Request.bodyJson(): JsonObject {
        val body = body ?: error("Request had no body")
        val text = Buffer().also(body::writeTo).readUtf8()
        return json.parseToJsonElement(text).jsonObject
    }

    private fun sessionEnvelope(
        id: String,
        parentID: String?,
        title: String = "Side chat",
        metadata: String? = null,
    ): String = buildJsonObject {
        put(
            "data",
            buildJsonObject {
                put("id", id)
                put("projectID", "proj")
                put("location", buildJsonObject { put("directory", "/repo") })
                put("title", title)
                put("time", buildJsonObject { put("created", 1) })
                parentID?.let { put("parentID", it) }
                metadata?.let { put("metadata", json.parseToJsonElement(it)) }
            },
        )
    }.toString()

    private fun api(respond: (Request) -> String): V2SessionOpenCodeApi {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val payload = respond(request).toResponseBody("application/json".toMediaType())
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(payload)
                .build()
        }.build()
        return V2SessionOpenCodeApi(unsupportedV2Api(), V2Http("http://v2.test", client, json), json)
    }
}
