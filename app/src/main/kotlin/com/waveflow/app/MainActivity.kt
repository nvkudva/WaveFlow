package com.waveflow.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.lifecycleScope
import com.waveflow.app.field.FieldBridge
import com.waveflow.app.ui.WaveFlowScreen
import com.waveflow.app.ui.WaveFlowTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val resumeTick = mutableIntStateOf(0)

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        resumeTick.intValue++
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        resumeTick.intValue++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            FlowStateBus.quitEvents.collect {
                finishAndRemoveTask()
            }
        }
        val app = application as WaveFlowApp
        setContent {
            WaveFlowTheme {
                WaveFlowScreen(
                    app = app,
                    resumeTick = resumeTick.intValue,
                    onRequestMicPermission = {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onRequestNotifPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
    }

    override fun onPause() {
        // Never hold the in-app playground target while WaveFlow is in the background,
        // otherwise dictation in other apps (Google, WhatsApp, etc.) routes here instead
        // of WaveFlowAccessibilityService.
        FieldBridge.playgroundTarget = null
        super.onPause()
    }
}
