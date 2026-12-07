package com.waveflow.app.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vboard.app.models.ModelDownloadService
import com.vboard.app.models.PrivateModeDownloads
import com.vboard.core.model.ByteSize
import com.vboard.core.model.InstallError
import com.vboard.core.model.ModelCatalog
import com.vboard.core.model.NetworkState
import com.vboard.core.model.PackState
import com.vboard.core.model.PrivateMode
import com.vboard.core.model.PrivateModeBlocker
import com.vboard.core.model.PrivateModeBundle
import com.vboard.core.model.PrivateModeState
import com.waveflow.app.WaveFlowApp
import com.waveflow.app.overlay.FloatingPillService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class OfflineAiBundleUi(
    val bundle: PrivateModeBundle,
    val state: PrivateModeState,
    val packStates: Map<String, PackState>,
    val installedIds: Set<String>,
    val usableSpaceBytes: Long,
)

@Composable
internal fun rememberOfflineAiBundleUi(
    app: WaveFlowApp,
    refreshTick: Int = 0,
): OfflineAiBundleUi {
    val context = LocalContext.current
    val bundle = remember { PrivateModeDownloads.bundleFor("en") }
    val memoryStates by ModelDownloadService.states.collectAsState()
    val workDownloads by remember(context) {
        ModelDownloadService.observeDownloads(context)
    }.collectAsState(initial = ModelDownloadService.Downloads())

    var diskStates by remember { mutableStateOf<Map<String, PackState>>(emptyMap()) }
    var usableSpace by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(memoryStates, workDownloads, refreshTick) {
        val (freshDisk, freshSpace) = withContext(Dispatchers.IO) {
            val allPacks = ModelCatalog.packs + ModelCatalog.speakerPack
            val disk = allPacks.associate { it.id to app.voiceRuntime.packInstaller.stateOf(it) }
            val space = PrivateModeDownloads.usableSpaceBytes(app.voiceRuntime.modelStore)
            disk to space
        }
        diskStates = freshDisk
        usableSpace = freshSpace
    }

    val scheduledById = remember(workDownloads.scheduled) {
        workDownloads.scheduled.associateBy { it.packId }
    }
    val mergedPackStates = remember(diskStates, memoryStates, scheduledById, workDownloads.failures) {
        val allPacks = ModelCatalog.packs + ModelCatalog.speakerPack
        allPacks.associate { pack ->
            val disk = diskStates[pack.id] ?: PackState.NotInstalled
            val live = memoryStates[pack.id]
            val work = scheduledById[pack.id]
            val failure = workDownloads.failures[pack.id]
            val resolved = when {
                disk == PackState.Installed -> PackState.Installed
                live is PackState.Downloading || live == PackState.Verifying -> live
                work?.progress != null -> work.progress!!
                live is PackState.Failed && live.error != InstallError.CANCELLED -> live
                failure != null -> PackState.Failed(failure)
                else -> disk
            }
            pack.id to resolved
        }
    }

    val scheduledIds = remember(workDownloads.scheduled) {
        workDownloads.scheduled.mapTo(mutableSetOf()) { it.packId }
    }
    val waitingForNetworkIds = remember(workDownloads.scheduled) {
        workDownloads.scheduled.filter { it.waitingForNetwork }.mapTo(mutableSetOf()) { it.packId }
    }
    val resolvedBundleState = remember(
        bundle,
        mergedPackStates,
        scheduledIds,
        waitingForNetworkIds,
        usableSpace,
    ) {
        PrivateMode.resolve(
            bundle = bundle,
            packStates = mergedPackStates,
            scheduledPackIds = scheduledIds,
            waitingForNetworkPackIds = waitingForNetworkIds,
            usableSpaceBytes = usableSpace,
            googleVoicePreferred = false,
        )
    }
    val installedIds = remember(mergedPackStates) {
        mergedPackStates.filterValues { it == PackState.Installed }.keys
    }

    return OfflineAiBundleUi(
        bundle = bundle,
        state = resolvedBundleState,
        packStates = mergedPackStates,
        installedIds = installedIds,
        usableSpaceBytes = usableSpace ?: Long.MAX_VALUE,
    )
}

