package ceo.villa.matty.ui

import ceo.villa.matty.data.net.toWebUrlOrNull
import ceo.villa.matty.ui.chat.MediaLink
import ceo.villa.matty.ui.chat.mediaLinkOf
import ceo.villa.matty.ui.chat.webAddressOf
import okhttp3.HttpUrl

/**
 * A link to something to watch or hear, rebuilt from its own parts ([url]), so nothing else it carried
 * (a share tracker) goes along. [youTube]: YouTube's, which FreeTube plays too. [media]: whether the
 * address itself says that there is something to play, and all of it. A post on a social network can be
 * text alone, and of an album OpenTubeX plays only the first song.
 */
internal data class VideoLink(val url: String, val youTube: Boolean = false, val media: Boolean = true)

/** What [url] is to an app that plays videos, or null for everything else. */
internal fun videoLinkOf(url: String): VideoLink? {
    val at = webAddressOf(url) ?: return null
    // Another port is another server, whatever its name.
    if (at.port != HttpUrl.defaultPort(at.scheme) || at.username.isNotEmpty() || at.password.isNotEmpty()) return null
    val host = at.host.lowercase().trimEnd('.')
    return if (YOUTUBE.matches(host)) youTubePageOf(url, host, at)?.let { VideoLink(it, youTube = true) } else VideoSites.find(host, at)
}

private val YOUTUBE = Regex("""(?:.+\.)?(?:youtube(?:-nocookie)?\.com|youtu\.be)""")
/** Every address that a channel on YouTube has had. */
private val YOUTUBE_CHANNEL = Regex(
    """/(?:channel/UC[A-Za-z0-9_-]{22}|(?:@|c/|user/)[A-Za-z0-9._%-]{1,270})""" +
        """(?:/(?:about|community|featured|live|playlists|podcasts|releases|shorts|streams|videos))?""",
)
/** Neither app plays the endless mixes, which start with RD. RDCL is a list that YouTube Music made. */
private val YOUTUBE_PLAYLIST = Regex("""(?!RD(?!CL))[A-Za-z0-9_-]{13,64}""")

/** A video (in the playlist it was opened from), a playlist or a channel on YouTube. Not its front page: these apps have no place for it. */
private fun youTubePageOf(url: String, host: String, at: HttpUrl): String? {
    if (listOf("v", "list").any { at.queryParameterValues(it).size > 1 }) return null
    (mediaLinkOf(url) as? MediaLink.YouTube)?.let { link ->
        val page = link.canonical.replaceFirst("https://music.youtube.com/", "https://www.youtube.com/")
        val list = at.queryParameter("list")?.takeIf { "/watch?" in page && YOUTUBE_PLAYLIST.matches(it) } ?: return page
        return "$page&list=$list"
    }
    if (host != "youtube.com" && host != "www.youtube.com" && host != "m.youtube.com") return null
    // "lb" names one post of the channel, which would be lost.
    if ("lb" in at.queryParameterNames) return null
    return at.encodedPath.trimEnd('/').takeIf { YOUTUBE_CHANNEL.matches(it) }?.let { "https://www.youtube.com$it" }
}

/**
 * The links to videos and music on the other sites that OpenTubeX plays.
 *
 * Matty Plasma has the same table in matty/video_sites.py. Change both.
 */
internal object VideoSites {
    private class Site(
        val hosts: List<String>,
        /** Every page of these patterns, without the slash at the end. */
        pages: List<String>,
        /** Where the link goes. Empty keeps the host that it names. */
        val host: String = "",
        /** How the site's links name a moment: "?t" in the query, "#t" in the fragment. */
        val time: String = "",
        /** A parameter that says which video, and one that can say more. */
        val needs: Pair<String, Regex>? = null,
        val takes: Pair<String, Regex>? = null,
        val media: Boolean = true,
        /** What stands before the page on the host where the link goes. */
        val path: String = "",
    ) {
        val pages = pages.map(::Regex)
    }

    /** The longest address handed on. */
    private const val LONGEST = 500

