package ceo.villa.matty.ui.admin

import ceo.villa.matty.data.api.MATTY_BROWSER
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.api.Session
import ceo.villa.matty.data.api.SessionProps
import ceo.villa.matty.data.api.User
import ceo.villa.matty.plugins.villanet.oneParagraph
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ceo.villa.matty.ui.Route
import kotlinx.coroutines.CancellationException
import java.security.SecureRandom
import java.util.Random

/*
 * What a system admin can do to other people's accounts from Matty: straight to the signed-in
 * server's own REST API, which checks every permission. What Matty shows is decided by the
 * admin's own role ([User.isSystemAdmin]); a refusal is the server's sentence.
 */

/** The words the admin pages say, as given. */
object AdminWords {
    const val SERVER_ADMIN = "Server admin"
    const val YOURSELF = "Your own account is managed in Your profile and Settings."
    const val BOT = "Bots are managed in System Console, Integrations, Bot Accounts."
    const val SEARCH_HINT = "Search by name, username or email."
    const val DEACTIVATED = "Deactivated"
    const val TOKENS_STAY = "Personal access tokens keep working; they are revoked in System Console."
    const val UPDATES_OFF = "Looking for updates is off. An admin turns on Look for updates in System Console, Plugins, Matty, Updates."
    /** The same where the plugin's settings can be changed in Matty, whose button is under it. */
    const val UPDATES_OFF_HERE = "Looking for updates is off. Turn on Look for updates in its settings."
    const val PASSWORD_SET = "Password set."
    const val SIGNED_OUT_EVERYWHERE = "Signed out everywhere."
    const val PASSWORD_TOO_LONG = "That password is too long for Mattermost. Use a shorter one."

    fun isAdmin(name: String) = "$name is a system admin."
    fun signOutEverywhere(name: String) = "Sign $name out everywhere?" to "Every device $name is signed in on is signed out, Matty included."
    fun signOutOne(name: String, device: String) = "Sign $name out of $device?" to "That device is signed out. $name can sign in on it again."
    fun deactivate(name: String) = "Deactivate $name?" to "They are signed out everywhere and can no longer sign in. You can reactivate the account later."
    fun reactivate(name: String) = "Reactivate $name?" to "They can sign in again."
    fun makeAdmin(name: String) = "Make $name a system admin?" to "They get full control of this server: every account, every team and the System Console."
    fun removeAdmin(name: String) = "Remove $name as a system admin?" to "They keep their account and their teams, and lose the System Console."
    fun resetEmail(name: String, email: String) = "Send $name a reset email?" to "A link to choose a new password goes to $email."
    fun mfaOff(name: String) = "Turn off two-factor for $name?" to "They sign in with their password alone until they turn it on again."
    fun removeFromTeam(name: String, team: String) = "Remove $name from $team?" to "They leave $team and its channels. A team admin can add them again."
}

/**
 * [roles] with system_admin added ([admin]) or taken out, word by word: every other role stays in
 * its order (system_user_manager, custom roles). An admin also gets system_user when it is missing;
 * an account left with neither system_user nor system_guest gets system_user. Never a bare
 * "system_admin": Mattermost refuses it.
 */
fun adminRoles(roles: String, admin: Boolean): String {
    val words = roles.split(' ').filter { it.isNotBlank() }.distinct().toMutableList()
    if (admin) {
        words.remove("system_admin")
        if ("system_user" !in words) words += "system_user"
        words += "system_admin"
    } else {
        words.remove("system_admin")
        if ("system_user" !in words && "system_guest" !in words) words += "system_user"
    }
    return words.joinToString(" ")
}

/** A guest account: never offered system admin. */
fun isGuest(u: User): Boolean = u.roles.split(' ').contains("system_guest")

/** How somebody signs in, as the page says it. */
fun signInWords(authService: String): String = when (authService) {
    "", "email" -> "Email and password"
    "gitlab" -> "GitLab"
    "google" -> "Google"
    "office365" -> "Entra ID"
    "openid" -> "OpenID Connect"
    "saml" -> "SAML"
    "ldap" -> "AD/LDAP"
    "magic_link" -> "Magic link"
    else -> authService
}

