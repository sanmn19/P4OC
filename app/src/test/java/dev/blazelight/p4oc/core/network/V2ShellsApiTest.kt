package dev.blazelight.p4oc.core.network

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class V2ShellsApiTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `listRunning reads running shell jobs for the session`() = runTest {
        var captured: Request? = null
        val shells = shells { request ->
            captured = request
            """{"data":[
              {"kind":"shell","id":"sh_bg","sessionID":"ses_chat","status":"running",
               "title":"python3 -u -m research_agent run","time":{"started":1798614594243},
               "shellID":"sh_bg","command":"python3 -u -m research_agent run"},
              {"kind":"shell","id":"sh_other","sessionID":"ses_chat","status":"running",
               "title":"echo hi","time":{"started":1798614594244},
               "shellID":"sh_other","command":"echo hi"}
            ]}"""
        }

        val listed = shells.listRunning("ses_chat")

        assertEquals("GET", captured?.method)
        assertEquals("/api/experimental/job", captured?.url?.encodedPath)
        assertEquals("ses_chat", captured?.url?.queryParameter("sessionID"))
        assertEquals("shell", captured?.url?.queryParameter("kind"))
        assertEquals("running", captured?.url?.queryParameter("status"))
        assertEquals(2, listed.size)
        val background = listed.first()
        assertEquals("sh_bg", background.id)
        assertEquals("sh_bg", background.shellID)
        assertEquals("ses_chat", background.sessionId)
        assertEquals("running", background.status)
        assertEquals("python3 -u -m research_agent run", background.displayCommand)
        assertEquals(1798614594243L, background.startedAt)
        val other = listed.last()
        assertEquals("sh_other", other.shellID)
        assertEquals(1798614594244L, other.startedAt)
    }

    @Test
    fun `listRunning falls back to title when command is omitted`() = runTest {
        val shells = shells { _ ->
            """{"data":[{"kind":"shell","id":"sh_1","sessionID":"ses_chat","status":"running",
               "title":"python run.py","time":{}}]}"""
        }

        val shell = shells.listRunning("ses_chat").single()

        assertEquals("sh_1", shell.shellID)
        assertEquals("python run.py", shell.displayCommand)
        assertNull(shell.startedAt)
    }

    @Test
    fun `remove deletes the shell id at the directory`() = runTest {
        var captured: Request? = null
        val shells = shells { request ->
            captured = request
            ""
        }

        shells.remove("sh_bg", "/repo")

        assertEquals("DELETE", captured?.method)
        assertEquals("/api/shell/sh_bg", captured?.url?.encodedPath)
        assertEquals("/repo", captured?.url?.queryParameter("location[directory]"))
    }

    private fun shells(respond: (Request) -> String): V2Shells {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = respond(request).toResponseBody("application/json".toMediaType())
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body)
                .build()
        }.build()
        return V2Shells(V2Http("http://v2.test", client, json), json)
    }
}
