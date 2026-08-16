package com.paruh.maxmath.ui.console

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.MutableWindowInsets
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paruh.maxmath.ui.theme.MaxMathTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalLayoutApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS")
class ConsoleImeLayoutTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var activityController: ActivityController<ComponentActivity>

    @Before
    fun createHostActivity() {
        activityController = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }

    @After
    fun destroyHostActivity() {
        activityController.pause().stop().destroy()
    }

    @Test
    fun softwareKeyboardKeepsTabsFixedAndResizesContent() {
        val contentInsets = MutableWindowInsets()

        compose.runOnUiThread {
            activityController.get().setContent {
                MaxMathTheme {
                    ConsoleScaffold(
                        selectedTab = 0,
                        onTabSelected = {},
                        onBack = {},
                        contentWindowInsets = contentInsets,
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .size(1.dp)
                                    .testTag("console_test_content_bottom"),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val tabsTopBefore = bounds("console_tab_row").top
        val contentBottomBefore = bounds("console_test_content_bottom").bottom

        compose.runOnIdle {
            contentInsets.insets = WindowInsets(bottom = IME_HEIGHT_PX)
        }
        compose.waitForIdle()

        val tabsTopAfter = bounds("console_tab_row").top
        val contentBottomAfter = bounds("console_test_content_bottom").bottom

        assertEquals(tabsTopBefore, tabsTopAfter, POSITION_TOLERANCE_PX)
        assertEquals(
            contentBottomBefore - IME_HEIGHT_PX,
            contentBottomAfter,
            POSITION_TOLERANCE_PX,
        )
    }

    private fun bounds(tag: String) = compose
        .onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode()
        .boundsInRoot

    private companion object {
        const val IME_HEIGHT_PX = 240
        const val POSITION_TOLERANCE_PX = 1f
    }
}
