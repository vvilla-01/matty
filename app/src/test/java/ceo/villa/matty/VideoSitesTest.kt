package ceo.villa.matty

import ceo.villa.matty.ui.VideoLink
import ceo.villa.matty.ui.videoLinkOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which links OpenTubeX and FreeTube get, and in which form. */
class VideoSitesTest {
    /** The link, where it goes, and whether opening it starts something to watch or hear. Matty Plasma has the same list in tests/test_video_sites.py. */
    private val links = listOf(
        Triple("https://twitch.tv/monstercat?tt_medium=x", "https://www.twitch.tv/monstercat", true),
        Triple("https://m.twitch.tv/monstercat/clips", "https://www.twitch.tv/monstercat/clips", true),
        Triple("https://www.twitch.tv/videos/1234567890?t=1h2m3s", "https://www.twitch.tv/videos/1234567890?t=1h2m3s", true),
        Triple("https://www.twitch.tv/a_b/clip/Some-Clip_1?x=y", "https://www.twitch.tv/a_b/clip/Some-Clip_1", true),
        Triple("https://clips.twitch.tv/SomeClip-abc", "https://clips.twitch.tv/SomeClip-abc", true),
        Triple("http://www.rumble.com/v6abc1-a-title.html?e9s=src_v1", "https://rumble.com/v6abc1-a-title.html", true),
        Triple("https://rumble.com/v6abc1-a-title.html?start=90&mref=1", "https://rumble.com/v6abc1-a-title.html?start=90", true),
        Triple("https://rumble.com/c/Some.Channel/", "https://rumble.com/c/Some.Channel", true),
        Triple("https://rumble.com/user/someone/videos", "https://rumble.com/user/someone/videos", true),
        Triple("https://kick.com/some-one", "https://kick.com/some-one", true),
        Triple("https://kick.com/some-one?clip=clip_01ABC&x=1", "https://kick.com/some-one?clip=clip_01ABC", true),
        Triple("https://www.kick.com/one/videos/$UUID", "https://kick.com/one/videos/$UUID", true),
        Triple("https://odysee.com/@name:a/a-video:4?r=me&t=12", "https://odysee.com/@name:a/a-video:4?t=12", true),
        Triple("https://odysee.com/@name", "https://odysee.com/@name", true),
        Triple("https://dailymotion.com/video/x8abcde?start=30", "https://www.dailymotion.com/video/x8abcde?start=30", true),
        Triple("https://www.dailymotion.com/somebody", "https://www.dailymotion.com/somebody", true),
        Triple("https://dai.ly/x8abcde?start=90", "https://www.dailymotion.com/video/x8abcde?start=90", true),
        Triple("https://m.soundcloud.com/a-b/c-d?si=1#t=1:23", "https://soundcloud.com/a-b/c-d#t=1:23", true),
        Triple("https://soundcloud.com/a/c#t=1%3A23", "https://soundcloud.com/a/c#t=1:23", true),
        Triple("https://soundcloud.com/a", "https://soundcloud.com/a", true),
        Triple("https://soundcloud.com/a/sets/b/s-Abc12?si=1", "https://soundcloud.com/a/sets/b/s-Abc12", false),
        Triple("https://on.soundcloud.com/AbCdEf1", "https://on.soundcloud.com/AbCdEf1", false),
        Triple("https://b23.tv/AbCdEf1?share_source=x", "https://b23.tv/AbCdEf1", false),
        Triple("https://odysee.com/@Some'Body:b0/A-(LONG)-TITLE!,-1*2+3:b", "https://odysee.com/@Some%27Body:b0/A-%28LONG%29-TITLE%21%2C-1%2A2%2B3:b", true),
        Triple("https://www.bilibili.com/video/BV1xx411c7mD/?p=2&spm=1", "https://www.bilibili.com/video/BV1xx411c7mD?p=2", true),
        Triple("https://space.bilibili.com/12345", "https://space.bilibili.com/12345", true),
        Triple("https://space.bilibili.com/12345/upload/video?tid=0", "https://space.bilibili.com/12345/upload/video", true),
        Triple("https://live.bilibili.com/6", "https://live.bilibili.com/6", true),
        Triple("https://media.ccc.de/v/37c3-1-opening#t=60", "https://media.ccc.de/v/37c3-1-opening#t=60", true),
        Triple("https://media.ccc.de/c/37c3", "https://media.ccc.de/c/37c3", true),
        Triple("https://sp.nicovideo.jp/watch/sm9?from=1", "https://www.nicovideo.jp/watch/sm9", true),
        Triple("https://nico.ms/sm9", "https://nico.ms/sm9", true),
        Triple("https://vimeo.com/76979871", "https://vimeo.com/76979871", true),
        Triple("https://vimeo.com/76979871/0a1b2c3d4e?share=copy", "https://vimeo.com/76979871/0a1b2c3d4e", true),
        Triple("https://www.tiktok.com/@some.one/video/7123456789012345678?_r=1", "https://www.tiktok.com/@some.one/video/7123456789012345678", true),
        Triple("https://vm.tiktok.com/ZMabc123/", "https://vm.tiktok.com/ZMabc123", true),
        Triple("https://instagram.com/reel/Cabc123_-x1/?igsh=1", "https://www.instagram.com/reel/Cabc123_-x1", true),
        Triple("https://www.instagram.com/some.one/p/Cabc123_-x1/", "https://www.instagram.com/some.one/p/Cabc123_-x1", false),
        Triple("https://m.facebook.com/watch/?v=123456&ref=1", "https://www.facebook.com/watch?v=123456", true),
        Triple("https://www.facebook.com/some.page/videos/a-title/123456/", "https://www.facebook.com/some.page/videos/a-title/123456", true),
        Triple("https://vk.com/video-22822305_456241864", "https://vk.com/video-22822305_456241864", true),
        Triple("https://vkvideo.ru/clip-1_2", "https://vkvideo.ru/clip-1_2", true),
        Triple("https://artist.bandcamp.com/track/a-song?from=x", "https://artist.bandcamp.com/track/a-song", true),
        Triple("https://artist.bandcamp.com/album/all-of-it", "https://artist.bandcamp.com/album/all-of-it", false),
        Triple("https://twitter.com/a/status/123/video/1?s=20", "https://x.com/a/status/123/video/1", true),
        Triple("https://x.com/_a_/status/123", "https://x.com/_a_/status/123", false),
        Triple("https://soundcloud.com/_x_/song", "https://soundcloud.com/_x_/song", true),
        Triple("https://kick.com/-abc", "https://kick.com/-abc", true),
        Triple("https://www.instagram.com/_a.b_/reel/Cabc123_-x1/", "https://www.instagram.com/_a.b_/reel/Cabc123_-x1", true),
        Triple("https://x.com/a/status/123?s=20", "https://x.com/a/status/123", false),
        Triple("https://old.reddit.com/r/videos/comments/1abc/a_title/?utm=1", "https://www.reddit.com/r/videos/comments/1abc/a_title", false),
        Triple("https://bsky.app/profile/a.bsky.social/post/3kabc", "https://bsky.app/profile/a.bsky.social/post/3kabc", false),
    )

