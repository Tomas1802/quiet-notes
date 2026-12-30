package dev.quiet.notes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
        setContent { CompositionLocalProvider(LocalBoard provides board) { Look(settings.theme) { Notes(store, settings) } } }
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

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Notes(store: Store, settings: Settings) {
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var archive by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberLazyStaggeredGridState()
    // Any change to the notes may have used this id up, so take a new one. Kept out here so an unused page can shrink back.
    val next = remember(store.notes) { System.currentTimeMillis() }
    BackHandler(enabled = archive && open == null) { archive = false }
    BackHandler(enabled = open != null) { open = null }

    // The tapped card itself grows into the page, and shrinks back into its place.
    SharedTransitionLayout(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AnimatedContent(open, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "page") { id ->
            @Composable
            fun Modifier.grows(note: Long, onTop: Boolean = true) = sharedBounds(
                rememberSharedContentState(note),
                this@AnimatedContent,
                // Top-aligned, so the first line stays put while the paper grows.
                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
                renderInOverlayDuringTransition = onTop,
                clipInOverlayDuringTransition = OverlayClip(NoteShape),
            )
            if (id == null) {
                Home(
                    store, settings, next, archive, { archive = it }, scroll, onOpen = { open = it },
                    // A sheet in the pile stays under its neighbours while it moves.
                    cardModifier = { Modifier.grows(it, onTop = it == next || settings.arrangement != Arrangement.Pile) },
                )
            } else {
                Editor(store, id, onClose = { open = null }, Modifier.grows(id))
            }
        }
    }
}
