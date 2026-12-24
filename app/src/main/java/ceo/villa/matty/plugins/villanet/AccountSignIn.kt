package ceo.villa.matty.plugins.villanet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.net.toWebUrlOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

/** Where connecting an account stands. */
internal sealed interface SignInPhase {
    /** What it shows and what is kept is being read; nothing has been asked of anybody. */
    data object Explain : SignInPhase
    /** The server is asked where to sign in. */
    data object Asking : SignInPhase
    /** The service's own page is open, from [url], until [until] by [AccountSignIn]'s clock. */
    data class Window(val url: String, val finishAt: String, val until: Long) : SignInPhase
    /** The answer was caught and is with the server. */
    data object Finishing : SignInPhase
    /** It ended with nothing connected, or nobody could say ([unsure]): [words] says why, [hint] what else it may have been, and [again] whether trying again can help. */
    data class Over(val words: String, val hint: String = "", val unsure: Boolean = false, val again: Boolean = true) : SignInPhase
    data object Done : SignInPhase
}

/** The account the server holds, as it just said: [name] is null for none. */
internal data class HeldNow(val name: String?)

/** What [AccountSignIn] asks of the plugin and says to the reader. */
internal interface SignInAsks {
    /** Where to sign in and where that comes back to. */
    suspend fun begin(): VnAppConnect
    /** Hands over what came back; the name of the account that is connected now. */
    suspend fun finish(query: String): String
    /** The account the server holds now, asked afresh; null for no answer. */
    suspend fun connectedNow(): HeldNow?
    /** Words for a failure, the server's own when it sent some. */
    fun words(e: Throwable): String
    /** Whether [e] is the server's last word on it, and not an answer that never came ([signInRefused]). */
    fun refused(e: Throwable): Boolean
    /** Said to the reader wherever they are. */
    fun tell(words: String)
}

/**
 * Whether [e] says that nothing came of what was handed over: the server refused it in its own words.
 * "Used already" doesn't say that. When a connection breaks with the answer on its way, the network
 * client sends the request again by itself, and the server tells the second one so when the first went through.
 */
internal fun signInRefused(e: Throwable): Boolean =
    (e as? ServerError)?.serverMessage != null && (e as? VillaNetException)?.code != "expired"

/**
 * Whether the screen has nothing left to ask in [phase] while an account is [connected]: it was from
 * another device, or by a try whose end was only heard of after the screen had said otherwise.
 */
internal fun connectSettled(phase: SignInPhase, connected: Boolean): Boolean =
    connected && (phase == SignInPhase.Explain || phase is SignInPhase.Over)

/**
 * One reader connecting one account: explained, signed in on the service's own page in a window
 * ([SignInPhase.Window]), and finished by the server with what came back. What is handed over
 * goes to the end whether or not the screen is still there, so [scope] is the session's; anything
 * before that ends with the screen ([leave]). Everything is called on the main thread.
 */
internal class AccountSignIn(
    private val service: SignInService,
    private val asks: SignInAsks,
    private val scope: CoroutineScope,
    /** The address of the server that is asked, and that is handed what comes back. */
    private val server: HttpUrl,
    /** Milliseconds that only go forward, also while the phone sleeps. */
    private val clock: () -> Long,
    /** A developer's own server may stand in for the service. */
    private val devHost: (HttpUrl) -> Boolean = { false },
    private val allowed: (HttpUrl) -> Boolean = { it.isHttps },
) {
    var phase by mutableStateOf<SignInPhase>(SignInPhase.Explain)
        private set
    private var asking: Job? = null
    private var gone = false

    /** Starts, or starts again after it was over. */
    fun begin() {
        if (gone || (phase != SignInPhase.Explain && phase !is SignInPhase.Over)) return
        phase = SignInPhase.Asking
        val asked = clock()
        asking = scope.launch {
            phase = try {
                window(asks.begin(), asked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SignInPhase.Over(asks.words(e))
            }
        }
    }

    private fun window(at: VnAppConnect, asked: Long): SignInPhase {
        val end = at.finishAt.toWebUrlOrNull()
        val ends = end?.takeIf(allowed)?.let { signInEnds(service, it, server, devHost) } ?: SignInEnd.Nowhere
        if (end == null || ends == SignInEnd.Nowhere || !signInBegins(service, at.url, devHost)) {
            return SignInPhase.Over("The server gave an address that isn't ${service.title}'s, so Matty didn't open it.")
        }
        if (ends == SignInEnd.Elsewhere) return SignInPhase.Over(signInElsewhere(service, end, server), again = false)
        val seconds = if (at.expiresIn > 0) at.expiresIn else SIGN_IN_SECONDS
        // Counted from before it was asked for, so it is never over there before it is here.
        return SignInPhase.Window(at.url, at.finishAt, asked + seconds * 1000)
    }

    /** The window was about to go to the address the sign-in ends at, with [query]: it is closed, and the server finishes. */
    fun caught(query: String) {
        if (phase !is SignInPhase.Window) return
        phase = SignInPhase.Finishing
        scope.launch {
            val name = try {
                asks.finish(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No answer says nothing about what became of it: the server may have finished.
                val now = if (asks.refused(e)) HeldNow(null) else asks.connectedNow()
                if (now?.name == null) {
                    val over = SignInPhase.Over(asks.words(e), if (now == null) UNSURE else "", unsure = now == null)
                    phase = over
                    if (gone) asks.tell(if (over.unsure) "${over.words} $UNSURE" else "${service.title} is not connected. ${over.words}")
                    return@launch
                }
                now.name
            }
            asks.tell(if (name.isBlank()) "${service.title} is connected." else "${service.title} is connected as $name.")
            phase = SignInPhase.Done
        }
    }

    /** The time for it has run out, when it has: true once it is over. */
    fun expire(): Boolean {
        val open = phase as? SignInPhase.Window ?: return true
        if (clock() < open.until) return false
        phase = SignInPhase.Over("The time for signing in ran out, so nothing was connected. Start again.")
        return true
    }

    /** How long until [expire] is worth asking; 0 when nothing is open. */
    fun left(): Long = (phase as? SignInPhase.Window)?.let { (it.until - clock()).coerceAtLeast(1) } ?: 0

    /** The reader closed the page before it was finished. */
    fun closed() = over(
        "You closed ${service.title}'s page before it was finished, so nothing was connected.",
        if (service == SignInService.Hytale) HYTALE_HINT else "",
    )

    /** The page can't go on, for the reason in [words]. */
    fun failed(words: String) = over(words)

    private fun over(words: String, hint: String = "") {
        if (phase is SignInPhase.Window) phase = SignInPhase.Over(words, hint)
    }

    /** The screen is gone. */
    fun leave() {
        gone = true
        if (phase == SignInPhase.Asking) asking?.cancel()
    }

    companion object {
        /** How long a sign-in lasts where the server doesn't say. */
        const val SIGN_IN_SECONDS = 600L
        private const val UNSURE = "It may be connected all the same. Look again in a moment before you start again."
        private const val HYTALE_HINT =
            "If Hytale showed an error page instead, an admin needs to check the application's Redirect URI and scopes."
    }
}
