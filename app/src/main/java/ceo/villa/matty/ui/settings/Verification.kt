package ceo.villa.matty.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material.icons.outlined.QuestionMark
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.BuildConfig
import ceo.villa.matty.container
import ceo.villa.matty.plugins.PluginCheck
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.theme.MattyColors
import ceo.villa.matty.ui.theme.MonoStyle
import ceo.villa.matty.verify.SelfCheck
import ceo.villa.matty.verify.SelfVerdict
import ceo.villa.matty.verify.SigningKey
import ceo.villa.matty.verify.fingerprintLines
import ceo.villa.matty.verify.selfTitle
import ceo.villa.matty.verify.selfWords
import ceo.villa.matty.verify.signingKeys
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Settings, Verification: what this copy of Matty says of itself, under a seal; what the server's
 * plugins found when they checked, a row each; and the certificates Android names for this copy,
 * to compare with the published ones. The seal and the rows only draw what the checks say: green
 * is kept for what was checked and holds.
 */
@Composable
internal fun Verification(nav: Navigator) {
    SectionLabel("Verification")
    Checks(nav)
}

/** The same card on a page of its own, which [MiniVerification] opens. */
@Composable
fun VerificationScreen(nav: Navigator) {
    Column(Modifier.fillMaxSize().background(Matty.colors.background).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        FloatingTopBar("Verification", onBack = { nav.pop() })
        Column(Modifier.padding(16.dp)) { Checks(nav) }
    }
}

@Composable
private fun Checks(nav: Navigator) {
    val ctx = LocalContext.current
    val self by SelfCheck.verdict.collectAsState()
    val plugins by ctx.container.plugins.active.collectAsState()
    VerificationCard(
        self = self,
        // Read before the verdict is said, so it is there with it.
        keys = remember(self) { signingKeys(SelfCheck.record, BuildConfig.DEBUG) },
        packageName = ctx.packageName,
        checks = plugins.flatMap { it.checks() },
        onCheck = if (plugins.isEmpty()) null else ({ plugins.forEach { it.checkAgain() } }),
        onCompare = { nav.openUrl(BuildConfig.REPO_URL.trimEnd('/') + "#verify") },
    )
}

