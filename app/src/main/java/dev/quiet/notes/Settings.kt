package dev.quiet.notes

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How notes are laid out on the home screen. */
enum class Arrangement(val label: String, val icon: Int) {
    Board("Board", R.drawable.ic_dashboard),
    Pages("Pages", R.drawable.ic_view_agenda),
    Lines("Lines", R.drawable.ic_reorder),
    Pile("Pile", R.drawable.ic_stacks),
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("look", Context.MODE_PRIVATE)

    /** Null follows the phone's light or dark mode. */
    var theme by mutableStateOf(NoteThemes.find { it.name == prefs.getString("theme", null) })
        private set
    var arrangement by mutableStateOf(Arrangement.entries.find { it.name == prefs.getString("view", null) } ?: Arrangement.Board)
        private set

    fun use(choice: NoteTheme?) {
        theme = choice
        prefs.edit().putString("theme", choice?.name).apply()
    }

    fun use(choice: Arrangement) {
        arrangement = choice
        prefs.edit().putString("view", choice.name).apply()
    }
}
