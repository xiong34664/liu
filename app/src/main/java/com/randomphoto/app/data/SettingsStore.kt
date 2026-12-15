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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")
data class AppSettings(
    val selectedFolders: Set<String> = emptySet(),
    val scopeConfigured: Boolean = false,
    val welcomeDone: Boolean = false,
    val guideSeen: Boolean = false,
)
data class SessionState(val currentId: Long? = null, val history: List<Long> = emptyList())
class SettingsStore(private val context: Context) {
    private val selectedFolders = stringSetPreferencesKey("selected_folders")
    private val scopeConfigured = booleanPreferencesKey("scope_configured")
    private val welcomeDone = booleanPreferencesKey("welcome_done")
    private val guideSeen = booleanPreferencesKey("guide_seen")
    private val sessionCurrent = longPreferencesKey("session_current")
    private val sessionHistory = stringPreferencesKey("session_history")
    private val prefs: Flow<Preferences> = context.dataStore.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }
    val settings: Flow<AppSettings> = prefs.map { p ->
        AppSettings(
            selectedFolders = p[selectedFolders] ?: emptySet(),
            scopeConfigured = p[scopeConfigured] ?: false,
            welcomeDone = p[welcomeDone] ?: false,
            guideSeen = p[guideSeen] ?: false,
        )
    }.distinctUntilChanged()
    suspend fun readSettings(): AppSettings = settings.first()
    suspend fun readSession(): SessionState {
        val p = prefs.first()
        return SessionState(
            currentId = p[sessionCurrent]?.takeIf { it > 0L },
            history = p[sessionHistory]?.split(',')?.mapNotNull { it.trim().toLongOrNull() }.orEmpty(),
        )
    }
    suspend fun saveSession(currentId: Long?, history: List<Long>) {
        context.dataStore.edit { p ->
            if (currentId == null) p.remove(sessionCurrent) else p[sessionCurrent] = currentId
            p[sessionHistory] = history.joinToString(",")
        }
    }
    suspend fun setSelectedFolders(folders: Set<String>) {
        context.dataStore.edit { p ->
            p[selectedFolders] = folders
            p[scopeConfigured] = true
        }
    }
    suspend fun setWelcomeDone() = context.dataStore.edit { it[welcomeDone] = true }
    suspend fun setGuideSeen() = context.dataStore.edit { it[guideSeen] = true }
}
