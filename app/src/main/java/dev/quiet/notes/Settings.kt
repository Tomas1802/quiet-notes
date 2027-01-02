package dev.quiet.notes

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How notes are laid out on the home screen. */
enum class Arrangement(val label: String, val icon: Int) {
    Grid("Grid", R.drawable.ic_dashboard),
    List("List", R.drawable.ic_view_agenda),
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("look", Context.MODE_PRIVATE)

    /** Null follows the phone's light or dark mode. */
    var theme by mutableStateOf(NoteThemes.find { it.name == prefs.getString("theme", null) })
        private set
    /** Whether the lamp of Lamplight is on. */
    var lit by mutableStateOf(prefs.getBoolean("lit", true))
        private set
    var arrangement by mutableStateOf(Arrangement.entries.find { it.name == prefs.getString("view", null) } ?: Arrangement.Grid)
        private set

    fun use(choice: NoteTheme?) {
        theme = choice
        prefs.edit().putString("theme", choice?.name).apply()
    }

    fun switchLamp() {
        lit = !lit
        prefs.edit().putBoolean("lit", lit).apply()
    }

    fun use(choice: Arrangement) {
        arrangement = choice
        prefs.edit().putString("view", choice.name).apply()
    }
}
