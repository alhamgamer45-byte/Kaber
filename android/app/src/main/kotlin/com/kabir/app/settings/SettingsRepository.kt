package com.kabir.app.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kabir.app.data.SecureStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

data class AppSettings(
    val serverUrl: String = "",
    val language: String = "en-IN",
    val voiceOutput: Boolean = true,
    val directCall: Boolean = false,
    val countryCode: String = "91",
    val memoryEnabled: Boolean = false,
    val shareMemory: Boolean = false,
    val speechRate: Float = 1f,
    val voiceName: String = "",
    val saveHistory: Boolean = true,
)

class SettingsRepository(private val context: Context, private val secure: SecureStore) {
    private val url = stringPreferencesKey("server_url")
    private val language = stringPreferencesKey("language")
    private val voice = booleanPreferencesKey("voice_output")
    private val direct = booleanPreferencesKey("direct_call")
    private val country = stringPreferencesKey("country_code")
    private val memory = booleanPreferencesKey("memory")
    private val share = booleanPreferencesKey("share_memory")
    private val rate = floatPreferencesKey("speech_rate")
    private val voiceName = stringPreferencesKey("voice_name")
    private val history = booleanPreferencesKey("save_history")

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        val d = AppSettings()
        AppSettings(
            p[url] ?: d.serverUrl, p[language] ?: d.language, p[voice] ?: d.voiceOutput, p[direct] ?: d.directCall,
            p[country] ?: d.countryCode, p[memory] ?: d.memoryEnabled, p[share] ?: d.shareMemory,
            p[rate] ?: d.speechRate, p[voiceName] ?: d.voiceName, p[history] ?: d.saveHistory,
        )
    }

    suspend fun save(s: AppSettings) {
        context.dataStore.edit {
            it[url] = s.serverUrl.trim()
            it[language] = s.language
            it[voice] = s.voiceOutput
            it[direct] = s.directCall
            it[country] = s.countryCode.filter(Char::isDigit)
            it[memory] = s.memoryEnabled
            it[share] = s.shareMemory
            it[rate] = s.speechRate
            it[voiceName] = s.voiceName
            it[history] = s.saveHistory
        }
    }

    var token: String
        get() = secure.get("app_token").orEmpty()
        set(value) = secure.put("app_token", value.trim())
}