    /** PeerTube is on servers of its own, which Matty can't know. */
    private val anywhere = listOf(
        "https://framatube.org/w/$SHORT?start=1m5s" to "https://framatube.org/w/$SHORT?start=1m5s",
        "https://tube.example.net/videos/watch/$UUID" to "https://tube.example.net/videos/watch/$UUID",
    )
    private val others = listOf(
        "https://www.twitch.tv/directory/category/chess",
        "https://www.twitch.tv/login",
        "https://www.twitch.tv/a/subscribe",
        "https://www.twitch.tv/",
        "https://clips.twitch.tv/embed?clip=x",
        "https://twitch.tv.example.org/monstercat",
        "https://user@www.twitch.tv/monstercat",
        "https://www.twitch.tv:8443/monstercat",
        "https://rumble.com/",
        "https://rumble.com/editor-picks",
        "https://rumble.com/c/../v1.html/x",
        "https://kick.com/browse",
        "https://kick.com/video/$UUID",
        "https://odysee.com/\$/latest",
        "https://www.dailymotion.com/us",
        "https://www.dailymotion.com/signin",
        "https://soundcloud.com/discover",
        "https://soundcloud.com/you/likes",
        "https://soundcloud.com/a/sets",
        "https://nico.ms/im1234567",
        "https://nico.ms/lv1234567",
        "https://www.bilibili.com/",
        "https://vimeo.com/blog",
        "https://www.tiktok.com/@some.one",
        "https://www.instagram.com/some.one/",
        "https://www.facebook.com/watch",
        "https://www.facebook.com/watch?v=1&v=2",
        "https://www.facebook.com/some.page",
        "https://bandcamp.com/track/a-song",
        "https://a.b.bandcamp.com/track/a-song",
        "https://x.com/a",
        "https://www.reddit.com/r/videos/",
        "https://localhost/w/$SHORT",
        "https://127.0.0.1/w/$SHORT",
        "https://[::1]/w/$SHORT",
        "https://tube.example.net:8443/w/$SHORT",
        "https://tube.example.net/w/${SHORT.dropLast(1)}0",
        "https://www.youtube.com/w/$SHORT",
        "https://www.youtube.com/",
        "https://example.org/",
        "ftp://rumble.com/v6abc1.html",
    )

