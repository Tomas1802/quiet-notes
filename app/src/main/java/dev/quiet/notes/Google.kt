package dev.quiet.notes

import android.accounts.Account
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.io.IOException
import java.util.concurrent.TimeUnit

class SignedOut : IOException("Google wants a new sign-in")

/** Asks Google Play services for keys to Drive. Every call blocks, so keep them off the main thread. */
class Google(context: Context) {
    private val client = Identity.getAuthorizationClient(context)
    private val request get() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file")))

    /** Lets the person choose an account. The answer holds either a key or a screen of Google's to show. */
    fun ask(): AuthorizationResult = await(request.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT).build())

    /** What came back from Google's screen. */
    fun answer(data: Intent?): AuthorizationResult = client.getAuthorizationResultFromIntent(data)

    fun key(email: String): String {
        val result = await(request.setAccount(Account(email, "com.google")).build())
        return result.accessToken?.takeUnless { result.hasResolution() } ?: throw SignedOut()
    }

    /** Play services keeps handing out the same key until it's told that Google refused it. */
    fun forget(key: String) {
        Tasks.await(client.clearToken(ClearTokenRequest.builder().setToken(key).build()), 30, TimeUnit.SECONDS)
    }

    private fun await(request: AuthorizationRequest) = Tasks.await(client.authorize(request), 30, TimeUnit.SECONDS)
}
