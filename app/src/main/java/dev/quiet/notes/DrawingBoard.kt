package dev.quiet.notes

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import android.util.LruCache
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val TAG = "Notes"
private const val HOST = "appassets.androidplatform.net" // reserved by Google for pages inside apps
private const val MEMORY_BYTES = 48 * 1024 * 1024
private const val KEPT_FILES = 200
private val TYPES = mapOf("html" to "text/html", "js" to "text/javascript", "css" to "text/css")

val LocalBoard = staticCompositionLocalOf<DrawingBoard> { error("No drawing board") }

/**
 * Draws and edits diagrams with Excalidraw, in a web page packed into the app (windows/src/phone.js), so it needs no internet.
 * The page takes a moment and a lot of memory, so it starts when a diagram has to be drawn, and drawn ones are kept as files.
 * Used on the main thread only.
 */
class DrawingBoard(private val activity: ComponentActivity) {
    private val folder = File(activity.cacheDir, "diagrams")
    private val scale = activity.resources.displayMetrics.density
    private val memory = object : LruCache<String, ImageBitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val waiting = mutableMapOf<String, CompletableDeferred<ByteArray?>>()
    private var page: WebView? = null
    private var started = CompletableDeferred<Unit>()
    private var canvas: Canvas? = null

    private class Canvas(val source: String, val look: JSONObject, val onSave: (String) -> Unit, val onDone: () -> Unit)

    /** False until the canvas can be drawn on. */
    var ready by mutableStateOf(false)
        private set

    // ---- pictures ----

    fun drawn(source: String, dark: Boolean): ImageBitmap? = memory[key(source, dark)]

    /** The diagram as a picture with [scale] pixels per unit, or fewer if it's very large. Null if it can't be drawn. */
    suspend fun draw(source: String, dark: Boolean): ImageBitmap? {
        val key = key(source, dark)
        memory[key]?.let { return it }
        val file = File(folder, key)
        val image = withContext(Dispatchers.IO) { decode(file) } ?: run {
            val png = render(key, source, dark) ?: return null
            withContext(Dispatchers.IO) {
                keep(file, png)
                BitmapFactory.decodeByteArray(png, 0, png.size)?.asImageBitmap()
            }
        }
        if (image != null) memory.put(key, image)
        return image
    }

    private fun key(source: String, dark: Boolean) =
        MessageDigest.getInstance("SHA-256").digest("$scale $dark $source".toByteArray()).joinToString("") { "%02x".format(it) }

    private fun decode(file: File) = if (file.exists()) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null

    private fun keep(file: File, png: ByteArray) = try {
        folder.mkdirs()
        file.writeBytes(png)
        folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEPT_FILES).forEach { it.delete() }
    } catch (e: IOException) {
        Log.w(TAG, "Picture not kept, it will be drawn again next time", e)
    }

    private suspend fun render(key: String, source: String, dark: Boolean): ByteArray? {
        val page = page() ?: return null
        started.await()
        return waiting.getOrPut(key) {
            page.evaluateJavascript("drawDiagram('$key', ${JSONObject.quote(source)}, $dark, $scale)", null)
            CompletableDeferred()
        }.await()
    }

    // ---- the canvas ----

    /** Opens the diagram, or an empty canvas. [onSave] gets it after every change; [onDone] is for when the person leaves. */
    fun open(source: String, dark: Boolean, colors: Map<String, Color>, onSave: (String) -> Unit, onDone: () -> Unit) {
        val look = JSONObject().put("dark", dark).put("corner", "4px 20px 20px")
        for ((name, color) in colors) look.put(name, "#%06X".format(color.toArgb() and 0xFFFFFF))
        canvas = Canvas(source, look, onSave, onDone)
        page()?.setBackgroundColor(colors.getValue("note").toArgb())
        if (started.isCompleted) show()
    }

    private fun show() {
        val canvas = canvas ?: return
        page?.evaluateJavascript("openDiagram(${JSONObject.quote(canvas.source)}, ${canvas.look})") {
            if (this.canvas === canvas) ready = true // else the person has left already
        }
    }

    /** What the Back button does: the same as Done. */
    fun finish() {
        page?.takeIf { started.isCompleted }?.evaluateJavascript("finish()") { leave() } ?: leave()
    }

    private fun leave() {
        val left = canvas ?: return
        canvas = null
        ready = false
        left.onDone()
    }

    // ---- the page ----

    /** The page, or null on the rare phone where the system's web view is missing or being updated. */
    fun page(): WebView? = page ?: try {
        start().also { page = it }
    } catch (e: RuntimeException) {
        Log.e(TAG, "No web view", e)
        null
    }

    @SuppressLint("SetJavaScriptEnabled") // only runs the page packed into the app
    private fun start() = WebView(activity).apply {
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT) // the default makes the page's height count as 0
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        addJavascriptInterface(Phone(), "phone")
        webViewClient = Pages()
        loadUrl("https://$HOST/canvas.html")
    }

    fun close() {
        page?.destroy()
        page = null
    }

    /** What the page can call. It does so from another thread. */
    private inner class Phone {
        @JavascriptInterface
        fun ready() = activity.runOnUiThread {
            started.complete(Unit)
            show()
        }

        @JavascriptInterface
        fun drawn(key: String, picture: String) {
            val png = if (picture.isEmpty()) null else Base64.decode(picture, Base64.DEFAULT)
            activity.runOnUiThread { waiting.remove(key)?.complete(png) }
        }

        @JavascriptInterface
        fun save(source: String) = activity.runOnUiThread { canvas?.onSave(source) }

        @JavascriptInterface
        fun done() = activity.runOnUiThread { leave() }
    }

    private inner class Pages : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.url.host != HOST) return null // and without the internet permission, that's the end of it
            val path = request.url.path.orEmpty().trimStart('/')
            return try {
                val data = if (path == "ui.ttf") activity.resources.openRawResource(R.font.figtree) else activity.assets.open("canvas/$path")
                WebResourceResponse(TYPES[path.substringAfterLast('.')] ?: "application/octet-stream", null, data)
            } catch (e: IOException) {
                Log.w(TAG, "Not in the app: $path", e)
                WebResourceResponse("text/plain", null, 404, "Not found", emptyMap(), "".byteInputStream())
            }
        }

        /** The canvas never leaves its page; a link in a diagram opens in the browser. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.url.scheme == "https" || request.url.scheme == "http") try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, request.url))
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No browser", e)
            }
            return true
        }

        /** The system can end the page to free memory. Everything drawn is saved, so start over when it's needed again. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w(TAG, "The canvas page ended, crashed: ${detail.didCrash()}")
            started.cancel()
            started = CompletableDeferred()
            val unanswered = waiting.values.toList()
            waiting.clear()
            unanswered.forEach { it.complete(null) }
            leave()
            (view.parent as? ViewGroup)?.removeView(view)
            close()
            return true
        }
    }
}

/** The picture of a diagram in the current theme, or null while it's being drawn. */
@Composable
fun picture(source: String): ImageBitmap? {
    val board = LocalBoard.current
    val dark = darkTheme
    val picture by produceState(board.drawn(source, dark), board, source, dark) { value = board.draw(source, dark) }
    return picture
}
