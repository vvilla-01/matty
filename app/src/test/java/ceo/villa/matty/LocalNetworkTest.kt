package ceo.villa.matty

import ceo.villa.matty.data.net.ConnectionLost
import ceo.villa.matty.data.net.Here
import ceo.villa.matty.data.net.LocalNetwork
import ceo.villa.matty.data.net.Road
import ceo.villa.matty.data.net.candidateAddresses
import ceo.villa.matty.data.net.connectionLost
import ceo.villa.matty.data.net.isLocalAddress
import ceo.villa.matty.data.net.isLocalName
import ceo.villa.matty.data.net.mediaIsLocal
import ceo.villa.matty.plugins.villanet.MicPermission
import ceo.villa.matty.plugins.villanet.VoiceNotice
import ceo.villa.matty.plugins.villanet.voiceNoticeOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** When Android's local network permission is what keeps Matty from a server, a stream or voice. */
class LocalNetworkTest {
    private fun ip(a: String): InetAddress = InetAddress.getByName(a)

    /** A road to [net]/[bits], as Android's own route matches addresses. */
    private fun road(net: String, bits: Int, takes: Boolean = true): Road {
        val to = ip(net).address
        return Road(bits, { a ->
            val b = a.address
            b.size == to.size && (0 until bits).all { i -> (b[i / 8].toInt() shr (7 - i % 8)) and 1 == (to[i / 8].toInt() shr (7 - i % 8)) and 1 }
        }, takes)
    }

    private val wifi = listOf(road("0.0.0.0", 0), road("192.168.1.0", 24), road("2001:db8:5::", 64), road("::", 0))

    @Test fun theAddressesAndroidCountsAsLocal() {
        for (a in listOf("10.0.0.5", "172.16.0.1", "172.31.255.1", "192.168.1.20", "169.254.3.4", "100.64.0.1", "100.127.9.9", "fe80::1", "fd00::5", "fc12::1"))
            assertTrue(a, isLocalAddress(ip(a)))
        for (a in listOf("9.255.255.255", "11.0.0.1", "172.15.0.1", "172.32.0.1", "192.167.1.1", "192.169.1.1", "100.63.0.1", "100.128.0.1", "169.253.0.1", "8.8.8.8", "127.0.0.1", "2001:db8::1", "::1"))
            assertFalse(a, isLocalAddress(ip(a)))
    }

    @Test fun namesOnlyTheLocalNetworkAnswersTo() {
        assertTrue(isLocalName("nas.local"))
        assertTrue(isLocalName("NAS.Local."))
        assertFalse(isLocalName("chat.example.com"))
        assertFalse(isLocalName("local"))
        assertFalse(isLocalName("notlocal"))
    }

    @Test fun aHomeServersOwnPublicAddressIsLocalWhereThePhoneIsBesideIt() {
        val home = Here(wifi)
        assertTrue("its address of the same IPv6 network", home.local(ip("2001:db8:5::20")))
        assertFalse(home.local(ip("2001:db8:6::20")))
        assertFalse("the internet, by the default route", home.local(ip("93.184.216.34")))
        assertTrue("another network of the house", home.local(ip("192.168.7.2")))
        assertFalse(home.beside(ip("192.168.7.2")))
        assertTrue(home.beside(ip("192.168.1.2")))
        // A Wi-Fi that hands out public IPv4 addresses: Android counts none of those as local.
        val campus = Here(listOf(road("0.0.0.0", 0), road("130.60.5.0", 24)))
        assertFalse(campus.local(ip("130.60.5.9")))
        assertFalse(campus.beside(ip("130.60.5.9")))
    }

    @Test fun whatGoesThroughAVpnIsNotLocal() {
        val all = Here(wifi, vpn = listOf(road("0.0.0.0", 0), road("::", 0)))
        assertFalse(all.local(ip("192.168.1.2")))
        assertFalse(all.beside(ip("2001:db8:5::20")))
        // One that takes only its own addresses leaves the house where it was, and as near.
        val mesh = Here(wifi, vpn = listOf(road("100.64.0.0", 10)), own = listOf(road("100.90.1.2", 32)))
        assertFalse(mesh.local(ip("100.100.1.1")))
        assertTrue(mesh.local(ip("192.168.1.2")))
        assertTrue(mesh.beside(ip("192.168.1.2")))
        assertTrue(mesh.local(ip("2001:db8:5::20")))
        // One that takes everything but the house: the more exact road decides.
        val but = Here(wifi, vpn = listOf(road("0.0.0.0", 0), road("192.168.0.0", 16, takes = false)))
        assertTrue(but.local(ip("192.168.1.2")))
        assertFalse(but.local(ip("10.1.1.1")))
    }

    @Test fun aVpnsOwnNetworkIsLikeAnyOtherThePhoneIsOn() {
        val vpn = listOf(road("10.0.0.0", 8)); val own = listOf(road("10.8.0.0", 24))
        for (here in listOf(Here(wifi, vpn = vpn, own = own), Here(emptyList(), lan = false, vpn = vpn, own = own))) {
            assertTrue(here.local(ip("10.8.0.1")))
            assertTrue(here.beside(ip("10.8.0.1")))
            assertFalse("beyond it", here.local(ip("10.9.0.1")))
        }
        // Over mobile data there is no house beside the phone.
        assertFalse(Here(emptyList(), lan = false, vpn = vpn, own = own).local(ip("192.168.1.2")))
    }

