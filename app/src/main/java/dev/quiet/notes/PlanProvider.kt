package dev.quiet.notes

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

private val PLAN_TITLES = listOf("Tasks", "Habits", "Goals")

/** The pinned notes with these titles, by title. If there are two, the oldest counts. */
fun planNotes(notes: List<Note>): Map<String, Note> {
    val pinned = notes.filter { it.pinned && !it.archived && it.text.isNotBlank() }.sortedBy { it.id }
    return PLAN_TITLES.mapNotNull { title ->
        pinned.find { withoutInks(firstLine(it.text)).trim().equals(title, ignoreCase = true) }?.let { title to it }
    }.toMap()
}

/**
 * [text] with the first line that equals [old] replaced, or null if there is none. With a [section], only the lines between
 * that "## " heading and the next one count, because the same habit can stand under several days.
 */
fun replaceLine(text: String, section: String?, old: String, new: String): String? {
    if (new.any { it == '\n' || it == '\r' }) return null
    val lines = text.split('\n')
    val range = if (section == null) lines.indices else {
        val heading = lines.indexOfFirst { it.startsWith("## ") && it.drop(3).trim().equals(section.trim(), ignoreCase = true) }
        if (heading < 0) return null
        heading + 1 until ((heading + 1 until lines.size).firstOrNull { lines[it].startsWith("## ") } ?: lines.size)
    }
    val at = range.firstOrNull { lines[it] == old } ?: return null
    return lines.mapIndexed { i, line -> if (i == at) new else line }.joinToString("\n").takeIf { it.isNotBlank() } // blank means deleted
}

/**
 * Lets the user's launcher show and tick today's plan. It sees the notes of [planNotes] and nothing else, and only an app
 * signed with this app's key gets in. That is checked here, because Android grants a permission only if its owner was
 * installed first.
 *
 * - `query(NOTES)`: a row for each note, with "id", "title" and "text". Watch the address to hear about changes.
 * - `call("replaceLine", title, {section, old, new})`: "ok" is false if that line isn't there anymore, or couldn't be saved.
 * - `call("sync")`: starts bringing the phone and Drive in step, and comes back at once.
 */
class PlanProvider : ContentProvider() {
    private val store get() = (requireNotNull(context).applicationContext as App).store

    override fun onCreate() = true

    /** Calls come in on other threads, and the store lives on the main one. */
    private fun <T> onMain(work: suspend () -> T): T {
        val caller = Binder.getCallingUid()
        val known = requireNotNull(context).packageManager.checkSignatures(Process.myUid(), caller) == PackageManager.SIGNATURE_MATCH
        if (!known) throw SecurityException("Only apps signed like Notes can read the plan")
        return runBlocking(Dispatchers.Main) { work() }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val plan = onMain { planNotes(store.notes) }
        return MatrixCursor(projection ?: arrayOf("id", "title", "text")).apply {
            for ((title, note) in plan) newRow().add("id", note.id).add("title", title).add("text", note.text)
            setNotificationUri(requireNotNull(context).contentResolver, NOTES)
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ok = onMain {
            when (method) {
                "replaceLine" -> replace(arg, extras?.getString("section"), extras?.getString("old"), extras?.getString("new"))
                "sync" -> { store.syncSoon(); true }
                else -> throw IllegalArgumentException("Unknown method $method")
            }
        }
        return Bundle().apply { putBoolean("ok", ok) }
    }

    private suspend fun replace(title: String?, section: String?, old: String?, new: String?): Boolean {
        val note = planNotes(store.notes)[title] ?: return false
        val text = replaceLine(note.text, section, old ?: return false, new ?: return false) ?: return false
        return store.editNow(note.id) { copy(text = text) }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        val NOTES: Uri = Uri.parse("content://dev.quiet.notes.plan/notes")
    }
}
