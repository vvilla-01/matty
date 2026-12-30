package ceo.villa.matty

import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.AutoClearFocusBehavior
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.SoundEffectOnInteraction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import ceo.villa.matty.ui.MattyRoot
import ceo.villa.matty.ui.StartWindow
import ceo.villa.matty.ui.lock.SecureWindow
import ceo.villa.matty.ui.startTheme
import ceo.villa.matty.ui.theme.MattyTheme
import ceo.villa.matty.ui.theme.isDark
import ceo.villa.matty.ui.theme.styleSystemBars
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Intents (notification taps, shares, SSO callbacks) waiting for the UI to consume. */
    val pendingIntent = mutableStateOf<Intent?>(null)
    /** Android's start window, once it is handed over. */
    val startWindow = StartWindow()

    override fun onCreate(savedInstanceState: Bundle?) {
        // The app starts here (or in ConnectionService), never when a push starts the process.
        // A notification's tap starts with the server it came from, so the active one isn't
        // connected (and shown online) first. An activity made again is handed its old intent:
        // a tap that brought it back arrives in onNewIntent, and onResume starts the active one
        // otherwise; both come before anything is drawn.
        val asked = asksNow(intent.flags, madeAgain = savedInstanceState != null)
        if (savedInstanceState == null) container.sessions.ensureActive(if (asked) startServer(intent) else null)
        // From the first frame, in Matty's theme (the stored one), not the phone's.
        val systemDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        styleSystemBars(container.settings.state.value.theme.isDark(systemDark))
        super.onCreate(savedInstanceState)
        splashScreen.setOnExitAnimationListener(startWindow::handOver)
        // Recreated (after the process was killed): the screens aren't restored, so neither is
        // an orientation a full-screen stream asked for.
        if (savedInstanceState != null) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        // Volume keys control media (streams and clips), and the call's volume only while in voice.
        volumeControlStream = AudioManager.STREAM_MUSIC
        lifecycleScope.launch {
            ceo.villa.matty.plugins.villanet.VoiceSession.volumeStream.collect { volumeControlStream = it }
        }
        // A cold start is held to what the server on screen last required from the first frame,
        // before it has been asked again: out of captures, and behind its lock when it asks for one
        // (the lock is in memory only, so a new process starts locked).
        container.sessionStore.active?.policy?.let { p ->
            SecureWindow.server(this, secure = p.blocksCapture || p.asksUnlock, noRecentsPicture = p.asksUnlock)
        }
        // Away from the screen nothing is drawn, so the gate can't apply what a server starts to
        // require meanwhile (over the background connection): it is applied here, the same way,
        // so the app switcher's picture goes at once instead of when Matty is back. In front, the
        // gate has the last word.
        lifecycleScope.launch {
            container.sessions.current.collectLatest { repo ->
                repo?.policy?.collect { p ->
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        SecureWindow.server(this@MainActivity, secure = p.blocksCapture || p.asksUnlock, noRecentsPicture = p.asksUnlock)
                    }
                }
            }
        }
        // The launch intent is acted on once. An activity the system makes again after taking the
        // process is handed the same intent: its tap or share was dealt with before, and a share
        // that was waiting behind one server's lock must not land on the server shown now. Nor is it
        // acted on when Matty was closed since and is opened from the app switcher.
        if (asked) pendingIntent.value = intent
        setContent {
            val settings by container.settings.state.collectAsState()
            // For the next start: Android draws its start window before Matty can say anything.
            LaunchedEffect(settings.theme, settings.systemDim) { splashScreen.setSplashScreenTheme(startTheme(settings.theme, settings.systemDim)) }
            MattyTheme(settings.theme, settings.accent, settings.systemDim) {
                // Taps are silent, over a stream and in voice above all, whatever the phone's touch
                // sounds: Compose would click for each, on a message that does nothing too.
                SoundEffectOnInteraction(enabled = false) { MattyRoot(this) }
            }
        }
        // A mouse's click beside the message box leaves the cursor in it, as a finger's tap does.
        (findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as? ComposeView)?.autoClearFocusBehavior = AutoClearFocusBehavior.None
    }

    override fun onStart() {
        super.onStart()
        container.sessions.onScreen(true)
    }

    /** Stopped, loading ahead stops at once (the process counts as in the background only later). */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) container.sessions.onScreen(false)
    }

    /** A touch or key: Matty tells Mattermost the person is using it (at most once a minute). */
    override fun onUserInteraction() {
        super.onUserInteraction()
        container.sessions.onUserInteraction()
    }

    override fun onResume() {
        super.onResume()
        container.sessions.ensureActive()
        SecureWindow.reapply(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Nothing live yet (an activity made again): the tap's own server starts.
        container.sessions.ensureActive(startServer(intent))
        pendingIntent.value = intent
    }

    private fun startServer(intent: Intent): String? =
        startServer(intent.action, intent.getStringExtra(EXTRA_SERVER_ID), intent.getStringExtra(EXTRA_KEY), container.intentKey)

    companion object {
        const val ACTION_OPEN_CHANNEL = "ceo.villa.matty.OPEN_CHANNEL"
        /** The voice call's notification: the voice screen of the server [EXTRA_SERVER_ID] names. */
        const val ACTION_OPEN_VOICE = "ceo.villa.matty.OPEN_VOICE"
        /** On [ACTION_OPEN_VOICE]: the notification's Unmute, which unmutes once Matty is on screen. */
        const val EXTRA_UNMUTE = "ceo.villa.matty.UNMUTE"
        const val EXTRA_CHANNEL_ID = "channel_id"
        const val EXTRA_SERVER_ID = "server_id"
        /** [IntentKey]: an OPEN_CHANNEL without it is taken as the app simply being opened. */
        const val EXTRA_KEY = "ceo.villa.matty.KEY"

        /**
         * Whether the intent a new activity is handed, with these [flags], asks for something now. Not in an
         * activity [madeAgain], and not from the app switcher after Matty was closed: Android then hands over
         * the intent that first opened it, and a notification tapped long ago would open its conversation
         * again, in place of the one opened last.
         */
        fun asksNow(flags: Int, madeAgain: Boolean): Boolean = !madeAgain && flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

        /**
         * The server a launch intent asks to start with: only one of Matty's own notifications
         * ([IntentKey]) names one; anything else starts with the active server (null).
         */
        fun startServer(action: String?, serverId: String?, given: String?, key: String): String? =
            serverId?.takeIf { (action == ACTION_OPEN_CHANNEL || action == ACTION_OPEN_VOICE) && !IntentKey.ignored(action, given, key) }
    }
}
