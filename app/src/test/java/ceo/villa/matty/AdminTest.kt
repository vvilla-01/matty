package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.ApiException
import ceo.villa.matty.data.api.MATTY_BROWSER
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.Session
import ceo.villa.matty.data.api.SessionProps
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.api.mattyAgent
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnUpdateInstall
import ceo.villa.matty.plugins.villanet.VnUpdateStatus
import ceo.villa.matty.plugins.villanet.checkNowRefusal
import ceo.villa.matty.plugins.villanet.pluginReleasePageOf
import ceo.villa.matty.plugins.villanet.updateCardLines
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.admin.AdminWords
import ceo.villa.matty.ui.admin.ManageWhom
import ceo.villa.matty.ui.admin.PeopleSearchTerm
import ceo.villa.matty.ui.admin.PASSWORD_EXTENDED
import ceo.villa.matty.ui.admin.PASSWORD_MADE_LENGTH
import ceo.villa.matty.ui.admin.PASSWORD_MAX_BYTES
import ceo.villa.matty.ui.admin.PASSWORD_SYMBOLS
import ceo.villa.matty.ui.admin.accountStateLine
import ceo.villa.matty.ui.admin.adminRoles
import ceo.villa.matty.ui.admin.makePassword
import ceo.villa.matty.ui.admin.manageWhom
import ceo.villa.matty.ui.admin.mayGetPassword
import ceo.villa.matty.ui.admin.passwordTooLong
import ceo.villa.matty.ui.admin.peopleShown
import ceo.villa.matty.ui.admin.sessionDeviceWords
import ceo.villa.matty.ui.admin.sessionSignsOut
import ceo.villa.matty.ui.admin.setPasswordThenSignOut
import ceo.villa.matty.ui.admin.signInWords
import ceo.villa.matty.ui.admin.withoutAdminPages
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Collections
import kotlin.math.ln

/** A system admin's actions in Matty: what is shown, what is sent, and what never is. */
class AdminTest {
    private val alice = User("u-alice", "alice", firstName = "Alice", roles = "system_user system_admin")
    private val bob = User("u-bob", "bob", firstName = "Bob", email = "bob@example.test", roles = "system_user")

    // ---- roles ---------------------------------------------------------------------------------

    @Test
    fun theRoleStringIsEditedWordByWord() {
        assertEquals("system_user system_admin", adminRoles("system_user", admin = true))
        // Every other role stays, in its order.
        assertEquals("system_user system_user_manager system_admin", adminRoles("system_user system_user_manager", admin = true))
        assertEquals("system_user system_user_manager", adminRoles("system_user system_user_manager system_admin", admin = false))
        assertEquals("custom_one system_user custom_two", adminRoles("custom_one system_admin system_user custom_two", admin = false))
        // Never a bare system_admin: system_user comes with it when it is missing.
        assertEquals("custom_one system_user system_admin", adminRoles("custom_one", admin = true))
        assertEquals("system_user system_admin", adminRoles("", admin = true))
        // Removed, and nothing left that makes an account: system_user is put back.
        assertEquals("system_user", adminRoles("system_admin", admin = false))
        assertEquals("custom_one system_user", adminRoles("custom_one system_admin", admin = false))
        // Already so: nothing changes, and nothing is doubled.
        assertEquals("system_user system_admin", adminRoles("system_user system_admin", admin = true))
        assertEquals("system_user", adminRoles("system_user", admin = false))
        assertEquals("system_user system_admin", adminRoles("system_user  system_admin system_admin", admin = true))
    }

    // ---- what the page says of somebody --------------------------------------------------------

    @Test
    fun howTheySignInIsNamed() {
        assertEquals("Email and password", signInWords(""))
        assertEquals("Email and password", signInWords("email"))
        assertEquals("GitLab", signInWords("gitlab"))
        assertEquals("Google", signInWords("google"))
        assertEquals("Entra ID", signInWords("office365"))
        assertEquals("OpenID Connect", signInWords("openid"))
        assertEquals("SAML", signInWords("saml"))
        assertEquals("AD/LDAP", signInWords("ldap"))
        assertEquals("Magic link", signInWords("magic_link"))
        assertEquals("something_new", signInWords("something_new"))
    }

    @Test
    fun theStateLineSaysActiveHowTheySignInTwoFactorAndAdmin() {
        assertEquals("Active · Email and password", accountStateLine(bob))
        assertEquals("Deactivated · AD/LDAP · Two-factor on · System admin",
            accountStateLine(bob.copy(deleteAt = 5, authService = "ldap", mfaActive = true, roles = "system_user system_admin")))
        // The password actions are only for accounts that sign in with email.
        assertTrue(mayGetPassword(bob))
        assertTrue(mayGetPassword(bob.copy(authService = "email")))
        assertFalse(mayGetPassword(bob.copy(authService = "gitlab")))
        assertFalse(mayGetPassword(bob.copy(authService = "ldap")))
    }

    /** Two-factor is left out of the answer when it is off: that is off, not unknown. */
    @Test
    fun aUserDecodesTheSignInMethodAndTwoFactor() {
        val off = MattermostJson.decodeFromString(User.serializer(), """{"id":"u-bob","username":"bob","auth_service":""}""")
        assertFalse(off.mfaActive)
        assertEquals("", off.authService)
        val on = MattermostJson.decodeFromString(User.serializer(), """{"id":"u-bob","username":"bob","auth_service":"gitlab","mfa_active":true,"delete_at":7}""")
        assertTrue(on.mfaActive)
        assertEquals("gitlab", on.authService)
        assertEquals(7L, on.deleteAt)
    }

