package ceo.villa.matty.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import ceo.villa.matty.AppContainer
import ceo.villa.matty.container
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.session.QuickReaction
import ceo.villa.matty.data.session.doubleTapEmoji
import ceo.villa.matty.data.session.quickReactions

/** The server's own emoji, name to id. */
internal fun ChatRepository.customIds(): Map<String, String> = customEmojis.value.mapValues { it.value.id }

/** The emoji a double tap adds on [repo]'s server, or null when the one chosen there is not to be had. */
internal fun AppContainer.doubleTapFor(repo: ChatRepository): String? =
    doubleTapEmoji(reactions.value.doubleTap[repo.server.id], settings.value.doubleTapReaction, repo.customIds(), EmojiStore::unicode)

/**
 * A double tap on a message: the emoji that was toggled, or null with a notice when the one chosen
 * for this server is gone. It is never swapped for another, which would say something else.
 */
internal fun AppContainer.doubleTapReact(repo: ChatRepository, postId: String, toggle: (emoji: String) -> Unit = { repo.toggleReaction(postId, it) }): String? {
    val emoji = doubleTapFor(repo)
    if (emoji == null) {
        repo.emitNotice(
            if (repo.customEmojis.value.isEmpty()) "This server's emoji haven't loaded yet. Try again in a moment."
            else "Your double-tap emoji is no longer on this server. Choose another in Settings.",
        )
        return null
    }
    toggle(emoji)
    return emoji
}

/** What stands ready in a message's menu on this server. */
@Composable
internal fun rememberQuickReactions(repo: ChatRepository): List<QuickReaction> {
    val container = LocalContext.current.container
    val settings by container.settings.state.collectAsState()
    val choices by container.reactions.state.collectAsState()
    val customs by repo.customEmojis.collectAsState()
    return remember(settings.recentEmojis, settings.doubleTapReaction, choices, customs) {
        val ids = customs.mapValues { it.value.id }
        val own = choices.doubleTap[repo.server.id]
        quickReactions(
            choices.servers[repo.server.id].orEmpty(), choices.shared,
            doubleTapEmoji(own, settings.doubleTapReaction, ids, EmojiStore::unicode), settings.recentEmojis, ids, EmojiStore::unicode,
        )
    }
}
