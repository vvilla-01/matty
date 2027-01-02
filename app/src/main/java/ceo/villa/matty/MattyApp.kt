package ceo.villa.matty

import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import androidx.compose.material3.ComposeMaterial3Flags
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.emoji2.text.EmojiCompat
import androidx.emoji2.text.MetadataRepo
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.net.ConnectionLost
import ceo.villa.matty.data.net.Downloader
import ceo.villa.matty.data.net.TransportPolicy
import ceo.villa.matty.data.net.connectionLost
import ceo.villa.matty.data.net.phoneOnline
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.SocketState
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.mattyAgent
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.giphy.GiphyClient
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.data.session.SessionStore
import ceo.villa.matty.plugins.PluginRegistry
import ceo.villa.matty.plugins.villanet.StreamService
import ceo.villa.matty.plugins.villanet.VoiceService
import ceo.villa.matty.push.PushPlan
import ceo.villa.matty.service.BackgroundSocket
import ceo.villa.matty.service.ConnectionService
import ceo.villa.matty.service.Notifier
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.bitmapFactoryExifOrientationStrategy
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import ceo.villa.matty.data.runCatchingCancellable
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.TimeUnit

class MattyApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    /**
     * Only what needs no network: a push or a notification action starts this process too, and
     * must not connect it. The app itself starts with [SessionManager.ensureActive], called by
     * [MainActivity] and [ConnectionService].
     */
    @OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
    override fun onCreate() {
        super.onCreate()
        // The text menu that asks LocalTextToolbar: Paste takes a copied picture there (see
        // PicturePasteMenu). The newer one asks nobody, and offers no Paste for a picture.
        androidx.compose.foundation.ComposeFoundationFlags.isNewContextMenuEnabled = false
        // A finger that rests is no movement. Told of it, a list being rearranged, or the page behind a
        // pinch, takes the drag over and jumps by all of it.
        ComposeUiFlags.isTriggerMoveEventsWhenLocationHasNotChangedEnabled = false
        // AM and PM as one outlined pair with the chosen half filled. As two loose buttons, the one not
        // chosen stands out in Light.
        ComposeMaterial3Flags.isUpdatedTimepickerToggleEnabled = false
        container = AppContainer(this)
        container.migrate()
        // A plugin bundle left by an app that was stopped in the middle of an install: no install runs yet.
        container.appScope.launch(Dispatchers.IO) { runCatching { ceo.villa.matty.plugins.villanet.removeLeftUpdates(cacheDir) } }
        // Copies and videos made smaller that a stopped run left in the cache (it ended mid-upload).
        container.appScope.launch(Dispatchers.IO) { runCatching { ceo.villa.matty.data.media.OutgoingMedia.sweep(ceo.villa.matty.data.media.OutgoingMedia.dir(this@MattyApp)) } }
        // Push: what a distributor hands the app is carried out here; a server that goes takes
        // its registrations with it.
        ceo.villa.matty.push.PushReceiver.sink = container.push
        container.push.watch()
        // How Android says this copy is signed, read once (Settings shows it).
        ceo.villa.matty.verify.SelfCheck.start(this, container.appScope)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = container.sessions.onForeground(true)
            override fun onStop(owner: LifecycleOwner) = container.sessions.onForeground(false)
        })
        container.appScope.launch { EmojiStore.load(this@MattyApp) }
        knowEmoji()
    }

    /**
     * The library that tells every text box where an emoji starts and ends, so a long press selects it
     * and Backspace on a keyboard takes all of it. On Android 15 and later it does nothing unless asked
     * to, and its own start (left out in the manifest) doesn't ask. It would also want its list from
     * Google's font provider, which not every phone has: Matty brings the list (tools/emoji). Drawing
     * stays with the phone: told that it has every emoji, the library replaces none.
     */
    private fun knowEmoji() {
        val list = object : EmojiCompat.Config({ done ->
            container.appScope.launch(Dispatchers.IO) {
                runCatching { MetadataRepo.create(Typeface.DEFAULT, ByteBuffer.wrap(assets.open("emoji.list").use { it.readBytes() })) }
                    .onSuccess(done::onLoaded).onFailure(done::onFailed)
            }
        }) {}
        EmojiCompat.init(list.setUseAfterUpdatableSystemFonts(true).setGlyphChecker { _, _, _, _ -> true })
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = container.imageLoader
}

val Context.container: AppContainer get() = (applicationContext as MattyApp).container

/**
 * The last line of defence for background work: an exception nothing else caught is logged, never
 * allowed to take the whole app down (Android's default for an uncaught coroutine exception).
 */
val NeverCrash = CoroutineExceptionHandler { _, e -> android.util.Log.e("Matty", "uncaught in background work", e) }

