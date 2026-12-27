package dev.quiet.notes

import android.app.Application

class App : Application() {
    val store by lazy { Store(this) }
    val settings by lazy { Settings(this) }
}
