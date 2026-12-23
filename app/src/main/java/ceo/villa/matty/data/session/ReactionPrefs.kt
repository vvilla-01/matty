package ceo.villa.matty.data.session

import android.content.Context
import ceo.villa.matty.data.emoji.SkinTone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How many emoji stand ready in a message's menu. */
const val QUICK_REACTIONS = 6

/** What stands there for somebody who has chosen and used nothing yet. */
val DEFAULT_REACTIONS = listOf("+1", "heart", "joy", "fire", "eyes", "tada")

/**
 * The reactions a person keeps at hand. A place is pinned to an emoji or left to itself ("").
 * An emoji every server has is kept by its name; one of a server's own by its id with an @ before
 * it ("@abc"), so it is still the one that was chosen after somebody renamed it, and only for the
 * server it is from.
 */
data class ReactionChoices(
    /** The places pinned for every server. Never a server's own emoji. */
    val shared: List<String> = emptyList(),
    /** The places pinned for one server, by the server's id: they go before [shared]. */
    val servers: Map<String, List<String>> = emptyMap(),
    /** A server's own emoji for the double tap, by the server's id; without one it is the setting for all servers. */
    val doubleTap: Map<String, String> = emptyMap(),
    val tone: SkinTone = SkinTone.Plain,
)

/** Kept on the phone only. What is a server's own goes with the server at a sign-out ([keepOnly]). */
class ReactionPrefs(context: Context) {
    private val p = context.getSharedPreferences("matty_reactions", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ReactionChoices> = _state
    val value: ReactionChoices get() = _state.value

    private fun read(): ReactionChoices {
        val all = p.all.orEmpty()
        fun under(prefix: String) = all.entries.filter { it.key.startsWith(prefix) && it.value is String }.associate { it.key.removePrefix(prefix) to it.value as String }
        return ReactionChoices(
            shared = pinsOf(all[SHARED] as? String),
            servers = under(PINS).mapValues { pinsOf(it.value) },
            doubleTap = under(DOUBLE_TAP),
            tone = SkinTone.saved(all[TONE] as? String),
        )
    }

    fun setTone(tone: SkinTone) {
        _state.value = value.copy(tone = tone)
        p.edit().putString(TONE, tone.key).apply()
    }

    /** Pins [pin] ("" for none) to a place, for [serverId] or, when that is null, for every server. */
    fun pin(serverId: String?, index: Int, pin: String, same: (String) -> String) {
        val v = value
        if (serverId == null) {
            val pins = withPin(v.shared, index, pin, same)
            _state.value = v.copy(shared = pins)
            p.edit().putString(SHARED, pins.joinToString(",")).apply()
        } else {
            val pins = withPin(v.servers[serverId].orEmpty(), index, pin, same)
            _state.value = v.copy(servers = if (pins.isEmpty()) v.servers - serverId else v.servers + (serverId to pins))
            p.edit().apply { if (pins.isEmpty()) remove(PINS + serverId) else putString(PINS + serverId, pins.joinToString(",")) }.apply()
        }
    }

    /** The server's own emoji [pin] ("@" and its id) for the double tap there; null: the one for all servers. */
    fun setDoubleTap(serverId: String, pin: String?) {
        val v = value
        _state.value = v.copy(doubleTap = if (pin == null) v.doubleTap - serverId else v.doubleTap + (serverId to pin))
        p.edit().apply { if (pin == null) remove(DOUBLE_TAP + serverId) else putString(DOUBLE_TAP + serverId, pin) }.apply()
    }

    /** What was chosen for a server not among [servers] goes. */
    fun keepOnly(servers: Collection<String>) {
        val v = value
        val gone = (v.servers.keys + v.doubleTap.keys).filter { it !in servers }
        if (gone.isEmpty()) return
        _state.value = v.copy(servers = v.servers - gone.toSet(), doubleTap = v.doubleTap - gone.toSet())
        p.edit().apply { gone.forEach { remove(PINS + it); remove(DOUBLE_TAP + it) } }.apply()
    }

    private companion object {
        const val SHARED = "shared"
        const val TONE = "tone"
        const val PINS = "pins:"
        const val DOUBLE_TAP = "double:"
    }
}

internal fun pinsOf(saved: String?): List<String> = if (saved.isNullOrEmpty()) emptyList() else saved.split(',').take(QUICK_REACTIONS)

/**
 * [pins] with [pin] in place [index]. The same emoji pinned elsewhere leaves that place free, as
 * no emoji stands there twice ([same] gives two names of one emoji the same value).
 */
internal fun withPin(pins: List<String>, index: Int, pin: String, same: (String) -> String): List<String> {
    val out = MutableList(QUICK_REACTIONS) { pins.getOrElse(it) { "" } }
    if (index !in out.indices) return pins
    if (pin.isNotEmpty()) for (i in out.indices) if (out[i].isNotEmpty() && same(out[i]) == same(pin)) out[i] = ""
    out[index] = pin
    return out.dropLastWhile { it.isEmpty() }
}

/**
 * One place of the quick reactions: the emoji in it, whether it is [pinned] here, whether what is
 * pinned here is no longer on the server ([missing]: something else stands in), and whether it is
 * there as a pin of every server's ([shared]).
 */
data class QuickReaction(val name: String, val pinned: Boolean = false, val missing: Boolean = false, val shared: Boolean = false)

/**
 * The [QUICK_REACTIONS] places on one server. First this server's pins ([own]) and then the pins
 * for every server ([shared]) take their places; the free ones are filled with the double tap's
 * emoji ([favourite]), the ones used last ([recents]) and [DEFAULT_REACTIONS], in that order. No
 * emoji stands twice, and none this server doesn't have: [customs] are its own (name to id), and
 * [unicode] gives the character of one every server has.
 */
fun quickReactions(
    own: List<String>, shared: List<String>, favourite: String?, recents: List<String>,
    customs: Map<String, String>, unicode: (String) -> String?,
): List<QuickReaction> {
    val byId = customs.entries.associate { "@" + it.value to it.key }
    val used = HashSet<String>()
    /** What [pin] is called here, unless it is not here or stands somewhere already. */
    fun take(pin: String?): String? {
        if (pin.isNullOrEmpty()) return null
        val name = if (pin.startsWith("@")) byId[pin] ?: return null else pin
        if (unicode(name) == null && name !in customs) return null
        return name.takeIf { used.add(unicode(name) ?: name) }
    }
    val places = arrayOfNulls<QuickReaction>(QUICK_REACTIONS)
    val pinned = BooleanArray(QUICK_REACTIONS) { own.getOrNull(it).orEmpty().isNotEmpty() }
    for (i in places.indices) if (pinned[i]) take(own[i])?.let { places[i] = QuickReaction(it, pinned = true) }
    for (i in places.indices) if (places[i] == null) take(shared.getOrNull(i))?.let { places[i] = QuickReaction(it, pinned[i], missing = pinned[i], shared = true) }
    val rest = (listOfNotNull(favourite) + recents + DEFAULT_REACTIONS).iterator()
    for (i in places.indices) while (places[i] == null && rest.hasNext()) take(rest.next())?.let { places[i] = QuickReaction(it, pinned[i], missing = pinned[i]) }
    return places.filterNotNull()
}

/**
 * The emoji a double tap adds on a server: its [own] one, by whatever name it has now, or null
 * when that is no longer there and another has to be chosen. Without one, the emoji for all
 * servers, or a heart where this server doesn't have that.
 */
fun doubleTapEmoji(own: String?, everywhere: String, customs: Map<String, String>, unicode: (String) -> String?): String? = when {
    own != null -> customs.entries.firstOrNull { "@" + it.value == own }?.key
    unicode(everywhere) != null || everywhere in customs -> everywhere
    else -> "heart"
}