/** Process-wide singletons. Deliberately tiny: no DI framework. */
class AppContainer(val app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + NeverCrash)
    val settings = AppSettings(app)
    val sessionStore = SessionStore(app)
    /** Knows this phone's own sign-ins when a message would give one away. */
    val ownTokens by lazy { ceo.villa.matty.data.session.OwnTokens({ sessionStore.servers.value.map { it.sealedToken } }, sessionStore::unseal) }
    /** The reactions kept at hand, for all servers and for each. */
    val reactions by lazy { ceo.villa.matty.data.session.ReactionPrefs(app) }

    private val userAgent = mattyAgent(BuildConfig.VERSION_NAME, Build.VERSION.RELEASE)

    /**
     * The one network client everything derives from: TLS 1.2+ only (no cleartext in release),
     * no http<->https redirects, and a guard that refuses to send credentials anywhere the
     * transport policy doesn't allow. See data/net/Transport.kt.
     */
    val baseHttp: OkHttpClient = TransportPolicy.harden(OkHttpClient.Builder())
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(Interceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
        })
        .build()

    /** Whether Android lets Matty reach a server on the local network, and the asking for it. */
    val localNetwork = ceo.villa.matty.data.net.LocalNetwork(app)
    val sessions = SessionManager(this)
    /** What is unread on the other saved servers, for the lists that show it. */
    val serverUnreads = ceo.villa.matty.data.repo.ServerUnreads(this)
    val giphy = GiphyClient(baseHttp) { settings.state.value.giphyKeyOverride }
    val plugins = PluginRegistry(this)
    val notifier = Notifier(app, this)
    /** Push notifications through UnifiedPush (push/): registering, the servers' side, what arrives. */
    val push by lazy { ceo.villa.matty.push.PushCenter(this) }
    val downloader = Downloader(app)

    /**
     * Images: Mattermost avatars and files need the session token, but only requests to the
     * active server's exact origin (scheme, host and port) get it — never Giphy, link-preview
     * hosts, look-alike hosts, another port, or plain http.
     */
    val mediaHttp: OkHttpClient by lazy {
        baseHttp.newBuilder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val client = sessions.current.value?.client
                // The token only, and only to the signed-in server: see TransportPolicy.mediaHeaders.
                val headers = if (client == null || req.header("Authorization") != null) emptyMap()
                else TransportPolicy.mediaHeaders(req.url, client.origin, client.token)
                if (headers.isEmpty()) chain.proceed(req)
                else chain.proceed(req.newBuilder().apply { headers.forEach { (name, value) -> header(name, value) } }.build())
            })
            // A plugin picture refused for the app check is heard like the plugin's other requests.
            .addInterceptor(ceo.villa.matty.plugins.villanet.PluginMediaRefusals.interceptor)
            .build()
    }

    /** Stills for video attachments (the server makes previews for pictures only). */
    val videoStills by lazy { ceo.villa.matty.data.net.VideoStills({ mediaHttp }, devicePrefs) }

    /** Shapes learned from pictures as they are decoded, for their tiles next time (memory only). */
    val mediaShapes = ceo.villa.matty.data.net.MediaShapes()

    /** Who handed out each picture that is shown, for the mark on it (memory only; the picture cache keeps it too). */
    val pictureWays = ceo.villa.matty.data.net.PictureWays()

    @OptIn(coil3.annotation.ExperimentalCoilApi::class) // PicturesOnly is a cache strategy.
    val imageLoader: ImageLoader by lazy {
        val limits = ceo.villa.matty.data.net.PictureLimits { sessions.current.value?.client }
        // A queue of their own, with room for more from one server than OkHttp's usual five.
        val imageHttp = mediaHttp.newBuilder().dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = PICTURES_AT_ONCE })
            .apply { interceptors().add(0, ceo.villa.matty.data.net.CopiesFirst { sessions.current.value?.client }) }
            // Before the copies, so that it sees whether one was there.
            .apply { interceptors().add(0, pictureWays.notes) }
            // Before both, so that it counts what is kept, whoever gave it.
            .apply { interceptors().add(0, limits) }
            .build()
        val pictures = limits.within(ceo.villa.matty.data.giphy.PreviewsApart(imageHttp) { sessions.current.value?.client })
        ImageLoader.Builder(app)
            .components {
                // What several places show at once is loaded once: the others wait for it, and read what is kept then.
                add(OkHttpNetworkFetcherFactory(callFactory = { pictures }, cacheStrategy = { pictureWays.over(ceo.villa.matty.data.net.PicturesOnly) }, concurrentRequestStrategy = { coil3.network.DeDupeConcurrentRequestStrategy() }))
                add(videoStills.FetcherFactory())
                add(ceo.villa.matty.data.net.VideoStills.StillKeyer())
                add(AnimatedImageDecoder.Factory())
                // Plugin icons and brand art are often SVG.
                add(ceo.villa.matty.data.net.SvgPictures())
            }
            // Threads of their own, beside those of Dispatchers.IO: what else the app asks a server for never waits for pictures.
            .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(16))
            .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(4))
            .memoryCache { MemoryCache.Builder().maxSizePercent(app, 0.25).build() }
            .diskCache { DiskCache.Builder().directory(File(app.cacheDir, "coil")).maxSizeBytes(256L * 1024 * 1024).build() }
            // Every picture is turned by its EXIF orientation, whatever its format (a PNG's eXIf too).
            .bitmapFactoryExifOrientationStrategy(coil3.decode.ExifOrientationStrategy.RESPECT_ALL)
            .crossfade(true)
            .apply { if (BuildConfig.DEBUG) logger(coil3.util.DebugLogger(coil3.util.Logger.Level.Warn)) }
            .build()
    }

    /**
     * Everything private a signed-in session leaves on the device: cached pictures and files,
     * web sign-in cookies, drafts, pending shares, message notifications and name colours. Run
     * once the server is removed: the message notifications and drafts of the servers still signed in stay.
     * It settles a wipe owed by [oweSharedWipe].
     */
    fun wipeSessionData() {
        // Disk work goes off the main thread; a flag, set in the same edit that settles the owed
        // wipe, makes sure it finishes even if the process dies half-way (it is re-run on the next launch).
        devicePrefs.edit().remove(KEY_WIPE_OWED).putBoolean("wipe_pending", true).apply()
        runCatching { imageLoader.memoryCache?.clear() }
        videoStills.forget()
        mediaShapes.forget()
        pictureWays.forget()
        appScope.launch(Dispatchers.IO) { wipeDiskCaches() }
        runCatching {
            android.webkit.CookieManager.getInstance().apply { removeAllCookies(null); flush() }
            android.webkit.WebStorage.getInstance().deleteAllData()
        }
        // Nobody signed in any more: every draft goes. Otherwise only those of the accounts that went
        // ([wipeServersGone] below): the words waiting on another server are not this one's.
        if (sessionStore.servers.value.isEmpty()) ceo.villa.matty.ui.chat.Drafts.clear()
        ceo.villa.matty.ui.ShareInbox.clear()
        ceo.villa.matty.ui.chat.TappedPictures.clear()
        ceo.villa.matty.ui.chat.SnippetPreviews.clear()
        wipeServersGone()
    }

    /**
     * The wipe of what every server shares is owed to the next start of the process ([wipeOwed]),
     * written to disk at once: called before servers are taken out of the store, so that a process
     * that ends before their data goes still wipes it. [wipeSessionData] settles it.
     */
    fun oweSharedWipe() {
        devicePrefs.edit().putBoolean(KEY_WIPE_OWED, true).commit()
    }

    /**
     * Only what is kept by server, of the servers no longer saved: their message notifications,
     * name colours, kept messages and drafts. What is shared by every server (the pending share,
     * caches, cookies) stays owed to the next start of the process ([oweSharedWipe]):
     * another server is live and using it.
     */
    fun wipeServerData() {
        wipeServersGone()
    }

    private fun wipeServersGone() {
        forgetNameColors()
        ceo.villa.matty.plugins.villanet.ClipsSeen.keepOnly(clipsSeenPrefs, sessionStore.servers.value.mapTo(HashSet()) { it.id })
        awardNotes.keepOnly(sessionStore.servers.value.mapTo(HashSet()) { it.id })
        notifier.clearDropped(sessionStore.servers.value.mapTo(HashSet()) { it.id })
        reactions.keepOnly(sessionStore.servers.value.map { it.id })
        ceo.villa.matty.ui.chat.Drafts.keepOnly(sessionStore.servers.value.mapTo(HashSet()) { it.account })
        // Off the main thread. The folders are listed before the saved servers are read: a folder
        // is made only for a server already saved, so one signed in meanwhile keeps its own.
        val dropUnsent = outboxes.dropAllBut { sessionStore.servers.value.map { it.id } }
        appScope.launch(Dispatchers.IO) {
            runCatching { dropUnsent() }
            val folders = chatsDir.list()?.toList().orEmpty()
            val saved = sessionStore.servers.value.map { it.id }
            for (name in chatFoldersGone(folders, saved)) runCatching { File(chatsDir, name).deleteRecursively() }
        }
    }

    /** At the start of the process, before anything is live: the wipe [oweSharedWipe] left owed. */
    fun wipeOwed() {
        if (devicePrefs.getBoolean(KEY_WIPE_OWED, false)) wipeSessionData()
    }

    private val devicePrefs get() = app.getSharedPreferences("matty_device", Context.MODE_PRIVATE)

    companion object {
        /**
         * The pictures loaded at once from one server: as many as of the GIF picker's previews. Half the
         * image loader's threads, so that one slow site never has them all; and the Matty plugin has a
         * limit to how many copies one person may have on the way, on all their devices.
         */
        const val PICTURES_AT_ONCE = 8

        /** A wipe of what every server shares, owed to the next start of the process. */
        private const val KEY_WIPE_OWED = "wipe_owed"

        /** The folder under chats/ that keeps [serverId]'s recent messages; null for an id that names none. */
        fun chatFolder(serverId: String): String? = serverId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { null }

        /** Of the [folders] under chats/, those of no server in [saved] (ids). */
        fun chatFoldersGone(folders: List<String>, saved: Collection<String>): List<String> {
            val kept = saved.mapNotNullTo(HashSet(), ::chatFolder)
            return folders.filter { it !in kept }
        }
    }

    /** Who has which name colour, one entry per signed-in server. */
    private val nameColorPrefs get() = app.getSharedPreferences("matty_name_colors", Context.MODE_PRIVATE)

    fun nameColorStore(serverId: String) = ceo.villa.matty.data.repo.NameColorStore(nameColorPrefs, serverId)

    /** The newest clip seen on each signed-in server, for the mark that there are new ones. */
    private val clipsSeenPrefs get() = app.getSharedPreferences(ceo.villa.matty.plugins.villanet.ClipsSeen.PREFS, Context.MODE_PRIVATE)

    internal fun clipsSeen(serverId: String) = ceo.villa.matty.plugins.villanet.ClipsSeen(clipsSeenPrefs, serverId)

    /** What this device remembers of the reader's awards on each signed-in server. */
    private val awardNotes get() = ceo.villa.matty.plugins.villanet.AwardNotes {
        app.getSharedPreferences(ceo.villa.matty.plugins.villanet.AwardNotes.FILE, Context.MODE_PRIVATE)
    }

    /** The name colours of every server no longer signed in to go (the others' stay as they were). */
    private fun forgetNameColors() {
        val signedIn = sessionStore.servers.value.mapTo(HashSet()) { it.id }
        val prefs = nameColorPrefs
        prefs.edit().apply { prefs.all.keys.filter { it !in signedIn }.forEach { remove(it) } }.apply()
    }

    /** Where recent messages are kept on the device, one folder per signed-in server. */
    private val chatsDir get() = File(app.cacheDir, "chats")

    /**
     * The store of recent messages for a server (it keeps nothing while that's switched off in
     * Settings). Off the main thread, the first time it is used on this install (until that has
     * finished once), whatever an older version kept in the server's folder goes, read or not.
     */
    fun chatCache(serverId: String): ceo.villa.matty.data.repo.ChatCache? {
        val safe = chatFolder(serverId) ?: return null
        return ceo.villa.matty.data.repo.ChatCache(File(chatsDir, safe), { settings.value.keepMessages }) { sessionStore.cacheKey() }
            .also { cache ->
                appScope.launch(Dispatchers.IO) {
                    val migrations = app.getSharedPreferences("matty_migrations", Context.MODE_PRIVATE)
                    runCatching {
                        ceo.villa.matty.data.repo.dropOlderKeptOnce(cache, keptFiles(serverId), { migrations.getBoolean("older_kept_dropped_$safe", false) }) {
                            migrations.edit().putBoolean("older_kept_dropped_$safe", true).apply()
                        }
                    }
                    cache.prune()
                }
            }
    }

    /**
     * What a server's session keeps beside its messages (the people it has loaded, its plugin's
     * boards and banners): inside that server's messages folder, so it goes whenever they do.
     */
    fun keptFiles(serverId: String): ceo.villa.matty.data.repo.KeptFiles? {
        val safe = chatFolder(serverId) ?: return null
        return ceo.villa.matty.data.repo.KeptFiles(File(File(chatsDir, safe), "kept"), serverId, { settings.value.keepMessages }) { sessionStore.cacheKey() }
    }

    /**
     * Messages not sent yet, one file per signed-in server, encrypted like the session tokens and
     * apart from the caches: they exist nowhere else. They go with their server at a sign-out, and
     * are only in memory while "Keep recent messages" is off.
     */
    val outboxes by lazy {
        ceo.villa.matty.data.repo.Outboxes(File(app.noBackupFilesDir, "unsent"), { settings.value.keepMessages }, sessionStore::seal, sessionStore::unlock)
    }

    /** "Keep recent messages" was switched: the messages not sent yet follow it. */
    fun keepUnsentOrNot() {
        appScope.launch { runCatching { outboxes.followSetting(sessionStore.servers.value.map { it.id }) } }
    }

    /** Load ahead's pictures (see ImagePreloads). */
    val preloads by lazy { ceo.villa.matty.data.net.ImagePreloads(app, { imageLoader }) { videoStills } }

    /** The saved messages go (switched off in Settings, or a sign-out), and the key they were under. */
    fun wipeSavedMessages() {
        runCatching { chatsDir.deleteRecursively() }
        runCatching { sessionStore.dropCacheKey() }
    }

    private fun wipeDiskCaches() {
        wipeSavedMessages()
        runCatching { imageLoader.diskCache?.clear() }
        dropSecondPictureCache()
        runCatching { File(app.cacheDir, "shared").deleteRecursively() }
        runCatching { ceo.villa.matty.plugins.villanet.removeLeftUpdates(app.cacheDir) }
        runCatching { ceo.villa.matty.plugins.villanet.soundDir(app.cacheDir).deleteRecursively() }
        devicePrefs.edit().remove("wipe_pending").apply()
    }

    /** Until 0.1.49 pictures were kept a second time below the image loader's own cache, which answers from its copy without asking again. */
    private fun dropSecondPictureCache() { runCatching { File(app.cacheDir, "http_images").deleteRecursively() } }

    /** Clean-ups for data older builds may have left behind; each runs until it succeeds once. */
    fun migrate() {
        if (devicePrefs.getBoolean("wipe_pending", false)) appScope.launch(Dispatchers.IO) { wipeDiskCaches() }
        appScope.launch(Dispatchers.IO) { dropSecondPictureCache() }
        // Unsent messages of a server that went while the app was being ended.
        appScope.launch(Dispatchers.IO) { runCatching { outboxes.dropAllBut { sessionStore.servers.value.map { it.id } }() } }
        // Before 0.1.1, GitLab sign-in left the session cookie in the WebView's cookie store.
        val p = app.getSharedPreferences("matty_migrations", Context.MODE_PRIVATE)
        if (!p.getBoolean("webview_wiped_v1", false)) runCatching {
            val cm = android.webkit.CookieManager.getInstance()
            android.webkit.WebStorage.getInstance().deleteAllData()
            cm.removeAllCookies { cm.flush(); p.edit().putBoolean("webview_wiped_v1", true).apply() }
        }
    }

    val deviceId: String by lazy {
        val p = app.getSharedPreferences("matty_device", Context.MODE_PRIVATE)
        p.getString("id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("id", it).apply() }
    }

    /**
     * What Matty's own intents carry ([IntentKey]), made once and kept with the app's private
     * data (never backed up), so a notification still opens its channel after the process was
     * killed. Not [deviceId], which goes to the server.
     */
    val intentKey: String by lazy {
        val p = app.getSharedPreferences("matty_intent_key", Context.MODE_PRIVATE)
        p.getString("key", null) ?: IntentKey.create().also { p.edit().putString("key", it).commit() }
    }
}

