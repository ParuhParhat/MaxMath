package com.paruh.maxmath.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class AppLocaleTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun defaultsToSystem() {
        AppLocale.set(context, AppLanguage.SYSTEM)
        assertEquals(AppLanguage.SYSTEM, AppLocale.current(context))
    }

    @Test
    fun setPersistsAcrossReads() {
        AppLocale.set(context, AppLanguage.ZH)
        assertEquals(AppLanguage.ZH, AppLocale.current(context))
        AppLocale.set(context, AppLanguage.EN)
        assertEquals(AppLanguage.EN, AppLocale.current(context))
        AppLocale.set(context, AppLanguage.SYSTEM)
    }

    @Test
    fun systemLocaleReturnsBaseContext() {
        AppLocale.set(context, AppLanguage.SYSTEM)
        assertSame(context, AppLocale.wrap(context))
    }

    @Test
    fun wrapAppliesSelectedLocale() {
        AppLocale.set(context, AppLanguage.ZH)
        val wrapped = AppLocale.wrap(context)
        assertEquals("zh", wrapped.resources.configuration.locales[0].language)

        AppLocale.set(context, AppLanguage.EN)
        val wrappedEn = AppLocale.wrap(context)
        assertEquals("en", wrappedEn.resources.configuration.locales[0].language)

        AppLocale.set(context, AppLanguage.SYSTEM)
    }
}
