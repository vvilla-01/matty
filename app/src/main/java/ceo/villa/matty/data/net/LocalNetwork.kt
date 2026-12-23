package ceo.villa.matty.data.net

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.RouteInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Android 17 keeps apps from the network the phone is on, the devices beside it on the same Wi-Fi,
 * until the person allows it (ACCESS_LOCAL_NETWORK). A server on the internet needs none of it; one
 * at home, reached by its address there, isn't reached without it, and nothing says why: the
 * connection just times out.
 *
 * So it is asked for only where it is in the way: before the first connection to a server found on
 * the local network, and by a button where such a server, a stream or a voice channel wasn't reached.
 */
class LocalNetwork(private val app: Context) {
    private val _allowed = MutableStateFlow(granted())
    /** Whether Matty may reach the local network, as last read ([check]). */
    val allowed: StateFlow<Boolean> = _allowed

    /** What the root of the app asks Android (LocalNetworkAsk): null while nothing is asked. */
    private val _question = MutableStateFlow<Question?>(null)
    val question: StateFlow<Question?> = _question

    /** [tapped]: the person asked for it by a button, so what Android no longer asks opens its settings instead. */
    class Question(val tapped: Boolean) { internal val answer = CompletableDeferred<Unit>() }

    /** Reads the permission again: it can be changed in Android's settings while Matty is away. */
    fun check(): Boolean = granted().also { _allowed.value = it }

    private fun granted() = app.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** A button's "Allow". */
    fun ask() { if (!check() && _question.value == null) _question.value = Question(tapped = true) }

    /** Asks, unless Android wouldn't show the question any more, and returns once it is answered either way. */
    suspend fun askAndWait() {
        if (check()) return
        val q = _question.value ?: Question(tapped = false).also { _question.value = it }
        q.answer.await()
    }

    /** The answer to [q], or that it couldn't be asked. */
    fun answered(q: Question) {
        check()
        if (_question.value === q) _question.value = null
        q.answer.complete(Unit)
    }

    /**
     * Whether the missing permission keeps Matty from the server at [url]: it isn't allowed, and the
     * address is on the local network, or leads there. False where that can't be found out.
     */
    suspend fun inTheWay(url: String): Boolean = looked(url) ?: false

    /** [inTheWay], or null when the server's name isn't found right now, which says nothing either way. */
    private suspend fun looked(url: String): Boolean? {
        if (check()) return false
        val host = url.toHttpUrlOrNull()?.host ?: return false
        val here = here() ?: return false
        if (isLocalName(host)) return here.lan
        // A lookup can't be stopped and may hang for long: whoever gives up on this doesn't wait for it.
        return lookups.async { addressesOf(host) }.await().ifEmpty { return null }.any(here::local)
    }

    private val lookups = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * [inTheWay] as it changes: with the permission, and with the network the phone is on. False
     * until it is known; what was said last stands while the next answer is looked for, and while
     * the phone has no network at all.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun keptFrom(url: String): Flow<Boolean> = combine(allowed, places(), ::Pair).transformLatest { (can, place) ->
        if (can) return@transformLatest emit(false)
        if (place.on == null) return@transformLatest
        var again = FIRST_LOOK_AGAIN_MS
        while (true) {
            looked(url)?.let { return@transformLatest emit(it) }
            delay(again)
            again = (again * 2).coerceAtMost(LAST_LOOK_AGAIN_MS)
        }
    }.onStart { emit(false) }.distinctUntilChanged()

    /** The network the phone's traffic goes by, and what [here] reads of it and of those under a VPN: something new each time any of it changes. */
    private data class Place(val on: Network?, val way: LinkProperties? = null, val beside: Map<Network, LinkProperties> = emptyMap())