/** Owns the live [ChatRepository] for whichever saved server is active. */
class SessionManager(private val c: AppContainer) {
    private val _current = MutableStateFlow<ChatRepository?>(null)
    val current: StateFlow<ChatRepository?> = _current

    /** One-off messages about the session (why you were signed out, a revoke that's pending…). */
    val notice = MutableStateFlow<String?>(null)

    private fun addNotice(msg: String) {
        notice.value = listOfNotNull(notice.value?.takeIf { msg !in it }, msg).joinToString("\n\n")
    }

    private fun insecureNotice(names: List<String>) = addNotice(
        "Signed out of ${names.joinToString()}: it doesn't use HTTPS, which Matty now requires. Your old session there " +
            "may still be active. End it from the web app (Profile › Security › View and log out of active sessions), " +
            "then sign in again once the server has HTTPS."
    )

    /** The server whose session just ended on the server side; sign-in pre-fills it. */
    val ended = MutableStateFlow<SavedServer?>(null)

    /** Whether the app is on screen; set by the process's lifecycle (a process a push started never is). */
    private var foreground = false
    private var screenShown = true

    /** [foreground], for the socket to follow ([watchSocket]). */
    private val front = MutableStateFlow(false)

    /**
     * What the chat and the channel list say when the live server's connection has been away for a
     * while with Matty in front ([ConnectionLost]); null while there is nothing to say. Each session
     * counts for itself, from when it is ready.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val connectionLost: StateFlow<ConnectionLost?> = _current.flatMapLatest { repo ->
        if (repo == null) flowOf(null) else connectionLost(
            combine(front, repo.ready, repo.socket.state) { fore, ready, state -> fore && ready && state != SocketState.Connected },
            phoneOnline(c.app),
            c.localNetwork.keptFrom(repo.client.baseUrl),
            // Not left to the wait after the last attempt, which has grown to half a minute by then.
            networkBack = { repo.socket.kick() },
        )
    // Forgotten once nobody looks: a new screen never starts with what the last one said.
    }.stateIn(c.appScope, SharingStarted.WhileSubscribed(5_000, 0), null)

    /** The close a [BackgroundSocket.Plan.CloseAfter] has coming, and the session it is for. */
    private var closeJob: Job? = null
    private var closeFor: ChatRepository? = null