@Composable
internal fun OfflineAiBundleBanner(
    bundleUi: OfflineAiBundleUi,
    showWhenReady: Boolean,
    onRetry: (allowMetered: Boolean) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = bundleUi.state
    val visible = when (state) {
        is PrivateModeState.Downloading,
        PrivateModeState.Installing,
        is PrivateModeState.Queued,
        is PrivateModeState.Failed,
        -> true
        PrivateModeState.On -> showWhenReady
        else -> false
    }

    AnimatedVisibility(visible = visible, modifier = modifier) {
        val borderColor = when (state) {
            PrivateModeState.On -> WaveFlowColors.Success.copy(alpha = 0.45f)
            is PrivateModeState.Failed -> WaveFlowColors.Danger.copy(alpha = 0.5f)
            else -> WaveFlowColors.Primary.copy(alpha = 0.45f)
        }
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, borderColor),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (state) {
                    is PrivateModeState.Downloading -> {
                        val pct = (state.fraction * 100).toInt().coerceIn(0, 100)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                tint = WaveFlowColors.PrimaryBright,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Downloading Offline AI · $pct%",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WaveFlowColors.TextPrimary,
                                )
                                Text(
                                    text = "${ByteSize.format(state.bytesDone)} of ${ByteSize.format(state.bytesTotal)} · Voice + Text AI",
                                    fontSize = 12.sp,
                                    color = WaveFlowColors.TextSecondary,
                                )
                            }
                            IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel download",
                                    tint = WaveFlowColors.TextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = { state.fraction.toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = WaveFlowColors.Primary,
                            trackColor = WaveFlowColors.SurfaceElevated,
                        )
                    }

                    PrivateModeState.Installing -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = WaveFlowColors.PrimaryBright,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Verifying & unpacking Offline AI…",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WaveFlowColors.TextPrimary,
                                )
                                Text(
                                    text = "Almost ready — preparing Voice + Text AI",
                                    fontSize = 12.sp,
                                    color = WaveFlowColors.TextSecondary,
                                )
                            }
                        }
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = WaveFlowColors.Primary,
                            trackColor = WaveFlowColors.SurfaceElevated,
                        )
                    }

                    is PrivateModeState.Queued -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = WaveFlowColors.Warning,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (state.waitingForNetwork) "Waiting for Wi-Fi" else "Download paused — offline",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WaveFlowColors.TextPrimary,
                                )
                                Text(
                                    text = "Voice + Text AI will start automatically once connected.",
                                    fontSize = 12.sp,
                                    color = WaveFlowColors.TextSecondary,
                                )
                            }
                            if (state.waitingForNetwork) {
                                TextButton(onClick = { onRetry(true) }) {
                                    Text("Use Data", color = WaveFlowColors.Primary, fontSize = 12.sp)
                                }
                            }
                            IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel download",
                                    tint = WaveFlowColors.TextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    is PrivateModeState.Failed -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = WaveFlowColors.Danger,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when (state.error) {
                                        InstallError.INSUFFICIENT_STORAGE -> "Not enough free storage"
                                        InstallError.CHECKSUM_MISMATCH -> "Download verification failed"
                                        else -> "Offline AI download interrupted"
                                    },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WaveFlowColors.TextPrimary,
                                )
                                Text(
                                    text = "Tap Retry to resume from where it left off.",
                                    fontSize = 12.sp,
                                    color = WaveFlowColors.TextSecondary,
                                )
                            }
                            TextButton(onClick = { onRetry(true) }) {
                                Text("Retry", color = WaveFlowColors.Primary, fontWeight = FontWeight.SemiBold)
                            }
                            IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss",
                                    tint = WaveFlowColors.TextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    PrivateModeState.On -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = WaveFlowColors.Success,
                                modifier = Modifier.size(20.dp),
                            )
                            Column {
                                Text(
                                    text = "Offline Voice & Text AI ready",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WaveFlowColors.TextPrimary,
                                )
                                Text(
                                    text = "100% private on-device dictation and polish active.",
                                    fontSize = 12.sp,
                                    color = WaveFlowColors.TextSecondary,
                                )
                            }
                        }
                    }

                    else -> Unit
                }
            }
        }
    }
}