    /** 40, 1h2m3s or 1:02:03 */
    private val TIME = Regex("""(?=[0-9])[0-9hms:]{1,12}""")
    private const val UUID = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"

    /** A person's or channel's name, which can't be one of the site's own pages ([reserved]). */
    private fun name(pattern: String, reserved: String) = "(?!(?i:${reserved.split(' ').joinToString("|")})(?![^/]))$pattern"

    private val TWITCH = name(
        "[A-Za-z0-9_]{1,25}",
        "activate bits broadcast collections directory downloads drops embed friends inventory jobs login " +
            "messages moderator p popout prime search settings signup subscriptions team turbo u videos wallet",
    )
    private val KICK = name(
        "[A-Za-z0-9_-]{1,60}",
        "about api auth browse careers categories category clips community-guidelines cookies-policy creator " +
            "dashboard dmca-policy download downloads drops embed following help login messages notifications " +
            "partners popout privacy-policy register search settings signup subscriptions terms-of-service " +
            "transactions video videos",
    )
    /** Two letters are a country's front page. */
    private val DAILYMOTION = name(
        "[A-Za-z0-9_.-]{3,100}",
        "account crawler embed explore following hashtag legal library player playlist search settings signin " +
            "signup swf tag upload video",
    )
    private val SOUNDCLOUD = name(
        "[A-Za-z0-9_-]{1,100}",
        "apps artists charts checkout community-guidelines connect creators discover embed feed for go help " +
            "imprint jobs legal library login logout messages mobile notifications oauth pages people player popular " +
            "premium press pro search settings signin signup stations stream tags terms-of-use upgrade upload you",
    )
    private const val ODYSEE = "[A-Za-z0-9._~%-]{1,254}(?::[0-9a-f]{1,40})?"
    private val SOUNDCLOUD_HOSTS = listOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com")
    private val X = listOf("x.com", "www.x.com", "twitter.com", "www.twitter.com", "mobile.twitter.com")
    private val FACEBOOK = listOf("www.facebook.com", "facebook.com", "m.facebook.com")
    private val INSTAGRAM = listOf("www.instagram.com", "instagram.com")