    @Test
    fun thePageIsNeverForYourselfNorForABot() {
        assertEquals(ManageWhom.Yourself, manageWhom("u-alice", "u-alice", null))
        assertEquals(ManageWhom.Yourself, manageWhom("u-alice", "u-alice", alice))
        assertEquals(ManageWhom.Unknown, manageWhom("u-bob", "u-alice", null))
        assertEquals(ManageWhom.Bot, manageWhom("u-bob", "u-alice", bob.copy(isBot = true)))
        assertEquals(ManageWhom.Somebody, manageWhom("u-bob", "u-alice", bob))
        assertEquals("Your own account is managed in Your profile and Settings.", AdminWords.YOURSELF)
        assertEquals("Bots are managed in System Console, Integrations, Bot Accounts.", AdminWords.BOT)
    }

    @Test
    fun peopleLeavesOutBots() {
        val carol = User("u-carol", "carol", deleteAt = 9)
        val dave = User("u-dave", "dave", isBot = true)
        assertEquals(listOf("u-bob", "u-carol"), peopleShown(listOf(bob, dave, carol)).map { it.id })
    }

    @Test
    fun theAdminPagesCloseWhenYouAreNoLongerAnAdmin() {
        val stack = listOf(Route.Settings, Route.Admin, Route.ManageUser("u-bob"), Route.Thread("p1"))
        assertEquals(listOf(Route.Settings, Route.Thread("p1")), withoutAdminPages(stack))
        assertEquals(listOf(Route.Settings), withoutAdminPages(listOf(Route.Settings)))
    }

    @Test
    fun theSearchTermStaysWhileTheAdminPageIsOnTheStack() {
        val term = PeopleSearchTerm()
        assertEquals("", term.text)
        term.pushing(Route.Admin, listOf(Route.Settings))
        term.text = "bo"
        // A person's page over it, then back: the term is as it was.
        term.pushing(Route.ManageUser("u-bob"), listOf(Route.Admin))
        assertEquals("bo", term.text)
        // Another route over the Admin page keeps it too, and so does a second tap on Server admin.
        term.pushing(Route.Thread("p1"), listOf(Route.Admin, Route.ManageUser("u-bob")))
        term.pushing(Route.Admin, listOf(Route.Admin))
        assertEquals("bo", term.text)
        // An Admin page opened on a stack without one starts empty.
        term.pushing(Route.Admin, emptyList())
        assertEquals("", term.text)
        term.text = "car"
        term.pushing(Route.Admin, listOf(Route.Settings, Route.Thread("p1")))
        assertEquals("", term.text)
        // Other routes never touch it.
        term.text = "dave"
        term.pushing(Route.Settings, emptyList())
        term.pushing(Route.ManageUser("u-dave"), emptyList())
        assertEquals("dave", term.text)
    }

    // ---- sessions ------------------------------------------------------------------------------

    private fun session(vararg props: Pair<String, String>): Session {
        val p = props.toMap()
        return Session(id = "s1", lastActivityAt = 1, props = SessionProps(p["platform"].orEmpty(), p["os"].orEmpty(), p["browser"].orEmpty(), p["type"].orEmpty()))
    }

    @Test
    fun eachSessionIsNamedByItsDevice() {
        // As a real server (12.2.1) writes them: Matty on a phone and on a computer, the web, other apps, a script.
        assertEquals("Android · Matty", sessionDeviceWords(session("platform" to "Android", "os" to "Android", "browser" to "Desktop App/Matty")))
        assertEquals("Linux · Matty", sessionDeviceWords(session("platform" to "Linux", "os" to "Linux", "browser" to "Desktop App/Matty")))
        assertEquals("Windows 10 · Chrome", sessionDeviceWords(session("platform" to "Windows", "os" to "Windows 10", "browser" to "Chrome/141.0")))
        assertEquals("Linux · Chrome", sessionDeviceWords(session("platform" to "Linux", "os" to "Linux", "browser" to "Chrome/131.0")))
        assertEquals("Android · Chrome", sessionDeviceWords(session("platform" to "Android", "os" to "Android", "browser" to "Chrome/141.0")))
        assertEquals("Android · Mobile App", sessionDeviceWords(session("platform" to "Android", "os" to "Android", "browser" to "Mobile App/2.32.0+637")))
        assertEquals("Mattermost's own desktop app", "Linux · Desktop App", sessionDeviceWords(session("platform" to "Linux", "os" to "Linux", "browser" to "Desktop App/5.13.0")))
        // Made by a Matty from before it said its name: up to 0.1.45 on Android, up to 0.43.0 on Plasma.
        assertEquals("Android · Matty", sessionDeviceWords(session("platform" to "Android", "os" to "Android", "browser" to "Desktop App/0.0")))
        assertEquals("Linux · Matty", sessionDeviceWords(session("platform" to "Linux", "os" to "Linux", "browser" to "Unknown/0.0")))
        assertEquals("a browser with a version is not Matty", "Linux", sessionDeviceWords(session("platform" to "Linux", "os" to "Linux", "browser" to "Unknown/18.0")))
        assertEquals("Unknown device", sessionDeviceWords(session("platform" to "Unknown", "os" to "Unknown", "browser" to "Unknown")))
        assertEquals("Unknown device", sessionDeviceWords(session()))
        assertEquals("Windows", sessionDeviceWords(session("os" to "Windows", "browser" to "Unknown")))
        // A personal access token's: said so, and not signed out from here.
        val token = session("type" to "UserAccessToken", "os" to "Linux", "browser" to "Unknown")
        assertEquals("Personal access token", sessionDeviceWords(token))
        assertFalse(sessionSignsOut(token))
        assertTrue(sessionSignsOut(session("os" to "Linux")))
    }

