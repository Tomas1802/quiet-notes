package dev.quiet.notes

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "Notes"
private const val LOCAL_DELAY_MS = 400L
private const val DRIVE_DELAY_MS = 2_500L
private const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

sealed interface Drive {
    data object Off : Drive
    data object Saving : Drive
    /** [inDrive] is false when the chosen file is somewhere else, such as the phone's own storage. */
    data class Saved(val at: Long, val inDrive: Boolean) : Drive
    data class Failed(val why: String) : Drive

    val needsAttention get() = this is Failed || this is Saved && !inDrive
}

/** Google Drive hands out its files under this name, plus ".legacy" on some phones. */
fun isInDrive(authority: String?) = authority.orEmpty().startsWith("com.google.android.apps.docs.storage")

/**
 * Holds every note. Edits are saved on the phone almost at once, then to the connected Drive file.
 * State is only touched on the main thread; file work runs on IO.
 */
class Store(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val file = AtomicFile(File(context.filesDir, "notes.json.gz"))
    private val prefs = context.getSharedPreferences("drive", Context.MODE_PRIVATE)
    private val localLock = Mutex()
    private val driveLock = Mutex()
    private var pending: Job? = null
    private var localFailed = false

    var notes by mutableStateOf(load())
        private set
    var drive by mutableStateOf(if (uri == null) Drive.Off else Drive.Saving)
        private set

    private var uri: Uri?
        get() = prefs.getString("uri", null)?.let(Uri::parse)
        set(value) = prefs.edit().putString("uri", value?.toString()).apply()

    /** True until the first successful save into a file this app created: some providers can't read it before then. */
    private var fresh: Boolean
        get() = prefs.getBoolean("fresh", false)
        set(value) = prefs.edit().putBoolean("fresh", value).apply()

    /** A note that doesn't exist yet starts out blank. */
    fun find(id: Long): Note =
        notes.find { it.id == id } ?: Note(id, font = DEFAULT_FONT)

    fun edit(id: Long, change: Note.() -> Note) {
        val old = find(id)
        val new = old.change()
        if (new == old) return
        // Always later than the version it replaces, even if another device's clock runs ahead.
        val stamped = new.copy(modified = maxOf(System.currentTimeMillis(), old.modified + 1))
        notes = notes.filter { it.id != id } + stamped
        pending?.cancel()
        pending = scope.launch {
            delay(LOCAL_DELAY_MS)
            scope.launch { saveLocal() }
            delay(DRIVE_DELAY_MS)
            sync()
        }
    }

    /** Leaving the app: save now instead of waiting for the pause in typing. */
    fun flush() {
        if (pending?.isActive != true) return
        pending?.cancel()
        scope.launch { saveLocal() }
        sync()
    }

    fun connect(picked: Uri, created: Boolean) {
        try {
            context.contentResolver.takePersistableUriPermission(picked, READ_WRITE)
        } catch (e: SecurityException) {
            Log.w(TAG, "No lasting write access", e)
            drive = Drive.Failed("That file is read-only. Choose one you can edit.")
            return
        }
        if (uri != picked) release()
        uri = picked
        fresh = created
        sync()
    }

    fun disconnect() {
        release()
        uri = null
        drive = Drive.Off
    }

    private fun release() {
        val old = uri ?: return
        try {
            context.contentResolver.releasePersistableUriPermission(old, READ_WRITE)
        } catch (e: SecurityException) {
            Log.i(TAG, "Access was already gone", e)
        }
    }

    fun sync() {
        scope.launch {
            if (localFailed) saveLocal()
            driveLock.withLock { uri?.let { exchange(it) } }
        }
    }

    /** Reads the Drive file, merges it with what's here, and writes back only if that changed something. */
    private suspend fun exchange(target: Uri) {
        drive = Drive.Saving
        val result = try {
            val remote = withContext(Dispatchers.IO) { if (fresh) readOrEmpty(target) else read(target) }
            // Merge into the notes as they are now, so typing during the download isn't lost.
            // ponytail: whole-note last-write-wins; keep both copies if you ever edit one note on two phones at once.
            val merged = merge(notes, remote, System.currentTimeMillis())
            if (merged != notes) {
                notes = merged
                saveLocal()
            }
            if (merged != remote) withContext(Dispatchers.IO) { write(target, encode(merged)) }
            if (uri == target) fresh = false
            Drive.Saved(System.currentTimeMillis(), isInDrive(target.authority))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // Document providers throw nearly anything across the process boundary.
            Log.w(TAG, "Sync failed", e)
            Drive.Failed(
                when (e) {
                    is BadFile -> "That file isn't a notes backup, or it's damaged, so it was left untouched. Your notes are safe on this phone. Create a new file or choose another."
                    is SecurityException -> "Access to the notes file was removed. Choose it again."
                    else -> "Couldn't reach the notes file. Your notes are safe on this phone and will be saved there next time."
                }
            )
        }
        if (uri == target && !localFailed) drive = result
    }

    private fun readOrEmpty(target: Uri): List<Note> = try {
        read(target)
    } catch (e: Exception) {
        Log.i(TAG, "New file can't be read yet", e)
        emptyList()
    }

    private fun read(target: Uri): List<Note> {
        val input = context.contentResolver.openInputStream(target) ?: throw IOException("Provider returned no stream")
        return decode(input.use { it.readCapped() })
    }

    private fun write(target: Uri, bytes: ByteArray) {
        val resolver = context.contentResolver
        val output = try {
            resolver.openOutputStream(target, "wt")
        } catch (e: Exception) {
            Log.i(TAG, "Provider has no truncate mode", e) // decode() ignores leftovers after a shorter write
            resolver.openOutputStream(target, "w")
        } ?: throw IOException("Provider returned no stream")
        output.use { it.write(bytes) }
    }

    private suspend fun saveLocal() = localLock.withLock {
        val snapshot = notes
        try {
            withContext(Dispatchers.IO) {
                val out = file.startWrite()
                try {
                    out.write(encode(snapshot))
                    file.finishWrite(out)
                } catch (e: IOException) {
                    file.failWrite(out)
                    throw e
                }
            }
            if (localFailed) {
                localFailed = false
                if (uri == null) drive = Drive.Off
            }
        } catch (e: IOException) {
            Log.e(TAG, "Local save failed", e)
            localFailed = true
            drive = Drive.Failed("This phone is out of space, so your last change isn't saved yet.")
        }
    }

    // ponytail: read on the main thread at launch; it's one small file.
    private fun load(): List<Note> = try {
        decode(file.readFully())
    } catch (e: FileNotFoundException) {
        emptyList()
    } catch (e: IOException) {
        Log.e(TAG, "Local notes unreadable, keeping a copy", e)
        file.baseFile.copyTo(File(context.filesDir, "unreadable-${System.currentTimeMillis()}.gz"))
        emptyList()
    }
}
