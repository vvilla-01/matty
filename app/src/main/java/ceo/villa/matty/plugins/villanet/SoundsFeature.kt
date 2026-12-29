package ceo.villa.matty.plugins.villanet

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.repo.ChatRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** The largest file with sound in it that is copied to be read: one that Android can't read in place. */
private const val COPY_MOST = 512L * 1024 * 1024
/** Copying keeps this much of the phone's storage free. */
private const val COPY_LEAVES = 64L * 1024 * 1024

/**
 * The soundboard: played into the voice channel, added to, and tidied. What the sheet shows is held
 * by [desk], a sound being made by [maker]; both belong to the server in hand and go with it.
 */
internal class SoundsFeature(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private val _desk = MutableStateFlow<SoundDesk?>(null)
    val desk: StateFlow<SoundDesk?> = _desk
    private val _maker = MutableStateFlow<SoundMaker?>(null)
    val maker: StateFlow<SoundMaker?> = _maker

    /** Whether the soundboard's sheet is open, and the system admins' own. */
    val sheet = MutableStateFlow(false)
    val adminSheet = MutableStateFlow(false)

    /** Plays a sound to the reader alone. */
    val player: SoundPlayer by lazy {
        SoundPlayer(
            plugin.app, inCall = { plugin.voice.active }, quiet = { plugin.clipMaking.quietStream() },
            back = { plugin.clipMaking.soundBack() }, lost = { plugin.clipMaking.staySilent() },
        )
    }
    private var madePlayer = false
    private var listening: Job? = null
    private val _fetching = MutableStateFlow<String?>(null)
    /** The sound being fetched to be listened to, by the key it will play under. */
    val fetching: StateFlow<String?> = _fetching

    /** The clock the board's waits run by: this phone's, and the one that nobody can set. */
    fun now(): Long = SystemClock.elapsedRealtime()

    override fun attached(repo: ChatRepository, api: VillaNetApi) {
        val desk = SoundDesk(repo.scope, Port(repo, api))
        _desk.value = desk
        _maker.value = SoundMaker(repo.scope, Bench(plugin.app, repo, api, desk))
        // What a Matty that was stopped in the middle of making a sound left behind: nothing is being made yet.
        val dir = soundDir(plugin.app.cacheDir)
        val before = System.currentTimeMillis()
        repo.scope.launch(Dispatchers.IO) { dropLeftSounds(dir, before) }
        // The plugin may have been in step before the sounds were: what is known already is told now.
        plugin.snapshot.value?.let(::snapshotShown)
    }

    override fun forget() {
        stopListening()
        sheet.value = false
        adminSheet.value = false
        _maker.value?.clear()
        _desk.value?.clear()
        // Left for good, not merely out of step with this app: the server attached next brings its own.
        if (plugin.api == null) {
            _maker.value = null
            _desk.value = null
        }
    }

    override fun accessShown(access: VnAccess) {
        // What the server couldn't tell just now says nothing about the reader.
        if (access.access == "linked" || access.access == "unknown") return
        // The admins' list stays: it needs no stream.
        sheet.value = false
        _maker.value?.close()
    }

    override fun snapshotShown(snapshot: VnSnapshot) {
        _desk.value?.snapshotShown(snapshot.soundboard?.v, ownVoiceKey(snapshot, repo?.myId.orEmpty()))
    }

    override fun event(name: String, event: WsEvent) {
        if (name == SOUND_EVENT) soundNews(event.data)?.let { _desk.value?.heard(it) }
    }

    override fun foreground(on: Boolean) {
        // Not heard, and not recorded, by somebody who has left Matty.
        if (!on) { stopListening(); _maker.value?.stopRecording() } else _desk.value?.read()
    }

    fun closeOverlays() {
        sheet.value = false
        adminSheet.value = false
        _maker.value?.close()
        stopListening()
    }

    // ---- listening ----

    /** Plays [samples] to the reader alone under [key]. */
    fun hear(key: String, samples: FloatArray): Boolean {
        val scope = repo?.scope ?: return false
        madePlayer = true
        return player.play(key, shortsOf(samples), scope)
    }

    /** Fetches a stored sound and plays it to the reader alone; pressed again, it stops. [trouble] is told why it couldn't. */
    fun listen(key: String, packets: suspend (VillaNetApi) -> ByteArray, trouble: (String) -> Unit) {
        val r = repo ?: return
        if ((madePlayer && player.playing.value?.key == key) || _fetching.value == key) return stopListening()
        stopListening()
        val a = asking ?: return trouble(VillaNetApi.notAnswering(plugin.shownName))
        _fetching.value = key
        listening = r.scope.launch {
            try {
                val section = packets(a)
                val samples = withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    val all = storedPackets(section) ?: throw SoundUnmakeable("That sound can't be played on this phone.")
                    floatsOf(decodeOpus(all) { context.ensureActive() })
                }
                _fetching.value = null
                if (!hear(key, samples)) trouble("Couldn't play the sound. Another app may be holding the speaker.")
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _fetching.value = null
                trouble((e as? SoundUnmakeable)?.message ?: sentenceOf(e) ?: r.failureText("Couldn't play the sound", e))
            }
        }
    }

    fun stopListening() {
        listening?.cancel()
        listening = null
        _fetching.value = null
        if (madePlayer) player.stop()
    }

    // ---- the world, for the board and for making a sound ----

    /** The client, while it may be asked and is still the one in hand. */
    private fun open(api: VillaNetApi): VillaNetApi =
        asking?.takeIf { it === api } ?: throw VillaNetException("", VillaNetApi.notAnswering(plugin.shownName), 0, VillaNetApi.notAnswering(plugin.shownName))

    private inner class Port(private val repo: ChatRepository, private val api: VillaNetApi) : SoundPort {
        override fun now() = this@SoundsFeature.now()
        override fun serverNow() = System.currentTimeMillis() + repo.client.clockOffsetMs
        override suspend fun board() = open(api).soundBoard()
        override suspend fun play(id: String) = open(api).playSound(id)
        override suspend fun rename(id: String, name: String) = open(api).renameSound(id, name)
        override suspend fun setEmoji(id: String, emoji: VnSoundEmoji) = open(api).setSoundEmoji(id, emoji)
        override suspend fun remove(id: String) = open(api).removeSound(id)
        override suspend fun removeAll() = open(api).removeMySounds().deleted
        override fun words(failure: String, e: Throwable) = sentenceOf(e) ?: repo.failureText(failure, e)
        override fun notice(text: String) = repo.emitNotice(text)
    }

    private inner class Bench(private val context: Context, private val repo: ChatRepository, private val api: VillaNetApi, private val desk: SoundDesk) : SoundBench {
        override suspend fun canMake() = withContext(Dispatchers.Default) { hasOpusEncoder() }

        override suspend fun open(from: SoundFrom, progress: (Float) -> Unit): SoundSource {
            val made = AtomicReference<SoundSource?>()
            return try {
                when (from) {
                    is SoundFrom.Picked -> openPicked(context, Uri.parse(from.uri), made::set, progress)
                    is SoundFrom.OfClip -> openClip(context, open(api), from.id, made::set, progress)
                }
            } catch (e: CancellationException) {
                // Closed just as it was done: nobody else would delete it.
                made.get()?.close()
                throw e
            }
        }

        override suspend fun record(most: Long, enough: () -> Boolean, going: (Long, Float) -> Unit): SoundSource {
            // A stream playing here would be recorded with it.
            stopListening()
            plugin.clipMaking.quietStream()
            try {
                val all = recordSound(most, enough, going)
                return withContext(Dispatchers.Default) { SoundSource(HeldPcm(all), PeakMeter().apply { feed(all) }.shown()) }
            } finally {
                plugin.clipMaking.soundBack()
            }
        }

        override suspend fun evened(source: SoundSource, trim: SoundTrim): FloatArray {
            val cut = withContext(Dispatchers.IO) { cutOf(source, trim) }
            return withContext(Dispatchers.Default) {
                val even = levelled(floatsOf(cut))
                if (even.silent) throw SoundUnmakeable(SILENT_WORDS)
                atLeastShortest(even.samples)
            }
        }

        override suspend fun section(samples: FloatArray, maxMs: Long): ByteArray = packetSection(soundPackets(samples, maxMs))
        override suspend fun add(name: String, emoji: VnSoundEmoji, section: ByteArray) { open(api).addSound(name, emoji, section) }
        override fun ownKnown() = desk.shown.value.sounds.filter { it.mine }.mapTo(HashSet()) { it.id }
        override suspend fun ownCalled(name: String) = open(api).soundBoard().sounds.orEmpty().filter { it.mine && it.name == name }.mapTo(HashSet()) { it.id }
        override fun words(failure: String, e: Throwable) = sentenceOf(e) ?: repo.failureText(failure, e)
        override fun notice(text: String) = desk.tell(text)
        override fun added() = desk.read()
    }
}

