package com.randomphoto.app.data
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.randomphoto.app.domain.DeckRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")
data class AppSettings(
    val selectedFolders: Set<String> = emptySet(), val scopeConfigured: Boolean = false,
    val welcomeDone: Boolean = false, val guideSeen: Boolean = false,
    val groupSize: Int = DeckRules.DEFAULT_GROUP_SIZE,
)
data class SessionState(
    val groupStartPos: Int = 0, val groupSize: Int = 0, val currentIndex: Int = 0,
    val viewedPositions: Set<Int> = emptySet(), val lastViewedPhotoId: Long? = null,
    val roundPending: Boolean = false, val hasSession: Boolean = false,
)
class SettingsStore(private val context: Context) {
    private val selectedFolders = stringSetPreferencesKey("selected_folders")
    private val scopeConfigured = booleanPreferencesKey("scope_configured")
    private val welcomeDone = booleanPreferencesKey("welcome_done")
    private val guideSeen = booleanPreferencesKey("guide_seen")
    private val groupSize = intPreferencesKey("group_size")
    private val sessionStart = intPreferencesKey("session_group_start")
    private val sessionGroupSize = intPreferencesKey("session_group_size")
    private val sessionIndex = intPreferencesKey("session_current_index")
    private val sessionViewed = stringPreferencesKey("session_viewed_positions")
    private val sessionLastViewed = longPreferencesKey("session_last_viewed_id")
    private val sessionRoundPending = booleanPreferencesKey("session_round_pending")
    private val prefs: Flow<Preferences> = context.dataStore.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }
    val settings: Flow<AppSettings> = prefs.map { p ->
        AppSettings(
            selectedFolders = p[selectedFolders] ?: emptySet(), scopeConfigured = p[scopeConfigured] ?: false,
            welcomeDone = p[welcomeDone] ?: false, guideSeen = p[guideSeen] ?: false,
            groupSize = DeckRules.normalizeGroupSize(p[groupSize] ?: DeckRules.DEFAULT_GROUP_SIZE),
        )
    }.distinctUntilChanged()
    suspend fun readSettings(): AppSettings = settings.first()
    suspend fun readSession(): SessionState {
        val p = prefs.first()
        val start = p[sessionStart] ?: return SessionState()
        return SessionState(
            groupStartPos = start, groupSize = p[sessionGroupSize] ?: 0, currentIndex = p[sessionIndex] ?: 0,
            viewedPositions = DeckRules.parsePositions(p[sessionViewed]),
            lastViewedPhotoId = p[sessionLastViewed]?.takeIf { it > 0L },
            roundPending = p[sessionRoundPending] ?: false, hasSession = true,
        )
    }
    private fun androidx.datastore.preferences.core.MutablePreferences.clearSessionKeys() {
        remove(sessionStart); remove(sessionGroupSize); remove(sessionIndex)
        remove(sessionViewed); remove(sessionLastViewed); remove(sessionRoundPending)
    }
    suspend fun saveSession(state: SessionState) {
        context.dataStore.edit { p ->
            p[sessionStart] = state.groupStartPos; p[sessionGroupSize] = state.groupSize
            p[sessionIndex] = state.currentIndex; p[sessionViewed] = DeckRules.formatPositions(state.viewedPositions)
            if (state.lastViewedPhotoId == null) p.remove(sessionLastViewed) else p[sessionLastViewed] = state.lastViewedPhotoId
            p[sessionRoundPending] = state.roundPending
        }
    }
    suspend fun clearSession() = context.dataStore.edit { it.clearSessionKeys() }
    suspend fun setSelectedFolders(folders: Set<String>) {
        context.dataStore.edit { p ->
            p[selectedFolders] = folders; p[scopeConfigured] = true; p.clearSessionKeys()
        }
    }
    suspend fun setGroupSize(size: Int) { context.dataStore.edit { it[groupSize] = DeckRules.normalizeGroupSize(size) } }
    suspend fun setWelcomeDone() = context.dataStore.edit { it[welcomeDone] = true }
    suspend fun setGuideSeen() = context.dataStore.edit { it[guideSeen] = true }
}