    private fun sdp(vararg addresses: String) = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n" +
        addresses.withIndex().joinToString("") { (i, a) -> "a=candidate:$i 1 udp 2130706431 $a 8080 typ host\r\n" } + "a=end-of-candidates\r\n"

    @Test fun theAddressesAnAnswerNames() {
        assertEquals(listOf(ip("192.168.1.5"), ip("fd00::1")), candidateAddresses(sdp("192.168.1.5", "fd00::1", "192.168.1.5")))
        assertEquals("a name is never looked up", emptyList<InetAddress>(), candidateAddresses(sdp("4f3a.local", "host.example.com", "1.2.3")))
        assertEquals(emptyList<InetAddress>(), candidateAddresses("a=candidate:broken"))
        assertEquals(emptyList<InetAddress>(), candidateAddresses(""))
    }

    @Test fun mediaIsLocalOnlyWhenItCanBe() {
        val home = Here(wifi)
        fun says(vararg a: String) = mediaIsLocal(a.map(::ip), home::local, home::beside)
        assertTrue(says("192.168.1.5"))
        assertTrue("all of them private, on another network of the house", says("10.0.5.5", "172.17.0.2"))
        assertTrue("beside the phone, and on the internet too", says("93.184.216.34", "192.168.1.5"))
        assertFalse("a server on the internet that names its own network as well", says("93.184.216.34", "172.17.0.2"))
        assertFalse(says("93.184.216.34"))
        assertFalse(says())
    }

    @Test fun theLineSaysSoAndTriesAgainOnceAllowed() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val away = MutableStateFlow(true)
        val online = MutableStateFlow(true)
        val kept = MutableStateFlow(false)
        var kicks = 0
        val said = ArrayList<ConnectionLost?>()
        scope.launch { connectionLost(away, online, kept, { kicks++ }) { }.collect { said += it } }
        assertEquals("finding out may take a moment", listOf(null, ConnectionLost.Reconnecting), said)
        kept.value = true
        assertEquals(ConnectionLost.NotAllowed, said.last())
        online.value = false
        assertEquals(ConnectionLost.Offline, said.last())
        assertEquals(0, kicks)
        online.value = true
        assertEquals(ConnectionLost.NotAllowed, said.last())
        assertEquals(1, kicks)
        kept.value = false
        assertEquals("allowed, or on another network: tried at once", 2, kicks)
        assertEquals(ConnectionLost.Reconnecting, said.last())
        away.value = false
        assertEquals(null, said.last())
        kept.value = true
        kept.value = false
        assertEquals("connected, it is no longer looked at", 2, kicks)
        scope.cancel()
    }

    @Test fun voiceOffersToAllowIt() {
        assertEquals(VoiceNotice("${LocalNetwork.VOICE_NEEDS} Tap to allow it.", false, allows = true),
            voiceNoticeOf(held = true, serverMuted = false, suppressed = false, mic = MicPermission.Refused, waiting = LocalNetwork.VOICE_NEEDS))
    }

    private fun file(path: String) = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
        .map { java.io.File(it, "app/src/main/$path") }.first { it.isFile }.readText()
    private fun source(path: String) = file("java/ceo/villa/matty/$path")

    /** Where it is asked for: only where the server, the stream or voice is on the local network. */
    @Test fun askedOnlyWhereItIsInTheWay() {
        assertTrue("<uses-permission android:name=\"android.permission.ACCESS_LOCAL_NETWORK\" />" in file("AndroidManifest.xml"))
        assertEquals("android.permission.ACCESS_LOCAL_NETWORK", LocalNetwork.PERMISSION)
        assertTrue("        LocalNetworkAsk()\n" in source("ui/MattyRoot.kt"))
        val login = source("ui/login/LoginScreen.kt")
        assertTrue("if (network.inTheWay(base)) network.askAndWait()" in login)
        assertTrue("blocked = NetErrors.isUnreachable(it) && !NetErrors.isTls(it) && network.inTheWay(base)" in login)
        assertTrue("NotStarted(it, blocked = unreached && kept, " in source("ui/MattyRoot.kt"))
        assertTrue("val kept by remember(url) { container.localNetwork.keptFrom(url) }.collectAsState(false)" in source("ui/MattyRoot.kt"))
        assertTrue("            c.localNetwork.keptFrom(repo.client.baseUrl),\n" in source("MattyApp.kt"))
        assertTrue("if (fg) c.localNetwork.check()" in source("MattyApp.kt"))
        assertTrue("blocked = c.localNetwork::inTheWayOfMedia" in source("plugins/villanet/VillaNetPlugin.kt"))
        assertTrue("if (c.localNetwork.inTheWayOfMedia(answerSdp)) LocalNetwork.VOICE_NEEDS else super.unreachableWords()" in source("plugins/villanet/VoiceSession.kt"))
    }
}
