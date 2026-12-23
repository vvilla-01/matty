package ceo.villa.matty.plugins.villanet

import android.content.SharedPreferences
import ceo.villa.matty.data.api.MattermostJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * What this device remembers of the reader's awards between sessions, by server and person: the
 * steps already told of (so a new achievement is said once, and an old one never), which awards
 * the picker has shown (so a new one can be marked), and, for the device, the board last looked at.
 * Only ids and numbers. Kept apart from the messages, whose keeping can be switched off: a
 * reader who keeps no messages would otherwise never be told of a step, since every session would
 * be the first. What was kept for a server that is gone goes with [keepOnly].
 */
internal class AwardNotes(private val prefs: () -> SharedPreferences) {
    @Serializable
    private data class Noted(val steps: Map<String, Int>? = null, val held: Set<String>? = null)

    private val shape = MapSerializer(String.serializer(), Noted.serializer())

    private fun all(): Map<String, Noted> = prefs().getString(PEOPLE, null)
        ?.let { runCatching { MattermostJson.decodeFromString(shape, it) }.getOrNull() }.orEmpty()

    private fun keep(all: Map<String, Noted>) = prefs().edit().putString(PEOPLE, MattermostJson.encodeToString(shape, all)).apply()

    private fun change(who: String, change: (Noted) -> Noted) {
        val now = all()
        val was = now[who] ?: Noted()
        val next = change(was)
        if (next != was || who !in now) keep(now + (who to next))
    }

    /** The highest step told of or noted for [who], by family; null when nothing was ever noted. */
    fun steps(who: String): Map<String, Int>? = all()[who]?.steps
    fun keepSteps(who: String, steps: Map<String, Int>) = change(who) { it.copy(steps = steps) }

    /** The awards [who] held when they last opened the picker here; null when they never have. */
    fun held(who: String): Set<String>? = all()[who]?.held
    fun keepHeld(who: String, held: Set<String>) = change(who) { it.copy(held = held) }

    /** Forgets everybody but those on [servers] (ids). */
    fun keepOnly(servers: Set<String>) {
        val now = all()
        val left = now.filterKeys { it.substringBefore(BETWEEN) in servers }
        if (left.size != now.size) keep(left)
    }

    /** The board last looked at, by [BoardTab]'s name; null for none yet. */
    var board: String?
        get() = prefs().getString(BOARD, null)
        set(value) = prefs().edit().putString(BOARD, value).apply()

    companion object {
        const val FILE = "matty_awards"
        private const val PEOPLE = "people"
        private const val BOARD = "board"
        private const val BETWEEN = ' '

        /** The reader [userId] of the server [serverId], as the notes know them. */
        fun who(serverId: String, userId: String) = "$serverId$BETWEEN$userId"
    }
}
