package ceo.villa.matty.ui.chat

import android.graphics.ImageDecoder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import ceo.villa.matty.data.net.NoStill
import ceo.villa.matty.data.net.PictureLimits
import ceo.villa.matty.ui.LocalRepo
import coil3.network.HttpException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import java.io.IOException

/**
 * A picture that didn't come is asked for again once the connection to the server is back: one drawn
 * without a network would stay empty for as long as it is on the screen. Once for each time the
 * connection comes up ([cameUp]), and only a picture that failed waits for it.
 */
internal class PictureTries(private val cameUp: StateFlow<Int>) {
    /** Goes up with each new try: what draws the picture starts anew with it. */
    var round by mutableIntStateOf(0)
        private set
    var failed by mutableStateOf(false)
        private set
    /** Whether it is worth asking for again. */
    var waits by mutableStateOf(false)
        private set
    private var asked = cameUp.value

    fun failed(why: Throwable) {
        failed = true
        waits = mayComeYet(why)
    }

    /** Returns when it is asked for again: at once where the connection came up while the picture was still awaited. */
    suspend fun again() {
        asked = cameUp.first { it > asked }
        failed = false
        waits = false
        round++
    }

    companion object {
        /** Whether what failed for [why] may come another time: not what the server refused or doesn't have, nor what is no picture, a broken or too large one, or a video without a still. */
        fun mayComeYet(why: Throwable): Boolean = when (why) {
            // An IOException too, but not of the network: that of Android's own decoder, which draws what moves.
            is PictureLimits.TooLarge, is NoStill, is ImageDecoder.DecodeException -> false
            is HttpException -> why.response.code >= 500
            else -> why is IOException
        }
    }
}

/** The tries of the picture [of] the message on screen. */
@Composable
internal fun rememberPictureTries(of: String): PictureTries {
    val cameUp = LocalRepo.current.socket.cameUp
    val tries = remember(of, cameUp) { PictureTries(cameUp) }
    if (tries.waits) LaunchedEffect(tries, tries.round) { tries.again() }
    return tries
}
