package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.PrompterConfig
import com.example.model.PrompterNetworkState
import com.example.model.PrompterSourceMode
import com.example.model.PrompterTextTone
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.BroadcastCyanDim
import com.example.ui.theme.CueAmber
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioHairlineSoft
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSubtle
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioRack
import com.example.ui.theme.StudioRackElevated
import kotlinx.coroutines.launch
import java.security.SecureRandom
import kotlin.math.roundToInt

/**
 * Fullscreen studio teleprompter reading dialog with live speed, reset, mirror, and play/pause controls.
 */
@Composable
fun PrompterFullscreenDialog(
    config: PrompterConfig,
    networkState: PrompterNetworkState,
    onUpdateConfig: (PrompterConfig) -> Unit,
    onAdvanceQueue: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val queue = networkState.messages
    val displayedText = if (config.sourceMode == PrompterSourceMode.LOCAL) {
        config.localText
    } else {
        networkState.receivedText
    }
    var isScrolling by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val headId = queue.firstOrNull()?.id ?: -1L
    var firstItemHeightPx by remember(headId) { mutableIntStateOf(0) }
    var lastPoppedHeadId by remember { mutableStateOf(-1L) }

    LaunchedEffect(scrollState.value, firstItemHeightPx, queue.size, headId, config.sourceMode) {
        if (config.sourceMode == PrompterSourceMode.NETWORK &&
            queue.size > 1 &&
            firstItemHeightPx > 0 &&
            headId != lastPoppedHeadId &&
            scrollState.value >= firstItemHeightPx
        ) {
            val offsetToTrim = firstItemHeightPx
            lastPoppedHeadId = headId
            onAdvanceQueue()
            scrollState.scrollTo((scrollState.value - offsetToTrim).coerceAtLeast(0))
        }
    }

    LaunchedEffect(isScrolling, config.scrollSpeedPxPerSec, displayedText.isNotBlank()) {
        if (!isScrolling || config.scrollSpeedPxPerSec <= 0f || displayedText.isBlank()) return@LaunchedEffect
        var lastNanos = 0L
        var carry = 0f
        while (isScrolling) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = (frameNanos - lastNanos) / 1_000_000_000f
                    val deltaPx = with(density) { config.scrollSpeedPxPerSec.dp.toPx() * dt } + carry
                    val intDelta = deltaPx.toInt()
                    carry = deltaPx - intDelta
                    if (intDelta > 0) {
                        val next = (scrollState.value + intDelta).coerceAtMost(scrollState.maxValue)
                        scrollState.dispatchRawDelta(intDelta.toFloat())
                        if (next >= scrollState.maxValue && scrollState.maxValue > 0 && queue.size <= 1) {
                            isScrolling = false
                        }
                    }
                }
                lastNanos = frameNanos
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            color = StudioObsidian
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(StudioRack)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("prompter_fs_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Fermer le plein écran",
                            tint = StudioInk
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Prompteur plein écran",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioInk
                        )
                        Text(
                            text = "${config.sourceMode.label} · ${config.fontSizeSp.toInt()} sp · ${config.scrollSpeedPxPerSec.roundToInt()} dp/s",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioInkMuted
                        )
                    }
                    IconButton(
                        onClick = { onUpdateConfig(config.copy(mirrorHorizontal = !config.mirrorHorizontal)) },
                        modifier = Modifier.testTag("prompter_fs_mirror_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Flip,
                            contentDescription = "Inverser en miroir",
                            tint = if (config.mirrorHorizontal) BroadcastCyan else StudioInkMuted
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("prompter_fs_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = "Paramètres",
                            tint = BroadcastCyan
                        )
                    }
                }

                // Reading canvas
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (config.showReadingGuide) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .align(Alignment.Center)
                                .background(BroadcastCyan.copy(alpha = 0.08f))
                        ) {
                            HorizontalDivider(
                                color = BroadcastCyan.copy(alpha = 0.4f),
                                modifier = Modifier.align(Alignment.TopCenter)
                            )
                            HorizontalDivider(
                                color = BroadcastCyan.copy(alpha = 0.4f),
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .graphicsLayer {
                                scaleX = if (config.mirrorHorizontal) -1f else 1f
                            }
                            .padding(horizontal = 24.dp, vertical = 140.dp)
                    ) {
                        if (displayedText.isBlank()) {
                            Text(
                                text = "Aucun texte à afficher pour le moment.",
                                style = MaterialTheme.typography.titleMedium,
                                color = StudioInkSubtle,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else if (config.sourceMode == PrompterSourceMode.NETWORK && queue.isNotEmpty()) {
                            queue.forEachIndexed { idx, item ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (idx == 0) {
                                                Modifier.onSizeChanged { sz -> firstItemHeightPx = sz.height }
                                            } else Modifier
                                        )
                                ) {
                                    if (idx > 0) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 24.dp, bottom = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            HorizontalDivider(
                                                color = BroadcastCyan.copy(alpha = 0.45f),
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = "À SUIVRE · ${item.receivedAt}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = BroadcastCyan
                                            )
                                            HorizontalDivider(
                                                color = BroadcastCyan.copy(alpha = 0.45f),
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    Text(
                                        text = item.text,
                                        color = if (idx == 0) prompterToneColor(config.textTone) else prompterToneColor(config.textTone).copy(alpha = 0.82f),
                                        fontSize = config.fontSizeSp.sp,
                                        lineHeight = (config.fontSizeSp * config.lineHeightMultiplier).sp,
                                        textAlign = if (config.alignCenter) TextAlign.Center else TextAlign.Start,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(160.dp))
                        } else {
                            Text(
                                text = displayedText,
                                color = prompterToneColor(config.textTone),
                                fontSize = config.fontSizeSp.sp,
                                lineHeight = (config.fontSizeSp * config.lineHeightMultiplier).sp,
                                textAlign = if (config.alignCenter) TextAlign.Center else TextAlign.Start,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                // Bottom control strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(StudioRack)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            isScrolling = false
                            scope.launch { scrollState.scrollTo(0) }
                        },
                        border = BorderStroke(1.dp, StudioHairline),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.RestartAlt, contentDescription = null, tint = StudioInk, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Début", color = StudioInk)
                    }
                    if (config.sourceMode == PrompterSourceMode.NETWORK && queue.size > 1) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    onAdvanceQueue()
                                    scrollState.scrollTo(0)
                                }
                            },
                            border = BorderStroke(1.dp, BroadcastCyan.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("prompter_fs_next_button")
                        ) {
                            Icon(Icons.Filled.SkipNext, contentDescription = "Message suivant", tint = BroadcastCyan, modifier = Modifier.size(18.dp))
                        }
                    }
                    Button(
                        onClick = { isScrolling = !isScrolling },
                        enabled = displayedText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isScrolling) CueAmber else SignalEmerald,
                            contentColor = StudioObsidian
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("prompter_fs_play_pause_button")
                    ) {
                        Icon(
                            imageVector = if (isScrolling) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isScrolling) "Pause" else "Défiler")
                    }
                    OutlinedButton(
                        onClick = {
                            val next = (config.scrollSpeedPxPerSec + 10f).let { if (it > 140f) 10f else it }
                            onUpdateConfig(config.copy(scrollSpeedPxPerSec = next))
                        },
                        border = BorderStroke(1.dp, StudioHairline),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("${config.scrollSpeedPxPerSec.roundToInt()} dp/s", color = BroadcastCyan)
                    }
                }
            }
        }
    }
}