    /** What names a session: the word after "Mattermost/", cut at a space, with the version in front where the plugin reads it. */
    @Test
    fun mattySaysItsNameToTheServer() {
        assertEquals("Matty/0.1.46 (Android 17; Mattermost client) Mattermost/Matty", mattyAgent("0.1.46", "17"))
        assertEquals(MATTY_BROWSER, "Desktop App/" + mattyAgent("0.1.46", "17").substringAfter("Mattermost/").substringBefore(' '))
        // Every request, and the web view of the GitLab sign-in, whose own requests make the session.
        assertTrue(code("MattyApp.kt").contains("private val userAgent = mattyAgent(BuildConfig.VERSION_NAME, Build.VERSION.RELEASE)"))
        before(code("ui/login/LoginScreen.kt"), "settings.userAgentString = \"${'$'}{settings.userAgentString} ${'$'}MATTY_AGENT_MARK\"", "loadUrl(s.url + s.path)")
    }

    /** The session's token and device id are never read into the app. */
    @Test
    fun aSessionHoldsNoTokenAndNoDeviceId() {
        val d = Session.serializer().descriptor
        val names = (0 until d.elementsCount).map { d.getElementName(it) }
        assertEquals(listOf("id", "create_at", "last_activity_at", "props"), names)
        val s = MattermostJson.decodeFromString(Session.serializer(),
            """{"id":"s1","token":"","device_id":"","create_at":1,"last_activity_at":2,"props":{"os":"Linux","browser":"Chrome/1","csrf":"c-s-r-f"}}""")
        assertEquals(2L, s.lastActivityAt)
        assertEquals("Linux", s.props.os)
        val p = SessionProps.serializer().descriptor
        assertEquals("only what names the device", listOf("platform", "os", "browser", "type"), (0 until p.elementsCount).map { p.getElementName(it) })
        assertFalse("its id is never printed", s.toString().contains("s1"))
    }

    // ---- a password made on the phone -----------------------------------------------------------

    /** Mattermost's own check (IsPasswordValidWithSettings, 12.2): bytes, and plain ASCII for the classes. */
    private fun serverTakes(p: String, least: Int): Boolean = p.toByteArray(Charsets.UTF_8).size in least..72 &&
        p.any { it in "abcdefghijklmnopqrstuvwxyz" } && p.any { it in "ABCDEFGHIJKLMNOPQRSTUVWXYZ" } &&
        p.any { it in "0123456789" } && p.any { it in " !\"\\#$%&'()*+,-./:;<=>?@[]^_`|~" }

    @Test
    fun makeOneMeetsTheServersRules() {
        val random = SecureRandom()
        val plain = ('a'..'z') + ('A'..'Z') + ('0'..'9') + PASSWORD_SYMBOLS.toList()
        // Whatever length it asks for, up to the 72 bytes it takes at most, and when it says nothing of it.
        for (least in listOf("5", "8", "14", "20", "44", "60", "64", "70", "71", "72", "99", "nonsense", null)) {
            val config = least?.let { mapOf("PasswordMinimumLength" to it) }.orEmpty()
            repeat(100) {
                val p = makePassword(config, random)
                assertTrue(p, serverTakes(p, (least?.toIntOrNull() ?: 0).coerceAtMost(72)))
                assertEquals(PASSWORD_MADE_LENGTH, p.length)
                assertTrue("nothing but its own characters", p.all { it in plain || it in PASSWORD_EXTENDED })
                assertTrue("extended ones among them", p.any { it in PASSWORD_EXTENDED })
            }
        }
        assertEquals("!#%+-.:=?@_", PASSWORD_SYMBOLS)
        // Every draw is from all characters alike, and nothing of a refused one is kept: what the count of bits below rests on.
        val bounds = ArrayList<Int>()
        makePassword(emptyMap(), object : SecureRandom() {
            override fun nextInt(bound: Int): Int = super.nextInt(bound).also { bounds += bound }
        })
        assertEquals(setOf(plain.size + PASSWORD_EXTENDED.length), bounds.toSet())
        assertEquals(0, bounds.size % PASSWORD_MADE_LENGTH)
        // Never the same twice, and every character has its turn in every place.
        val many = (1..2000).map { makePassword(emptyMap(), random) }
        assertEquals(2000, many.toSet().size)
        assertEquals((plain + PASSWORD_EXTENDED.toList()).toSet(), many.flatMap { it.toList() }.toSet())
        for (at in 0 until PASSWORD_MADE_LENGTH) assertTrue("place $at", many.map { it[at] }.toSet().size > 140)
    }

