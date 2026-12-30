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

/** How fast a board's screens are drawn. [bps] 0: as fast as they come. A modem sent ten bits for each byte. */
enum class ModemSpeed(val label: String, val bps: Int) {
    FULL("Full speed", 0),
    B2400("2400 bps", 2400),
    B9600("9600 bps", 9600),
    B14400("14,400 bps", 14_400),
    B28800("28,800 bps", 28_800),
}

/** Choices that apply to the whole app. Nothing secret belongs here. */
data class AppSettings(
    val sound: Boolean = true,
    val theme: AppTheme = AppTheme.STANDARD,
    val font: TerminalFont = TerminalFont.CLASSIC,
    val speed: ModemSpeed = ModemSpeed.FULL,
    /** Play a modem's dialing and handshake before each call. */
    val dialSound: Boolean = false,
    /** The "turn your phone sideways" line has been shown. Not a choice, so it is not in backups. */
    val rotateHintShown: Boolean = false,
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
            p[SPEED] = s.speed.name
            p[DIAL] = s.dialSound
            p[ROTATE] = s.rotateHintShown
        }
    }

    private fun read(p: Preferences) = AppSettings(
        sound = p[SOUND] ?: true,
        theme = AppTheme.entries.firstOrNull { it.name == p[THEME] } ?: AppTheme.STANDARD,
        font = TerminalFont.entries.firstOrNull { it.name == p[FONT] } ?: TerminalFont.CLASSIC,
        speed = ModemSpeed.entries.firstOrNull { it.name == p[SPEED] } ?: ModemSpeed.FULL,
        dialSound = p[DIAL] ?: false,
        rotateHintShown = p[ROTATE] ?: false,
    )

    private companion object {
        val SOUND = booleanPreferencesKey("sound")
        val THEME = stringPreferencesKey("theme")
        val FONT = stringPreferencesKey("font")
        val SPEED = stringPreferencesKey("speed")
        val DIAL = booleanPreferencesKey("dial_sound")
        val ROTATE = booleanPreferencesKey("rotate_hint_shown")
    }
}