    /** When Matty tells Mattermost the person is using it ([onUserInteraction], [onForeground]). */
    private val activity = BackgroundSocket.Activity()

    private val _started = MutableStateFlow(false)

    /**
     * True once the app has started in this process: the first [ensureActive] ran. A push or a
     * notification action never starts it; what is done "at every app start" waits for this.
     */
    val started: StateFlow<Boolean> = _started

    /**
     * Starts the app's live side, on the main thread: idempotent, and [current] is set when it
     * returns (unless no saved server can be used). The first call in a process also does the
     * start's own work: servers that can't be used any more are dropped, ended sessions wiped and
     * pending sign-outs retried. [serverId] is the server to start with when nothing is live yet
     * (the one a notification names); otherwise the active one.
     */
    fun ensureActive(serverId: String? = null) {
        val first = !_started.value
        if (first) {
            dropInsecure()
            dropEnded()
            c.wipeOwed()
            retryRevocations()
            watchPush()
            watchSocket()
        }
        if (_current.value == null) chooseStart(c.sessionStore.servers.value, c.sessionStore.active, serverId, endedIds())?.let { activate(it) }
        _started.value = true
        // Once a process: every push registration is REGISTERed again and each server asked how it stands.
        if (first) c.push.onStart()
    }

    /**
     * Once a process, from its first [ensureActive]: whenever push starts or stops working for the
     * live server (its registration, the person's choices, the distributor, the server's side, the
     * person's own Mattermost push setting), or the setting is switched, the background connection
     * follows ([ConnectionService.watch]). It says nothing for a session until /users/me has
     * answered. A start Android refuses in the background is made again the next time Matty comes
     * to the front ([onForeground]).
     */
    private fun watchPush() {
        c.appScope.launch(Dispatchers.Main) {
            ConnectionService.watch(
                c.push.changes, c.settings.state.map { it.backgroundConnection }, _current,
                mobilePush = { repo -> repo.me.map { it?.notifyProps?.push } },
                covers = { repo, push -> c.push.worksFor(repo.server.id, push) },
            ).collect { ConnectionService.sync(c.app, it) }
        }
    }

