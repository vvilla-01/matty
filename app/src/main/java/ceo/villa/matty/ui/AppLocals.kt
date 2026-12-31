package ceo.villa.matty.ui

import androidx.compose.runtime.staticCompositionLocalOf
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.ui.components.PictureSpots

/** Everything a message, profile or plugin card can ask the app to do. */
interface ChatActions {
    fun openUser(userId: String)
    fun openUsername(username: String)
    fun openChannel(channelId: String)
    fun openChannelByName(name: String)
    fun openThread(rootId: String)
    /** The thread of [rootId], at the message [postId]. */
    fun openPostInThread(postId: String, channelId: String, rootId: String) = openThread(rootId)
    fun openUrl(url: String)
    /** A YouTube or Spotify card's link: in their app when it is installed, otherwise as [openUrl] opens it. */
    fun openInApp(url: String) = openUrl(url)
    /** A link whose words show another site's address: it goes to [host], and opens once the person says so. */
    fun confirmUrl(url: String, host: String) = openUrl(url)
    /** A long press on a link: where it goes, to copy or open. */
    fun showLink(url: String) {}
    fun openMedia(url: String, isVideo: Boolean = false, title: String = "")
    /** A message's picture, full screen out of its place [from] there. */
    fun openPicture(url: String, title: String, from: PictureSpots) = openMedia(url, title = title)
    fun openFile(file: FileInfo)
    /** The post's photos and videos, full screen from [index], to swipe through. */
    fun openGallery(files: List<FileInfo>, index: Int) = openFile(files[index])
    /** The same, the one tapped coming out of its place among the post's, [from]. */
    fun openGallery(files: List<FileInfo>, index: Int, from: PictureSpots) = openGallery(files, index)
    fun search(terms: String)
    fun openPlugin(pluginId: String, args: Map<String, String> = emptyMap())
    fun messageUser(userId: String)
}

val LocalRepo = staticCompositionLocalOf<ChatRepository> { error("No active server") }
val LocalActions = staticCompositionLocalOf<ChatActions> { error("No actions") }

/** The surrounding message's long-press action, so media and cards inside it can forward theirs. */
val LocalMessageLongPress = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }
