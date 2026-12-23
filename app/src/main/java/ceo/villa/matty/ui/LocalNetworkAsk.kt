package ceo.villa.matty.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import ceo.villa.matty.container
import ceo.villa.matty.data.net.LocalNetwork
import ceo.villa.matty.plugins.villanet.voiceMicRefusedForGood

/** Set while the local network is refused for good (in "matty_device"): Android shows its question no more. Gone once it is found granted. */
private const val KEY_REFUSED = "local_network_refused_for_good"

/**
 * Asks Android for the local network when [LocalNetwork] has a question. Composed once, at the
 * root of the app, over the sign-in and every page. Refused for good, a button's question opens
 * Matty's page in Android's settings, the one place left to allow it.
 */
@Composable
fun LocalNetworkAsk() {
    val ctx = LocalContext.current
    val network = ctx.container.localNetwork
    val activity = LocalActivity.current
    val question by network.question.collectAsState()
    val prefs = remember { ctx.getSharedPreferences("matty_device", 0) }
    fun explains() = activity?.shouldShowRequestPermissionRationale(LocalNetwork.PERMISSION) == true
    // Kept while Matty's screen is made again behind the question.
    var explainedBefore by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val forGood = voiceMicRefusedForGood(granted, explainedBefore, explains(), prefs.getBoolean(KEY_REFUSED, false))
        prefs.edit().apply { if (forGood) putBoolean(KEY_REFUSED, true) else remove(KEY_REFUSED) }.apply()
        asked = false
        network.question.value?.let(network::answered)
    }
    // Granted, in the settings too: the refusal is over, and Android asks again should it ever take it back.
    val allowed by network.allowed.collectAsState()
    LaunchedEffect(allowed) { if (allowed && prefs.contains(KEY_REFUSED)) prefs.edit().remove(KEY_REFUSED).apply() }
    LaunchedEffect(question) {
        val q = question
        if (q == null) { asked = false; return@LaunchedEffect }
        // The question is up already, over the screen before this one: its answer comes here.
        if (asked) return@LaunchedEffect
        if (prefs.getBoolean(KEY_REFUSED, false) && !explains()) {
            if (q.tapped) openAppSettings(ctx)
            network.answered(q)
            return@LaunchedEffect
        }
        explainedBefore = explains()
        asked = true
        runCatching { ask.launch(LocalNetwork.PERMISSION) }.onFailure { network.answered(q) }
    }
}

/** Matty's page in Android's settings, where its permissions are. */
private fun openAppSettings(ctx: Context) {
    runCatching {
        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * [sentence], and what Android calls the permission: its question and its settings speak of nearby
 * devices, not of a network. In the phone's own words for it.
 */
@Composable
fun localNetworkWords(sentence: String): String {
    val ctx = LocalContext.current
    val name = remember {
        runCatching { ctx.packageManager.getPermissionGroupInfo(Manifest.permission_group.NEARBY_DEVICES, 0).loadLabel(ctx.packageManager).toString() }
            .getOrNull()?.ifBlank { null }
    }
    return if (name == null) sentence else "$sentence Android calls it “$name”."
}