@Composable
internal fun SetupWizardScreen(
    app: WaveFlowApp,
    perms: PermissionStatus,
    bundleUi: OfflineAiBundleUi,
    onRequestMicPermission: () -> Unit,
    onRequestNotifPermission: () -> Unit,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableIntStateOf(0) }
    var showMeteredDialog by remember { mutableStateOf(false) }

    val startBundle: (Boolean) -> Unit = { allowMetered ->
        PrivateModeDownloads.start(
            context = context,
            installer = app.voiceRuntime.packInstaller,
            bundle = bundleUi.bundle,
            installedPackIds = bundleUi.installedIds,
            allowMetered = allowMetered,
        )
    }

    val cancelBundle: () -> Unit = {
        scope.launch(Dispatchers.IO) {
            PrivateModeDownloads.cancel(
                context = context,
                installer = app.voiceRuntime.packInstaller,
                bundle = bundleUi.bundle,
                installedPackIds = bundleUi.installedIds,
            )
        }
    }

    // If the user already has the full bundle installed or actively downloading, jump straight to permissions.
    LaunchedEffect(bundleUi.state) {
        if (step == 0 && (
            bundleUi.state == PrivateModeState.On ||
                bundleUi.state is PrivateModeState.Downloading ||
                bundleUi.state == PrivateModeState.Installing
            )
        ) {
            step = 1
        }
    }

    if (showMeteredDialog) {
        val downloadLabel = ByteSize.format(bundleUi.bundle.downloadBytes(bundleUi.installedIds))
        AlertDialog(
            onDismissRequest = { showMeteredDialog = false },
            containerColor = WaveFlowColors.Surface,
            titleContentColor = WaveFlowColors.TextPrimary,
            textContentColor = WaveFlowColors.TextSecondary,
            title = { Text("You're on mobile data", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Offline Voice & Text AI is $downloadLabel. Download now on mobile data, or queue it to start automatically on Wi-Fi?",
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showMeteredDialog = false
                        startBundle(true)
                        step = 1
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Download Now", color = WaveFlowColors.TextPrimary)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showMeteredDialog = false
                        startBundle(false)
                        step = 1
                    },
                ) {
                    Text("Wait for Wi-Fi", color = WaveFlowColors.TextSecondary)
                }
            },
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WaveFlowColors.Background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            WizardStepHeader(currentStep = step)

            if (step > 0) {
                OfflineAiBundleBanner(
                    bundleUi = bundleUi,
                    showWhenReady = true,
                    onRetry = startBundle,
                    onCancel = cancelBundle,
                )
            }

            when (step) {
                0 -> WizardModelStep(
                    context = context,
                    bundleUi = bundleUi,
                    onDownloadClick = {
                        when (ModelDownloadService.networkState(context)) {
                            NetworkState.METERED -> showMeteredDialog = true
                            NetworkState.OFFLINE -> {
                                startBundle(false)
                                step = 1
                            }
                            NetworkState.UNMETERED -> {
                                startBundle(false)
                                step = 1
                            }
                        }
                    },
                    onSkipClick = { step = 1 },
                )

                1 -> WizardPermissionsStep(
                    context = context,
                    perms = perms,
                    onRequestMicPermission = onRequestMicPermission,
                    onRequestNotifPermission = onRequestNotifPermission,
                    onContinue = { step = 2 },
                    onSkipSetup = {
                        app.flowPrefs.onboardingCompleted = true
                        onFinish()
                    },
                )

                else -> WizardReadyStep(
                    bundleUi = bundleUi,
                    hasOverlay = perms.hasOverlay,
                    onLaunchAndFinish = {
                        if (perms.hasOverlay) {
                            FloatingPillService.start(context)
                        }
                        app.flowPrefs.onboardingCompleted = true
                        onFinish()
                    },
                )
            }
        }
    }
}

