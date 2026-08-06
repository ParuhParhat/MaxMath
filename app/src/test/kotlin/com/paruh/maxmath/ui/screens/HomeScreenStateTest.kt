package com.paruh.maxmath.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paruh.maxmath.ui.theme.MaxMathTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS")
class HomeScreenStateTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun languageMenuShowsAllOptions() {
        compose.setContent {
            MaxMathTheme {
                HomeScreen(onNavigate = {})
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("language_menu_button").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Follow system").assertIsDisplayed()
        compose.onNodeWithText("Chinese").assertIsDisplayed()
        compose.onNodeWithText("English").assertIsDisplayed()
    }
}
