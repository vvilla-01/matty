package ceo.villa.matty.data.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/** What is said of a live connection that has been away for a while, in [words]. */
enum class ConnectionLost(val words: String) {
    /** The phone has no network: trying again would do nothing until it has one. */
    Offline("No connection"),
    Reconnecting("Reconnecting…"),
}

/** How long the live connection is away before anything is said: a start, coming to the front, a switch and a short drop are over by then. */
const val AWAY_BEFORE_SAID_MS = 5_000L

/**
 * What to say while the live connection is [away] (Matty in front, and not connected): nothing for
 * the first [AWAY_BEFORE_SAID_MS], then whether it is the phone that has no network ([online]) or
 * the server that isn't reached. The attempts in between don't change it: only a connection that
 * stands does. [networkBack] is called when the phone gets a network again while something is said.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun connectionLost(
    away: Flow<Boolean>, online: Flow<Boolean>, networkBack: () -> Unit = {}, pause: suspend (Long) -> Unit = { delay(it) },
): Flow<ConnectionLost?> = away.distinctUntilChanged().transformLatest { gone ->
    emit(null)
    if (!gone) return@transformLatest
    pause(AWAY_BEFORE_SAID_MS)
    var had = true
    online.collect { has ->
        if (has && !had) networkBack()
        had = has
        emit(if (has) ConnectionLost.Reconnecting else ConnectionLost.Offline)
    }
}.distinctUntilChanged()

/** Whether the phone has a network, now and as it changes; true where it can't be known. */
internal fun phoneOnline(app: Context): Flow<Boolean> = callbackFlow {
    val cm = app.getSystemService(ConnectivityManager::class.java)
    // Android tells of the network there is, but not that there is none to begin with.
    trySend(cm == null || cm.activeNetwork != null)
    val heard = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(true) }
        override fun onLost(network: Network) { trySend(false) }
    }
    val listening = cm != null && runCatching { cm.registerDefaultNetworkCallback(heard) }.isSuccess
    awaitClose { if (listening) runCatching { cm?.unregisterNetworkCallback(heard) } }
}.conflate().distinctUntilChanged()
