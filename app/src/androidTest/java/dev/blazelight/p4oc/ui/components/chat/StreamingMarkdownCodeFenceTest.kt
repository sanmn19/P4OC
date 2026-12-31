package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StreamingMarkdownCodeFenceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun codeFence_longLineStaysSingleLineInsteadOfSoftWrapping() {
        val longLine = "val x = \"" + "a".repeat(300) + "\""
        composeRule.setContent {
            PocketCodeTheme {
                Box(modifier = Modifier.width(140.dp)) {
                    StreamingMarkdown(text = "```kotlin\n$longLine\n```")
                }
            }
        }

        val bounds = composeRule.onNodeWithText(longLine, substring = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val density = InstrumentationRegistry.getInstrumentation()
            .targetContext.resources.displayMetrics.density
        val maxSingleLineHeight = 32f * density
        assertTrue(
            "code fence line wrapped: height=${bounds.height}, max=$maxSingleLineHeight",
            bounds.height < maxSingleLineHeight,
        )
    }
}
