package dev.quiet.notes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CHECK_EVERY_MS = 5_000L

class MainActivity : ComponentActivity() {
    private val store by lazy { (application as App).store }
    private val settings by lazy { (application as App).settings }
    private val board by lazy { DrawingBoard(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    store.sync()
                    delay(CHECK_EVERY_MS)
                }
            }
        }
        setContent {
            CompositionLocalProvider(LocalBoard provides board, LocalLibrary provides (application as App).library) {
                Look(settings) { Notes(store, settings) }
            }
        }
    }

    override fun onStop() {
        store.flush()
        super.onStop()
    }

    override fun onDestroy() {
        board.close()
        super.onDestroy()
    }
}

private sealed interface Place {
    data object Shelf : Place
    data object Archive : Place
    data class Inside(val book: String) : Place
    data class Page(val note: Long) : Place
}

private enum class Naming { None, New, Rename }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Notes(store: Store, settings: Settings) {
    val library = LocalLibrary.current
    val theme = currentTheme
    val books = remember(store.notes) { library.books(store.notes) }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var startIn by rememberSaveable { mutableStateOf("") } // the book of the open note, if it doesn't exist yet
    var archive by rememberSaveable { mutableStateOf(false) }
    var inside by rememberSaveable { mutableStateOf<String?>(null) } // the open book
    var picking by rememberSaveable { mutableStateOf(false) } // the shelf asks which book a new note is for
    var naming by rememberSaveable { mutableStateOf(Naming.None) }
    var sheet by rememberSaveable { mutableStateOf(Sheet.None) }
    // Out here, so Google's answer still arrives when the sheet was closed meanwhile.
    val google = rememberLauncherForActivityResult(StartIntentSenderForResult()) { store.signedIn(it.data) }
    // Any change to the notes may have used this id up, so take a new one. Kept out here so an unused page can shrink back.
    val next = remember(store.notes) { System.currentTimeMillis() }
    val book = inside?.takeIf { name -> books.any { it.name == name } } // its last note may have left
    val place = when {
        open != null -> Place.Page(open ?: next)
        archive -> Place.Archive
        book != null -> Place.Inside(book)
        else -> Place.Shelf
    }
    LaunchedEffect(place) {
        if (place != Place.Shelf) picking = false
        if (place == Place.Shelf) inside = null
    }
    BackHandler(enabled = inside != null) { inside = null }
    BackHandler(enabled = archive) { archive = false }
    BackHandler(enabled = picking) { picking = false }
    BackHandler(enabled = open != null) { open = null }
    Bars(if (place == Place.Shelf) theme.darkWall else theme.dark, if (place == Place.Shelf) theme.scene.wall else theme.background)

    fun write(name: String) {
        startIn = name
        open = next
    }
    fun show(note: Long) {
        startIn = ""
        open = note
    }
    val kept = rememberSaveableStateHolder() // how far each place was scrolled

    // The tapped card itself grows into the page, and shrinks back into its place. So does a book into its cover.
    SharedTransitionLayout(Modifier.fillMaxSize().background(theme.background)) {
        AnimatedContent(place, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "page") { at ->
            @Composable
            fun Modifier.grows(key: Any, shape: Shape) = sharedBounds(
                rememberSharedContentState(key),
                this@AnimatedContent,
                // Top-aligned, so the first line stays put while the paper grows.
                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
                clipInOverlayDuringTransition = OverlayClip(shape),
            )
            val top = @Composable {
                Header(store.drive, at == Place.Shelf, at == Place.Archive, onArchive = { archive = it; inside = null }) { sheet = it }
            }
            @Composable
            fun Board(shown: Book?, modifier: Modifier) = Home(
                store, settings, next, shown, onRename = { naming = Naming.Rename }, onOpen = ::show, onWrite = { shown?.let { write(it.name) } },
                top, modifier, cardModifier = { Modifier.grows(it, NoteShape) },
            )
            when (at) {
                is Place.Page -> {
                    remember(at, startIn) { at.also { store.start(it.note, startIn) } } // also after Android stopped the app meanwhile
                    Editor(store, at.note, onClose = { open = null }, Modifier.grows(at.note, NoteShape))
                }
                Place.Shelf -> kept.SaveableStateProvider("shelf") {
                    Bookshelf(
                        books, settings, picking, store.find(next),
                        onBook = { if (picking) write(it) else inside = it },
                        onNew = { naming = Naming.New },
                        onWrite = { if (books.isEmpty()) naming = Naming.New else picking = !picking },
                        bookModifier = { Modifier.grows(it, RectangleShape) }, Modifier.grows(next, NoteShape), top,
                    )
                }
                Place.Archive -> kept.SaveableStateProvider("archive") { Board(null, Modifier.fillMaxSize()) }
                is Place.Inside -> kept.SaveableStateProvider("in ${at.book}") {
                    val shown = books.find { it.name == at.book } ?: return@SaveableStateProvider // it is on its way out
                    val edge = WindowInsets.safeDrawing.only(WindowInsetsSides.Start)
                    Row(Modifier.fillMaxSize().windowInsetsPadding(edge)) {
                        // Below the clock, which has to stay readable.
                        val below = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                        CoverEdge(library.cover(shown, theme.scene), onBack = { inside = null }, below.grows(shown.name, RectangleShape))
                        Board(shown, Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
    }
    when (sheet) {
        Sheet.None -> Unit
        Sheet.Menu -> MenuSheet(store.drive, settings, onDrive = { sheet = Sheet.Drive }) { sheet = Sheet.None }
        Sheet.Drive -> DriveSheet(
            store, onSignIn = { store.signIn { google.launch(IntentSenderRequest.Builder(it.intentSender).build()) } },
        ) { sheet = Sheet.None }
    }
    when (naming) {
        Naming.None -> Unit
        Naming.New -> NameBook(store, "Start writing", onDismiss = { naming = Naming.None }) {
            naming = Naming.None
            write(it)
        }
        Naming.Rename -> NameBook(store, "Rename", inside.orEmpty(), onDismiss = { naming = Naming.None }) {
            store.renameBook(inside.orEmpty(), it)
            inside = it
            naming = Naming.None
        }
    }
}
