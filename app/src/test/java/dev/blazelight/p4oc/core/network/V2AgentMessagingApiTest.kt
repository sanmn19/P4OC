package dev.blazelight.p4oc.core.network

import dev.blazelight.p4oc.data.remote.dto.AgentDeliveryDto
import dev.blazelight.p4oc.data.remote.dto.AgentSessionDto
import dev.blazelight.p4oc.data.remote.dto.SendAgentMessageRequest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test

class V2AgentMessagingApiTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `list agent sessions reads the v2 agents route with the directory filter`() = runTest {
        var captured: Request? = null
        val api = api { request ->
            captured = request
            """{"data":[{"sessionID":"ses_build","agent":"build","directory":"/repo",
                "title":"Build","status":"idle","lastActive":42}]}"""
        }

        val sessions = api.listAgentSessions("/repo", null)

        assertEquals("GET", captured?.method)
        assertEquals("/api/session/agents", captured?.url?.encodedPath)
        assertEquals("/repo", captured?.url?.queryParameter("directory"))
        assertEquals(
            listOf(
                AgentSessionDto(
                    sessionID = "ses_build",
                    agent = "build",
                    directory = "/repo",
                    title = "Build",
                    status = "idle",
                    lastActive = 42L,
                ),
            ),
            sessions,
        )
    }

    @Test
    fun `send agent message posts sender agent text and urgency to the session route`() = runTest {
        var captured: Request? = null
        val api = api { request ->
            captured = request
            """{"data":{"target":"ses_target","delivery":"delivered"}}"""
        }

        val delivery = api.sendAgentMessage(
            sessionId = "ses_target",
            request = SendAgentMessageRequest(
                from = "ses_sender",
                agent = "build",
                text = "Tests are green.",
                urgent = true,
                replyTo = "msg_1",
            ),
            directory = "/repo",
            workspace = null,
        )

        assertEquals(AgentDeliveryDto(target = "ses_target", delivery = "delivered"), delivery)
        assertEquals("POST", captured?.method)
        assertEquals("/api/session/ses_target/agent-message", captured?.url?.encodedPath)
        val body = captured?.body?.let { requestBody ->
            Buffer().also(requestBody::writeTo).readUtf8()
        }.orEmpty()
        val payload = json.parseToJsonElement(body).jsonObject
        assertEquals("ses_sender", payload["from"]?.jsonPrimitive?.content)
        assertEquals("build", payload["agent"]?.jsonPrimitive?.content)
        assertEquals("Tests are green.", payload["text"]?.jsonPrimitive?.content)
        assertEquals(true, payload["urgent"]?.jsonPrimitive?.boolean)
        assertEquals("msg_1", payload["replyTo"]?.jsonPrimitive?.content)
    }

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
