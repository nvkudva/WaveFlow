package com.waveflow.app

import android.content.SharedPreferences
import com.vboard.app.settings.SettingsRepository
import com.vboard.app.voice.SpeakerIsolationMode
import com.waveflow.app.format.DictionaryEntry
import com.waveflow.app.format.FormatOptions

enum class SpeechBackend(val id: String, val label: String, val description: String) {
    AUTO(
        id = "auto",
        label = "Smart Auto",
        description = "Uses local Parakeet when installed, otherwise System / Google Voice for instant live streaming.",
    ),
    GOOGLE_VOICE(
        id = "google_voice",
        label = "Google / System Voice",
        description = "Streams every spoken word live into your input field continuously.",
    ),
    LOCAL_PARAKEET(
        id = "local_parakeet",
        label = "Local Parakeet TDT 0.6B",
        description = "100% offline on-device speech recognition via sherpa-onnx.",
    );

    companion object {
        fun fromId(id: String?): SpeechBackend =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

class FlowPreferences(private val prefs: SharedPreferences) {

    var speechBackend: SpeechBackend
        get() = SpeechBackend.fromId(prefs.getString(KEY_SPEECH_BACKEND, SpeechBackend.AUTO.id))
        set(value) = prefs.edit().putString(KEY_SPEECH_BACKEND, value.id).apply()

    var continuousListening: Boolean
        get() = prefs.getBoolean(KEY_CONTINUOUS_LISTENING, true)
        set(value) = prefs.edit().putBoolean(KEY_CONTINUOUS_LISTENING, value).apply()

    var autoAiFixEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_AI_FIX, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_AI_FIX, value).apply()

    var llmRefineEnabled: Boolean
        get() = prefs.getBoolean(SettingsRepository.Keys.LLM_REFINE, true)
        set(value) = prefs.edit().putBoolean(SettingsRepository.Keys.LLM_REFINE, value).apply()

    var removeFillers: Boolean
        get() = prefs.getBoolean(SettingsRepository.Keys.REMOVE_FILLERS, true)
        set(value) = prefs.edit().putBoolean(SettingsRepository.Keys.REMOVE_FILLERS, value).apply()

    var resolveSelfCorrections: Boolean
        get() = prefs.getBoolean(SettingsRepository.Keys.SELF_CORRECTIONS, true)
        set(value) = prefs.edit().putBoolean(SettingsRepository.Keys.SELF_CORRECTIONS, value).apply()

    var autoPunctuate: Boolean
        get() = prefs.getBoolean(SettingsRepository.Keys.AUTO_PUNCTUATE, true)
        set(value) = prefs.edit().putBoolean(SettingsRepository.Keys.AUTO_PUNCTUATE, value).apply()

    var smartListsAndParagraphs: Boolean
        get() = prefs.getBoolean(KEY_SMART_LISTS_PARAGRAPHS, true)
        set(value) = prefs.edit().putBoolean(KEY_SMART_LISTS_PARAGRAPHS, value).apply()

    var appAwareFormatting: Boolean
        get() = prefs.getBoolean(KEY_APP_AWARE_FORMATTING, true)
        set(value) = prefs.edit().putBoolean(KEY_APP_AWARE_FORMATTING, value).apply()

    var personalDictionary: List<DictionaryEntry>
        get() = prefs.getString(KEY_PERSONAL_DICTIONARY, "")
            .orEmpty()
            .lineSequence()
            .mapNotNull(DictionaryEntry::parse)
            .toList()
        set(value) {
            val serialized = value.joinToString("\n") { it.serialize() }
            prefs.edit().putString(KEY_PERSONAL_DICTIONARY, serialized).apply()
        }

    var voiceSnippets: List<DictionaryEntry>
        get() = prefs.getString(KEY_VOICE_SNIPPETS, "")
            .orEmpty()
            .lineSequence()
            .mapNotNull(DictionaryEntry::parse)
            .toList()
        set(value) {
            val serialized = value.joinToString("\n") { it.serialize() }
            prefs.edit().putString(KEY_VOICE_SNIPPETS, serialized).apply()
        }

    var voiceEditCommandsEnabled: Boolean
        get() = prefs.getBoolean(KEY_VOICE_EDIT_COMMANDS, true)
        set(value) = prefs.edit().putBoolean(KEY_VOICE_EDIT_COMMANDS, value).apply()

    var autoHidePillWhenIdle: Boolean
        get() = prefs.getBoolean(KEY_AUTO_HIDE_PILL, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_HIDE_PILL, value).apply()

    var autoListenOnFocus: Boolean
        get() = prefs.getBoolean(KEY_AUTO_LISTEN_ON_FOCUS, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_LISTEN_ON_FOCUS, value).apply()

    var speakerIsolationMode: SpeakerIsolationMode
        get() = SpeakerIsolationMode.fromId(prefs.getString(KEY_SPEAKER_ISOLATION, SpeakerIsolationMode.BALANCED.id))
        set(value) = prefs.edit().putString(KEY_SPEAKER_ISOLATION, value.id).apply()

    var voiceprintLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_VOICEPRINT_LOCK, true)
        set(value) = prefs.edit().putBoolean(KEY_VOICEPRINT_LOCK, value).apply()

