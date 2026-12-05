package com.github.avbox.osc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.R
import com.github.avbox.osc.testing.TestApplication
import com.github.avbox.osc.util.CloudShareLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = TestApplication::class)
class DetailShareLinksTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComposeTestActivity>()

    @Test
    fun emptyLinksHideSectionAndCopyAction() {
        rule.setContent {
            MaterialTheme {
                DetailShareLinks(emptyList(), {})
            }
        }
        rule.onNodeWithText(rule.activity.getString(R.string.detail_share_links)).assertDoesNotExist()
        rule.onNodeWithText(copyLabel()).assertDoesNotExist()
    }

    @Test
    fun sharesCopyExactUrlsOnceInSourceOrder() {
        val first = CloudShareLink("https://pan.quark.cn/s/first?pwd=a1b2", "Quark")
        val second = CloudShareLink("https://pan.baidu.com/s/second?pwd=c3d4", "")
        val copied = mutableListOf<String>()
        rule.setContent {
            MaterialTheme {
                DetailShareLinks(listOf(first, second), copied::add)
            }
        }
        rule.onNodeWithText(first.lineName).assertIsDisplayed()
        rule.onNodeWithText(first.url).assertIsDisplayed()
        rule.onNodeWithText(second.url).assertIsDisplayed()
        val buttons = rule.onAllNodesWithText(copyLabel())
        buttons.assertCountEquals(2)
        buttons[0].assertHasClickAction().performClick()
        rule.runOnIdle { assertEquals(listOf(first.url), copied) }
        buttons[1].assertHasClickAction().performClick()
        rule.runOnIdle { assertEquals(listOf(first.url, second.url), copied) }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-port")
    fun largeFontLongContentKeepsCopyActionInsideScreenAndTouchable() {
        val link = CloudShareLink("https://pan.quark.cn/s/" + "a".repeat(150), "Long source name ".repeat(20))
        val copied = mutableListOf<String>()
        var minimumTargetPx = 0f
        rule.setContent {
            val density = LocalDensity.current
            minimumTargetPx = with(density) { 48.dp.toPx() }
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MaterialTheme {
                    Box(Modifier.width(360.dp).testTag("viewport")) {
                        DetailShareLinks(listOf(link), copied::add)
                    }
                }
            }
        }
        val viewport = rule.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
        val button = rule.onNodeWithText(copyLabel()).assertIsDisplayed().assertHasClickAction()
        val bounds = button.fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.left >= viewport.left && bounds.right <= viewport.right)
        assertTrue(bounds.height >= minimumTargetPx)
        button.performClick()
        rule.runOnIdle { assertEquals(listOf(link.url), copied) }
    }

    private fun copyLabel(): String = rule.activity.getString(R.string.detail_copy_share_link)
}
