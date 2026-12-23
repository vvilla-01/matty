package ceo.villa.matty.data.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest

/** What is said of a live connection that has been away for a while, in [words]. */
enum class ConnectionLost(val words: String) {
    /** The phone has no network: trying again would do nothing until it has one. */
    Offline("No connection"),
    Reconnecting("Reconnecting…"),
    /** The server is on the local network, which Android keeps from Matty until the person allows it ([LocalNetwork]). */
    NotAllowed("No local network access"),
}

/** How long the live connection is away before anything is said: a start, coming to the front, a switch and a short drop are over by then. */
const val AWAY_BEFORE_SAID_MS = 5_000L

/**
 * What to say while the live connection is [away] (Matty in front, and not connected): nothing for
 * the first [AWAY_BEFORE_SAID_MS], then whether it is the phone that has no network ([online]) or
 * the server that isn't reached, and whether that is for want of a permission ([keptFrom], see
 * [LocalNetwork.keptFrom]). The attempts in between don't change it: only a connection that stands
 * does. [networkBack] is called when the phone gets a network again while something is said, or is
 * no longer kept from the server.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun connectionLost(
    away: Flow<Boolean>, online: Flow<Boolean>, keptFrom: Flow<Boolean> = flowOf(false), networkBack: () -> Unit = {}, pause: suspend (Long) -> Unit = { delay(it) },
): Flow<ConnectionLost?> = away.distinctUntilChanged().transformLatest { gone ->
    emit(null)
    if (!gone) return@transformLatest
    pause(AWAY_BEFORE_SAID_MS)
    var had = true
    var kept = false
    combine(online, keptFrom, ::Pair).collect { (has, keeps) ->
        if (has && (!had || (kept && !keeps))) networkBack()
        had = has
        kept = keeps
        emit(if (!has) ConnectionLost.Offline else if (keeps) ConnectionLost.NotAllowed else ConnectionLost.Reconnecting)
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