    var lastTranscript: String
        get() = prefs.getString(KEY_LAST_TRANSCRIPT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_TRANSCRIPT, value).apply()

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS, true)
        set(value) = prefs.edit().putBoolean(KEY_HAPTICS, value).apply()

    var muteAudioFeedback: Boolean
        get() = prefs.getBoolean(KEY_MUTE_AUDIO_FEEDBACK, true)
        set(value) = prefs.edit().putBoolean(KEY_MUTE_AUDIO_FEEDBACK, value).apply()

    fun formatOptions(): FormatOptions = FormatOptions(
        smartListsAndParagraphs = smartListsAndParagraphs,
        appAwareFormatting = appAwareFormatting,
        dictionary = personalDictionary,
        snippets = voiceSnippets,
    )

    fun exportWordLists(): String = buildString {
        appendLine("[Snippets]")
        voiceSnippets.forEach { appendLine(it.serialize()) }
        appendLine()
        appendLine("[Dictionary]")
        personalDictionary.forEach { appendLine(it.serialize()) }
    }.trim()

    fun importWordLists(raw: String): Int {
        var section = "dictionary"
        val newSnippets = mutableListOf<DictionaryEntry>()
        val newDict = mutableListOf<DictionaryEntry>()
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed.equals("[Snippets]", ignoreCase = true) -> section = "snippets"
                trimmed.equals("[Dictionary]", ignoreCase = true) -> section = "dictionary"
                trimmed.isNotEmpty() -> {
                    val parsed = DictionaryEntry.parse(trimmed) ?: return@forEach
                    if (section == "snippets") newSnippets.add(parsed) else newDict.add(parsed)
                }
            }
        }
        if (newSnippets.isNotEmpty()) {
            val merged = voiceSnippets.filterNot { old ->
                newSnippets.any { it.spoken.equals(old.spoken, ignoreCase = true) }
            } + newSnippets
            voiceSnippets = merged
        }
        if (newDict.isNotEmpty()) {
            val merged = personalDictionary.filterNot { old ->
                newDict.any { it.spoken.equals(old.spoken, ignoreCase = true) }
            } + newDict
            personalDictionary = merged
        }
        return newSnippets.size + newDict.size
    }

    var pillYFraction: Float
        get() = prefs.getFloat(KEY_PILL_Y_FRACTION, 0.55f).coerceIn(0.1f, 0.9f)
        set(value) = prefs.edit().putFloat(KEY_PILL_Y_FRACTION, value.coerceIn(0.1f, 0.9f)).apply()

    var pillOnRightEdge: Boolean
        get() = prefs.getBoolean(KEY_PILL_RIGHT_EDGE, true)
        set(value) = prefs.edit().putBoolean(KEY_PILL_RIGHT_EDGE, value).apply()

    var pillUserStopped: Boolean
        get() = prefs.getBoolean(KEY_PILL_USER_STOPPED, false)
        set(value) = prefs.edit().putBoolean(KEY_PILL_USER_STOPPED, value).apply()

    var onboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, value).apply()

    var gestureTipDismissed: Boolean
        get() = prefs.getBoolean(KEY_GESTURE_TIP_DISMISSED, false)
        set(value) = prefs.edit().putBoolean(KEY_GESTURE_TIP_DISMISSED, value).apply()

    companion object {
        private const val KEY_SPEECH_BACKEND = "flow_speech_backend"
        private const val KEY_CONTINUOUS_LISTENING = "flow_continuous_listening"
        private const val KEY_AUTO_AI_FIX = "flow_auto_ai_fix"
        private const val KEY_SMART_LISTS_PARAGRAPHS = "flow_smart_lists_paragraphs"
        private const val KEY_APP_AWARE_FORMATTING = "flow_app_aware_formatting"
        private const val KEY_PERSONAL_DICTIONARY = "flow_personal_dictionary"
        private const val KEY_VOICE_SNIPPETS = "flow_voice_snippets"
        private const val KEY_VOICE_EDIT_COMMANDS = "flow_voice_edit_commands"
        private const val KEY_AUTO_HIDE_PILL = "flow_auto_hide_pill"
        private const val KEY_AUTO_LISTEN_ON_FOCUS = "flow_auto_listen_on_focus"
        private const val KEY_SPEAKER_ISOLATION = "flow_speaker_isolation"
        private const val KEY_VOICEPRINT_LOCK = "flow_voiceprint_lock"
        private const val KEY_LAST_TRANSCRIPT = "flow_last_transcript"
        private const val KEY_HAPTICS = "flow_haptics"
        private const val KEY_MUTE_AUDIO_FEEDBACK = "flow_mute_audio_feedback"
        private const val KEY_PILL_Y_FRACTION = "flow_pill_y_fraction"
        private const val KEY_PILL_RIGHT_EDGE = "flow_pill_right_edge"
        private const val KEY_PILL_USER_STOPPED = "flow_pill_user_stopped"
        private const val KEY_ONBOARDING_COMPLETED = "flow_onboarding_completed"
        private const val KEY_GESTURE_TIP_DISMISSED = "flow_gesture_tip_dismissed"
    }
}