/** The plugin's event that a sound started or ended in the reader's channel. It names neither the sound nor who played it. */
internal const val SOUND_EVENT = "sound"

/**
 * What the event told, on the server's clock: [until] when a sound plays (0 or a time gone by when it
 * ended), what that clock said, 0 when it doesn't say, and until when the reader waits, null when it doesn't say.
 */
internal data class SoundNews(val until: Long, val now: Long = 0, val wait: Long? = null)

/** What the event's [data] tells, or null when it doesn't say until when. */
internal fun soundNews(data: JsonObject): SoundNews? {
    fun JsonObject.time(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull
    fun of(told: JsonObject): SoundNews? = told.time("busyUntil")?.let { SoundNews(it, told.time("now") ?: 0, told.time("cooldownUntil")) }
    of(data)?.let { return it }
    val payload = (data["payload"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    return (runCatching { MattermostJson.parseToJsonElement(payload) as? JsonObject }.getOrNull())?.let(::of)
}

/** The packets of a stored sound as the server hands them out, or null when that isn't one. */
internal fun storedPackets(bytes: ByteArray): List<ByteArray>? = readSection(bytes, Long.MAX_VALUE)?.takeIf { it.all(::oneMonoFrame) }

// ---- opening what a sound is cut from ----------------------------------------------------------

/** Where decoded sound waits while a sound is made of it: Matty's own cache, emptied as each is done with. */
internal fun soundDir(cache: File) = File(cache, "sounds")

/** Deletes what is in [dir] from [before] that moment or earlier. */
internal fun dropLeftSounds(dir: File, before: Long) { dir.listFiles()?.forEach { if (it.lastModified() <= before) it.delete() } }

/** The name of the file at [uri], as the app that has it calls it. */
internal suspend fun pickedName(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty()
}

private suspend fun openPicked(context: Context, uri: Uri, made: (SoundSource) -> Unit, progress: (Float) -> Unit): SoundSource = withContext(Dispatchers.IO) {
    val dir = soundDir(context.cacheDir)
    val there = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r") }.getOrNull() ?: throw SoundUnmakeable("Matty can't open this file any more. Pick it again.")
    there.use { file ->
        // A file on the phone is read in place; one that an app streams has to be copied first.
        val inPlace = runCatching { android.system.Os.lseek(file.fileDescriptor, 0, android.system.OsConstants.SEEK_CUR); true }.getOrDefault(false)
        if (inPlace) return@use decodeSound(dir, { it.setDataSource(file) }, made, progress)
        val length = file.length
        file.createInputStream().use { input -> fromCopy(dir, input, length, made, progress) }
    }
}

private suspend fun openClip(context: Context, api: VillaNetApi, id: String, made: (SoundSource) -> Unit, progress: (Float) -> Unit): SoundSource {
    val url = api.clipVideoUrl(id)
    val request = okhttp3.Request.Builder().url(url).apply { api.mediaHeaders(url).forEach { (k, v) -> header(k, v) } }.get().build()
    val dir = soundDir(context.cacheDir)
    val job = currentCoroutineContext()
    val file = File(dir, "clip-${UUID.randomUUID()}.tmp")
    try {
        api.reading(request) { input, length -> dir.mkdirs(); copied(input, file, length, { job.ensureActive() }) { progress(it * COPY_SHARE) } }
        return decodeSound(dir, { it.setDataSource(file.path) }, made) { progress(COPY_SHARE + it * (1 - COPY_SHARE)) }
    } finally {
        file.delete()
    }
}

/** Of the wait for a source that has to be copied first, how much the copy is. */
private const val COPY_SHARE = 0.6f

private suspend fun fromCopy(dir: File, input: InputStream, length: Long, made: (SoundSource) -> Unit, progress: (Float) -> Unit): SoundSource {
    val job = currentCoroutineContext()
    dir.mkdirs()
    val file = File.createTempFile("picked", ".tmp", dir)
    try {
        copied(input, file, length, { job.ensureActive() }) { progress(it * COPY_SHARE) }
        return decodeSound(dir, { it.setDataSource(file.path) }, made) { progress(COPY_SHARE + it * (1 - COPY_SHARE)) }
    } finally {
        file.delete()
    }
}

/** Writes [input] to [file], [length] bytes long when that is known, giving up when [active] throws. */
internal fun copied(input: InputStream, file: File, length: Long, active: () -> Unit, progress: (Float) -> Unit) {
    if (length > COPY_MOST) throw SoundUnmakeable("This file is too large to open here.")
    if (length > 0 && file.absoluteFile.parentFile.let { it != null && it.usableSpace < length + COPY_LEAVES }) throw SoundUnmakeable("There isn't enough free space on this phone to open the file.")
    var done = 0L
    file.outputStream().use { out ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            active()
            val n = input.read(buf)
            if (n < 0) break
            done += n
            if (done > COPY_MOST) throw SoundUnmakeable("This file is too large to open here.")
            out.write(buf, 0, n)
            if (length > 0) progress((done / length.toFloat()).coerceIn(0f, 1f))
        }
    }
}