/** Whether Matty offers a password for [u]: only an account that signs in with email and password. */
fun mayGetPassword(u: User): Boolean = u.authService.isEmpty() || u.authService == "email"

/** The header's one line of state: active or not, how they sign in, two-factor, system admin. */
fun accountStateLine(u: User): String = listOfNotNull(
    if (u.deleteAt > 0) AdminWords.DEACTIVATED else "Active",
    signInWords(u.authService),
    if (u.mfaActive) "Two-factor on" else null,
    if (u.isSystemAdmin) "System admin" else null,
).joinToString(" · ")

/** Whom the ManageUser page was opened on. [Unknown]: not read yet. */
enum class ManageWhom { Yourself, Bot, Somebody, Unknown }

fun manageWhom(userId: String, myId: String, read: User?): ManageWhom = when {
    userId == myId -> ManageWhom.Yourself
    read == null -> ManageWhom.Unknown
    read.isBot -> ManageWhom.Bot
    else -> ManageWhom.Somebody
}

/** The People search's rows: no bots, which are managed in the System Console. */
fun peopleShown(found: List<User>): List<User> = found.filterNot { it.isBot }

/** How long after the last keystroke People searches, and how many it shows. */
const val PEOPLE_SEARCH_DELAY_MS = 300L
const val PEOPLE_SEARCH_LIMIT = 50

/**
 * The People search's term. Only the top route is drawn, so the Admin page's own state would go
 * when a person's page covers it: the session's Navigator keeps the term instead, in memory only.
 * It stays while the Admin page is on the route stack, and an Admin page pushed onto a stack
 * without one starts empty.
 */
@Stable
class PeopleSearchTerm {
    var text by mutableStateOf("")

    /** [route] is about to go on [stack]. */
    fun pushing(route: Route, stack: List<Route>) {
        if (route == Route.Admin && Route.Admin !in stack) text = ""
    }
}

/** The people the search found, and the [term] they were found for. Held while a person's page covers the list ([ceo.villa.matty.ui.PagesKept]). */
@Stable
class PeopleFound {
    var people by mutableStateOf<List<User>?>(null)
    var term = ""
}

/** [stack] without the admin pages: what is left when you stop being a system admin. */
fun withoutAdminPages(stack: List<Route>): List<Route> = stack.filterNot { it is Route.Admin || it is Route.ManageUser }

/** A personal access token's session: it is not signed out from here (it would be back on the token's next use). */
fun sessionSignsOut(s: Session): Boolean = s.props.type != "UserAccessToken"

/**
 * A session's device, as the server noted it: the os, then the browser without its version
 * ("Windows 10 · Chrome") or Matty ("Android · Matty", "Linux · Matty"), or "Unknown device".
 */
fun sessionDeviceWords(s: Session): String {
    if (!sessionSignsOut(s)) return "Personal access token"
    val os = s.props.os.trim()
    val browser = if (madeByMatty(s.props)) "Matty" else s.props.browser.substringBefore('/').trim()
    val known = listOf(os, browser).filter { it.isNotEmpty() && it != "Unknown" }
    return if (known.isEmpty()) "Unknown device" else known.joinToString(" · ")
}

/**
 * Whether a session was made by Matty. It says so itself ([MATTY_BROWSER]), except where somebody
 * signed in with an older one, whose session stays: Mattermost noted Matty 0.1.45 and older as a desktop
 * app, which nothing else on Android is, and Matty Plasma 0.43.0 and older as a browser on Linux
 * that it knows neither the name nor the version of. An older one's GitLab sign-in reads as Chrome's:
 * nothing in it says otherwise.
 */
