package dev.blazelight.p4oc.ui.screens.chat.miniagent

import org.junit.Assert.assertEquals
import org.junit.Test

class MiniAgentOverlayGeometryTest {
    private val phone = MiniAgentViewport(width = 400f, height = 700f)

    @Test
    fun `unset layout defaults to a centered card within the viewport`() {
        val layout = resolveMiniAgentLayout(MiniAgentLayout(), phone)

        assertEquals(MiniAgentLayout(x = 40f, y = 190f, width = 320f, height = 320f), layout)
    }

    @Test
    fun `saved layout is clamped when the viewport shrinks`() {
        val saved = MiniAgentLayout(x = 500f, y = -100f, width = 999f, height = 50f)

        val layout = resolveMiniAgentLayout(saved, phone)

        assertEquals(MiniAgentLayout(x = 8f, y = 8f, width = 384f, height = 200f), layout)
    }

    @Test
    fun `moving clamps both axes inside the viewport`() {
        val start = resolveMiniAgentLayout(MiniAgentLayout(), phone)

        val farLeft = moveMiniAgentLayout(start, dragX = -10_000f, dragY = -10_000f, viewport = phone)
        val farRight = moveMiniAgentLayout(start, dragX = 10_000f, dragY = 10_000f, viewport = phone)

        assertEquals(8f, farLeft.x)
        assertEquals(8f, farLeft.y)
        assertEquals(72f, farRight.x)
        assertEquals(372f, farRight.y)
        assertEquals(start.width, farRight.width)
        assertEquals(start.height, farRight.height)
    }

    @Test
    fun `corner resize changes width and height while the edge handle changes width only`() {
        val start = resolveMiniAgentLayout(MiniAgentLayout(), phone)

        val corner = resizeMiniAgentLayout(start, dragX = 100f, dragY = 100f, viewport = phone, resizeHeight = true)
        val widthOnly = resizeMiniAgentLayout(start, dragX = 100f, dragY = 100f, viewport = phone, resizeHeight = false)

        assertEquals(352f, corner.width)
        assertEquals(420f, corner.height)
        assertEquals(start.x, corner.x)
        assertEquals(start.y, corner.y)
        assertEquals(352f, widthOnly.width)
        assertEquals(start.height, widthOnly.height)
    }

    @Test
    fun `resize enforces minimum width and height and cannot leave the viewport`() {
        val start = resolveMiniAgentLayout(MiniAgentLayout(), phone)

        val tiny = resizeMiniAgentLayout(
            start = start,
            dragX = -10_000f,
            dragY = -10_000f,
            viewport = phone,
            resizeHeight = true,
        )
        val huge = resizeMiniAgentLayout(
            start = start,
            dragX = 10_000f,
            dragY = 10_000f,
            viewport = phone,
            resizeHeight = true,
        )

        assertEquals(MiniAgentLayout(x = 40f, y = 190f, width = 232f, height = 200f), tiny)
        assertEquals(MiniAgentLayout(x = 40f, y = 190f, width = 352f, height = 502f), huge)
    }
}
