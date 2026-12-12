package com.aidj.ytm.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aidj.ytm.core.model.AppSettings
import com.aidj.ytm.core.model.DjPersonaPreset
import com.aidj.ytm.core.model.DjTalkFrequency
import com.aidj.ytm.core.model.MicSourcePreference
import com.aidj.ytm.core.model.PreviousButtonAction
import com.aidj.ytm.core.model.WakeWordSensitivity
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ai_dj_settings",
)

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val dataStore = context.settingsDataStore

    val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        val persona = prefs[KEY_DJ_PERSONA]
            ?.let { runCatching { DjPersonaPreset.valueOf(it) }.getOrNull() }
            ?: DjPersonaPreset.LATE_NIGHT_FM
        val talkFreq = prefs[KEY_TALK_FREQUENCY]
            ?.let { runCatching { DjTalkFrequency.valueOf(it) }.getOrNull() }
            ?: DjTalkFrequency.BALANCED
        val micSource = prefs[KEY_MIC_SOURCE]
            ?.let { runCatching { MicSourcePreference.valueOf(it) }.getOrNull() }
            ?: MicSourcePreference.AUTO
        val previousAction = prefs[KEY_PREVIOUS_BUTTON_ACTION]
            ?.let { runCatching { PreviousButtonAction.valueOf(it) }.getOrNull() }
            ?: PreviousButtonAction.TALK_TO_DJ
        val wakeSensitivity = prefs[KEY_WAKE_WORD_SENSITIVITY]
            ?.let { runCatching { WakeWordSensitivity.valueOf(it) }.getOrNull() }
            ?: WakeWordSensitivity.MEDIUM

        AppSettings(
            geminiDirectorModel = prefs[KEY_DIRECTOR_MODEL] ?: AppSettings.DEFAULT_DIRECTOR_MODEL,
            geminiTtsModel = prefs[KEY_TTS_MODEL] ?: AppSettings.DEFAULT_TTS_MODEL,
            djPersona = persona,
            djTalkFrequency = talkFreq,
            djVoiceEnabled = prefs[KEY_DJ_VOICE_ENABLED] ?: true,
            syncLikesToYtm = prefs[KEY_SYNC_LIKES_TO_YTM] ?: true,
            micSource = micSource,
            ttsVoiceName = prefs[KEY_TTS_VOICE_NAME] ?: persona.defaultVoice,
            previousButtonAction = previousAction,
            wakeWordEnabled = prefs[KEY_WAKE_WORD_ENABLED] ?: true,
            wakeWordSensitivity = wakeSensitivity,
            liveVoiceEnabled = prefs[KEY_LIVE_VOICE_ENABLED] ?: true,
            geminiLiveModel = prefs[KEY_LIVE_MODEL] ?: AppSettings.DEFAULT_LIVE_MODEL,
        )
    }

    suspend fun currentSettings(): AppSettings = settings.first()

    suspend fun setDirectorModel(modelId: String) {
        dataStore.edit { it[KEY_DIRECTOR_MODEL] = modelId.trim().ifEmpty { AppSettings.DEFAULT_DIRECTOR_MODEL } }
    }

    suspend fun setTtsModel(modelId: String) {
        dataStore.edit { it[KEY_TTS_MODEL] = modelId.trim().ifEmpty { AppSettings.DEFAULT_TTS_MODEL } }
    }

    suspend fun setDjPersona(preset: DjPersonaPreset) {
        dataStore.edit {
            it[KEY_DJ_PERSONA] = preset.name
            it[KEY_TTS_VOICE_NAME] = preset.defaultVoice
        }
    }

    suspend fun setDjTalkFrequency(frequency: DjTalkFrequency) {
        dataStore.edit { it[KEY_TALK_FREQUENCY] = frequency.name }
    }

    suspend fun setDjVoiceEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_DJ_VOICE_ENABLED] = enabled }
    }

    suspend fun setSyncLikesToYtm(enabled: Boolean) {
        dataStore.edit { it[KEY_SYNC_LIKES_TO_YTM] = enabled }
    }

    suspend fun setMicSource(preference: MicSourcePreference) {
        dataStore.edit { it[KEY_MIC_SOURCE] = preference.name }
    }

    suspend fun setTtsVoiceName(voiceName: String) {
        dataStore.edit { it[KEY_TTS_VOICE_NAME] = voiceName.trim() }
    }

    suspend fun setPreviousButtonAction(action: PreviousButtonAction) {
        dataStore.edit { it[KEY_PREVIOUS_BUTTON_ACTION] = action.name }
    }

    suspend fun setWakeWordEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_WAKE_WORD_ENABLED] = enabled }
    }

    suspend fun setWakeWordSensitivity(sensitivity: WakeWordSensitivity) {
        dataStore.edit { it[KEY_WAKE_WORD_SENSITIVITY] = sensitivity.name }
    }

    suspend fun setLiveVoiceEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_LIVE_VOICE_ENABLED] = enabled }
    }

    suspend fun setLiveModel(modelId: String) {
        dataStore.edit { it[KEY_LIVE_MODEL] = modelId.trim().ifEmpty { AppSettings.DEFAULT_LIVE_MODEL } }
    }

    private companion object {
        val KEY_DIRECTOR_MODEL = stringPreferencesKey("gemini_director_model")
        val KEY_TTS_MODEL = stringPreferencesKey("gemini_tts_model")
        val KEY_DJ_PERSONA = stringPreferencesKey("dj_persona_preset")
        val KEY_TALK_FREQUENCY = stringPreferencesKey("dj_talk_frequency")
        val KEY_DJ_VOICE_ENABLED = booleanPreferencesKey("dj_voice_enabled")
        val KEY_SYNC_LIKES_TO_YTM = booleanPreferencesKey("sync_likes_to_ytm")
        val KEY_MIC_SOURCE = stringPreferencesKey("mic_source_preference")
        val KEY_TTS_VOICE_NAME = stringPreferencesKey("tts_voice_name")
        val KEY_PREVIOUS_BUTTON_ACTION = stringPreferencesKey("previous_button_action")
        val KEY_WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val KEY_WAKE_WORD_SENSITIVITY = stringPreferencesKey("wake_word_sensitivity")
        val KEY_LIVE_VOICE_ENABLED = booleanPreferencesKey("live_voice_enabled")
        val KEY_LIVE_MODEL = stringPreferencesKey("gemini_live_model")
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DataStoreModule {
    @Binds
    @Singleton
    abstract fun bindSecretCipher(impl: TinkSecretCipher): SecretCipher
}
