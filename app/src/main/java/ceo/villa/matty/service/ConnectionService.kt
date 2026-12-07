package ceo.villa.matty.service

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import ceo.villa.matty.AppContainer
import ceo.villa.matty.container
import ceo.villa.matty.data.repo.ChatRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Optional foreground service that keeps the process (and so the WebSocket) alive while Matty
 * is in the background. It holds no state of its own: the connection lives in the repository.
 * It runs while [wanted]: the setting is on and push does not work for the live server.
 * While push works but the person's Mattermost mobile push setting is not known yet, a sticky
 * restart keeps it and [sync] with the setting on neither starts nor stops it; the watcher in
 * SessionManager decides once that setting is known. A service left running names the live
 * server in its notification ([relabel]).
 */
class ConnectionService : LifecycleService() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val c = applicationContext.container
        // Android may start this service again in a new process: that starts the app. A stop the
        // app's own sync asks meanwhile is left to the checks of [wanted] below ([Starts]).
        starts.run { c.sessions.ensureActive() }
        val repo = c.sessions.current.value
        // A sticky restart, in a new process, comes before /users/me answers: until it does, push
        // that works does not stop the service ([gate]). It asked for no foreground start, so it
        // may end without one.
        val restart = intent == null
        if (restart && !wanted(c, atRestart = true)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        val started = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, c.notifier.connectionNotification(repo?.siteName.orEmpty()), type)
        }.isSuccess
        if (!started) {
            _running.value = false
            stopSelf()
            return START_NOT_STICKY
        }
        // Asked only now: a service started for the foreground that stops before startForeground
        // brings the app down. Android shows its notification only after a few seconds, so one
        // that ends here shows nothing.
        if (!wanted(c, atRestart = restart)) {
            _running.value = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        _running.value = true
        return START_STICKY
    }

    override fun onDestroy() {
        _running.value = false
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 7001

        private val _running = MutableStateFlow(false)

        /**
         * Whether the background connection runs now, in the foreground with its notification. It
         * turns false as soon as a stop is asked of Android, before the service ends.
         */
        val running: StateFlow<Boolean> = _running

        private val starts = Starts()

        /**
         * The one gate: a session is live, "Stay connected in the background" is on, and push does
         * not work for the live server ([pushCovers]). [atRestart] only for a sticky restart ([gate]).
         */
        fun wanted(c: AppContainer, atRestart: Boolean = false): Boolean {
            val repo = c.sessions.current.value ?: return false
            return gate(c.settings.value.backgroundConnection, pushCovers(c, repo), meKnown = repo.me.value != null, atRestart)
        }

        /**
         * The gate from its facts: the setting is on, and push does not cover the person ([covers]:
         * push works for the server and their Mattermost mobile push setting is not "none", one not
         * known yet counting as pushing). At a sticky restart ([atRestart]), which comes before
         * /users/me answers, push does not stop the connection while that setting is not known
         * ([meKnown] false): the watcher decides once it is.
         */
        fun gate(setting: Boolean, covers: Boolean, meKnown: Boolean, atRestart: Boolean): Boolean =
            setting && (!covers || (atRestart && !meKnown))

        /**
         * What the background connection should be, said again whenever push ([changes]), the
         * setting, the live session or its person's Mattermost mobile push setting changes.
         * Nothing is said while the live session's person is not known yet ([mobilePush] null):
         * the first word for a session comes once they are, even when the word said before it, for
         * another session, was the same: something else may have synced in between. No live session
         * says false.
         */
        @OptIn(ExperimentalCoroutinesApi::class)
        fun <R : Any> watch(
            changes: Flow<*>, setting: Flow<Boolean>, live: Flow<R?>,
            mobilePush: (R) -> Flow<String?>, covers: (R, String?) -> Boolean,
        ): Flow<Boolean> {
            val person: Flow<Pair<R?, String?>> = live.flatMapLatest { r -> if (r == null) flowOf(null to null) else mobilePush(r).map { r to it } }
            return combine(changes, setting, person) { _, on, (repo, push) ->
                when {
                    repo == null -> null to false
                    push == null -> null
                    else -> repo to gate(on, covers(repo, push), meKnown = true, atRestart = false)
                }
            }.filterNotNull().distinctUntilChanged { a, b -> a.first === b.first && a.second == b.second }.map { it.second }
        }

        /**
         * What [sync] does: [enabled] false, or no live session ([live]), stops; the gate at
         * [atRestart] false starts. While the only reason the gate says no is push that works
         * ([covers]) for a person whose Mattermost mobile push setting is not known yet
         * ([meKnown] false), with the setting on, it neither starts nor stops: the watcher decides
         * once that setting is known. Anything else stops.
         */
        fun move(enabled: Boolean, live: Boolean, setting: Boolean, covers: Boolean, meKnown: Boolean): Move = when {
            !enabled || !live -> Move.STOP
            gate(setting, covers, meKnown, atRestart = false) -> Move.START
            setting && covers && !meKnown -> Move.LEAVE
            else -> Move.STOP
        }

        /**
         * What [sync] does for a service it leaves as it is, or whose start Android refuses: while
         * it runs ([running]), [post] posts its notification again with the live server's [name],
         * under the id it runs with, which Android takes as the running service's notification,
         * not as a start. While it does not run, nothing is posted.
         */
        fun relabel(running: Boolean, name: String, post: (String) -> Unit) {
            if (running) post(name)
        }

        /**
         * [relabel] on the main thread, where the service starts and ends, with the live session
         * and [running] as they are there: the notification is built as [onStartCommand] builds
         * it.
         */
        private fun relabelOnMain(context: Context) {
            val c = context.container
            val post = Runnable {
                val repo = c.sessions.current.value ?: return@Runnable
                relabel(_running.value, repo.siteName) { name ->
                    runCatching {
                        context.getSystemService(NotificationManager::class.java)
                            ?.notify(NOTIFICATION_ID, c.notifier.connectionNotification(name))
                    }
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) post.run() else Handler(Looper.getMainLooper()).post(post)
        }

        /**
         * Push works for [repo]'s server as Settings shows it, and Mattermost pushes to the person
         * at all: then Matty does not stay connected in the background for it.
         */
        fun pushCovers(c: AppContainer, repo: ChatRepository): Boolean =
            c.push.worksFor(repo.server.id, repo.me.value?.notifyProps?.push)

        /**
         * Starts or stops the background connection, as [move] says. [enabled] false stops it;
         * true starts it while the gate says yes, leaves it as it is while push works and the
         * person's Mattermost mobile push setting is not known yet, and stops it otherwise. A stop
         * while a start of the service is to come or under way is left to that start ([Starts]).
         * A service left running, or one that runs when Android refuses a start, names the live
         * server in its notification ([relabel]).
         */
        fun sync(context: Context, enabled: Boolean) {
            val c = context.container
            val intent = Intent(context, ConnectionService::class.java)
            val repo = c.sessions.current.value
            starts.sync(
                move(
                    enabled, live = repo != null, setting = c.settings.value.backgroundConnection,
                    covers = repo != null && pushCovers(c, repo), meKnown = repo?.me?.value != null,
                ),
                // Refused while Matty is in the background: the next time it comes to the front tries
                // again, and a service that runs meanwhile names the live server ([relabel]).
                start = { context.startForegroundService(intent) },
                stop = { _running.value = false; context.stopService(intent) },
                relabel = { relabelOnMain(context) },
            )
        }

        /** Whether the "Background connection" channel may show its notification (the person did not turn it off). */
        fun notificationShown(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(Notifier.CH_CONNECTION)
                ?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** What [sync] does with the service: start it, stop it, or leave it as it is. */
    enum class Move { START, STOP, LEAVE }

    /**
     * Which stops [sync] passes on to Android. A stop is left to a run of [onStartCommand] while
     * one is to come ([startPending]) or is starting the app ([inOwnStart]); that run checks
     * [ConnectionService.wanted] after the app has started, so it sees what the stop saw, from
     * any thread. Stopping the service before its run brings the app down, and stopping it during
     * its run ends it once the run returns, whatever the run decided.
     */
    class Starts {
        /** A start asked of Android whose [onStartCommand] has not run yet. */
        @Volatile private var startPending = false

        /**
         * A run of [onStartCommand] is starting the app. A stop the app's own sync asks then is
         * decided by that run's checks instead.
         */
        @Volatile private var inOwnStart = false

        /**
         * [Move.START] asks Android for a start through [start]; [Move.STOP] stops through [stop],
         * unless a run decides; [Move.LEAVE] starts and stops nothing. [Move.LEAVE], and a start
         * Android refuses, ask [relabel] to name the live server on the notification of a service
         * that runs.
         */
        fun sync(move: Move, start: () -> Unit, stop: () -> Unit, relabel: () -> Unit) {
            when (move) {
                Move.START -> {
                    startPending = true
                    runCatching(start).onFailure { startPending = false; relabel() }
                }
                Move.STOP -> if (!startPending && !inOwnStart) stop()
                Move.LEAVE -> relabel()
            }
        }

        /** A run of [onStartCommand] starts the app through [startApp]; the run checks the gate after it. */
        fun <T> run(startApp: () -> T): T {
            inOwnStart = true
            startPending = false
            try {
                return startApp()
            } finally {
                inOwnStart = false
            }
        }
    }
}
