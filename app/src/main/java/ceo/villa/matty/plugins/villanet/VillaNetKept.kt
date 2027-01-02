package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.BuildConfig
import kotlinx.serialization.Serializable

/** The kind of kept file (data.repo.KeptFiles) that holds the plugin's boards and banners ([KeptPlugin]). */
const val KEPT_VILLANET = "villanet"

/**
 * The plugin's boards (with everybody's awards) and banners as last answered, each with the tag
 * it came under, kept on the device beside the messages. Not the accounts (Steam), and not the
 * snapshot: those are asked afresh. (Of an account, the boards say only that somebody has connected
 * one, from Matty Plugin 4.18.0, and only to a reader who isn't locked.)
 */
@Serializable
data class KeptPlugin(
    /** The version of Matty that kept it. */
    val v: Int = BuildConfig.VERSION_CODE,
    val boards: VnBoards? = null,
    val boardsTag: String? = null,
    val banners: VnBanners? = null,
    val bannersTag: String? = null,
) {
    /**
     * As this Matty may take it. Another version kept only what it knew of the server's answer, and
     * under that answer's tag the server would go on saying that nothing has changed: its copies
     * are shown, but without their tags, so that the next read brings them whole.
     */
    fun forThisVersion(): KeptPlugin = if (v == BuildConfig.VERSION_CODE) this else copy(boardsTag = null, bannersTag = null)
}

/**
 * Whether what was kept of the boards and banners may be shown on this [access] answer: only
 * once the server has said the reader may read (set up, neither locked nor unknown), the plugin
 * is in step with this app ([outdated] false), and the server is not closed to this version
 * ([closed] false). Until then nothing kept is shown.
 */
internal fun keptSeedAllowed(access: VnAccess, outdated: Boolean, closed: Boolean): Boolean =
    access.configured && access.access != "locked" && access.access != "unknown" && !outdated && !closed