@Composable
private fun WizardStepHeader(currentStep: Int) {
    val labels = listOf("Offline AI", "Permissions", "Ready")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val active = index <= currentStep
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (active) WaveFlowColors.Primary else WaveFlowColors.Border),
                )
                Text(
                    text = "${index + 1}. $label",
                    fontSize = 11.sp,
                    fontWeight = if (index == currentStep) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (index == currentStep) WaveFlowColors.TextPrimary else WaveFlowColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun WizardModelStep(
    context: Context,
    bundleUi: OfflineAiBundleUi,
    onDownloadClick: () -> Unit,
    onSkipClick: () -> Unit,
) {
    val downloadBytes = bundleUi.bundle.downloadBytes(bundleUi.installedIds)
    val storageNeeded = bundleUi.bundle.storageBytes(bundleUi.installedIds)
    val downloadLabel = ByteSize.format(downloadBytes)
    val storageLabel = ByteSize.format(storageNeeded)
    val lowStorage = bundleUi.state == PrivateModeState.Unavailable(PrivateModeBlocker.STORAGE) ||
        bundleUi.usableSpaceBytes < storageNeeded
    val isOffline = ModelDownloadService.networkState(context) == NetworkState.OFFLINE

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(WaveFlowColors.Primary.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = WaveFlowColors.PrimaryBright,
                modifier = Modifier.size(28.dp),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Voice anywhere.\nPrivately on your phone.",
                fontSize = 26.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Bold,
                color = WaveFlowColors.TextPrimary,
            )
            Text(
                text = "Download WaveFlow's offline Voice + Text AI now — it will finish in the background while you grant permissions.",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = WaveFlowColors.TextSecondary,
            )
        }

        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Primary.copy(alpha = 0.6f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                WaveFlowColors.Primary.copy(alpha = 0.14f),
                                Color.Transparent,
                            ),
                        ),
                    )
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Offline Voice + Text AI",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = WaveFlowColors.TextPrimary,
                    )
                    StatusPillBadge(active = true, label = "Recommended")
                }

                Text(
                    text = "Includes Parakeet voice recognition and Qwen 3 text polish. One download ($downloadLabel) — runs 100% locally with no cloud audio.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = WaveFlowColors.TextSecondary,
                )

                if (lowStorage) {
                    Text(
                        text = "Needs $storageLabel free to unpack. Free up space or skip below to use System Voice.",
                        fontSize = 12.sp,
                        color = WaveFlowColors.Warning,
                    )
                } else if (isOffline) {
                    Text(
                        text = "You're offline right now — tapping Download will queue it to start automatically on Wi-Fi.",
                        fontSize = 12.sp,
                        color = WaveFlowColors.Warning,
                    )
                }

                Button(
                    enabled = !lowStorage,
                    onClick = onDownloadClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isOffline) "Queue Offline AI ($downloadLabel)" else "Download Offline AI ($downloadLabel)",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = WaveFlowColors.TextPrimary,
                    )
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = onSkipClick) {
                Text(
                    text = "Skip for now — use System Voice",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = WaveFlowColors.TextSecondary,
                )
            }
            Text(
                text = "You can download Offline AI anytime in Models & AI.",
                fontSize = 12.sp,
                color = WaveFlowColors.TextSecondary.copy(alpha = 0.75f),
            )
        }
    }
}

