package com.barelybooting.rip.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** App colours (#10). They never touch a board's own picture or text colours. */
enum class AppTheme(val label: String) { STANDARD("Standard"), GREEN("Green phosphor"), AMBER("Amber phosphor") }

/** Font of the text terminal. */
enum class TerminalFont(val label: String) { SYSTEM("Phone's monospace font"), CLASSIC("Classic PC font") }

/** Choices that apply to the whole app. Nothing secret belongs here. */
data class AppSettings(
    val sound: Boolean = true,
    val theme: AppTheme = AppTheme.STANDARD,
    val font: TerminalFont = TerminalFont.SYSTEM,
)

/** Under files/datastore/ like the profiles, so it is excluded from cloud backup and device transfer. */
private val Context.appSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")

class AppSettingsStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.appSettingsDataStore)

    val settings: Flow<AppSettings> = store.data.map(::read)

    suspend fun update(change: (AppSettings) -> AppSettings) {
        store.edit { p ->
            val s = change(read(p))
            p[SOUND] = s.sound
            p[THEME] = s.theme.name
            p[FONT] = s.font.name
        }
    }

    private fun read(p: Preferences) = AppSettings(
        sound = p[SOUND] ?: true,
        theme = AppTheme.entries.firstOrNull { it.name == p[THEME] } ?: AppTheme.STANDARD,
        font = TerminalFont.entries.firstOrNull { it.name == p[FONT] } ?: TerminalFont.SYSTEM,
    )

    private companion object {
        val SOUND = booleanPreferencesKey("sound")
        val THEME = stringPreferencesKey("theme")
        val FONT = stringPreferencesKey("font")
    }
}