    @Test fun `each link is rebuilt from its own parts`() {
        for ((source, target, media) in links) assertEquals(source, VideoLink(target, media = media), videoLinkOf(source))
        for ((source, target) in anywhere) assertEquals(source, VideoLink(target), videoLinkOf(source))
    }

    @Test fun `what is rebuilt stays the same when it is rebuilt again`() {
        for (target in links.map { it.second } + anywhere.map { it.second }) assertEquals(target, videoLinkOf(target)?.url)
    }

    @Test fun `other pages open as every link`() {
        for (source in others) assertNull(source, videoLinkOf(source))
    }

    @Test fun `a strange start time or a long address is not passed on`() {
        val page = "https://www.twitch.tv/videos/1"
        for (time in listOf("1h&t=2", "%0a1", "-1", "x", "1".repeat(13), "h1", "")) assertEquals(time, page, videoLinkOf("$page?t=$time")?.url)
        val long = "https://odysee.com/@a:1/" + "b".repeat(250)
        assertEquals(long, videoLinkOf(long)?.url)
        assertNull(videoLinkOf("https://odysee.com/@" + "a".repeat(250) + "/" + "b".repeat(250)))
    }

    @Test fun `YouTube's videos, playlists and channels, not its front page`() {
        val watch = "https://www.youtube.com/watch?v=$VIDEO"
        fun page(url: String) = videoLinkOf(url)?.also { assertEquals(url, true, it.youTube) }?.url
        assertEquals("$watch&t=65s", page("https://youtu.be/$VIDEO?si=x&t=65"))
        assertEquals(watch, page("https://music.youtube.com/watch?v=$VIDEO&feature=share"))
        assertEquals("https://www.youtube.com/shorts/$VIDEO", page("https://youtube.com/shorts/$VIDEO?si=x"))
        assertEquals("https://www.youtube.com/playlist?list=PL0123456789abcdef", page("https://m.youtube.com/playlist?list=PL0123456789abcdef"))
        for (channel in listOf(
            "@matty", "@matty/live", "@matty/featured", "@%E3%81%82/videos", "c/Matty", "user/matty/about",
            "channel/UC0123456789012345678901", "channel/UC0123456789012345678901/community",
        )) assertEquals("https://www.youtube.com/$channel", page("http://m.youtube.com/$channel/?si=x"))
        assertEquals("https://www.youtube.com/@matty/streams", page("youtube.com/@matty/streams"))
        for (other in listOf(
            "https://www.youtube.com/", "https://www.youtube.com/account", "https://www.youtube.com/watch?v=$VIDEO&v=other", "https://youtube.com:8443/@matty",
            "https://www.youtube.com/@matty/community?lb=UgkxAbc", "https://www.youtube.com/embed/live_stream?channel=UC0123456789012345678901",
            "https://www.youtube.com/@matty/membership", "https://www.youtube.com/user/a/b", "https://www.youtube.com/channel/matty", "https://www.youtube.com/feed/you",
            "https://a@www.youtube.com/@matty", "https://music.youtube.com/@matty", "https://studio.youtube.com/@matty", "https://youtube.com.example.org/@matty",
        )) assertNull(other, videoLinkOf(other))
    }

    @Test fun `a video goes on with its playlist unless that is a mix`() {
        val watch = "https://www.youtube.com/watch?v=$VIDEO"
        val list = "PL0123456789abcdef"
        assertEquals("$watch&t=65s&list=$list", videoLinkOf("$watch&list=$list&index=3&t=1m5s")?.url)
        assertEquals("$watch&list=$list", videoLinkOf("https://youtu.be/$VIDEO?list=$list")?.url)
        for (other in listOf("RD$VIDEO", "RDMMabcdefghijkl", "WL", "x%26y0123456789ab", "")) assertEquals(other, watch, videoLinkOf("$watch&list=$other")?.url)
    }

    @Test fun `what isn't a web address is nothing to watch`() {
        for (other in listOf("", "/team/pl/abc", "mailto:a@twitch.tv", "intent://www.twitch.tv/a#Intent;end", "javascript:1", "twitch")) assertNull(other, videoLinkOf(other))
        assertEquals("one without a scheme is https", "https://www.twitch.tv/monstercat", videoLinkOf("twitch.tv/monstercat")?.url)
    }

    private companion object {
        const val VIDEO = "abc123_X-Yz"
        const val UUID = "9db9f3f1-9b54-44ed-9e91-461d262d2205"
        const val SHORT = "kkGMgK9ZtnKfYAgnEtQxbv"
    }
}