    /**
     * Once a process, from its first [ensureActive]: whenever Matty comes to the front or leaves it,
     * one of the services that keep it connected starts or stops, or the live session changes, the
     * chat socket follows [BackgroundSocket.plan] ([followSocket]).
     */
    private fun watchSocket() {
        c.appScope.launch(Dispatchers.Main) {
            combine(front, ConnectionService.running, StreamService.runningFlow, VoiceService.runningFlow, _current) { _, _, _, _, _ -> }
                .collect { followSocket() }
        }
    }

    /** The plan for [repo]'s socket now. */
    private fun socketPlan(repo: ChatRepository): BackgroundSocket.Plan = BackgroundSocket.plan(
        foreground, ConnectionService.running.value, StreamService.runningFlow.value, VoiceService.runningFlow.value,
        open = repo.socket.state.value != SocketState.Disconnected,
    )

    /**
     * Does what [BackgroundSocket.plan] says to the live session's socket: lets a held one go
     * ([BackgroundSocket.Plan.Keep]), or holds it and, when it is open, closes it after the wait
     * unless the plan has changed by then. On the main thread.
     */
    private fun followSocket() {
        val repo = _current.value
        val plan = repo?.let { socketPlan(it) }
        if (plan !is BackgroundSocket.Plan.CloseAfter || closeFor !== repo) {
            closeJob?.cancel(); closeJob = null; closeFor = null
        }
        if (repo == null) return
        when (plan) {
            null, BackgroundSocket.Plan.Keep -> repo.socket.resume()
            BackgroundSocket.Plan.Hold -> repo.socket.hold()
            is BackgroundSocket.Plan.CloseAfter -> {
                repo.socket.hold()
                if (closeJob?.isActive == true) return
                closeFor = repo
                closeJob = c.appScope.launch(Dispatchers.Main) {
                    delay(plan.ms)
                    if (_current.value === repo && socketPlan(repo) != BackgroundSocket.Plan.Keep) repo.socket.closeHeld()
                }
            }
        }
    }

    private fun dropInsecure() {
        // Servers saved before Matty required HTTPS can't be used. Their tokens are dropped
        // locally and NOT sent anywhere: revoking over http would leak them all over again.
        val insecure = c.sessionStore.servers.value.filterNot { TransportPolicy.isAllowed(it.url) }
        insecure.forEach { c.sessionStore.remove(it.id) }
        // Dropped as a sign-out drops a server: what it left on the phone goes too.
        if (insecure.isNotEmpty()) c.wipeSessionData()
        if (insecure.isNotEmpty()) insecureNotice(insecure.map { it.shownName })
    }

    fun clientFor(url: String, token: String? = null) = MattermostClient(url, token, c.baseHttp)

    private val oneOffHttp = java.util.concurrent.ConcurrentHashMap<Long, OkHttpClient>()

