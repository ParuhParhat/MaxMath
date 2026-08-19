package com.paruh.maxmath.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.paruh.maxmath.R
import java.util.Locale

/** 应用内可选语言。 */
enum class AppLanguage(@param:StringRes val labelRes: Int, val code: String) {
    SYSTEM(R.string.language_system, "system"),
    ZH(R.string.language_zh, "zh"),
    EN(R.string.language_en, "en"),
}

/**
 * 应用内语言：跟随系统 / 中文 / English。
 * 选择持久化在 SharedPreferences，通过 attachBaseContext 包装生效。
 */
object AppLocale {

    private const val PREFS_NAME = "settings"
    private const val KEY_LOCALE = "app_locale"

    fun current(context: Context): AppLanguage =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LOCALE, null)
            ?.let { saved -> AppLanguage.entries.firstOrNull { it.code == saved } }
            ?: AppLanguage.SYSTEM

    fun set(context: Context, value: AppLanguage) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_LOCALE, value.code)
        }
    }

    /** 返回应用了所选语言的 base context；跟随系统时原样返回。 */
    fun wrap(base: Context): Context {
        val language = current(base)
        if (language == AppLanguage.SYSTEM) return base
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(Locale.forLanguageTag(language.code)))
        return base.createConfigurationContext(config)
    }
}
