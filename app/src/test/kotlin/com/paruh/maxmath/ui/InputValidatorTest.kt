package com.paruh.maxmath.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InputValidatorTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN")
    fun invalidCellThrowsLocalizedChinese() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            InputValidator.requireParsable(context, listOf(listOf("(x+1")), raw = false)
        }
        assertTrue(e.message!!.contains("无法解析"))
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS")
    fun invalidCellThrowsLocalizedEnglish() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            InputValidator.requireParsable(context, listOf(listOf("(x+1")), raw = false)
        }
        assertTrue(e.message!!.contains("cannot be parsed"))
    }

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN")
    fun rawModeSkipsValidation() {
        InputValidator.requireParsable(context, listOf(listOf("(x+1")), raw = true)
    }
}
