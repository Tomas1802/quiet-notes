package dev.quiet.notes

import android.app.job.JobParameters
import android.app.job.JobService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val AGAIN_MS = 2_000L

/** Finishes saving to Drive after the app was closed, or once the phone is back online. */
class SaveJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            val store = (application as App).store
            // Some phones let the app use the network only a moment after waking it. Android's own next try can take a minute.
            val done = store.sync() || run { delay(AGAIN_MS); store.sync() }
            jobFinished(params, !done)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.coroutineContext.cancelChildren()
        return true
    }
}