@Composable
private fun WizardPermissionsStep(
    context: Context,
    perms: PermissionStatus,
    onRequestMicPermission: () -> Unit,
    onRequestNotifPermission: () -> Unit,
    onContinue: () -> Unit,
    onSkipSetup: () -> Unit,
) {
    var showA11yGuide by remember { mutableStateOf(false) }

    if (showA11yGuide) {
        AccessibilityGuideDialog(
            onOpenAccessibilitySettings = {
                showA11yGuide = false
                PermissionChecker.openAccessibilitySettings(context)
            },
            onOpenAppInfo = {
                showA11yGuide = false
                PermissionChecker.openAppInfoSettings(context)
            },
            onDismiss = { showA11yGuide = false },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Quick permissions",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = WaveFlowColors.TextPrimary,
            )
            Text(
                text = "Grant these once so WaveFlow can float over your apps and type directly into any text field.",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = WaveFlowColors.TextSecondary,
            )
        }

        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Border),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PermissionRow(
                    title = "Microphone",
                    subtitle = "Listens while you dictate",
                    granted = perms.hasMicrophone,
                    actionLabel = "Grant",
                    onClick = onRequestMicPermission,
                )
                HorizontalDivider(color = WaveFlowColors.Border)
                PermissionRow(
                    title = "Notifications",
                    subtitle = "Keeps downloads and the floating pill alive",
                    granted = perms.hasNotifications,
                    actionLabel = "Allow",
                    onClick = onRequestNotifPermission,
                )
                HorizontalDivider(color = WaveFlowColors.Border)
                PermissionRow(
                    title = "Display over other apps",
                    subtitle = "Shows the floating voice pill anywhere",
                    granted = perms.hasOverlay,
                    actionLabel = "Enable",
                    onClick = { PermissionChecker.openOverlaySettings(context) },
                )
                HorizontalDivider(color = WaveFlowColors.Border)
                PermissionRow(
                    title = "Accessibility live typing",
                    subtitle = "Streams text straight into any input field",
                    granted = perms.hasAccessibility,
                    actionLabel = "Enable",
                    onClick = { showA11yGuide = true },
                )
            }
        }

        Button(
            enabled = perms.allCoreGranted,
            onClick = onContinue,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
        ) {
            Text(
                text = if (perms.allCoreGranted) "Continue" else "Grant required permissions to continue",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = WaveFlowColors.TextPrimary,
            )
        }

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextButton(onClick = onSkipSetup) {
                Text("Set up later", fontSize = 13.sp, color = WaveFlowColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun WizardReadyStep(
    bundleUi: OfflineAiBundleUi,
    hasOverlay: Boolean,
    onLaunchAndFinish: () -> Unit,
) {
    val stillDownloading = bundleUi.state is PrivateModeState.Downloading ||
        bundleUi.state == PrivateModeState.Installing ||
        bundleUi.state is PrivateModeState.Queued

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(WaveFlowColors.Success.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = WaveFlowColors.Success,
                modifier = Modifier.size(28.dp),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "You're ready to flow",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = WaveFlowColors.TextPrimary,
            )
            Text(
                text = when {
                    bundleUi.state == PrivateModeState.On ->
                        "Offline Voice + Text AI is ready. Tap the floating mic pill in any app to dictate privately."
                    stillDownloading ->
                        "You can start dictating right now with System Voice. WaveFlow will switch to Offline AI automatically once the download finishes."
                    else ->
                        "Tap the floating mic pill in any app to dictate with System Voice. You can download Offline AI anytime in Models & AI."
                },
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = WaveFlowColors.TextSecondary,
            )
        }

        PillGesturesCard()

        Button(
            onClick = onLaunchAndFinish,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
        ) {
            Text(
                text = if (hasOverlay) "Launch Floating Pill & Start" else "Start Using WaveFlow",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = WaveFlowColors.TextPrimary,
            )
        }
    }
}