    private val byHost: Map<String, List<Site>> by lazy {
        val sites = listOf(
            Site(
                listOf("www.twitch.tv", "twitch.tv", "m.twitch.tv", "go.twitch.tv"),
                listOf(
                    "/videos/[0-9]{1,20}",
                    "/$TWITCH(?:/(?:about|clips|schedule|videos)|/clip/[A-Za-z0-9_-]{1,100}|/v(?:ideo)?/[0-9]{1,20})?",
                ),
                "www.twitch.tv", "?t",
            ),
            Site(listOf("clips.twitch.tv"), listOf("/" + name("[A-Za-z0-9_-]{1,100}", "create embed"))),
            Site(
                listOf("rumble.com", "www.rumble.com"),
                listOf(
                    """/v[a-z0-9]{1,20}(?:-[A-Za-z0-9._~%-]{0,300})?\.html""",
                    "/(?:c|user)/[A-Za-z0-9_.-]{1,100}(?:/(?:about|livestreams|shorts|videos))?",
                ),
                "rumble.com", "?start",
            ),
            Site(
                listOf("kick.com", "www.kick.com", "m.kick.com"),
                listOf("/$KICK(?:/(?:about|clips|videos)|/videos/$UUID|/clips/clip_[A-Za-z0-9_-]{1,60})?"),
                "kick.com", "?t", takes = "clip" to Regex("clip_[A-Za-z0-9_-]{1,60}"),
            ),
            Site(listOf("odysee.com", "www.odysee.com"), listOf("/@$ODYSEE(?:/$ODYSEE)?"), "odysee.com", "?t"),
            Site(
                listOf("www.dailymotion.com", "dailymotion.com"),
                listOf("/video/[A-Za-z0-9]{1,30}", "/(?:user/)?$DAILYMOTION(?:/(?:playlists|videos))?"),
                "www.dailymotion.com", "?start",
            ),
            Site(listOf("dai.ly"), listOf("/[A-Za-z0-9]{1,30}"), "www.dailymotion.com", "?start", path = "/video"),
            Site(
                SOUNDCLOUD_HOSTS,
                listOf("/$SOUNDCLOUD(?:/(?!sets(?![^/]))[A-Za-z0-9_-]{1,255}(?:/s-[A-Za-z0-9]{1,60})?)?"),
                "soundcloud.com", "#t",
            ),
            Site(SOUNDCLOUD_HOSTS, listOf("/$SOUNDCLOUD/sets/[A-Za-z0-9_-]{1,255}(?:/s-[A-Za-z0-9]{1,60})?"), "soundcloud.com", media = false),
            // Short links don't say what they lead to.
            Site(listOf("on.soundcloud.com", "b23.tv"), listOf("/[A-Za-z0-9]{1,20}"), media = false),
            Site(
                listOf("www.bilibili.com", "bilibili.com", "m.bilibili.com"),
                listOf("/video/(?i:bv[0-9a-z]{10}|av[0-9]{1,20})", "/bangumi/play/(?:ep|ss)[0-9]{1,12}"),
                "www.bilibili.com", "?t", takes = "p" to Regex("[1-9][0-9]{0,3}"),
            ),
            Site(listOf("space.bilibili.com"), listOf("/[1-9][0-9]{0,19}(?:/(?:dynamic|upload/video|video))?")),
            Site(listOf("live.bilibili.com"), listOf("/[1-9][0-9]{0,11}")),
            Site(
                listOf("media.ccc.de", "www.media.ccc.de"),
                listOf("/v/[A-Za-z0-9_.~%-]{1,250}", "/c/[A-Za-z0-9_.~%-]{1,100}"),
                "media.ccc.de", "#t",
            ),
            Site(listOf("www.nicovideo.jp", "nicovideo.jp", "sp.nicovideo.jp"), listOf("/watch/(?:[a-z]{2})?[0-9]{1,12}"), "www.nicovideo.jp"),
            // It shortens addresses of pictures and communities too.
            Site(listOf("nico.ms"), listOf("/(?:nm|sm|so)[0-9]{1,12}")),
            Site(
                listOf("vimeo.com", "www.vimeo.com"),
                listOf("/(?:channels/[A-Za-z0-9_-]{1,60}/)?[0-9]{5,12}", "/[0-9]{5,12}/[0-9a-f]{8,12}"),
                "vimeo.com", "#t",
            ),
            Site(
                listOf("www.tiktok.com", "tiktok.com", "m.tiktok.com"),
                listOf("/@[A-Za-z0-9_.-]{1,50}/video/[0-9]{1,25}", "/t/[A-Za-z0-9]{1,20}"),
                "www.tiktok.com",
            ),
            Site(listOf("vm.tiktok.com", "vt.tiktok.com"), listOf("/[A-Za-z0-9]{1,20}")),
            Site(INSTAGRAM, listOf("/(?:[A-Za-z0-9_.]{1,30}/)?(?:reels?|tv)/[A-Za-z0-9_-]{8,50}"), "www.instagram.com"),
            Site(INSTAGRAM, listOf("/(?:[A-Za-z0-9_.]{1,30}/)?p/[A-Za-z0-9_-]{8,50}"), "www.instagram.com", media = false),
            Site(
                FACEBOOK,
                listOf("/reel/[0-9]{1,20}", "/[A-Za-z0-9.-]{1,100}/videos/(?:[A-Za-z0-9_.~%-]{1,200}/)?[0-9]{1,20}"),
                "www.facebook.com",
            ),
            Site(FACEBOOK, listOf("/watch(?:/live)?", """/video\.php"""), "www.facebook.com", needs = "v" to Regex("[0-9]{1,20}")),
            Site(listOf("vk.com", "www.vk.com", "m.vk.com"), listOf("/(?:video|clip)-?[0-9]{1,20}_[0-9]{1,20}"), "vk.com"),
            Site(listOf("vkvideo.ru", "www.vkvideo.ru", "m.vkvideo.ru"), listOf("/(?:video|clip)-?[0-9]{1,20}_[0-9]{1,20}"), "vkvideo.ru"),
            Site(X, listOf("/(?:[A-Za-z0-9_]{1,15}|i/web)/status/[0-9]{1,20}/video/[1-4]"), "x.com"),
            Site(X, listOf("/(?:[A-Za-z0-9_]{1,15}|i/web)/status/[0-9]{1,20}(?:/photo/[1-4])?"), "x.com", media = false),
            Site(
                listOf("www.reddit.com", "reddit.com", "old.reddit.com", "new.reddit.com", "sh.reddit.com", "m.reddit.com"),
                listOf("/(?:r|u|user)/[A-Za-z0-9_-]{1,50}/comments/[a-z0-9]{1,12}(?:/[A-Za-z0-9_~%-]{1,200})?"),
                "www.reddit.com", media = false,
            ),
            Site(listOf("bsky.app"), listOf("/profile/[A-Za-z0-9.:%-]{1,253}/post/[a-z0-9]{1,20}"), media = false),
        )
        sites.flatMap { site -> site.hosts.map { it to site } }.groupBy({ it.first }, { it.second })
    }

