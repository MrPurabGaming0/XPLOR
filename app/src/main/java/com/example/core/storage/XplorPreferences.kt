package com.example.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.common.SortDirection
import com.example.core.common.SortOption
import com.example.core.common.ViewMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.xplorDataStore: DataStore<Preferences> by preferencesDataStore(name = "xplor_prefs")

data class AdbMetadataState(
    val isPaired: Boolean = false,
    val lastHost: String = "127.0.0.1",
    val lastPort: Int = 0,
    val lastConnectedMillis: Long = 0L,
    val lastShellUid: String = "",
    val lastAndroidVersion: String = "",
    val keepForegroundService: Boolean = false,
    val autoReconnectOnResume: Boolean = true
)

data class BrowserUiPreferences(
    val viewMode: ViewMode = ViewMode.LIST,
    val sortOption: SortOption = SortOption.NAME,
    val sortDirection: SortDirection = SortDirection.ASCENDING,
    val showHiddenFiles: Boolean = false,
    val confirmBeforeDelete: Boolean = true
)

class XplorPreferences(private val context: Context) {
    private object Keys {
        val ADB_PAIRED = booleanPreferencesKey("adb_paired")
        val ADB_LAST_HOST = stringPreferencesKey("adb_last_host")
        val ADB_LAST_PORT = intPreferencesKey("adb_last_port")
        val ADB_LAST_CONNECTED = longPreferencesKey("adb_last_connected")
        val ADB_LAST_UID = stringPreferencesKey("adb_last_uid")
        val ADB_LAST_ANDROID = stringPreferencesKey("adb_last_android")
        val ADB_KEEP_FGS = booleanPreferencesKey("adb_keep_fgs")
        val ADB_AUTO_RECONNECT = booleanPreferencesKey("adb_auto_reconnect")

        val VIEW_MODE = stringPreferencesKey("ui_view_mode")
        val SORT_OPTION = stringPreferencesKey("ui_sort_option")
        val SORT_DIRECTION = stringPreferencesKey("ui_sort_direction")
        val SHOW_HIDDEN = booleanPreferencesKey("ui_show_hidden")
        val CONFIRM_DELETE = booleanPreferencesKey("ui_confirm_delete")
    }

    val adbMetadata: Flow<AdbMetadataState> = context.xplorDataStore.data.map { prefs ->
        AdbMetadataState(
            isPaired = prefs[Keys.ADB_PAIRED] ?: false,
            lastHost = prefs[Keys.ADB_LAST_HOST] ?: "127.0.0.1",
            lastPort = prefs[Keys.ADB_LAST_PORT] ?: 0,
            lastConnectedMillis = prefs[Keys.ADB_LAST_CONNECTED] ?: 0L,
            lastShellUid = prefs[Keys.ADB_LAST_UID] ?: "",
            lastAndroidVersion = prefs[Keys.ADB_LAST_ANDROID] ?: "",
            keepForegroundService = prefs[Keys.ADB_KEEP_FGS] ?: false,
            autoReconnectOnResume = prefs[Keys.ADB_AUTO_RECONNECT] ?: true
        )
    }

    val browserPreferences: Flow<BrowserUiPreferences> = context.xplorDataStore.data.map { prefs ->
        BrowserUiPreferences(
            viewMode = prefs[Keys.VIEW_MODE]?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() } ?: ViewMode.LIST,
            sortOption = prefs[Keys.SORT_OPTION]?.let { runCatching { SortOption.valueOf(it) }.getOrNull() } ?: SortOption.NAME,
            sortDirection = prefs[Keys.SORT_DIRECTION]?.let { runCatching { SortDirection.valueOf(it) }.getOrNull() } ?: SortDirection.ASCENDING,
            showHiddenFiles = prefs[Keys.SHOW_HIDDEN] ?: false,
            confirmBeforeDelete = prefs[Keys.CONFIRM_DELETE] ?: true
        )
    }

    suspend fun savePairingSuccess(host: String) {
        context.xplorDataStore.edit { prefs ->
            prefs[Keys.ADB_PAIRED] = true
            prefs[Keys.ADB_LAST_HOST] = host
        }
    }

    suspend fun saveConnectionSuccess(host: String, port: Int, shellUid: String, androidVersion: String) {
        context.xplorDataStore.edit { prefs ->
            prefs[Keys.ADB_PAIRED] = true
            prefs[Keys.ADB_LAST_HOST] = host
            prefs[Keys.ADB_LAST_PORT] = port
            prefs[Keys.ADB_LAST_CONNECTED] = System.currentTimeMillis()
            prefs[Keys.ADB_LAST_UID] = shellUid
            prefs[Keys.ADB_LAST_ANDROID] = androidVersion
        }
    }

    suspend fun clearPairingMetadata() {
        context.xplorDataStore.edit { prefs ->
            prefs[Keys.ADB_PAIRED] = false
            prefs.remove(Keys.ADB_LAST_PORT)
            prefs.remove(Keys.ADB_LAST_CONNECTED)
            prefs.remove(Keys.ADB_LAST_UID)
        }
    }

    suspend fun setKeepForegroundService(enabled: Boolean) {
        context.xplorDataStore.edit { it[Keys.ADB_KEEP_FGS] = enabled }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.xplorDataStore.edit { it[Keys.ADB_AUTO_RECONNECT] = enabled }
    }

    suspend fun setViewMode(mode: ViewMode) {
        context.xplorDataStore.edit { it[Keys.VIEW_MODE] = mode.name }
    }

    suspend fun setSort(option: SortOption, direction: SortDirection) {
        context.xplorDataStore.edit {
            it[Keys.SORT_OPTION] = option.name
            it[Keys.SORT_DIRECTION] = direction.name
        }
    }

    suspend fun setShowHiddenFiles(show: Boolean) {
        context.xplorDataStore.edit { it[Keys.SHOW_HIDDEN] = show }
    }

    suspend fun setConfirmDelete(confirm: Boolean) {
        context.xplorDataStore.edit { it[Keys.CONFIRM_DELETE] = confirm }
    }
}
