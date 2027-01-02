package dev.quiet.notes

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "Notes"
private const val LOCAL_DELAY_MS = 400L
private const val DRIVE_DELAY_MS = 2_500L
private const val FRESH_MS = 5_000L
private const val SAVE_LATER = 1

sealed interface Drive {
    data object Off : Drive
    data object Saving : Drive
    data class Saved(val at: Long, val email: String) : Drive
    /** [lapsed] means that only signing in again helps. */
    data class Failed(val why: String, val lapsed: Boolean = false) : Drive
}

/**
 * Holds every note. Edits are saved on the phone almost at once, then to the file in Google Drive.
 * State is only touched on the main thread; file work runs on IO.
 */
class Store(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val file = AtomicFile(File(context.filesDir, "notes.json.gz"))
    private val prefs = context.getSharedPreferences("drive", Context.MODE_PRIVATE)
    private val localLock = Mutex()
    private val driveLock = Mutex()
    private val google by lazy { Google(context) }
    private val driveFile = DriveFile()
    @Volatile private var seen: Seen? = null
    @Volatile private var key: Pair<String, String>? = null // with its account, because one's key must never serve another
    private var pending: Job? = null
    private var localFailed = false

    var notes by mutableStateOf(load())
        private set
    private var toldPlan = planNotes(notes)
    var drive by mutableStateOf(if (email == null) Drive.Off else Drive.Saving)
        private set

    /** The Google account in use. */
    var email: String?
        get() = prefs.getString("email", null)
        private set(value) = prefs.edit().putString("email", value).apply()

    private var started = Note(0)

    /** Says in which [book] the note [id] goes, if it doesn't exist yet. */
    fun start(id: Long, book: String) {
        started = Note(id, font = DEFAULT_FONT, book = book, filed = if (book.isEmpty()) 0 else id)
    }

    /** A note that doesn't exist yet starts out blank. */
    fun find(id: Long): Note =
        notes.find { it.id == id } ?: started.takeIf { it.id == id } ?: Note(id, font = DEFAULT_FONT)

    fun edit(id: Long, change: Note.() -> Note) {
        val old = find(id)
        val new = old.change()
        if (new == old) return
        // Always later than the version it replaces, even if another device's clock runs ahead.
        val now = System.currentTimeMillis()
        val filed = if (new.book == old.book || new.filed != old.filed) new.filed else maxOf(now, old.filed + 1)
        put(new.copy(modified = maxOf(now, old.modified + 1), filed = filed))
    }

    /** Counts as one step later than before, and not as now, so that the book keeps its place on the shelf. */
    fun renameBook(from: String, to: String) {
        if (to != from) notes.filter { it.shelf == from && it.text.isNotBlank() }.forEach { edit(it.id) { copy(book = to, filed = filed + 1) } }
    }

    /** For a change from outside, after which Android may stop the app at once. True if it's saved; Drive follows. */
    suspend fun editNow(id: Long, change: Note.() -> Note): Boolean {
        edit(id, change)
        pending?.cancel()
        saveLocal()
        flush()
        return !localFailed
    }

    fun move(id: Long, order: Long) {
        val old = find(id)
        put(old.copy(order = order, moved = maxOf(System.currentTimeMillis(), old.moved + 1)))
    }

    private fun put(note: Note) {
        notes = notes.filter { it.id != note.id } + note
        pending?.cancel()
        pending = scope.launch {
            delay(LOCAL_DELAY_MS)
            scope.launch { saveLocal() }
            delay(DRIVE_DELAY_MS)
            scope.launch { sync() }
        }
    }

    /** Leaving the app: save now instead of waiting for the pause in typing. */
    fun flush() {
        if (pending?.isActive == true) {
            pending?.cancel()
            scope.launch { saveLocal() }
        }
        if (seen?.notes != notes) syncSurely()
    }

    /** For the launcher, which asks often. */
    fun syncSoon() {
        val last = drive as? Drive.Saved
        if (last == null || seen?.notes != notes || System.currentTimeMillis() - last.at !in 0..FRESH_MS) syncSurely()
    }

    private fun syncSurely() {
        if (email == null) return
        scope.launch { sync() }
        // Android may stop the app before that's done, or the phone may be offline.
        val job = JobInfo.Builder(SAVE_LATER, ComponentName(context, SaveJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
        context.getSystemService(JobScheduler::class.java).schedule(job)
    }

    /** Asks for an account; [show] opens Google's own screen, whose answer goes to [signedIn]. */
    fun signIn(show: (PendingIntent) -> Unit) = signingIn {
        val result = withContext(Dispatchers.IO) { google.ask() }
        val screen = result.pendingIntent
        if (result.hasResolution() && screen != null) show(screen) else enter(result)
    }

    /** Without [data], the person closed Google's screen. */
    fun signedIn(data: Intent?) {
        if (data != null) signingIn { enter(google.answer(data)) }
    }

    private suspend fun enter(result: AuthorizationResult) {
        val fresh = result.accessToken ?: throw SignedOut()
        drive = Drive.Saving
        val account = withContext(Dispatchers.IO) { driveFile.email(fresh) }
        email = account
        key = account to fresh
        seen = null
        sync()
    }

    private fun signingIn(work: suspend () -> Unit) {
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { // Play services wraps its errors in several kinds.
                Log.w(TAG, "Sign-in failed", e)
                val closed = (e as? ApiException)?.statusCode == CommonStatusCodes.CANCELED
                if (!closed) drive = Drive.Failed("Google didn't finish the sign-in. Check your connection and try again.", lapsed = true)
            }
        }
    }

    /** Only forgets the account here. Taking back the permission would sign out the PC too. */
    fun signOut() {
        email = null
        key = null
        seen = null
        drive = Drive.Off
    }

    /** Brings this phone and Drive in step. False if that should be tried again. */
    suspend fun sync(): Boolean {
        if (localFailed) saveLocal()
        return driveLock.withLock { email?.let { exchange(it) } ?: true }
    }

    private suspend fun exchange(account: String): Boolean {
        if (drive !is Drive.Failed && seen?.notes != notes) drive = Drive.Saving
        val result = try {
            withKey(account) { key ->
                agree(account, driveFile.exchange(key, seen, { runBlocking(Dispatchers.Main) { notes } }) { now -> runBlocking(Dispatchers.Main) { take(account, now) } })
            }
            Drive.Saved(System.currentTimeMillis(), account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // Play services wraps its errors in several kinds.
            Log.w(TAG, "Sync failed: $e", e) // the trace alone leaves out an unknown host
            when (e) {
                is BadFile -> Drive.Failed("The notes file in your Google Drive is damaged, so it was left untouched. Your notes are safe on this phone.")
                is SignedOut, is BadKey -> Drive.Failed("Google signed you out. Sign in again to keep your devices in step. Your notes are safe on this phone.", lapsed = true)
                is DriveFull -> Drive.Failed("Your Google Drive is full, so your last changes are only on this phone.")
                else -> Drive.Failed("Can't reach Google Drive. Your notes are safe on this phone and will be saved there when it's back.")
            }
        }
        if (email == account && !localFailed) drive = result
        return result is Drive.Saved || result is Drive.Failed && result.lapsed
    }

    /** Merges into the notes as they are now, so typing during the download isn't lost. */
    private suspend fun take(account: String, now: Seen): List<Note> {
        val base = seen?.common(now) ?: withContext(Dispatchers.IO) { read(common(now.id)) }
        val merged = merge(notes, now.notes, base, System.currentTimeMillis())
        if (merged != notes) {
            notes = merged
            saveLocal()
        }
        // What came in is in the notes here now, even if sending the rest fails. Next time it mustn't look new on both sides.
        if (merged != now.notes && !localFailed) withContext(Dispatchers.IO) { agree(account, now.copy(sent = merged)) }
        return merged
    }

    private fun agree(account: String, now: Seen) {
        if (now.id != seen?.id || now.notes != seen?.notes) write(common(now.id), now.notes)
        if (email == account) seen = now
    }

    /** Keys last about an hour, so a refused one is replaced once before giving up. */
    private suspend fun <T> withKey(account: String, work: (String) -> T): T = withContext(Dispatchers.IO) {
        fun next() = google.key(account).also { key = account to it }
        val old = key?.takeIf { it.first == account }?.second ?: next()
        try {
            work(old)
        } catch (e: BadKey) {
            google.forget(old)
            work(next())
        }
    }

    private suspend fun saveLocal() = localLock.withLock {
        val snapshot = notes
        try {
            withContext(Dispatchers.IO) { write(file, snapshot) }
            val plan = planNotes(snapshot)
            if (plan != toldPlan) {
                toldPlan = plan
                context.contentResolver.notifyChange(PlanProvider.NOTES, null)
            }
            if (localFailed) {
                localFailed = false
                if (email == null) drive = Drive.Off
            }
        } catch (e: IOException) {
            Log.e(TAG, "Local save failed", e)
            localFailed = true
            drive = Drive.Failed("This phone is out of space, so your last change isn't saved yet.")
        }
    }

    /**
     * What this phone and the Drive file [id] had in common last. In a file, because what changed here while offline may
     * have to wait for the next start of the app.
     */
    private fun common(id: String) = AtomicFile(File(context.filesDir, "shared-$id.json.gz"))

    /** Without that file, the newest version of each note simply wins. */
    private fun read(common: AtomicFile): List<Note> = try {
        decode(common.readFully())
    } catch (e: IOException) {
        emptyList()
    }

    private fun write(file: AtomicFile, notes: List<Note>) {
        val out = file.startWrite()
        try {
            out.write(encode(notes))
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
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