    /**
     * A client for saved server [serverId] that is not the live session ([ceo.villa.matty.service.OneOff]),
     * every call held to [seconds]: 3 inside a push's receiver, 10 for a notification's action.
     * Null when the server isn't saved, its session ended, or its sign-in doesn't open now. Any
     * thread (it opens the sealed token: better off the main one).
     */
    fun oneOff(serverId: String, seconds: Long): ceo.villa.matty.service.OneOff? {
        val server = c.sessionStore.servers.value.firstOrNull { it.id == serverId } ?: return null
        if (serverId in endedIds()) return null
        val token = c.sessionStore.unseal(server.sealedToken) ?: return null
        val http = oneOffHttp.getOrPut(seconds) { ceo.villa.matty.service.OneOff.http(c.baseHttp, seconds) }
        return ceo.villa.matty.service.OneOff.of(server, token, http)
    }

    private val endedPrefs get() = c.app.getSharedPreferences("matty_ended", Context.MODE_PRIVATE)

    private fun endedIds(): Set<String> = synchronized(this) { endedPrefs.getStringSet(KEY_ENDED, null).orEmpty() }

    /**
     * The server confirmed, outside the live session (a notification's action, a push), that the
     * session on [serverId] is over. Its notifications go at once and one says so; nothing more
     * is sent with its token; once the app has started in this process the server goes at once
     * (the live session included), otherwise at the next app start ([dropEnded]). Any thread.
     */
    fun endedAway(serverId: String) {
        val server = c.sessionStore.servers.value.firstOrNull { it.id == serverId } ?: return
        synchronized(this) { endedPrefs.edit().putStringSet(KEY_ENDED, endedIds() + serverId).commit() }
        // Its push registrations go now: UNREGISTER, keys deleted (nothing is sent to its server).
        c.push.forget(serverId)
        c.appScope.launch {
            c.notifier.clearMessages(serverId)
            c.notifier.showEnded(server)
            if (_started.value) dropEnded(setOf(serverId))
        }
    }

    /**
     * What [endedAway] marked ([only] those, or every one at the start) goes, and its marks; a mark
     * written meanwhile stays. At the start, or when the ended server was the live one, the wipe
     * is [confirmSessionEnded]'s; while another server is live only the ended server's own data
     * goes, and the rest of the wipe is owed to the next start ([AppContainer.oweSharedWipe]). On
     * the main thread.
     */
    private fun dropEnded(only: Set<String>? = null) {
        val ids = endedIds().let { marked -> if (only == null) marked else marked intersect only }.ifEmpty { return }
        val live = _current.value?.takeIf { it.server.id in ids }
        if (live != null) { teardown(live); _current.value = null }
        val gone = c.sessionStore.servers.value.filter { it.id in ids }
        if (gone.isNotEmpty()) {
            val all = wipesAll(atStart = only == null, otherLive = _current.value != null)
            // Owed before the servers go: a process that ends between the two still wipes at its next start.
            c.oweSharedWipe()
            gone.forEach { c.sessionStore.remove(it.id) }
            if (all) c.wipeSessionData() else c.wipeServerData()
        }
        gone.lastOrNull()?.let { ended.value = it }
        gone.forEach { addNotice("Your session on ${it.shownName} ended. Sign in again to keep chatting.") }
        synchronized(this) { endedPrefs.edit().putStringSet(KEY_ENDED, endedIds() - ids).commit() }
        if (live != null) activateOrStop(c.sessionStore.active)
    }

    /**
     * [server] becomes the live one; when there is none, or it cannot be started, the background
     * connection stops (nothing is live).
     */
    private fun activateOrStop(server: SavedServer?) {
        if (server == null || !activate(server)) ConnectionService.sync(c.app, false)
    }

    /**
     * Ending a session on its server gets 10 seconds in all, enforced by OkHttp itself: a
     * coroutine timeout can't interrupt a request already on the wire, and would report a slow
     * but successful sign-out as a failure.
     */
    private val revokeHttp by lazy { c.baseHttp.newBuilder().callTimeout(10, TimeUnit.SECONDS).build() }
    private fun revokeClient(url: String, token: String) = MattermostClient(url, token, revokeHttp)

    /** Short timeouts for probing an address before sign-in. */
    private val probeHttp by lazy {
        c.baseHttp.newBuilder().connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build()
    }
    fun probeClient(url: String) = MattermostClient(url, null, probeHttp)

