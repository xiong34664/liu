package com.randomphoto.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

enum class InfoField { TIME, ADDRESS, FILE, CAMERA, PATH }

data class InfoFieldOptions(
    val time: Boolean = true,
    val address: Boolean = true,
    val file: Boolean = false,
    val camera: Boolean = false,
    val path: Boolean = false,
) {
    val enabledCount: Int
        get() = listOf(time, address, file, camera, path).count { it }

    fun isEnabled(field: InfoField): Boolean = when (field) {
        InfoField.TIME -> time
        InfoField.ADDRESS -> address
        InfoField.FILE -> file
        InfoField.CAMERA -> camera
        InfoField.PATH -> path
    }
}

data class AppSettings(
    val selectedFolders: Set<String> = emptySet(),
    val scopeConfigured: Boolean = false,
    val info: InfoFieldOptions = InfoFieldOptions(),
    val welcomeDone: Boolean = false,
    val guideSeen: Boolean = false,
)

data class SessionState(
    val currentId: Long? = null,
    val history: List<Long> = emptyList(),
)

class SettingsStore(private val context: Context) {
    private object Keys {
        val selectedFolders = stringSetPreferencesKey("selected_folders")
        val scopeConfigured = booleanPreferencesKey("scope_configured")
        val infoTime = booleanPreferencesKey("info_time")
        val infoAddress = booleanPreferencesKey("info_address")
        val infoFile = booleanPreferencesKey("info_file")
        val infoCamera = booleanPreferencesKey("info_camera")
        val infoPath = booleanPreferencesKey("info_path")
        val welcomeDone = booleanPreferencesKey("welcome_done")
        val guideSeen = booleanPreferencesKey("guide_seen")
        val sessionCurrent = longPreferencesKey("session_current")
        val sessionHistory = stringPreferencesKey("session_history")
    }

    private val prefs: Flow<Preferences> = context.dataStore.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    val settings: Flow<AppSettings> = prefs.map { p ->
        AppSettings(
            selectedFolders = p[Keys.selectedFolders] ?: emptySet(),
            scopeConfigured = p[Keys.scopeConfigured] ?: false,
            info = InfoFieldOptions(
                time = p[Keys.infoTime] ?: true,
                address = p[Keys.infoAddress] ?: true,
                file = p[Keys.infoFile] ?: false,
                camera = p[Keys.infoCamera] ?: false,
                path = p[Keys.infoPath] ?: false,
            ),
            welcomeDone = p[Keys.welcomeDone] ?: false,
            guideSeen = p[Keys.guideSeen] ?: false,
        )
    }

    suspend fun readSettings(): AppSettings = settings.first()

    suspend fun readSession(): SessionState {
        val p = prefs.first()
        val current = p[Keys.sessionCurrent]?.takeIf { it > 0L }
        val history = p[Keys.sessionHistory]
            ?.split(',')
            ?.mapNotNull { it.trim().toLongOrNull() }
            ?: emptyList()
        return SessionState(current, history)
    }

    suspend fun saveSession(currentId: Long?, history: List<Long>) {
        context.dataStore.edit { p ->
            if (currentId == null) p.remove(Keys.sessionCurrent) else p[Keys.sessionCurrent] = currentId
            p[Keys.sessionHistory] = history.joinToString(",")
        }
    }

    suspend fun setSelectedFolders(folders: Set<String>) {
        context.dataStore.edit { p ->
            p[Keys.selectedFolders] = folders
            p[Keys.scopeConfigured] = true
        }
    }

    suspend fun setInfoField(field: InfoField, enabled: Boolean) {
        context.dataStore.edit { p ->
            when (field) {
                InfoField.TIME -> p[Keys.infoTime] = enabled
                InfoField.ADDRESS -> p[Keys.infoAddress] = enabled
                InfoField.FILE -> p[Keys.infoFile] = enabled
                InfoField.CAMERA -> p[Keys.infoCamera] = enabled
                InfoField.PATH -> p[Keys.infoPath] = enabled
            }
        }
    }

    suspend fun setWelcomeDone() {
        context.dataStore.edit { it[Keys.welcomeDone] = true }
    }

    suspend fun setGuideSeen() {
        context.dataStore.edit { it[Keys.guideSeen] = true }
    }
}
