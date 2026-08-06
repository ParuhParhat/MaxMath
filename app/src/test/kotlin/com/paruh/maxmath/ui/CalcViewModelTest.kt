package com.paruh.maxmath.ui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalcViewModelTest {

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN")
    fun nullMessageFallsBackToLocalizedChinese() {
        val vm = CalcViewModel(ApplicationProvider.getApplicationContext())
        vm.showError(null)
        assertTrue(vm.state.value.error!!.contains("输入无效"))
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS")
    fun nullMessageFallsBackToLocalizedEnglish() {
        val vm = CalcViewModel(ApplicationProvider.getApplicationContext())
        vm.showError(null)
        assertEquals("Invalid input", vm.state.value.error)
    }
}