    fun activate(server: SavedServer): Boolean {
        // A session the server said is over is never started again; it goes with dropEnded.
        if (server.id in endedIds()) return false
        if (!TransportPolicy.isAllowed(server.url)) {
            c.sessionStore.remove(server.id)
            c.wipeSessionData()
            insecureNotice(listOf(server.shownName))
            return false
        }
        val token = when (val u = c.sessionStore.unlock(server.sealedToken)) {
            is SessionStore.Unseal.Ok -> u.token
            SessionStore.Unseal.Gone -> {
                // The device key that sealed it is gone for good (e.g. a security reset). The
                // server is dropped, so the wipe a sign-out runs runs too: its pictures, name
                // colours and notifications don't stay behind. Removed first, so the name colours
                // of the servers still signed in are kept.
                _current.value?.takeIf { it.server.id == server.id }?.let { teardown(it); _current.value = null }
                c.sessionStore.remove(server.id)
                c.wipeSessionData()
                addNotice("Please sign in to ${server.shownName} again.")
                val next = c.sessionStore.active
                if (next != null && next.id != server.id) return activate(next)
                ConnectionService.sync(c.app, false)
                return false
            }
            SessionStore.Unseal.Retry -> {
                // A passing Keystore hiccup: keep everything, just ask to retry.
                addNotice("Couldn't unlock your saved sign-in for ${server.shownName}. Try again in a moment.")
                return false
            }
        }
        _current.value?.let { teardown(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + NeverCrash)
        val client = clientFor(server.url, token)
        val socket = MattermostSocket(client, c.baseHttp, scope)
        // What the server last required, as saved: [server] may be a copy from before that changed
        // (a need saved as gone stays gone).
        val saved = c.sessionStore.servers.value.firstOrNull { it.id == server.id }
        val remembered = saved?.policy ?: server.policy
        val repo = ChatRepository(
            server.copy(policy = remembered, appNeed = if (saved != null) saved.appNeed else server.appNeed,
                dismissedNotification = if (saved != null) saved.dismissedNotification else server.dismissedNotification),
            client, socket, c.settings, scope, c.chatCache(server.id), c.nameColorStore(server.id),
            rememberPolicy = { policy -> c.sessionStore.rememberPolicy(server.id, policy) },
            rememberAppNeed = { need -> c.sessionStore.rememberAppNeed(server.id, need) },
            rememberDismissed = { notification -> c.sessionStore.rememberDismissed(server.id, notification) },
            unlockDue = { ceo.villa.matty.ui.lock.AppLock.book.isLocked(server.id, ceo.villa.matty.ui.lock.AppLock.now()) },
            kept = c.keptFiles(server.id),
            preloadPictures = { urls, budget, wanted -> c.preloads.load(urls, budget, wanted) },
            videoShapeKnown = c.videoStills::nothingToMeasure,
            measureVideos = { videos, budget, wanted -> c.preloads.measure(videos, budget, wanted) },
            unsentStore = c.outboxes.of(server.id),
        )
        client.onUnauthorized = { c.appScope.launch { confirmSessionEnded(repo) } }
        // The first pictures are drawn before the server can say whether it still has copies of them.
        (if (saved != null) saved.pictureCopies else server.pictureCopies)?.let { client.copies.recalled(ceo.villa.matty.plugins.villanet.pictureRoute(client), it) }
        client.copies.remember = { except -> c.sessionStore.rememberPictureCopies(server.id, except) }
        if (saved?.gifSearch ?: server.gifSearch) client.gifs.recalled(ceo.villa.matty.plugins.villanet.gifRoute(client))
        client.gifs.remember = { on -> c.sessionStore.rememberGifSearch(server.id, on) }
        repo.appInForeground = foreground
        repo.screenShown = screenShown
        c.sessionStore.setActive(server.id)
        ended.value = null
        ceo.villa.matty.ui.chat.Drafts.of(server.account)
        _current.value = repo
        repo.start()
        c.plugins.attach(repo)
        c.notifier.attach(repo)
        ConnectionService.sync(c.app, c.settings.value.backgroundConnection)
        return true
    }

    private fun teardown(repo: ChatRepository) {
        c.plugins.detachAll()
        repo.stop()
    }

    /** Persist a fresh sign-in and make it the active server. */
    fun signedIn(url: String, siteName: String, user: User, token: String) {
        val clean = url.trimEnd('/')
        // Signing in again to the same account: end the old session on the server first, or
        // every re-login would leave another valid token behind.
        val before = c.sessionStore.servers.value.filter { it.userId == user.id && it.url.equals(clean, ignoreCase = true) }
        before.forEach { old ->
            revokeLater(old.url, old.sealedToken)
        }
        val server = SavedServer(
            id = UUID.randomUUID().toString(), url = clean, name = siteName,
            userId = user.id, username = user.username, sealedToken = c.sessionStore.seal(token),
            // The person's own name for it outlives signing in again.
            label = c.sessionStore.servers.value.firstOrNull { it.userId == user.id && it.url.equals(clean, ignoreCase = true) }?.label.orEmpty(),
        )
        c.sessionStore.upsert(server)
        // What the account had not sent yet goes on from the new session.
        before.lastOrNull { old -> c.sessionStore.servers.value.none { it.id == old.id } }?.let { c.outboxes.signedInAgain(it.id, server.id) }
        // The old session's notifications go with it: their taps and actions would lead nowhere.
        c.notifier.clearDropped(c.sessionStore.servers.value.mapTo(HashSet()) { it.id })
        // So does any "Signed out" notice for this address.
        c.notifier.signedIn(clean)
        notice.value = null  // whatever sent the user to sign in has been dealt with
        activate(server)
        c.push.serverAdded(server.id)
        c.appScope.launch { runCatching { clientFor(clean, token).attachDevice("") } }
    }

    /** Sign out of the active server: wipe this phone immediately, then end the session on the server. */
    fun signOut() {
        val repo = _current.value ?: return
        val server = repo.server
        teardown(repo)
        _current.value = null
        c.sessionStore.remove(server.id)
        c.wipeSessionData()
        revokeLater(server.url, server.sealedToken, tell = true)
        activateOrStop(c.sessionStore.active)
    }

    /**
     * Sign out of saved server [serverId], on screen or not. One that isn't goes as [dropEnded] takes
     * an ended one while another is live: its own data at once (its push registrations as it leaves
     * the store: [ceo.villa.matty.push.PushCenter.watch]), and what all servers share at the next start.
     */
    fun signOutOf(serverId: String) {
        if (_current.value?.server?.id == serverId) { signOut(); return }
        val server = c.sessionStore.servers.value.firstOrNull { it.id == serverId } ?: return
        c.oweSharedWipe()
        c.sessionStore.remove(server.id)
        c.wipeServerData()
        c.serverUnreads.refresh()
        revokeLater(server.url, server.sealedToken, tell = true)
    }

    /** Ends a session on its server; if the server can't be reached, keeps trying on later launches. */
    private fun revokeLater(url: String, sealedToken: String, tell: Boolean = false) {
        if (!TransportPolicy.isAllowed(url)) return
        c.sessionStore.enqueueRevoke(url, sealedToken)
        val token = c.sessionStore.unseal(sealedToken) ?: return  // stays queued; retried later
        c.appScope.launch {
            val client = revokeClient(url, token)
            // Its push registration on the server first, while the token still works (best effort).
            c.push.forgetAtServer(client)
            val done = runCatchingCancellable { client.logout() }.getOrDefault(false)
            if (done) c.sessionStore.dequeueRevoke(SessionStore.PendingRevoke(url, sealedToken))
            else if (tell) addNotice("Signed out on this phone. Matty couldn't reach the server to end the session there and will keep trying.")
        }
    }

    private fun retryRevocations() {
        c.sessionStore.pendingRevocations().forEach { item ->
            if (!TransportPolicy.isAllowed(item.url)) { c.sessionStore.dequeueRevoke(item); return@forEach }
            val token = when (val u = c.sessionStore.unlock(item.sealedToken)) {
                is SessionStore.Unseal.Ok -> u.token
                SessionStore.Unseal.Gone -> { c.sessionStore.dequeueRevoke(item); return@forEach }
                SessionStore.Unseal.Retry -> return@forEach
            }
            c.appScope.launch {
                val done = runCatchingCancellable { revokeClient(item.url, token).logout() }.getOrDefault(false)
                if (done) c.sessionStore.dequeueRevoke(item)
            }
        }
    }

    private var confirming = false

    /**
     * The server answered 401. Confirm with /users/me, asked as after a push that says so
     * ([PushPlan.sessionAsked]): only Mattermost's own 401, given twice, ends the session, never a
     * stray one or the page of something in front of the server. Then treat the session as over:
     * wipe it here and ask the user to sign in again.
     */
    private suspend fun confirmSessionEnded(repo: ChatRepository) {
        if (confirming || _current.value !== repo) return
        confirming = true
        val check = try {
            PushPlan.sessionAsked(repo.server.userId) { repo.client.me() }
        } finally {
            confirming = false
        }
        if (check != PushPlan.SessionCheck.OVER || _current.value !== repo) return
        // By the name it has now: the session keeps the one it started with.
        val server = c.sessionStore.servers.value.firstOrNull { it.id == repo.server.id } ?: repo.server
        teardown(repo)
        _current.value = null
        c.sessionStore.remove(server.id)
        c.wipeSessionData()
        ended.value = server
        addNotice("Your session on ${server.shownName} ended. Sign in again to keep chatting.")
        activateOrStop(c.sessionStore.active)
    }

    fun switchTo(serverId: String) {
        if (_current.value?.server?.id == serverId || serverId in endedIds()) return
        c.sessionStore.servers.value.firstOrNull { it.id == serverId }?.let { activate(it) }
    }

    /**
     * Matty's activity started ([shown]) or stopped. Only loading ahead follows it
     * ([ChatRepository.screenShown]); the socket and the rest follow [onForeground], which Android
     * sends about 0.7 s after the activity stops, and not at all when it is back sooner.
     */
    fun onScreen(shown: Boolean) {
        screenShown = shown
        _current.value?.screenShown = shown
    }

    fun onForeground(fg: Boolean) {
        foreground = fg
        // It may have been allowed in Android's settings meanwhile: whoever waits for it hears it.
        if (fg) c.localNetwork.check()
        front.value = fg
        if (fg) retryRevocations()
        // What push owes a server is paid every time the app comes back, not only at its start.
        if (fg) c.push.cameToFront()
        // The front is the one place Android lets the background connection start: asked every time.
        if (fg) ConnectionService.sync(c.app, c.settings.value.backgroundConnection)
        val repo = _current.value ?: return
        repo.appInForeground = fg
        // In the background the socket is held and closed after a while, unless something keeps it.
        followSocket()
        if (fg) {
            repo.socket.kick()
            // Over a connection that stayed up Mattermost is told at once; a new one counts by itself.
            val live = repo.socket.state.value == SocketState.Connected
            if (activity.cameToFront(SystemClock.elapsedRealtime(), live)) repo.socket.sendActive()
            // A start that failed is tried again once the first wait has passed since its last try.
            repo.tryStartAgain(front = true)
            // Not when the server's lock is coming up over it: nobody has read it yet.
            repo.readingChannel?.let { repo.markViewed(it) }
            repo.readingThread?.let { repo.markThreadRead(it) }
            // A socket that stayed up the whole time replays nothing: what is likely opened next is fetched now.
            repo.cameToFront()
        }
        c.plugins.onForeground(fg)
    }

    /**
     * A touch or key on Matty's screen: Mattermost is told the person is active, at most once a
     * minute and only while Matty is in front ([BackgroundSocket.Activity]).
     */
    fun onUserInteraction() {
        val repo = _current.value ?: return
        val live = repo.socket.state.value == SocketState.Connected
        if (activity.interaction(SystemClock.elapsedRealtime(), foreground && screenShown, live)) repo.socket.sendActive()
    }

    fun rememberLocation(teamId: String?, channelId: String?) {
        val repo = _current.value ?: return
        c.sessionStore.rememberLocation(repo.server.id, teamId.orEmpty(), channelId.orEmpty())
    }

    companion object {
        private const val KEY_ENDED = "ids"

        /**
         * Whether a server's ending wipes what every server shares (drafts, uploads, the pending
         * share, caches, cookies) now: at the start of the process ([atStart]), or when no other
         * server is live ([otherLive]). Otherwise only what is the ended server's own goes now.
         */
        fun wipesAll(atStart: Boolean, otherLive: Boolean): Boolean = atStart || !otherLive

        /** The server the app starts with: [wanted] when it is saved, else the active one; never one whose session [ended]. */
        fun chooseStart(saved: List<SavedServer>, active: SavedServer?, wanted: String?, ended: Set<String> = emptySet()): SavedServer? =
            wanted?.takeIf { it !in ended }?.let { id -> saved.firstOrNull { it.id == id } } ?: active?.takeIf { it.id !in ended }
    }
}
