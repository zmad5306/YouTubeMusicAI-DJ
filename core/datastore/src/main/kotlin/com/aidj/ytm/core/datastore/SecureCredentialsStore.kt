package com.aidj.ytm.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ai_dj_secure_credentials",
)

/**
 * Redacts raw cookie/SAPISID values in [toString] as defense in depth against accidental logging.
 */
data class YtmCredentials(
    val cookie: String,
    val visitorData: String? = null,
    val accountName: String? = null,
    val accountEmail: String? = null,
) {
    val isSignedIn: Boolean
        get() = cookie.isNotBlank() && cookie.contains("SAPISID=")

    override fun toString(): String =
        "YtmCredentials(isSignedIn=$isSignedIn, accountName=$accountName, cookie=<REDACTED>)"
}

@Singleton
class SecureCredentialsStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cipher: SecretCipher,
) {
    private val dataStore = context.secretsDataStore

    val hasGeminiApiKey: Flow<Boolean> = dataStore.data.map { prefs ->
        !prefs[KEY_GEMINI_API_KEY].isNullOrBlank()
    }

    val ytmCredentials: Flow<YtmCredentials?> = dataStore.data.map { prefs ->
        val encryptedCookie = prefs[KEY_YTM_COOKIE] ?: return@map null
        val cookie = cipher.decrypt(encryptedCookie) ?: return@map null
        if (cookie.isBlank()) return@map null
        YtmCredentials(
            cookie = cookie,
            visitorData = prefs[KEY_YTM_VISITOR_DATA]?.let { cipher.decrypt(it) },
            accountName = prefs[KEY_YTM_ACCOUNT_NAME],
            accountEmail = prefs[KEY_YTM_ACCOUNT_EMAIL],
        )
    }

    suspend fun getGeminiApiKey(): String? {
        val encrypted = dataStore.data.first()[KEY_GEMINI_API_KEY] ?: return null
        return cipher.decrypt(encrypted)?.takeIf { it.isNotBlank() }
    }

    suspend fun setGeminiApiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        dataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(KEY_GEMINI_API_KEY)
            } else {
                prefs[KEY_GEMINI_API_KEY] = cipher.encrypt(trimmed)
            }
        }
    }

    suspend fun getYtmCredentials(): YtmCredentials? = ytmCredentials.first()

    suspend fun setYtmCredentials(credentials: YtmCredentials) {
        dataStore.edit { prefs ->
            prefs[KEY_YTM_COOKIE] = cipher.encrypt(credentials.cookie)
            credentials.visitorData?.let {
                prefs[KEY_YTM_VISITOR_DATA] = cipher.encrypt(it)
            } ?: prefs.remove(KEY_YTM_VISITOR_DATA)
            credentials.accountName?.let {
                prefs[KEY_YTM_ACCOUNT_NAME] = it
            } ?: prefs.remove(KEY_YTM_ACCOUNT_NAME)
            credentials.accountEmail?.let {
                prefs[KEY_YTM_ACCOUNT_EMAIL] = it
            } ?: prefs.remove(KEY_YTM_ACCOUNT_EMAIL)
        }
    }

    suspend fun clearYtmCredentials() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_YTM_COOKIE)
            prefs.remove(KEY_YTM_VISITOR_DATA)
            prefs.remove(KEY_YTM_ACCOUNT_NAME)
            prefs.remove(KEY_YTM_ACCOUNT_EMAIL)
        }
    }

    private companion object {
        val KEY_GEMINI_API_KEY = stringPreferencesKey("enc_gemini_api_key")
        val KEY_YTM_COOKIE = stringPreferencesKey("enc_ytm_cookie")
        val KEY_YTM_VISITOR_DATA = stringPreferencesKey("enc_ytm_visitor_data")
        val KEY_YTM_ACCOUNT_NAME = stringPreferencesKey("ytm_account_name")
        val KEY_YTM_ACCOUNT_EMAIL = stringPreferencesKey("ytm_account_email")
    }
}
