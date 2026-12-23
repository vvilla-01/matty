package ceo.villa.matty.data.repo

import ceo.villa.matty.data.api.UserThread

/**
 * [threads] after the server said that something was read, or marked unread, on some device: the
 * one thread [threadId], with what is still unread in it; without one every thread of [channelId];
 * and without that either every thread.
 */
internal fun threadsRead(threads: List<UserThread>, threadId: String?, channelId: String?, replies: Int, mentions: Int): List<UserThread> =
    threads.map { t ->
        when {
            threadId != null -> if (t.id == threadId) t.copy(unreadReplies = replies, unreadMentions = mentions) else t
            channelId.isNullOrEmpty() || t.post.channelId == channelId -> t.copy(unreadReplies = 0, unreadMentions = 0)
            else -> t
        }
    }

/** The list of unread threads after [changed] has changed: at the top while something in it is unread, else out. */
internal fun unreadThreadsWith(unread: List<UserThread>, changed: UserThread): List<UserThread> {
    val rest = unread.filterNot { it.id == changed.id }
    return if (changed.isFollowing && (changed.unreadReplies > 0 || changed.unreadMentions > 0)) listOf(changed) + rest else rest
}
