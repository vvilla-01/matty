package ceo.villa.matty.data.session

import android.content.Context
import ceo.villa.matty.data.media.PhotoQuality
import ceo.villa.matty.data.media.VideoQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode { Oled, Dim, Light, System }
enum class AccentMode { MaterialYou, Matty, VillaNet }

/** Where YouTube links open. Automatic: the first of the others that is installed, else as [Usual]: YouTube's own app or a browser. */
enum class YouTubeApp { Automatic, OpenTubeX, FreeTube, Usual }

data class Settings(
    val theme: ThemeMode = ThemeMode.Oled,
    /** With the System theme, what the phone's night mode looks like: Dim rather than OLED black. */
    val systemDim: Boolean = false,
    val accent: AccentMode = AccentMode.MaterialYou,
    val compactMessages: Boolean = false,
    val colorfulNames: Boolean = true,
    val autoplayGifs: Boolean = true,
    /** The pictures behind people's names in the member list hold still (a GIF shows its first frame). */
    val holdNamePictures: Boolean = false,
    val doubleTapReaction: String = "heart",
    val sendGifsImmediately: Boolean = true,
    val backgroundConnection: Boolean = true,
    val notifyAllDms: Boolean = true,
    val showTyping: Boolean = true,
    val sendTyping: Boolean = true,
    val enterToSend: Boolean = false,
    val linkPreviews: Boolean = true,
    /** How videos from Photos & videos and shares go up: made smaller (Standard, High) or as they are. */
    val videoQuality: VideoQuality = VideoQuality.Standard,
    /** How photos from Photos & videos and shares go up: made smaller or as they are. */
    val photoQuality: PhotoQuality = PhotoQuality.Smaller,
    /** Photos go as AVIF where that is smaller: a test, in effect only while the server's admin tries AVIF too ([ceo.villa.matty.data.media.AvifTest]). */
    val avifTest: Boolean = false,
    /** Notifications say which server, who, and what; off, only that there is a new message. */
    val messagePreviews: Boolean = true,
    /** Ask before a link in a message opens outside Matty, with the address it really goes to. */
    val confirmLinks: Boolean = false,
    /** The app for YouTube links. */
    val youTubeApp: YouTubeApp = YouTubeApp.Automatic,
    /** Links to videos on the other sites that OpenTubeX plays open there when it is installed. */
    val openTubeXLinks: Boolean = true,
    /** GIFs and pictures from other sites load by themselves; off, each waits for a tap and GIF search is away. */
    val remotePictures: Boolean = true,
    /** Loud passages in live streams, clips and chat videos are softened, as Matty on the computer does. */
    val evenVolume: Boolean = true,
    /** Recent messages kept (encrypted) on the device, so conversations open at once. */
    val keepMessages: Boolean = true,
    /**
     * While Matty is in front, the conversations likely to be opened next, their pictures, and the
     * plugin's data are fetched before they are looked at (see ChatRepository.loadAhead).
     */
    val loadAhead: Boolean = true,
    val haptics: Boolean = true,
    /** Short sounds when you or others join or leave your voice channel. */
    val voiceSounds: Boolean = true,
    val giphyKeyOverride: String = "",
    val recentEmojis: List<String> = listOf("+1", "heart", "joy", "fire", "eyes", "tada"),
)

