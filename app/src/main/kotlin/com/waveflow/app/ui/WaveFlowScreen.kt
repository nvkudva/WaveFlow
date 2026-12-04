package com.waveflow.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.waveflow.app.FlowStateBus
import com.waveflow.app.WaveFlowApp

@Composable
fun WaveFlowScreen(
    app: WaveFlowApp,
    resumeTick: Int,
    onRequestMicPermission: () -> Unit,
    onRequestNotifPermission: () -> Unit,
) {
    val context = LocalContext.current
    val flowState by FlowStateBus.state.collectAsState()
    val perms = remember(resumeTick) { PermissionChecker.check(context) }
    val bundleUi = rememberOfflineAiBundleUi(app = app, refreshTick = resumeTick)
    var showWizard by remember {
        val needsSetup = !app.flowPrefs.onboardingCompleted && !perms.allCoreGranted
        if (!needsSetup && !app.flowPrefs.onboardingCompleted) {
            app.flowPrefs.onboardingCompleted = true
        }
        mutableIntStateOf(if (needsSetup) 1 else 0)
    }
    var selectedTab by remember { mutableIntStateOf(0) }

    if (showWizard == 1) {
        Scaffold(containerColor = WaveFlowColors.Background) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                SetupWizardScreen(
                    app = app,
                    perms = perms,
                    bundleUi = bundleUi,
                    onRequestMicPermission = onRequestMicPermission,
                    onRequestNotifPermission = onRequestNotifPermission,
                    onFinish = { showWizard = 0 },
                )
            }
        }
        return
    }

    val navItemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = WaveFlowColors.PrimaryBright,
        selectedTextColor = WaveFlowColors.TextPrimary,
        indicatorColor = WaveFlowColors.Primary.copy(alpha = 0.22f),
        unselectedIconColor = WaveFlowColors.TextSecondary,
        unselectedTextColor = WaveFlowColors.TextSecondary,
    )

    Scaffold(
        containerColor = WaveFlowColors.Background,
        bottomBar = {
            NavigationBar(containerColor = WaveFlowColors.Surface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.GraphicEq, contentDescription = "Flow") },
                    label = { Text("Flow") },
                    colors = navItemColors,
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Tune, contentDescription = "Models & AI") },
                    label = { Text("Models & AI") },
                    colors = navItemColors,
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (selectedTab == 0) {
                HomeFlowTab(
                    app = app,
                    flowState = flowState,
                    perms = perms,
                    bundleUi = bundleUi,
                    onRequestMicPermission = onRequestMicPermission,
                    onRequestNotifPermission = onRequestNotifPermission,
                )
            } else {
                ModelsAndSettingsTab(app = app, bundleUi = bundleUi)
            }
        }
    }
}
