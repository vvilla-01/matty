package ceo.villa.matty.data.net

import android.content.Context
import android.net.ConnectivityManager
import android.os.PowerManager
import ceo.villa.matty.data.repo.AHEAD_PICTURES
import ceo.villa.matty.data.repo.PictureBudget
import ceo.villa.matty.data.repo.preloadEach
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest

/**
 * Whether pictures may be fetched ahead now: on a network that is not metered ([metered] null
 * means there is none), and not while Battery Saver is on.
 */
internal fun preloadAllowed(metered: Boolean?, powerSave: Boolean): Boolean = metered == false && !powerSave

/**
 * Load ahead's pictures, into the image cache before they are drawn, and its videos, measured
 * ([VideoStills.measure]): at most [AHEAD_PICTURES] of them a round, whoever asks for them, one at
 * a time, each through the same loader or client (and so the same rules for the session's token)
 * as when it is drawn. Nothing on a metered network or in Battery Saver. [load] and [measure] run
 * in their caller's coroutine: the session's scope, which a sign-out cancels before it wipes the
 * cache, and the round's own job, which going to the background cancels.
 */
class ImagePreloads(private val app: Context, private val loader: () -> ImageLoader, private val stills: () -> VideoStills) {
    private fun allowed(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        val power = app.getSystemService(PowerManager::class.java)
        val metered = if (cm.activeNetwork == null) null else cm.isActiveNetworkMetered
        return preloadAllowed(metered, power?.isPowerSaveMode == true)
    }

    /**
     * [urls], as long as [budget] (the round's, shared by everybody who fetches ahead in it) has
     * one left. Before each one, [wanted] (the caller's: Matty in front, Load ahead on, the same
     * session) and [allowed] are asked again: the phone may leave Wi-Fi, go into Battery Saver, or
     * Matty go to the background meanwhile.
     */
    suspend fun load(urls: List<String>, budget: PictureBudget, wanted: () -> Boolean) {
        preloadEach(urls, budget, { wanted() && allowed() }) { url ->
            val request = ImageRequest.Builder(app).data(url)
                // For the disk: what is drawn later is decoded at its own size then.
                .memoryCachePolicy(CachePolicy.DISABLED)
                .size(PRELOAD_SIDE)
                .build()
            loader().execute(request)
        }
    }

    /** [videos], measured without a frame, by the same rules and from the same [budget] as [load]'s pictures. */
    suspend fun measure(videos: List<VideoStill>, budget: PictureBudget, wanted: () -> Boolean) {
        preloadEach(videos, budget, { wanted() && allowed() }) { video -> stills().measure(video) }
    }

    private companion object {
        const val PRELOAD_SIDE = 256
    }
}