    private fun places(): Flow<Place> = callbackFlow {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val place = MutableStateFlow(Place(cm?.activeNetwork))
        val main = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = place.update { it.copy(on = network, way = null) }
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = place.update { it.copy(on = network, way = properties) }
            override fun onLost(network: Network) = place.update { it.copy(on = null, way = null) }
        }
        // Under a VPN these come and go with the network that carries the traffic staying the same.
        val others = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = place.update { it.copy(beside = it.beside + (network to properties)) }
            override fun onLost(network: Network) = place.update { it.copy(beside = it.beside - network) }
        }
        val listening = if (cm == null) emptyList() else listOf(
            main to { cm.registerDefaultNetworkCallback(main) },
            others to { cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(), others) },
        ).filter { (_, listen) -> runCatching(listen).isSuccess }.map { it.first }
        launch { place.collect { send(it) } }
        awaitClose { listening.forEach { heard -> runCatching { cm?.unregisterNetworkCallback(heard) } } }
    }.conflate()

    /**
     * [inTheWay] for a stream or a voice channel that never connected, from the [sdp] the server
     * answered with: its addresses there are all local, or one is on the very network the phone is on.
     * A server on the internet may well name an address of its own network beside its public one.
     */
    fun inTheWayOfMedia(sdp: String): Boolean {
        // Only read, not told on ([allowed]): voice asks this in the middle of its own work.
        if (granted()) return false
        val here = here() ?: return false
        return mediaIsLocal(candidateAddresses(sdp), here::local, here::beside)
    }

    /** Where the phone is, as far as what Android counts as local goes; null where nothing is: no network, or mobile data alone. */
    private fun here(): Here? {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
        val on = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(on) ?: return null
        val way = cm.getLinkProperties(on)
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return if (caps.besideOthers()) Here(way.roads()) else null
        // What a VPN doesn't take goes by the network under it, which the VPN's own roads don't tell of.
        @Suppress("DEPRECATION")
        val under = cm.allNetworks.filter { n -> cm.getNetworkCapabilities(n)?.let { !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && it.besideOthers() } == true }
        return Here(
            under.flatMap { cm.getLinkProperties(it).roads() }, lan = under.isNotEmpty(),
            vpn = way?.routes.orEmpty().map { Road(it.destination.prefixLength, it::matches, takes = it.type != RouteInfo.RTN_THROW) },
            own = way?.linkAddresses.orEmpty().map { own -> IpPrefix(own.address, own.prefixLength).let { Road(it.prefixLength, it::contains) } },
        )
    }

    /** Wi-Fi or a cable: networks with other devices on them, as mobile data has not. */
    private fun NetworkCapabilities.besideOthers() = hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)

    private fun LinkProperties?.roads(): List<Road> =
        this?.routes.orEmpty().filter { it.type == RouteInfo.RTN_UNICAST }.map { Road(it.destination.prefixLength, it::matches) }

    companion object {
        const val PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK

        /** What is said of a server that isn't reached for want of the permission. */
        const val SERVER_NEEDS = "This server is on your local network, and Matty needs your permission to reach it."
        /** And of a stream, and of a voice channel. */
        const val STREAM_NEEDS = "This stream comes over your local network, and Matty needs your permission to reach it."
        const val VOICE_NEEDS = "Voice here goes over your local network, and Matty needs your permission to reach it."

        /** How long before a name that wasn't found is looked for again, the first time and at most. */
        private const val FIRST_LOOK_AGAIN_MS = 2_000L
        private const val LAST_LOOK_AGAIN_MS = 30_000L
    }
}

/** Some addresses, and the way to them: [leads] says to which, [bits] how exactly; one of a VPN that isn't [takes] leaves them out of it. */
internal class Road(val bits: Int, val leads: (InetAddress) -> Boolean, val takes: Boolean = true)

/**
 * The Wi-Fi or cable the phone is on ([lan]), by its [roads], and the VPN over it (or over mobile
 * data), if any: its own roads ([vpn]) and the network it is itself a part of ([own]).
 */
internal class Here(private val roads: List<Road>, val lan: Boolean = true, private val vpn: List<Road> = emptyList(), private val own: List<Road> = emptyList()) {
    /** Whether [a] is on the very network the phone is on. Not where everything goes (a default route), which leads to the internet. */
    fun beside(a: InetAddress): Boolean = countsAsLocal(a) && (if (throughVpn(a)) own else roads).any { it.bits > 0 && it.leads(a) }

    /**
     * Whether Android counts [a] as local. What goes through a VPN isn't, whatever its address, but
     * for the VPN's own network: Android's code treats that as any other the phone is on, though its
     * guide leaves VPNs out. Asked for when it isn't needed, the permission does no harm.
     */
    fun local(a: InetAddress): Boolean = beside(a) || (lan && !throughVpn(a) && isLocalAddress(a))

    /** The most exact road decides: a VPN may leave some addresses out. */
    private fun throughVpn(a: InetAddress): Boolean = vpn.filter { it.leads(a) }.maxByOrNull { it.bits }?.takes == true

    /** A public IPv4 address never is, not even next door; an IPv6 one there is. */
    private fun countsAsLocal(a: InetAddress) = a !is Inet4Address || isLocalAddress(a)
}

/** The addresses Android 17 counts as local wherever the phone is: private ones, a carrier's shared ones, and those of the link itself. */
internal fun isLocalAddress(a: InetAddress): Boolean {
    val b = a.address.map { it.toInt() and 0xff }
    return when (a) {
        is Inet4Address -> b[0] == 10 || (b[0] == 172 && b[1] in 16..31) || (b[0] == 192 && b[1] == 168) ||
            (b[0] == 169 && b[1] == 254) || (b[0] == 100 && b[1] in 64..127)
        // Link-local (fe80::/10), and the private ones of IPv6 (fc00::/7).
        is Inet6Address -> a.isLinkLocalAddress || (b[0] and 0xfe) == 0xfc
        else -> false
    }
}

/** A name only the local network answers to (mDNS): without the permission it isn't even found. */
internal fun isLocalName(host: String): Boolean = host.trimEnd('.').endsWith(".local", ignoreCase = true)

private fun addressesOf(host: String): List<InetAddress> = runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList())

/** The addresses an SDP's candidates name, those written as names left out. */
internal fun candidateAddresses(sdp: String): List<InetAddress> = sdp.lineSequence()
    .filter { it.startsWith("a=candidate:") }
    .mapNotNull { it.trim().split(' ').getOrNull(4) }
    // Only what is an address already: a name must never be looked up here.
    .filter { a -> ':' in a || (a.count { it == '.' } == 3 && a.all { it.isDigit() || it == '.' }) }
    .distinct()
    .mapNotNull { a -> runCatching { InetAddress.getByName(a) }.getOrNull() }
    .toList()

/** Whether media at [addresses] comes over the local network: see [LocalNetwork.inTheWayOfMedia]. */
internal fun mediaIsLocal(addresses: List<InetAddress>, local: (InetAddress) -> Boolean, beside: (InetAddress) -> Boolean): Boolean =
    addresses.isNotEmpty() && (addresses.all(local) || addresses.any(beside))