    @Test
    fun theExtendedCharactersArePrintableLatin1ThatNothingRewrites() {
        assertEquals(79, PASSWORD_EXTENDED.length)
        assertEquals(PASSWORD_EXTENDED.length, PASSWORD_EXTENDED.toSet().size)
        for (c in PASSWORD_EXTENDED) {
            assertTrue("$c", c in '\u00a1'..'\u00ff')
            assertEquals("$c is two bytes", 2, c.toString().toByteArray(Charsets.UTF_8).size)
            assertFalse("$c can be seen", Character.isISOControl(c) || Character.isWhitespace(c) || Character.getType(c) == Character.FORMAT.toInt())
            // The forms text is put into on its way (a web form, an identifier) leave it as it is.
            for (form in listOf(Normalizer.Form.NFC, Normalizer.Form.NFKC)) assertEquals("$c", c.toString(), Normalizer.normalize(c.toString(), form))
        }
        assertFalse("no emoji", PASSWORD_EXTENDED.any { it in "©®" })
    }

    /**
     * 300 bits at the very least (Victor, 2026-12-30), whatever the server asks. Every password that
     * passes is as likely as the next, so the entropy is the logarithm of how many there are.
     */
    @Test
    fun makeOneHasAtLeast300BitsOfEntropy() {
        val classes = listOf(26, 26, 10, PASSWORD_SYMBOLS.length)
        fun big(n: Int) = BigInteger.valueOf(n.toLong())
        fun bits(least: Int): Double {
            var count = BigInteger.ZERO
            var choose = BigInteger.ONE // how many ways there are to place that many extended ones
            for (extended in 0..PASSWORD_MADE_LENGTH) {
                val plain = PASSWORD_MADE_LENGTH - extended
                if (plain + 2 * extended in least..PASSWORD_MAX_BYTES) {
                    // The plain ones with every class among them: all, less those without one, and so on.
                    var with = BigInteger.ZERO
                    for (without in 0 until 16) {
                        val left = classes.filterIndexed { i, _ -> without shr i and 1 == 0 }.sum()
                        val ways = big(left).pow(plain)
                        with = if (Integer.bitCount(without) % 2 == 0) with + ways else with - ways
                    }
                    count += choose * big(PASSWORD_EXTENDED.length).pow(extended) * with
                }
                choose = choose * big(plain) / big(extended + 1)
            }
            val over = maxOf(0, count.bitLength() - 1000)
            return ln(count.shiftRight(over).toDouble()) / ln(2.0) + over
        }
        assertEquals(311.5, bits(5), 0.1)
        for (least in 0..PASSWORD_MAX_BYTES) assertTrue("a server that asks for $least: ${bits(least)}", bits(least) >= 300.0)
        // What is left when a server insists on all 72 bytes.
        assertEquals(305.3, bits(72), 0.1)
    }

    @Test
    fun aTypedPasswordOver72BytesIsRefusedBeforeSending() {
        assertFalse(passwordTooLong("a".repeat(72)))
        assertTrue(passwordTooLong("a".repeat(73)))
        // Bytes, not characters: 36 two-byte letters are 72 bytes, 37 are 74.
        assertFalse(passwordTooLong("é".repeat(36)))
        assertTrue(passwordTooLong("é".repeat(37)))
    }

    // ---- what goes to the server ---------------------------------------------------------------

    private class Sent(val method: String, val path: String, val query: String?, val body: String)

