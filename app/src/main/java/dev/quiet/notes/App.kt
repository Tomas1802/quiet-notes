package dev.quiet.notes

import android.app.Application

class App : Application() {
    val store by lazy { Store(this) }
    val settings by lazy { Settings(this) }
    val library by lazy { Library(assets.open("books.json").bufferedReader().use { it.readText() }) }
}
