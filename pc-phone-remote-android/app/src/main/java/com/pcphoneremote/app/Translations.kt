package com.pcphoneremote.app

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object Translations {
    val LANG_CODES = arrayOf("en", "ru", "uk", "sk", "cs", "ja", "de", "es", "fr", "pl")
    val LANG_NAMES = arrayOf(
        "English",
        "Русский",
        "Українська",
        "Slovenčina",
        "Čeština",
        "日本語",
        "Deutsch",
        "Español",
        "Français",
        "Polski"
    )

    @Volatile
    private var appContext: Context? = null
    private val localeResCache = ConcurrentHashMap<String, Resources>()

    fun init(context: Context) {
        val app = context.applicationContext
        if (appContext !== app) {
            appContext = app
            localeResCache.clear()
        }
    }

    private fun resourcesForLang(lang: String): Resources? {
        val base = appContext ?: return null
        val clean = lang.lowercase(Locale.ROOT).ifBlank { "en" }
        return localeResCache.getOrPut(clean) {
            val cfg = Configuration(base.resources.configuration)
            cfg.setLocale(Locale.forLanguageTag(clean))
            base.createConfigurationContext(cfg).resources
        }
    }

    fun tr(lang: String, key: String): String {
        val resId = StringResLookup.KEY_TO_RES[key] ?: return key
        val res = resourcesForLang(lang) ?: return key
        return try {
            res.getString(resId)
        } catch (_: Exception) {
            key
        }
    }

    fun currentLang(context: Context): String {
        init(context)
        return context.applicationContext
            .getSharedPreferences("pc_remote_settings", Context.MODE_PRIVATE)
            .getString("lang", "ru") ?: "ru"
    }

    fun tr(context: Context, key: String): String {
        init(context)
        return tr(currentLang(context), key)
    }
}