    /** These have an address of their own for every artist. */
    private val bandcamp by lazy {
        listOf(
            Site(emptyList(), listOf("/track/[A-Za-z0-9_-]{1,200}"), time = "?t"),
            Site(emptyList(), listOf("/album/[A-Za-z0-9_-]{1,200}"), media = false),
        )
    }
    private val BANDCAMP_HOST = Regex("""[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.bandcamp\.com""")

    /** PeerTube runs on everybody's own servers. Only its addresses look the same everywhere. */
    private val peerTube by lazy { Site(emptyList(), listOf("/(?:w|videos/(?:watch|embed))/(?:$UUID|[1-9A-HJ-NP-Za-km-z]{22})"), time = "?start") }
    private val PUBLIC_HOST = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?=[a-z0-9-]*[a-z])[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?""")

    /** What [at], on [host], is on one of these sites. */
    fun find(host: String, at: HttpUrl): VideoLink? {
        val sites = byHost[host] ?: when {
            BANDCAMP_HOST.matches(host) -> bandcamp
            host.length <= 253 && PUBLIC_HOST.matches(host) -> listOf(peerTube)
            else -> return null
        }
        return sites.firstNotNullOfOrNull { site ->
            rebuilt(site, host, at)?.takeIf { it.length <= LONGEST }?.let { VideoLink(it, media = site.media) }
        }
    }

    /** Marks that a name may have and that need no code in an address. The patterns know only the code. */
    private val MARKS = Regex("[!'()*+,]")

    private fun rebuilt(site: Site, host: String, at: HttpUrl): String? {
        val path = at.encodedPath.trimEnd('/').replace(MARKS) { "%%%02X".format(it.value.single().code) }
        if (site.pages.none { it.matches(path) }) return null
        val said = mutableListOf<String>()
        site.needs?.let { (name, form) -> said += "$name=${value(at, name, form) ?: return null}" }
        site.takes?.let { (name, form) -> value(at, name, form)?.let { said += "$name=$it" } }
        var fragment = ""
        if (site.time.isNotEmpty()) {
            val name = site.time.drop(1)
            val inside = site.time.startsWith('#')
            // A fragment is written as a query is.
            val from = if (inside) at.encodedFragment?.let { "https://${at.host}/?$it".toWebUrlOrNull() } else at
            from?.let { value(it, name, TIME) }?.let { if (inside) fragment = "#$name=$it" else said += "$name=$it" }
        }
        return "https://${site.host.ifEmpty { host }}${site.path}$path" + (if (said.isEmpty()) "" else said.joinToString("&", "?")) + fragment
    }

    /** The one value of a parameter, where it is as it should be. */
    private fun value(at: HttpUrl, name: String, form: Regex): String? =
        at.queryParameterValues(name).singleOrNull()?.takeIf { form.matches(it) }
}
