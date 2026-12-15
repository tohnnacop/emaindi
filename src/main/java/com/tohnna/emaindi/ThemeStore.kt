package com.tohnna.emaindi

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode(val label: String) { System("Same as phone"), Light("Light"), Dark("Dark") }

/** The person's choice of light or dark, saved on the phone. Screens read [mode] and update by themselves. */
object ThemeStore {
    private const val PREFS = "settings"
    private const val KEY = "theme"

    var mode by mutableStateOf(ThemeMode.System)
        private set

    fun load(context: Context) {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
        mode = ThemeMode.entries.firstOrNull { it.name == saved } ?: ThemeMode.System
    }

    fun set(context: Context, newMode: ThemeMode) {
        mode = newMode
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, newMode.name).apply()
    }

    /** Same as phone -> Light -> Dark -> Same as phone ... */
    fun next(context: Context) {
        set(context, ThemeMode.entries[(mode.ordinal + 1) % ThemeMode.entries.size])
    }
}
