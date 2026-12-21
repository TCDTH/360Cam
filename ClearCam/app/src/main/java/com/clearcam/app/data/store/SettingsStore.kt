package com.clearcam.app.data.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.clearcam.app.data.model.AppConfig
import com.clearcam.app.data.model.Session
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "clearcam_settings")

/** 使用 DataStore 持久化账号会话与偏好设置。 */
class SettingsStore(private val context: Context) {

    private object Keys {
        val EYE_CARE = booleanPreferencesKey("eye_care")
        val COOKIE_Q = stringPreferencesKey("cookie_q")
        val COOKIE_T = stringPreferencesKey("cookie_t")
        val COOKIE_SID = stringPreferencesKey("cookie_sid")
        val COOKIE_RAW = stringPreferencesKey("cookie_raw")
        val LOGIN_TIME = stringPreferencesKey("login_time")
        val CAPTURED_DEVICES = stringPreferencesKey("captured_devices")
    }

    val configFlow: Flow<AppConfig> = context.settingsDataStore.data.map { prefs ->
        AppConfig(
            loaded = true,
            eyeCare = prefs[Keys.EYE_CARE] ?: false,
            session = Session(
                q = prefs[Keys.COOKIE_Q] ?: "",
                t = prefs[Keys.COOKIE_T] ?: "",
                jiaWebSid = prefs[Keys.COOKIE_SID] ?: "",
                rawCookie = prefs[Keys.COOKIE_RAW] ?: "",
                loginTime = prefs[Keys.LOGIN_TIME]?.toLongOrNull() ?: 0L,
            ),
            capturedDeviceJson = prefs[Keys.CAPTURED_DEVICES] ?: "",
        )
    }

    /** 保存从官方登录页提取的会话；登录后清空旧的设备缓存，避免串号。 */
    suspend fun saveSession(session: Session) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.COOKIE_Q] = session.q
            prefs[Keys.COOKIE_T] = session.t
            prefs[Keys.COOKIE_SID] = session.jiaWebSid
            prefs[Keys.COOKIE_RAW] = session.rawCookie
            prefs[Keys.LOGIN_TIME] = session.loginTime.toString()
            if (session.isLoggedIn) prefs[Keys.CAPTURED_DEVICES] = ""
        }
    }

    /** 缓存捕获到的设备列表 JSON。 */
    suspend fun saveCapturedDevices(json: String) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.CAPTURED_DEVICES] = json }
    }

    suspend fun setEyeCare(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.EYE_CARE] = enabled }
    }

    suspend fun signOut() {
        context.settingsDataStore.edit { prefs -> prefs.clearSession() }
    }

    private fun MutablePreferences.clearSession() {
        this[Keys.COOKIE_Q] = ""
        this[Keys.COOKIE_T] = ""
        this[Keys.COOKIE_SID] = ""
        this[Keys.COOKIE_RAW] = ""
        this[Keys.CAPTURED_DEVICES] = ""
    }
}
