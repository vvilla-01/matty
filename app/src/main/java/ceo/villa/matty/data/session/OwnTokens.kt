package ceo.villa.matty.data.session

import java.security.MessageDigest

/** What is said in place of sending a message with one of the person's own sign-ins in it. */
const val HOLDS_SIGN_IN = "Your own sign-in to a server is in that message. Anyone who reads it could use your account, so it wasn't sent."

/**
 * Whether a text has one of this phone's own session tokens in it: whoever reads it could use the
 * account, so it is not posted. [sealed] gives the saved sessions' sealed tokens and [unseal] opens
 * one, which takes the Keystore a moment: it is asked only for a text that could hold a token, and
 * once per token. What is remembered of a token is a digest, never the token.
 */
class OwnTokens(private val sealed: () -> List<String>, private val unseal: (String) -> String?) {
    private class Print(val length: Int, val digest: ByteArray) {
        fun isIn(run: String) = (0..run.length - length).any { digestOf(run.substring(it, it + length)).contentEquals(digest) }
    }

    /** By the sealed token. */
    private val prints = HashMap<String, Print>()

    @Synchronized
    fun inside(text: String): Boolean {
        val runs = RUN.findAll(text).map { it.value }.distinct().toList()
        if (runs.isEmpty()) return false
        val saved = sealed()
        prints.keys.retainAll(saved.toSet())
        return saved.any { s ->
            val print = prints[s] ?: unseal(s)?.takeIf { it.length >= SHORTEST }?.let { Print(it.length, digestOf(it)) }?.also { prints[s] = it }
            print != null && runs.any(print::isIn)
        }
    }

    private companion object {
        /** Mattermost's tokens are 26 letters and digits. */
        const val SHORTEST = 20
        val RUN = Regex("[A-Za-z0-9]{$SHORTEST,}")
        fun digestOf(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
    }
}
