package dev.blazelight.p4oc.data.remote.dto

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelReasoningEffortsTest {
    @Test
    fun `reads reasoning efforts from top level variants in server order`() {
        val model = model(
            variants = buildJsonObject {
                putJsonObject("max") {}
                putJsonObject("low") {}
                putJsonObject("medium") {}
                putJsonObject("high") {}
                putJsonObject("minimal") {}
            }
        )

        assertEquals(listOf("max", "low", "medium", "high", "minimal"), model.reasoningEfforts())
    }

    @Test
    fun `reads reasoning efforts from variants option in server order`() {
        val model = model(
            options = buildJsonObject {
                putJsonObject("variants") {
                    putJsonObject("max") {}
                    putJsonObject("low") {}
                    putJsonObject("medium") {}
                    putJsonObject("high") {}
                    putJsonObject("minimal") {}
                }
            }
        )

        assertEquals(listOf("max", "low", "medium", "high", "minimal"), model.reasoningEfforts())
    }

    @Test
    fun `reads reasoning efforts from singular variant option`() {
        val model = model(
            options = buildJsonObject {
                putJsonObject("variant") {
                    putJsonObject("high") {}
                    putJsonObject("max") {}
                }
            }
        )

        assertEquals(listOf("high", "max"), model.reasoningEfforts())
    }

    @Test
    fun `does not infer efforts for DeepSeek V4 reasoning model without variants`() {
        val model = model(id = "deepseek-v4-pro")

        assertEquals(emptyList<String>(), model.reasoningEfforts())
    }

    @Test
    fun `does not infer efforts for non DeepSeek reasoning model without variants`() {
        val model = model(id = "claude-sonnet-4", providerId = "anthropic")

        assertEquals(emptyList<String>(), model.reasoningEfforts())
    }

    @Test
    fun `send message serializes selected effort as opencode variant`() {
        val request = SendMessageRequest(
            variant = "high",
            parts = listOf(PartInputDto(type = "text", text = "hello"))
        )

        val json = Json.encodeToString(request)

        assertTrue(json.contains("\"variant\":\"high\""))
        assertFalse(json.contains("reasoningEffort"))
    }

    @Test
    fun `resolves slider values from numeric variants and named aliases`() {
        val control = effortControl()

        assertEquals(62, control.valueFor("medium"))
        assertEquals(62, control.valueFor("62"))
        assertEquals(50, control.valueFor("50"))
        assertEquals(null, control.valueFor("high"))
        assertEquals(null, control.valueFor(null))
    }

    @Test
    fun `labels a numeric selection with its alias`() {
        val control = effortControl()

        assertEquals("medium (62)", control.labelFor("62"))
        assertEquals("medium", control.labelFor("medium"))
        assertEquals("max", control.labelFor("max"))
        assertEquals("default", control.labelFor(null))
    }

    @Test
    fun `selects the alias variant for an aliased slider position`() {
        val control = effortControl()

        assertEquals("medium", control.selectionFor(62))
        assertEquals("75", control.selectionFor(75))
        assertEquals("100", control.selectionFor(100))
    }

    @Test
    fun `defaults an integer range to the maximum variant`() {
        val model = ModelDto(
            id = "DeepSeek-V4.1-Flash",
            providerId = "local-vllm",
            name = "DeepSeek",
            effort = ModelEffortDto(
                values = listOf("low", "medium", "high", "max"),
                integer = ModelEffortRangeDto(min = 50, max = 100),
                default = "high",
                aliases = mapOf("medium" to 62)
            ),
            variants = buildJsonObject {
                putJsonObject("low") {}
                putJsonObject("medium") {}
                putJsonObject("high") {}
                putJsonObject("max") {}
                for (value in 50..100) putJsonObject(value.toString()) {}
            }
        )

        assertEquals("100", model.defaultMaxEffort())
    }

    @Test
    fun `defaults named efforts to the highest advertised level`() {
        val model = ModelDto(
            id = "string-model",
            providerId = "p",
            name = "string",
            effort = ModelEffortDto(values = listOf("low", "medium", "high", "max")),
            variants = buildJsonObject {
                putJsonObject("low") {}
                putJsonObject("medium") {}
                putJsonObject("high") {}
                putJsonObject("max") {}
            }
        )

        assertEquals("max", model.defaultMaxEffort())
    }

    @Test
    fun `defaults legacy named variants by level order`() {
        val model = ModelDto(
            id = "legacy",
            providerId = "p",
            name = "legacy",
            variants = buildJsonObject {
                putJsonObject("medium") {}
                putJsonObject("low") {}
                putJsonObject("high") {}
            }
        )

        assertEquals("high", model.defaultMaxEffort())
    }

    @Test
    fun `falls back to the last variant when names are unknown`() {
        val model = ModelDto(
            id = "custom",
            providerId = "p",
            name = "custom",
            variants = buildJsonObject {
                putJsonObject("alpha") {}
                putJsonObject("omega") {}
            }
        )

        assertEquals("omega", model.defaultMaxEffort())
    }

    @Test
    fun `returns null when a model has no efforts`() {
        val model = ModelDto(id = "plain", providerId = "p", name = "plain")

        assertEquals(null, model.defaultMaxEffort())
    }

    private fun effortControl() = ModelEffortDto(
        values = listOf("low", "medium", "high", "max"),
        integer = ModelEffortRangeDto(min = 50, max = 100),
        default = "high",
        aliases = mapOf("medium" to 62)
    )

    private fun model(
        id: String = "deepseek-v4-flash",
        providerId: String = "deepseek",
        options: kotlinx.serialization.json.JsonObject? = null,
        variants: kotlinx.serialization.json.JsonObject? = null
    ) = ModelDto(
        id = id,
        providerId = providerId,
        name = id,
        capabilities = ModelCapabilitiesDto(reasoning = true),
        options = options,
        variants = variants
    )
}
