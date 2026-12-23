package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.repo.ChatRepository
import kotlinx.coroutines.CancellationException

/**
 * One feature of the plugin's that keeps something of its own (the reader's drafts of clips, the
 * soundboard): made once with [VillaNetPlugin] and told of the server's comings and goings, so
 * that what it does and holds stays in its own file. Everything here is called on the main thread.
 */
internal abstract class VillaNetFeature(val plugin: VillaNetPlugin) {
    /** The plugin's client while anything may be asked: a server is attached, in step, and not closed to this version. */
    protected val asking: VillaNetApi? get() = plugin.asking
    protected val repo: ChatRepository? get() = plugin.repo

    /** A server with the plugin is in hand: [api] and [repo] stay the same until [forget]. */
    open fun attached(repo: ChatRepository, api: VillaNetApi) {}

    /** The server was left, its plugin turned out too old, or (before [attached]) another was: nothing of it is kept. */
    open fun forget() {}

    /** The reader's access as the server just gave it. */
    open fun accessShown(access: VnAccess) {}

    /** The snapshot as it now stands, on every change. */
    open fun snapshotShown(snapshot: VnSnapshot) {}

    /** The reader's own document as it now stands ([VillaNetPlugin.me]). */
    open fun meShown(me: VnMe) {}

    /** An event of the plugin's that [VillaNetPlugin.onEvent] has no use for ("sounds", "achievement"), by its name. */
    open fun event(name: String, event: WsEvent) {}

    open fun foreground(on: Boolean) {}
}

/**
 * Asks the plugin for [work], for a dialog or a page that says itself what went wrong: null when
 * it was done, else what to say, the server's own sentence when it sent one ([failure] starts
 * the app's words when it did not).
 */
internal suspend fun VillaNetPlugin.trying(failure: String, work: suspend (VillaNetApi) -> Unit): String? {
    val a = asking ?: return VillaNetApi.notAnswering(shownName)
    return try {
        work(a)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        repo?.failureText(failure, e) ?: failure
    }
}

/**
 * Asks the plugin for [work] on the session's scope, so that closing the screen it was asked from
 * can't cut it short; a failure is a notice.
 */
internal fun VillaNetPlugin.doing(failure: String, work: suspend (VillaNetApi, ChatRepository) -> Unit) {
    val r = repo ?: return
    val a = asking ?: return r.emitNotice(VillaNetApi.notAnswering(shownName))
    r.launchAction(failure) { work(a, r) }
}