/** Device-local preferences (never synced to the server). */
class AppSettings(context: Context) {
    private val p = context.getSharedPreferences("matty_settings", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(read())
    val state: StateFlow<Settings> = _state
    val value: Settings get() = _state.value

    private fun read() = Settings(
        theme = runCatching { ThemeMode.valueOf(p.getString("theme", ThemeMode.Oled.name)!!) }.getOrDefault(ThemeMode.Oled),
        systemDim = p.getBoolean("system_dim", false),
        accent = runCatching { AccentMode.valueOf(p.getString("accent", AccentMode.MaterialYou.name)!!) }.getOrDefault(AccentMode.MaterialYou),
        compactMessages = p.getBoolean("compact", false),
        colorfulNames = p.getBoolean("colorful_names", true),
        autoplayGifs = p.getBoolean("autoplay_gifs", true),
        holdNamePictures = p.getBoolean("hold_name_pictures", false),
        doubleTapReaction = p.getString("double_tap", "heart") ?: "heart",
        sendGifsImmediately = p.getBoolean("gif_immediate", true),
        backgroundConnection = p.getBoolean("bg_connection", true),
        notifyAllDms = p.getBoolean("notify_dms", true),
        showTyping = p.getBoolean("show_typing", true),
        sendTyping = p.getBoolean("send_typing", true),
        enterToSend = p.getBoolean("enter_send", false),
        linkPreviews = p.getBoolean("link_previews", true),
        videoQuality = VideoQuality.saved(p.getString("video_quality", null)),
        photoQuality = PhotoQuality.saved(p.getString("photo_quality", null)),
        avifTest = p.getBoolean("avif_test", false),
        messagePreviews = p.getBoolean("message_previews", true),
        confirmLinks = p.getBoolean("confirm_links", false),
        youTubeApp = runCatching { YouTubeApp.valueOf(p.getString("youtube_app", null)!!) }.getOrDefault(YouTubeApp.Automatic),
        openTubeXLinks = p.getBoolean("opentubex_links", true),
        remotePictures = p.getBoolean("remote_pictures", true),
        // Not "even_volume": 0.1.42 kept that as off for everybody who changed any setting, asked for or not.
        evenVolume = p.getBoolean("even_out_volume", true),
        keepMessages = p.getBoolean("keep_messages", true),
        loadAhead = p.getBoolean("load_ahead", true),
        haptics = p.getBoolean("haptics", true),
        voiceSounds = p.getBoolean("voice_sounds", true),
        giphyKeyOverride = p.getString("giphy_key", "") ?: "",
        recentEmojis = p.getString("recent_emojis", null)?.split(',')?.filter { it.isNotBlank() }
            ?: Settings().recentEmojis,
    )

    fun update(block: (Settings) -> Settings) {
        val s = block(_state.value)
        _state.value = s
        p.edit()
            .putString("theme", s.theme.name)
            .putBoolean("system_dim", s.systemDim)
            .putString("accent", s.accent.name)
            .putBoolean("compact", s.compactMessages)
            .putBoolean("colorful_names", s.colorfulNames)
            .putBoolean("autoplay_gifs", s.autoplayGifs)
            .putBoolean("hold_name_pictures", s.holdNamePictures)
            .putString("double_tap", s.doubleTapReaction)
            .putBoolean("gif_immediate", s.sendGifsImmediately)
            .putBoolean("bg_connection", s.backgroundConnection)
            .putBoolean("notify_dms", s.notifyAllDms)
            .putBoolean("show_typing", s.showTyping)
            .putBoolean("send_typing", s.sendTyping)
            .putBoolean("enter_send", s.enterToSend)
            .putBoolean("link_previews", s.linkPreviews)
            .putString("video_quality", s.videoQuality.name)
            .putString("photo_quality", s.photoQuality.name)
            .putBoolean("avif_test", s.avifTest)
            .putBoolean("message_previews", s.messagePreviews)
            .putBoolean("confirm_links", s.confirmLinks)
            .putString("youtube_app", s.youTubeApp.name)
            .putBoolean("opentubex_links", s.openTubeXLinks)
            .putBoolean("remote_pictures", s.remotePictures)
            .putBoolean("even_out_volume", s.evenVolume)
            .putBoolean("keep_messages", s.keepMessages)
            .putBoolean("load_ahead", s.loadAhead)
            .putBoolean("haptics", s.haptics)
            .putBoolean("voice_sounds", s.voiceSounds)
            .putString("giphy_key", s.giphyKeyOverride)
            .putString("recent_emojis", s.recentEmojis.joinToString(","))
            .apply()
    }

    fun noteEmojiUsed(name: String) = update { s ->
        s.copy(recentEmojis = (listOf(name) + s.recentEmojis.filterNot { it == name }).take(24))
    }
}