/**
 * Configuration dialog for the optional teleprompter (source selection, text/URL editing,
 * local Wi-Fi push endpoint, and display parameters).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrompterSettingsDialog(
    config: PrompterConfig,
    networkState: PrompterNetworkState,
    localPushEndpoint: String?,
    onSave: (PrompterConfig) -> Unit,
    onRefreshNetwork: (String) -> Unit,
    onNotify: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current

    var enabled by remember(config.enabled) { mutableStateOf(config.enabled) }
    var sourceMode by remember(config.sourceMode) { mutableStateOf(config.sourceMode) }
    var localText by remember(config.localText) { mutableStateOf(config.localText) }
    var networkUrl by remember(config.networkUrl) { mutableStateOf(config.networkUrl) }
    var pollSeconds by remember(config.networkPollSeconds) { mutableIntStateOf(config.networkPollSeconds) }
    var fontSizeSp by remember(config.fontSizeSp) { mutableFloatStateOf(config.fontSizeSp) }
    var speed by remember(config.scrollSpeedPxPerSec) { mutableFloatStateOf(config.scrollSpeedPxPerSec) }
    var lineMult by remember(config.lineHeightMultiplier) { mutableFloatStateOf(config.lineHeightMultiplier) }
    var mirror by remember(config.mirrorHorizontal) { mutableStateOf(config.mirrorHorizontal) }
    var showGuide by remember(config.showReadingGuide) { mutableStateOf(config.showReadingGuide) }
    var alignCenter by remember(config.alignCenter) { mutableStateOf(config.alignCenter) }
    var textTone by remember(config.textTone) { mutableStateOf(config.textTone) }
    var requireAuth by remember(config.requireAuth) { mutableStateOf(config.requireAuth) }
    var authToken by remember(config.authToken) { mutableStateOf(config.authToken) }
    var showToken by remember { mutableStateOf(false) }

    val buildDraft = {
        PrompterConfig(
            enabled = enabled,
            sourceMode = sourceMode,
            localText = localText,
            networkUrl = networkUrl.trim(),
            networkPollSeconds = pollSeconds,
            fontSizeSp = fontSizeSp,
            scrollSpeedPxPerSec = speed,
            lineHeightMultiplier = lineMult,
            mirrorHorizontal = mirror,
            showReadingGuide = showGuide,
            alignCenter = alignCenter,
            textTone = textTone,
            requireAuth = requireAuth,
            authToken = authToken.trim()
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            shape = RoundedCornerShape(24.dp),
            color = StudioRack,
            border = BorderStroke(1.dp, StudioHairline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Filled.Subtitles, contentDescription = null, tint = BroadcastCyan, modifier = Modifier.size(22.dp))
                    Text(
                        text = "Paramètres du prompteur",
                        style = MaterialTheme.typography.titleLarge,
                        color = StudioInk,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Fermer", tint = StudioInkMuted)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Afficher le prompteur dans le Studio", style = MaterialTheme.typography.bodyMedium, color = StudioInk, modifier = Modifier.weight(1f))
                        Switch(
                            checked = enabled,
                            onCheckedChange = { enabled = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = StudioObsidian,
                                checkedTrackColor = BroadcastCyan,
                                uncheckedTrackColor = StudioRackElevated
                            )
                        )
                    }

                    Text("Source du texte", style = MaterialTheme.typography.labelMedium, color = StudioInkMuted)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrompterSourceMode.entries.forEach { mode ->
                            val selected = mode == sourceMode
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) BroadcastCyanDim else StudioRackElevated,
                                border = BorderStroke(1.dp, if (selected) BroadcastCyan else StudioHairline),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { sourceMode = mode }
                                    .testTag("prompter_source_${mode.name.lowercase()}")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) BroadcastCyan else StudioInkMuted
                                    )
                                }
                            }
                        }
                    }

                    if (sourceMode == PrompterSourceMode.LOCAL) {
                        OutlinedTextField(
                            value = localText,
                            onValueChange = { localText = it },
                            label = { Text("Texte préparé en amont") },
                            placeholder = { Text("Écrivez ou collez votre conducteur / script d'antenne…") },
                            minLines = 5,
                            maxLines = 10,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BroadcastCyan,
                                unfocusedBorderColor = StudioHairline,
                                focusedLabelColor = BroadcastCyan,
                                unfocusedLabelColor = StudioInkMuted,
                                focusedTextColor = StudioInk,
                                unfocusedTextColor = StudioInk,
                                cursorColor = BroadcastCyan
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("prompter_local_text_input")
                        )
                        if (localText.isNotEmpty()) {
                            TextButton(
                                onClick = { localText = "" },
                                modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)
                            ) {
                                Text("Effacer le texte", color = StudioInkMuted)
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = networkUrl,
                            onValueChange = { networkUrl = it },
                            label = { Text("URL source (texte brut ou JSON)") },
                            placeholder = { Text("https://exemple.fr/script.txt") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BroadcastCyan,
                                unfocusedBorderColor = StudioHairline,
                                focusedLabelColor = BroadcastCyan,
                                unfocusedLabelColor = StudioInkMuted,
                                focusedTextColor = StudioInk,
                                unfocusedTextColor = StudioInk,
                                cursorColor = BroadcastCyan
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("prompter_network_url_input")
                        )

                        Text("Actualisation automatique", style = MaterialTheme.typography.labelSmall, color = StudioInkMuted)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(0 to "Manuel", 5 to "5 s", 10 to "10 s", 30 to "30 s", 60 to "60 s").forEach { (sec, label) ->
                                val selected = pollSeconds == sec
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = if (selected) BroadcastCyanDim else StudioRackElevated,
                                    border = BorderStroke(1.dp, if (selected) BroadcastCyan else StudioHairline),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(99.dp))
                                        .clickable { pollSeconds = sec }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(label, style = MaterialTheme.typography.labelSmall, color = if (selected) BroadcastCyan else StudioInkMuted)
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = { onRefreshNetwork(networkUrl.trim()) },
                            enabled = networkUrl.isNotBlank() && !networkState.isFetching,
                            border = BorderStroke(1.dp, BroadcastCyan.copy(alpha = 0.7f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("prompter_test_fetch_button")
                        ) {
                            if (networkState.isFetching) {
                                CircularProgressIndicator(color = BroadcastCyan, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            } else {
                                Icon(Icons.Filled.Refresh, contentDescription = null, tint = BroadcastCyan, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Charger maintenant", color = BroadcastCyan)
                        }

                        if (!localPushEndpoint.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = StudioRackElevated,
                                border = BorderStroke(1.dp, StudioHairlineSoft),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Réception directe Wi-Fi (POST/PUT)", style = MaterialTheme.typography.labelSmall, color = SignalEmerald)
                                        Text(localPushEndpoint, style = MaterialTheme.typography.bodySmall, color = StudioInk)
                                    }
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(localPushEndpoint))
                                            onNotify("Adresse /prompter copiée")
                                        }
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = "Copier l'endpoint", tint = SignalEmerald, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = StudioHairlineSoft)
                    Text("Affichage & défilement", style = MaterialTheme.typography.labelMedium, color = StudioInkMuted)

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Taille du texte", style = MaterialTheme.typography.bodyMedium, color = StudioInk)
                            Text("${fontSizeSp.roundToInt()} sp", style = MaterialTheme.typography.labelMedium, color = BroadcastCyan)
                        }
                        Slider(
                            value = fontSizeSp,
                            onValueChange = { fontSizeSp = it },
                            valueRange = 14f..42f,
                            colors = SliderDefaults.colors(thumbColor = BroadcastCyan, activeTrackColor = BroadcastCyan, inactiveTrackColor = StudioHairline)
                        )
                    }

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Vitesse de défilement", style = MaterialTheme.typography.bodyMedium, color = StudioInk)
                            Text("${speed.roundToInt()} dp/s", style = MaterialTheme.typography.labelMedium, color = BroadcastCyan)
                        }
                        Slider(
                            value = speed,
                            onValueChange = { speed = it },
                            valueRange = 0f..140f,
                            colors = SliderDefaults.colors(thumbColor = BroadcastCyan, activeTrackColor = BroadcastCyan, inactiveTrackColor = StudioHairline)
                        )
                    }

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Interligne", style = MaterialTheme.typography.bodyMedium, color = StudioInk)
                            Text(String.format(java.util.Locale.getDefault(), "%.2f×", lineMult), style = MaterialTheme.typography.labelMedium, color = BroadcastCyan)
                        }
                        Slider(
                            value = lineMult,
                            onValueChange = { lineMult = it },
                            valueRange = 1.15f..2.0f,
                            colors = SliderDefaults.colors(thumbColor = BroadcastCyan, activeTrackColor = BroadcastCyan, inactiveTrackColor = StudioHairline)
                        )
                    }

                    Text("Couleur du texte", style = MaterialTheme.typography.labelSmall, color = StudioInkMuted)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrompterTextTone.entries.forEach { tone ->
                            val selected = tone == textTone
                            val toneCol = prompterToneColor(tone)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) StudioRackElevated else StudioObsidian,
                                border = BorderStroke(1.dp, if (selected) toneCol else StudioHairline),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { textTone = tone }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(tone.label, style = MaterialTheme.typography.labelSmall, color = toneCol)
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Mode miroir horizontal", style = MaterialTheme.typography.bodyMedium, color = StudioInk, modifier = Modifier.weight(1f))
                        Switch(
                            checked = mirror,
                            onCheckedChange = { mirror = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = StudioObsidian, checkedTrackColor = BroadcastCyan, uncheckedTrackColor = StudioRackElevated)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Guide de lecture central", style = MaterialTheme.typography.bodyMedium, color = StudioInk, modifier = Modifier.weight(1f))
                        Switch(
                            checked = showGuide,
                            onCheckedChange = { showGuide = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = StudioObsidian, checkedTrackColor = BroadcastCyan, uncheckedTrackColor = StudioRackElevated)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Centrer le texte", style = MaterialTheme.typography.bodyMedium, color = StudioInk, modifier = Modifier.weight(1f))
                        Switch(
                            checked = alignCenter,
                            onCheckedChange = { alignCenter = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = StudioObsidian, checkedTrackColor = BroadcastCyan, uncheckedTrackColor = StudioRackElevated)
                        )
                    }

                    HorizontalDivider(color = StudioHairlineSoft)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = if (requireAuth) SignalEmerald else StudioInkMuted,
                            modifier = Modifier.size(16.dp)
                        )
                        Text("Sécurité du prompteur", style = MaterialTheme.typography.labelMedium, color = StudioInkMuted)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Sécuriser le prompteur (code / jeton)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioInk,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = requireAuth,
                            onCheckedChange = { enabledAuth ->
                                requireAuth = enabledAuth
                                if (enabledAuth && authToken.isBlank()) {
                                    authToken = generatePrompterToken()
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = StudioObsidian,
                                checkedTrackColor = SignalEmerald,
                                uncheckedTrackColor = StudioRackElevated
                            ),
                            modifier = Modifier.testTag("prompter_auth_switch")
                        )
                    }
                    if (requireAuth) {
                        OutlinedTextField(
                            value = authToken,
                            onValueChange = { authToken = it },
                            label = { Text("Code / jeton d'accès") },
                            placeholder = { Text("Ex. k9P2mX7qL4nR") },
                            singleLine = true,
                            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(
                                    onClick = { showToken = !showToken },
                                    modifier = Modifier.testTag("prompter_token_visibility_button")
                                ) {
                                    Icon(
                                        imageVector = if (showToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = if (showToken) "Masquer le jeton" else "Afficher le jeton",
                                        tint = StudioInkMuted
                                    )
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = SignalEmerald,
                                unfocusedBorderColor = StudioHairline,
                                focusedLabelColor = SignalEmerald,
                                unfocusedLabelColor = StudioInkMuted,
                                focusedTextColor = StudioInk,
                                unfocusedTextColor = StudioInk,
                                cursorColor = SignalEmerald
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("prompter_auth_token_input")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    authToken = generatePrompterToken()
                                    showToken = true
                                    onNotify("Nouveau jeton généré")
                                },
                                border = BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("prompter_generate_token_button")
                            ) {
                                Text("Générer", color = SignalEmerald)
                            }
                            if (authToken.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(authToken.trim()))
                                        onNotify("Jeton prompteur copié")
                                    },
                                    border = BorderStroke(1.dp, StudioHairline),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("prompter_copy_token_button")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = StudioInk, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Copier", color = StudioInk)
                                }
                            }
                        }
                        Text(
                            text = "Protège /prompter et /promter indépendamment du flux audio /stream. Le jeton est chiffré via Android Keystore.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioInkSubtle
                        )
                    }
                    if (!requireAuth || authToken.isBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CueAmber.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, CueAmber.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("prompter_settings_unsecured_warning")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.LockOpen,
                                    contentDescription = null,
                                    tint = CueAmber,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Sans mot de passe, toute personne sur votre Wi-Fi local peut lire et envoyer du texte sur /prompter et /promter tant que le serveur local tourne.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CueAmber
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        border = BorderStroke(1.dp, StudioHairline),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("Annuler", color = StudioInkMuted)
                    }
                    Button(
                        onClick = {
                            onSave(buildDraft())
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BroadcastCyan,
                            contentColor = StudioObsidian
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("prompter_save_settings_button")
                    ) {
                        Text("Enregistrer")
                    }
                }
            }
        }
    }
}

private fun generatePrompterToken(length: Int = 12): String {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    val rng = SecureRandom()
    return buildString(length) {
        repeat(length) {
            append(alphabet[rng.nextInt(alphabet.length)])
        }
    }
}