private fun madeByMatty(p: SessionProps): Boolean = when (p.os.trim()) {
    "Android" -> p.browser.substringBefore('/').trim() == "Desktop App"
    "Linux" -> p.browser == MATTY_BROWSER || p.browser == "Unknown/0.0"
    else -> p.browser == MATTY_BROWSER
}

/** The symbols Make one draws from: ones every keyboard has and the server counts. */
const val PASSWORD_SYMBOLS = "!#%+-.:=?@_"
private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
private const val DIGITS = "0123456789"

/**
 * The extended ASCII characters (Latin-1, above 127) Make one draws from as well: every one that
 * can be seen and stays the same character wherever a password is pasted. Left out are the space
 * and the hyphen nobody sees, the ones Unicode's compatibility forms turn into others
 * (¨ª¯²³´µ¸¹º¼½¾), and © and ®, which chats draw as emoji. For the server none of them is a letter
 * or a symbol: its rules count plain ASCII only. Each is two bytes in UTF-8.
 */
const val PASSWORD_EXTENDED = "¡¢£¤¥¦§«¬°±¶·»¿ÀÁÂÃÄÅÆÇÈÉÊËÌÍÎÏÐÑÒÓÔÕÖ×ØÙÚÛÜÝÞßàáâãäåæçèéêëìíîïðñòóôõö÷øùúûüýþÿ"

/** The most of a password Mattermost takes, in UTF-8 bytes. */
const val PASSWORD_MAX_BYTES = 72

fun passwordTooLong(password: String): Boolean = password.toByteArray(Charsets.UTF_8).size > PASSWORD_MAX_BYTES

/**
 * How many characters Make one makes. Drawn from 152, that is 311 bits of entropy, and never under
 * 305 once the server's rules have had their say: [makePassword] promises 300 (AdminTest counts them).
 */
const val PASSWORD_MADE_LENGTH = 43

/**
 * Make one: [PASSWORD_MADE_LENGTH] characters, each drawn with [random] (a [SecureRandom]) from
 * all of them alike. One the server would refuse is thrown away whole and drawn anew, so every
 * password it takes is as likely as the next: longer than [PASSWORD_MAX_BYTES], shorter than
 * [config]'s (`/config/client`) PasswordMinimumLength, both in bytes as the server counts, or
 * without a small letter, a capital, a number and a symbol, whichever of them it asks for.
 */
fun makePassword(config: Map<String, String>, random: Random = SecureRandom()): String {
    val least = (config["PasswordMinimumLength"]?.toIntOrNull() ?: 0).coerceAtMost(PASSWORD_MAX_BYTES)
    val classes = listOf(LOWER, UPPER, DIGITS, PASSWORD_SYMBOLS)
    val all = classes.joinToString("") + PASSWORD_EXTENDED
    while (true) {
        val made = String(CharArray(PASSWORD_MADE_LENGTH) { all[random.nextInt(all.length)] })
        if (made.toByteArray(Charsets.UTF_8).size in least..PASSWORD_MAX_BYTES && classes.all { made.any(it::contains) }) return made
    }
}

/** A refusal as the page says it: the server's sentence in one paragraph, or null when it gave none. */
fun refusalWords(e: Throwable): String? = oneParagraph((e as? ServerError)?.serverMessage)

/**
 * Sets [userId]'s password to [password], then, with [signOut], signs them out everywhere: only
 * after the password was taken, and the password is never sent again. [cleared] is called the
 * moment the password call returns, whatever it answered. A refused password is thrown; a refused
 * sign-out is the second line of what comes back.
 */
suspend fun setPasswordThenSignOut(client: MattermostClient, userId: String, password: String, signOut: Boolean, cleared: () -> Unit): String {
    try {
        client.setUserPassword(userId, password)
    } finally {
        cleared()
    }
    if (!signOut) return AdminWords.PASSWORD_SET
    val second = try {
        client.revokeAllSessions(userId)
        AdminWords.SIGNED_OUT_EVERYWHERE
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        refusalWords(e) ?: "They could not be signed out everywhere."
    }
    return AdminWords.PASSWORD_SET + "\n" + second
}
