package com.waveflow.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.vboard.app.llm.RefinerModelHost
import com.vboard.app.voice.DefaultVoiceRuntime
import com.vboard.app.voice.VoiceRuntime
import com.vboard.app.voice.VoiceRuntimeHost
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class WaveFlowApp : Application(), VoiceRuntimeHost, RefinerModelHost {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught coroutine exception in appScope", throwable)
    }

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)

    val prefs: SharedPreferences by lazy {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    val flowPrefs: FlowPreferences by lazy {
        FlowPreferences(prefs)
    }

    override val voiceRuntime: VoiceRuntime by lazy {
        DefaultVoiceRuntime(
            context = this,
            prefs = prefs,
            appScope = appScope,
        )
    }

    override fun refinerModelPath(): String? = voiceRuntime.refinerModelPath()

    companion object {
        private const val TAG = "WaveFlowApp"
        const val PREFS_NAME = "waveflow_prefs"
    }
}
