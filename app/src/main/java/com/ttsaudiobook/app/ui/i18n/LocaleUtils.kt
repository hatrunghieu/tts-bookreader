package com.ttsaudiobook.app.ui.i18n

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import com.ttsaudiobook.app.R
import com.ttsaudiobook.app.data.AppLanguage
import com.ttsaudiobook.app.data.ReaderTheme
import java.util.Locale

sealed class UiText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText()
    data class Plain(val text: String) : UiText()

    fun resolve(context: Context): String = when (this) {
        is Res -> if (args.isEmpty()) context.getString(id) else context.getString(id, *args.toTypedArray())
        is Plain -> text
    }
}

fun Context.withAppLanguage(language: AppLanguage): Context {
    val locale = when (language) {
        AppLanguage.SYSTEM -> return this
        AppLanguage.EN -> Locale("en")
        AppLanguage.VI -> Locale("vi")
    }
    val config = Configuration(resources.configuration)
    config.setLocale(locale)
    return createConfigurationContext(config)
}

@StringRes
fun ReaderTheme.labelRes(): Int = when (this) {
    ReaderTheme.LIGHT -> R.string.theme_light
    ReaderTheme.SEPIA -> R.string.theme_sepia
    ReaderTheme.DARK -> R.string.theme_dark
    ReaderTheme.AMOLED -> R.string.theme_amoled
}

@StringRes
fun AppLanguage.labelRes(): Int = when (this) {
    AppLanguage.SYSTEM -> R.string.language_system
    AppLanguage.EN -> R.string.language_english
    AppLanguage.VI -> R.string.language_vietnamese
}