    private val sent: MutableList<Sent> = Collections.synchronizedList(ArrayList())
    /** Answers by "METHOD path": status and body. Anything else is 200 "{}". */
    @Volatile private var answers: Map<String, Pair<Int, String>> = emptyMap()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val body = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
        sent += Sent(req.method, req.url.encodedPath, req.url.encodedQuery, body)
        val (code, text) = answers["${req.method} ${req.url.encodedPath}"] ?: (200 to "{}")
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(text.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private val client = MattermostClient("https://chat.example.test", "token", http)

    private fun json(s: Sent) = Json.parseToJsonElement(s.body).jsonObject

    @Test
    fun eachActionIsOneCallToTheSignedInServer() = runBlocking {
        client.revokeSession("u-bob", "s1")
        client.revokeAllSessions("u-bob")
        client.sendPasswordReset("bob@example.test")
        client.turnOffMfa("u-bob")
        client.setActive("u-bob", false)
        client.setRoles("u-bob", "system_user system_admin")
        client.removeFromTeam("t1", "u-bob")
        assertEquals(
            listOf(
                "POST /api/v4/users/u-bob/sessions/revoke", "POST /api/v4/users/u-bob/sessions/revoke/all",
                "POST /api/v4/users/password/reset/send", "PUT /api/v4/users/u-bob/mfa", "PUT /api/v4/users/u-bob/active",
                "PUT /api/v4/users/u-bob/roles", "DELETE /api/v4/teams/t1/members/u-bob",
            ),
            sent.map { "${it.method} ${it.path}" },
        )
        assertEquals("s1", json(sent[0])["session_id"]!!.jsonPrimitive.content)
        assertEquals("bob@example.test", json(sent[2])["email"]!!.jsonPrimitive.content)
        assertFalse(json(sent[3])["activate"]!!.jsonPrimitive.boolean)
        assertFalse(json(sent[4])["active"]!!.jsonPrimitive.boolean)
        assertEquals("system_user system_admin", json(sent[5])["roles"]!!.jsonPrimitive.content)
        // No query anywhere: nothing of anybody's goes into an address.
        assertTrue(sent.all { it.query == null })
    }

    @Test
    fun peopleSearchesEveryAccountDeactivatedOnesToo() = runBlocking {
        answers = mapOf("POST /api/v4/users/search" to (200 to MattermostJson.encodeToString(ListSerializer(User.serializer()), listOf(bob))))
        assertEquals(listOf("u-bob"), client.searchAllUsers("bo").map { it.id })
        val body = json(sent.single())
        assertEquals("bo", body["term"]!!.jsonPrimitive.content)
        assertTrue(body["allow_inactive"]!!.jsonPrimitive.boolean)
        assertEquals(50, body["limit"]!!.jsonPrimitive.int)
    }

    @Test
    fun theirSessionsAndTeamsAreRead() = runBlocking {
        answers = mapOf(
            "GET /api/v4/users/u-bob/sessions" to (200 to """[{"id":"s1","token":"","device_id":"","last_activity_at":5,"props":{"os":"Android","browser":"Desktop App/0.0"}}]"""),
            "GET /api/v4/users/u-bob/teams" to (200 to """[{"id":"t1","display_name":"Crew","name":"crew"}]"""),
        )
        assertEquals("Android · Matty", sessionDeviceWords(client.userSessions("u-bob").single()))
        assertEquals("Crew", client.teamsOf("u-bob").single().displayName)
    }

    @Test
    fun aPasswordIsSentOnceInTheBodyThenTheyAreSignedOut() = runBlocking {
        var cleared = 0
        val said = setPasswordThenSignOut(client, "u-bob", "Pw-For-Bob-1", signOut = true) { cleared++ }
        assertEquals("Password set.\nSigned out everywhere.", said)
        assertEquals(1, cleared)
        assertEquals(listOf("PUT /api/v4/users/u-bob/password", "POST /api/v4/users/u-bob/sessions/revoke/all"), sent.map { "${it.method} ${it.path}" })
        // new_password only, and only in the body.
        assertEquals(setOf("new_password"), json(sent[0]).keys)
        assertEquals("Pw-For-Bob-1", json(sent[0])["new_password"]!!.jsonPrimitive.content)
        assertEquals(1, sent.count { "Pw-For-Bob-1" in it.body })
        assertTrue(sent.none { "Pw-For-Bob-1" in it.path || "Pw-For-Bob-1" in it.query.orEmpty() })
    }

    @Test
    fun withoutTheSwitchNobodyIsSignedOut() = runBlocking {
        assertEquals("Password set.", setPasswordThenSignOut(client, "u-bob", "Pw-For-Bob-1", signOut = false) {})
        assertEquals(listOf("PUT /api/v4/users/u-bob/password"), sent.map { "${it.method} ${it.path}" })
    }

    @Test
    fun aRefusedPasswordSignsNobodyOutAndIsClearedAllTheSame() = runBlocking {
        answers = mapOf("PUT /api/v4/users/u-bob/password" to (400 to """{"id":"model.user.is_valid.pwd","message":"Your password must contain at least 20 characters."}"""))
        var cleared = 0
        try {
            setPasswordThenSignOut(client, "u-bob", "short", signOut = true) { cleared++ }
            fail("the refusal is thrown")
        } catch (e: ApiException) {
            assertEquals("Your password must contain at least 20 characters.", e.serverMessage)
            assertFalse("the refusal never carries the password", e.message.orEmpty().contains("short"))
        }
        assertEquals(1, cleared)
        assertEquals(listOf("PUT /api/v4/users/u-bob/password"), sent.map { "${it.method} ${it.path}" })
    }

    @Test
    fun aRefusedSignOutIsTheSecondLineAndThePasswordIsNotSetAgain() = runBlocking {
        answers = mapOf("POST /api/v4/users/u-bob/sessions/revoke/all" to (403 to """{"id":"x","message":"You do not have the appropriate permissions."}"""))
        assertEquals("Password set.\nYou do not have the appropriate permissions.", setPasswordThenSignOut(client, "u-bob", "Pw-For-Bob-1", signOut = true) {})
        assertEquals(1, sent.count { it.path.endsWith("/password") })
    }

    // ---- your own role changing ------------------------------------------------------------------

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })

    @After fun stop() = scope.cancel()

    private object NoPrefs : SharedPreferences {
        override fun getAll(): Map<String, *> = emptyMap<String, Any>()
        override fun getString(key: String?, defValue: String?) = defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = defValue
        override fun getLong(key: String?, defValue: Long) = defValue
        override fun getFloat(key: String?, defValue: Float) = defValue
        override fun getBoolean(key: String?, defValue: Boolean) = defValue
        override fun contains(key: String?) = false
        override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    /** user_role_updated for yourself reads you again, so what Matty shows an admin follows at once. */
    @Test
    fun yourRoleChangingReadsYouAgain() = runBlocking {
        answers = mapOf("GET /api/v4/users/me" to (200 to MattermostJson.encodeToString(User.serializer(), alice.copy(roles = "system_user"))))
        val settings = AppSettings(object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = NoPrefs
        })
        val server = SavedServer(id = "s", url = "https://chat.example.test", name = "Chat", userId = "u-alice", username = "alice", sealedToken = "")
        val repo = ChatRepository(server, client, MattermostSocket(client, http, scope), settings, scope)
        repo.me.value = alice
        // Somebody else's role: nothing is read.
        repo.handle(WsEvent("user_role_updated", buildJsonObject { put("user_id", JsonPrimitive("u-bob")); put("roles", JsonPrimitive("system_user")) }, JsonObject(mapOf("user_id" to JsonPrimitive("u-bob"))), 1))
        delay(50)
        assertTrue(sent.none { it.path.endsWith("/users/me") })
        repo.handle(WsEvent("user_role_updated", buildJsonObject { put("user_id", JsonPrimitive("u-alice")); put("roles", JsonPrimitive("system_user")) }, JsonObject(mapOf("user_id" to JsonPrimitive("u-alice"))), 2))
        assertNotNull(withTimeoutOrNull(5_000) { while (repo.me.value?.isSystemAdmin != false) delay(10); true })
        assertEquals("system_user", repo.users.value["u-alice"]?.roles)
    }

    // ---- the Matty Plugin card -----------------------------------------------------------------

    private fun ago(at: Long) = "at $at"

    @Test
    fun theCardSaysWhatRunsWhatWasFoundAndWhyInstallIsMissing() {
        val view = VnUpdateStatus(
            enabled = true, running = "4.9.0", platform = "linux-amd64", latest = "4.10.0", newer = true,
            url = pluginReleasePageOf("4.10.0"), lookedAt = 7, trouble = "GitHub could not be reached.", troubleAt = 8,
            install = VnUpdateInstall(ready = false, missing = listOf("unsigned", "asset", "uploads", "nonsense")), inVoice = 2,
        )
        val lines = updateCardLines(view, ::ago)
        assertEquals(
            listOf(
                "This server runs Matty Plugin 4.9.0.",
                "Matty Plugin 4.10.0 is out. Last looked: at 7.",
                "This copy of Matty Plugin is not a signed release, so it does not install releases. Install 4.10.0 by hand from its page.",
                "Matty Plugin 4.10.0 has no bundle for this server’s platform (linux-amd64).",
                "Mattermost does not take plugin uploads here: in System Console > Plugins > Plugin Management, Enable Plugins and Enable Plugin Uploads must be on and Require Plugin Signature off.",
                "at 8: GitHub could not be reached.",
            ),
            lines.map { it.text },
        )
        // The release's page opens only when it is the page the app builds.
        assertEquals(pluginReleasePageOf("4.10.0"), lines[1].link)
        assertNull(updateCardLines(view.copy(url = "https://example.test/evil"), ::ago)[1].link)
        assertTrue(lines.last().error)
        // Ready: who in voice an install drops.
        assertEquals("2 phones are in voice through Matty and will be dropped.",
            updateCardLines(view.copy(trouble = "", install = VnUpdateInstall(ready = true)), ::ago).last().text)
        assertEquals("1 phone is in voice through Matty and will be dropped.",
            updateCardLines(view.copy(trouble = "", inVoice = 1, install = VnUpdateInstall(ready = true)), ::ago).last().text)
        // Nothing newer, or not looked yet.
        assertEquals("This is the newest release. Last looked: at 7.", updateCardLines(view.copy(newer = false, latest = "4.9.0", trouble = ""), ::ago).last().text)
        assertEquals("It has not looked yet.", updateCardLines(VnUpdateStatus(enabled = true, running = "4.9.0"), ::ago).last().text)
        assertEquals("No release was found. Last looked: at 7.", updateCardLines(VnUpdateStatus(enabled = true, running = "4.9.0", lookedAt = 7), ::ago).last().text)
    }

    @Test
    fun withUpdatesOffTheCardSaysSoAndA409SaysTheSame() {
        val off = "Looking for updates is off. An admin turns on Look for updates in System Console, Plugins, Matty, Updates."
        assertEquals(off, AdminWords.UPDATES_OFF)
        assertEquals(listOf("This server runs Matty Plugin 4.9.0.", off), updateCardLines(VnUpdateStatus(enabled = false, running = "4.9.0"), ::ago).map { it.text })
        // From 4.10.0 the switch is in Matty too, a button away.
        assertEquals("Looking for updates is off. Turn on Look for updates in its settings.", updateCardLines(VnUpdateStatus(enabled = false, running = "4.10.0"), ::ago).last().text)
        // Check now refused because updates went off meanwhile: the same sentence, not the server's.
        val refused = VillaNetException("conflict", "Updates are off. Switch on Look for updates above and save first.", 409, "Updates are off. Switch on Look for updates above and save first.")
        assertEquals(off, checkNowRefusal(refused, "4.9.0"))
        // Where the plugin has its settings in Matty, the switch there.
        assertEquals(AdminWords.UPDATES_OFF_HERE, checkNowRefusal(refused, "4.10.0"))
        // Too soon: the server's own sentence.
        assertEquals("Somebody looked less than a minute ago. Try again in a minute.",
            checkNowRefusal(VillaNetException("rate_limited", "x", 429, "Somebody looked less than a minute ago. Try again in a minute."), "4.10.0"))
        assertNull(checkNowRefusal(java.io.IOException("unreachable"), "4.10.0"))
    }

    // ---- the code, as it must stay ---------------------------------------------------------------

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    private fun code(file: String) = File(main, file).readText()

    private fun body(text: String, start: String): String {
        val i = text.indexOf(start)
        assertTrue(start, i >= 0)
        return text.substring(i, text.indexOf("\n}\n", i))
    }

    @Test
    fun thePasswordFieldIsKeptOutOfAutofillSavedStateAndCaptures() {
        val screens = code("ui/admin/AdminScreens.kt")
        val dialog = body(screens, "private fun PasswordDialog(")
        assertFalse("never in saved state", dialog.contains("rememberSaveable"))
        assertTrue(dialog.contains("var text by remember { mutableStateOf(\"\") }"))
        assertTrue("no password manager fills or saves it", dialog.contains("Modifier.semantics { contentDataType = ContentDataType.None }"))
        assertTrue(dialog.contains("keyboardType = KeyboardType.Password"))
        assertFalse(dialog.contains("ContentType.Password"))
        assertFalse(dialog.contains("ContentType.NewPassword"))
        // Autofill is cancelled before the text is cleared, on every way out.
        assertTrue(dialog.contains("autofill?.cancel(); text = \"\""))
        assertTrue(dialog.contains("ClipDescription.EXTRA_IS_SENSITIVE"))
        // The page holds the secure window from outside the dialog, before its window exists.
        val page = body(screens, "fun ManageUserScreen(")
        val hold = page.indexOf("SecureWindow.hold(")
        assertTrue(hold >= 0)
        assertTrue(page.lastIndexOf("DisposableEffect(", hold) >= 0)
        assertTrue("held before the dialog is composed", hold < page.indexOf("PasswordDialog("))
        // Drawn from the server's answer, never from the people kept on the phone.
        assertTrue(page.contains("repo.client.user(userId)"))
        assertFalse(page.contains("repo.users"))
        // A role change reads them again right before it is sent.
        assertTrue(screens.contains("val fresh = repo.client.user(userId)"))
        assertTrue(screens.contains("repo.client.setRoles(userId, adminRoles(fresh.roles, admin = "))
        // Make one draws with SecureRandom, which is what the dialog leaves it to.
        assertTrue(code("ui/admin/Admin.kt").contains("fun makePassword(config: Map<String, String>, random: Random = SecureRandom())"))
        assertTrue(dialog.contains("makePassword(repo.config.value)"))
    }

    @Test
    fun neverTheServerWideSignOut() {
        assertFalse(code("data/api/MattermostClient.kt").contains("\"/users/sessions/revoke/all\""))
        assertFalse(code("ui/admin/AdminScreens.kt").contains("permanent"))
    }

    @Test
    fun theConfirmationsSayWhatTheyDo() {
        assertEquals("Sign Bob out everywhere?" to "Every device Bob is signed in on is signed out, Matty included.", AdminWords.signOutEverywhere("Bob"))
        assertEquals("Deactivate Bob?" to "They are signed out everywhere and can no longer sign in. You can reactivate the account later.", AdminWords.deactivate("Bob"))
        assertEquals("Make Bob a system admin?" to "They get full control of this server: every account, every team and the System Console.", AdminWords.makeAdmin("Bob"))
        assertEquals("Bob is a system admin.", AdminWords.isAdmin("Bob"))
        assertEquals("Personal access tokens keep working; they are revoked in System Console.", AdminWords.TOKENS_STAY)
        assertEquals("Search by name, username or email.", AdminWords.SEARCH_HINT)
        assertEquals("Deactivated", AdminWords.DEACTIVATED)
    }

    @Test
    fun theAdminPageAndTheManageButtonAreForSystemAdminsOnly() {
        val profile = code("ui/profile/Profile.kt")
        val sheet = body(profile, "fun ProfileSheet(")
        assertTrue(sheet.contains("if (me?.isSystemAdmin == true && u != null && !u.isBot) ProfileAction(\"Manage\""))
        assertTrue(sheet.contains("nav.push(Route.ManageUser(userId))"))
        val you = body(profile, "fun YouScreen(")
        assertTrue(you.contains("if (u.isSystemAdmin) ActionRow(Icons.Outlined.AdminPanelSettings, \"Server admin\""))
        assertTrue(code("plugins/PluginRegistry.kt").contains("fun AdminCard(host: PluginHost) {}"))
        assertTrue(code("plugins/villanet/VillaNetPlugin.kt").contains("override fun AdminCard(host: PluginHost)"))
    }

    // ---- where the screens call their checks -----------------------------------------------------

    private fun before(text: String, first: String, then: String) {
        val i = text.indexOf(first)
        assertTrue(first, i >= 0)
        val j = text.indexOf(then, i)
        assertTrue("$then after $first", j > i)
    }

    @Test
    fun theAdminPageClosesItselfWhenYouAreNoLongerAnAdmin() {
        assertTrue(body(code("ui/admin/AdminScreens.kt"), "fun AdminScreen(").contains("    LeaveWhenNotAdmin(nav)\n"))
    }

    @Test
    fun theManagePageClosesItselfWhenYouAreNoLongerAnAdmin() {
        assertTrue(body(code("ui/admin/AdminScreens.kt"), "fun ManageUserScreen(").contains("    LeaveWhenNotAdmin(nav)\n"))
    }

    @Test
    fun thePeopleHintIsSaidOnceAsThePlaceholder() {
        val page = body(code("ui/admin/AdminScreens.kt"), "fun AdminScreen(")
        assertEquals(1, Regex("AdminWords\\.SEARCH_HINT").findAll(page).count())
        assertTrue(page.contains("FieldHint(AdminWords.SEARCH_HINT, term.isEmpty(), "))
        // Until a term is typed the list under the field is empty.
        assertTrue(page.contains("            term.isBlank() -> {}\n"))
    }

    @Test
    fun theSearchTermLivesWithTheNavigatorNotThePage() {
        // Only the top route is drawn, so the page's own state goes when a person's page covers it.
        val page = body(code("ui/admin/AdminScreens.kt"), "fun AdminScreen(")
        assertTrue(page.contains("    var term by nav.peopleSearch::text\n"))
        assertFalse("nothing kept in saved state", page.contains("rememberSaveable"))
        // The search runs again for the kept term when the page is back.
        assertTrue(page.contains("    LaunchedEffect(term) {\n"))
        before(page, "delay(PEOPLE_SEARCH_DELAY_MS)", "repo.client.searchAllUsers(t, PEOPLE_SEARCH_LIMIT)")
        // One per signed-in session, told of every push before the route goes on the stack.
        val navigator = code("ui/Navigator.kt")
        assertTrue(navigator.contains("    val peopleSearch = PeopleSearchTerm()\n"))
        assertTrue(navigator.contains("    fun push(r: Route) { pageAsked++; if (stack.lastOrNull() != r) { peopleSearch.pushing(r, stack); pagesKept.keepOnly(stack); stack.add(r) } }\n"))
        assertEquals(1, Regex("stack\\.add\\(").findAll(navigator).count())
    }

    @Test
    fun peopleSearchLeavesOutBots() {
        val screens = code("ui/admin/AdminScreens.kt")
        assertTrue(screens.contains("found = peopleShown(repo.client.searchAllUsers(t, PEOPLE_SEARCH_LIMIT))"))
        assertEquals(1, Regex("searchAllUsers\\(").findAll(screens).count())
    }

    @Test
    fun aBotsSessionsAndTeamsAreNeverRead() {
        val page = body(code("ui/admin/AdminScreens.kt"), "fun ManageUserScreen(")
        before(page, "person = u\n", "        if (u.isBot) return@LaunchedEffect\n")
        before(page, "        if (u.isBot) return@LaunchedEffect\n", "repo.client.userSessions(userId)")
        before(page, "        if (u.isBot) return@LaunchedEffect\n", "repo.client.teamsOf(userId)")
    }

    @Test
    fun aPersonalAccessTokenSessionHasNoSignOut() {
        val page = body(code("ui/admin/AdminScreens.kt"), "fun ManageUserScreen(")
        before(page, "if (sessionSignsOut(s) && s.id.isNotEmpty()) TextButton(", "repo.client.revokeSession(userId, s.id)")
        assertEquals(1, Regex("revokeSession\\(").findAll(page).count())
    }

    @Test
    fun onlyEmailAccountsGetThePasswordRows() {
        val page = body(code("ui/admin/AdminScreens.kt"), "fun ManageUserScreen(")
        before(page, "if (mayGetPassword(u)) {", "\"Send a reset email\"")
        before(page, "if (mayGetPassword(u)) {", "\"Set a new password\"")
        assertEquals(1, Regex("askingPassword = true").findAll(page).count())
    }

    @Test
    fun aGuestIsNeverOfferedSystemAdmin() {
        val page = body(code("ui/admin/AdminScreens.kt"), "fun ManageUserScreen(")
        before(page, "if (!isGuest(u)) {", "\"Make system admin\"")
        assertEquals(1, Regex("setRoles\\(").findAll(page).count())
    }

    @Test
    fun aPasswordOver72BytesIsRefusedInTheDialogBeforeItIsSent() {
        val dialog = body(code("ui/admin/AdminScreens.kt"), "private fun PasswordDialog(")
        val send = dialog.substring(dialog.indexOf("    fun send() {"))
        before(send, "if (passwordTooLong(password)) { error = AdminWords.PASSWORD_TOO_LONG; return }", "setPasswordThenSignOut(")
    }

    @Test
    fun theUpdateCardIsOnlyForAPluginThatCanInstall() {
        val card = body(code("plugins/villanet/AdminUpdateCard.kt"), "internal fun AdminUpdateCard(")
        before(card, "    if (running.isBlank() || olderThan(running, INSTALL_SINCE)) return\n", "MattyCard(")
    }

    @Test
    fun checkNowIsOfferedOnlyWhileUpdatesAreOn() {
        val card = body(code("plugins/villanet/AdminUpdateCard.kt"), "internal fun AdminUpdateCard(")
        assertTrue(card.contains("if (v?.enabled == true) PillButton(\"Check now\""))
        assertEquals(1, Regex("\"Check now\"").findAll(card).count())
    }

    @Test
    fun thePrivacyNoteSaysWhichActionsAreTwoRequests() {
        val root = main.parentFile.parentFile.parentFile.parentFile.parentFile.parentFile.parentFile
        val privacy = File(root, "docs/PRIVACY.md").readText().replace(Regex("\\s+"), " ")
        assertFalse(privacy.contains("is one request to that server's own Mattermost API"))
        assertTrue(privacy.contains("removing from a team) goes to that server's own Mattermost API, which checks the admin's permissions. " +
            "Each is one request, except two. A new password is sent in one request and, when **Also sign them out everywhere** is on, " +
            "a second one then signs them out everywhere. A change to the system admin role reads their roles first, then sends the new ones."))
        assertTrue(privacy.contains("A password typed or made on the phone is sent once, in the body of the password request, and is not kept"))
    }
}