@Composable
internal fun VerificationCard(
    self: SelfVerdict?, keys: List<SigningKey>, packageName: String, checks: List<PluginCheck>,
    onCheck: (() -> Unit)?, onCompare: () -> Unit,
) {
    val c = Matty.colors
    val seal = sealOf(self, c)
    MattyCard(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        Row(
            Modifier.fillMaxWidth().clipToBounds().guilloche(seal.line, 20.dp, SEAL).padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 18.dp).semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Seal(seal, SEAL)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(selfTitle(self), style = MaterialTheme.typography.titleMedium, color = seal.title)
                Text("Matty ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
                Text(selfWords(self), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (checks.isNotEmpty()) {
            HorizontalDivider(color = c.divider)
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                checks.forEach { CheckRow(it) }
            }
        }
        if (keys.isNotEmpty()) {
            HorizontalDivider(color = c.divider)
            Certificates(keys, packageName, onCompare)
        }
        if (onCheck != null) {
            HorizontalDivider(color = c.divider)
            CheckAgain(onCheck)
        }
    }
}

/**
 * The card in small, for a plugin's own menu: the seal with the app's verdict, and a mark for each
 * of that plugin's [checks]. What was found is said in words only where it is not as it should be;
 * the rest, and all of it, is on the page a tap opens ([onOpen]).
 */
@Composable
fun MiniVerification(checks: List<PluginCheck>, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val self by SelfCheck.verdict.collectAsState()
    val c = Matty.colors
    val seal = sealOf(self, c)
    Column(
        modifier.clip(Matty.FieldShape).background(c.card).clickable(onClickLabel = "Show the checks", role = Role.Button, onClick = onOpen)
            // A mark can't be heard: read out, the card says what each check found.
            .clearAndSetSemantics { contentDescription = miniWords(self, BuildConfig.VERSION_NAME, checks) },
    ) {
        Row(
            Modifier.fillMaxWidth().clipToBounds().guilloche(seal.line, 12.dp, MINI_SEAL).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Seal(seal, MINI_SEAL)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(selfTitle(self), style = MaterialTheme.typography.titleSmall, color = seal.title)
                Text("Matty ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
        }
        if (checks.isNotEmpty()) {
            HorizontalDivider(color = c.divider)
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    checks.forEach { check ->
                        val (icon, tint) = markOf(check, c)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(check.title, style = MaterialTheme.typography.labelMedium, color = c.text)
                        }
                    }
                }
                checks.filter { it.warning }.forEach {
                    Text(it.text, style = MaterialTheme.typography.bodySmall, color = c.dnd, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The small card, read out: the app's verdict and [version], and what each of [checks] found. */
internal fun miniWords(self: SelfVerdict?, version: String, checks: List<PluginCheck>): String =
    (listOf(selfTitle(self), "Matty $version") + checks.map { "${it.title}: ${it.text.trimEnd('.')}" }).joinToString()

/** How the seal is drawn for a verdict: its fill, the mark on it, and the lines behind it. */
private class SealLook(val fill: Color, val mark: Color, val icon: ImageVector, val line: Color, val title: Color)

private fun sealOf(self: SelfVerdict?, c: MattyColors): SealLook = when (self) {
    SelfVerdict.Official -> SealLook(c.join, c.onStatus, Icons.Outlined.Check, c.online, c.title)
    SelfVerdict.NotOfficial -> SealLook(c.dnd, c.onStatus, Icons.Outlined.PriorityHigh, c.dnd, c.dnd)
    SelfVerdict.Unreadable -> SealLook(c.selected, c.icon, Icons.Outlined.QuestionMark, c.textTertiary, c.dnd)
    SelfVerdict.Development -> SealLook(c.selected, c.icon, Icons.Outlined.Build, c.textTertiary, c.title)
    null -> SealLook(c.selected, c.icon, Icons.Outlined.HourglassEmpty, c.textTertiary, c.title)
}

/** A notary's seal: a scalloped edge, a thin ring inside it, and the verdict's mark. The words beside it say what it means. */
@Composable
private fun Seal(look: SealLook, size: Dp) {
    val fill by animateColorAsState(look.fill, label = "seal")
    val shape = MaterialShapes.Cookie12Sided.toShape()
    Box(Modifier.size(size).clip(shape).background(fill), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size * (52f / 68)).border(1.dp, look.mark.copy(alpha = 0.55f), CircleShape))
        Icon(look.icon, null, tint = look.mark, modifier = Modifier.size(size * (30f / 68)))
    }
}

private val SEAL = 68.dp
private val MINI_SEAL = 40.dp

/** A check's mark and its colour: whether it holds, isn't as it should be, or isn't known yet. */
private fun markOf(check: PluginCheck, c: MattyColors): Pair<ImageVector, Color> = when {
    check.passed -> Icons.Filled.CheckCircle to (if (c.isDark) c.online else c.join)
    check.warning -> Icons.Filled.Error to c.dnd
    else -> Icons.Outlined.Schedule to c.textSecondary
}

/** One check: whether it holds, what was checked, and what was found. */
@Composable
private fun CheckRow(check: PluginCheck) {
    val c = Matty.colors
    val (icon, tint) = markOf(check, c)
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Icon(icon, null, tint = tint, modifier = Modifier.padding(top = 1.dp).size(22.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            if (check.title.isNotEmpty()) Text(check.title, style = MaterialTheme.typography.bodyLarge, color = c.text)
            Text(check.text, style = MaterialTheme.typography.bodySmall, color = if (check.warning) c.dnd else c.textSecondary)
        }
    }
}

/** The certificates Android names for this copy, folded away until asked for, and where to compare them. */
@Composable
private fun Certificates(keys: List<SigningKey>, packageName: String, onCompare: () -> Unit) {
    val c = Matty.colors
    var open by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "certificates")
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
            .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Fingerprint, null, tint = c.icon, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text("Certificate fingerprints", style = MaterialTheme.typography.bodyLarge, color = c.text, modifier = Modifier.weight(1f))
        Icon(Icons.Outlined.ExpandMore, null, tint = c.textSecondary, modifier = Modifier.rotate(turn))
    }
    AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Column(Modifier.padding(bottom = 8.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(Matty.FieldShape).background(c.codeBg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Print("Package", packageName)
                keys.forEach { Print("${it.name} · SHA-256", fingerprintLines(it.sha256)) }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                ActionRow(Icons.AutoMirrored.Outlined.OpenInNew, "Check it yourself",
                    "A copy can say anything of itself. Compare these with the ones Matty's page publishes, or use AppVerifier BG", onClick = onCompare)
            }
        }
    }
}

@Composable
private fun Print(label: String, value: String) {
    val c = Matty.colors
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
        // Where large text leaves no room for a whole line it breaks after a colon or a dot (a zero-width
        // space), and it reads from the left in every language.
        Text(value.replace(Regex("[:.]"), "$0\u200B"), style = MonoStyle.copy(fontSize = 13.sp, lineHeight = 19.sp, textDirection = TextDirection.Ltr),
            color = c.text, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * "Check again": one try a tap. The rows above say what comes of it as it comes; the button rests
 * a moment meanwhile, so a second tap doesn't start the try over.
 */
@Composable
private fun CheckAgain(onCheck: () -> Unit) {
    var checking by remember { mutableStateOf(false) }
    if (checking) LaunchedEffect(Unit) { delay(CHECK_REST_MS); checking = false }
    PillButton(if (checking) "Checking…" else "Check again", Modifier.fillMaxWidth().padding(16.dp), enabled = !checking) { checking = true; onCheck() }
}

private const val CHECK_REST_MS = 3_000L

/**
 * The fine interlaced lines of a certificate or a banknote, round the seal ([start] from the edge,
 * [seal] across) and fading out from it: rings that wave [WAVES] times on the way round, each a
 * step behind the one before.
 */
private fun Modifier.guilloche(color: Color, start: Dp, seal: Dp): Modifier = drawWithCache {
    val scale = seal / SEAL
    val middle = Offset((start + seal / 2).toPx().let { if (layoutDirection == LayoutDirection.Rtl) size.width - it else it }, size.height / 2)
    val path = Path()
    for (ring in 0 until RINGS) {
        val radius = (30 + ring * 9).dp.toPx() * scale
        val wave = (7 + ring * 1.2f).dp.toPx() * scale
        for (step in 0..POINTS) {
            val at = step * 2 * PI.toFloat() / POINTS
            val r = radius + wave * sin(WAVES * at + ring * PI.toFloat() / 2)
            val x = middle.x + r * cos(at)
            val y = middle.y + r * sin(at)
            if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }
    val brush = Brush.radialGradient(0f to color.copy(alpha = 0.45f), 1f to color.copy(alpha = 0f), center = middle, radius = (30 + RINGS * 9).dp.toPx() * scale)
    val stroke = Stroke(0.75.dp.toPx())
    onDrawBehind { drawPath(path, brush, style = stroke) }
}

private const val RINGS = 15
private const val WAVES = 12
private const val POINTS = 288
