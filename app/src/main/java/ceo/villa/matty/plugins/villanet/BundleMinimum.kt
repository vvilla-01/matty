package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.shallowJson
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** The most the app unpacks of a bundle while it looks for its plugin.json, and the largest plugin.json it reads. */
internal const val BUNDLE_UNPACKED_MAX = 512L * 1024 * 1024
private const val PLUGIN_JSON_MAX = 4L * 1024 * 1024

/** The size of a tar's header and of the blocks its files are padded to. */
private const val TAR_BLOCK = 512

@Serializable
private data class PluginMinimum(@SerialName("min_server_version") val minimum: String = "")

/**
 * The oldest Mattermost the bundle [file] asks for (`min_server_version` of the plugin.json in its
 * one folder), or null when it names none, or none that can be read. Mattermost looks at it only
 * after it has taken the running plugin away, so the app looks first. Nothing is written to the
 * disk, and at most [limit] bytes are unpacked. [wanted] is asked before each file and between
 * reads, as in [PluginInstaller.copyAtMost].
 */
internal fun bundleMinimum(file: File, limit: Long = BUNDLE_UNPACKED_MAX, wanted: () -> Boolean = { true }): String? = try {
    file.inputStream().use { raw ->
        GZIPInputStream(raw, 64 * 1024).use { pluginJsonIn(it, limit, wanted) }
    }?.let { MattermostJson.decodeFromString(PluginMinimum.serializer(), shallowJson(it)).minimum.trim() }?.takeIf { releaseVersion(it) }
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

private fun pluginJsonIn(tar: InputStream, limit: Long, wanted: () -> Boolean): String? {
    val header = ByteArray(TAR_BLOCK)
    var left = limit
    while (left >= TAR_BLOCK) {
        if (!wanted()) throw CancellationException("Nobody waits for the update")
        if (tar.readNBytes(header, 0, TAR_BLOCK) < TAR_BLOCK) return null
        left -= TAR_BLOCK
        val name = tarText(header, 0, 100)
        if (name.isEmpty()) return null
        // A size below zero is no size: the bundle is broken, and what it asks for can't be read.
        val size = tarText(header, 124, 12).trim().toLongOrNull(8)?.takeIf { it >= 0 } ?: return null
        val padded = (size + TAR_BLOCK - 1) / TAR_BLOCK * TAR_BLOCK
        if (padded > left) return null
        left -= padded
        val plain = header[156] == '0'.code.toByte() || header[156] == 0.toByte()
        if (plain && name.removePrefix("./").substringAfter('/') == "plugin.json") {
            if (size > PLUGIN_JSON_MAX) return null
            return tar.readNBytes(size.toInt()).takeIf { it.size.toLong() == size }?.decodeToString()
        }
        var skip = padded
        val scratch = ByteArray(64 * 1024)
        while (skip > 0) {
            if (!wanted()) throw CancellationException("Nobody waits for the update")
            val n = tar.read(scratch, 0, minOf(skip, scratch.size.toLong()).toInt())
            if (n < 0) return null
            skip -= n
        }
    }
    return null
}

/** The text of a field of a tar's header: all before its first zero byte. */
private fun tarText(header: ByteArray, at: Int, length: Int): String {
    var end = at
    while (end < at + length && header[end] != 0.toByte()) end++
    return String(header, at, end - at, Charsets.UTF_8)
}
