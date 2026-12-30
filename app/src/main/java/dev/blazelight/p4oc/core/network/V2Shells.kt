package dev.blazelight.p4oc.core.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.IOException

/** Location-scoped v2 shell commands: running background jobs (`/api/experimental/job`) and Stop. */
internal class V2Shells(
    private val http: V2Http,
    private val json: Json,
) {
    private val shellJson = Json(from = json) { ignoreUnknownKeys = true }

    /** Running background shell jobs owned by [sessionId], from the server job registry. */
    suspend fun listRunning(sessionId: String): List<V2ShellInfo> {
        val path = "api/experimental/job"
        val query = mapOf(
            "sessionID" to sessionId,
            "kind" to "shell",
            "status" to "running",
        )
        val data = http.request("GET", path, query).shellData(path) as? JsonArray
            ?: throw IOException("OpenCode v2 returned an invalid job list for $path")
        return data.map { element -> decodeShell(element, path) }
    }

    suspend fun remove(id: String, directory: String?) {
        http.request("DELETE", "api/shell/$id", location(directory))
    }

    private fun decodeShell(element: JsonElement, path: String): V2ShellInfo = try {
        shellJson.decodeFromJsonElement(V2ShellInfo.serializer(), element)
    } catch (e: SerializationException) {
        throw IOException("OpenCode v2 returned an invalid shell job for $path", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("OpenCode v2 returned an invalid shell job for $path", e)
    }

    private fun location(directory: String?): Map<String, String?> =
        if (directory == null) emptyMap() else mapOf("location[directory]" to directory)

    private fun JsonElement.shellData(path: String): JsonElement =
        (this as? JsonObject)?.get("data")
            ?: throw IOException("OpenCode v2 returned no shell job data for $path")
}

@Serializable
data class V2ShellInfo(
    val id: String,
    @SerialName("shellID") val shellId: String? = null,
    @SerialName("sessionID") val sessionId: String? = null,
    val kind: String? = null,
    val status: String,
    val command: String? = null,
    val title: String? = null,
    val time: V2ShellTime? = null,
) {
    val shellID: String get() = shellId?.takeIf(String::isNotBlank) ?: id
    val displayCommand: String get() = command?.takeIf(String::isNotBlank) ?: title.orEmpty()
    val startedAt: Long? get() = time?.started
}

@Serializable
data class V2ShellTime(
    val started: Long? = null,
    val completed: Long? = null,
)
