package com.example.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.vioDataStore: DataStore<Preferences> by preferencesDataStore(name = "vio_settings")

enum class ThemeMode { DARK, LIGHT, SYSTEM }

data class BackgroundConfig(
    val uri: String = "",
    val scale: Float = 1.0f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val opacity: Float = 0.42f,
    val blurDp: Float = 4f,
    val dimAlpha: Float = 0.58f
)

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val darkBackground: BackgroundConfig = BackgroundConfig(),
    val lightBackground: BackgroundConfig = BackgroundConfig(opacity = 0.28f, dimAlpha = 0.25f),
    val terminalFontSizeSp: Float = 13f,
    val editorFontSizeSp: Float = 13f,
    val editorAutoSave: Boolean = true,
    val activeDistroId: String = "vio-userspace",
    val offlineMode: Boolean = false,
    val requireToolApproval: Boolean = true,
    val githubTokenEncrypted: String = "",
    val githubUsername: String = "",
    val lastSelectedAiToolId: String = "quick-kilo-code",
    val lastSelectedProfileId: String = "profile-gemini"
)

class SettingsDataStore(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val TERMINAL_FONT_SIZE = floatPreferencesKey("terminal_font_size")
        val EDITOR_FONT_SIZE = floatPreferencesKey("editor_font_size")
        val EDITOR_AUTO_SAVE = booleanPreferencesKey("editor_auto_save")
        val ACTIVE_DISTRO_ID = stringPreferencesKey("active_distro_id")
        val OFFLINE_MODE = booleanPreferencesKey("offline_mode")
        val REQUIRE_TOOL_APPROVAL = booleanPreferencesKey("require_tool_approval")
        val GITHUB_TOKEN_ENC = stringPreferencesKey("github_token_enc")
        val GITHUB_USERNAME = stringPreferencesKey("github_username")
        val LAST_SELECTED_AI_TOOL_ID = stringPreferencesKey("last_selected_ai_tool_id")
        val LAST_SELECTED_PROFILE_ID = stringPreferencesKey("last_selected_profile_id")

        // Dark background
        val DARK_BG_URI = stringPreferencesKey("dark_bg_uri")
        val DARK_BG_SCALE = floatPreferencesKey("dark_bg_scale")
        val DARK_BG_OFFSET_X = floatPreferencesKey("dark_bg_offset_x")
        val DARK_BG_OFFSET_Y = floatPreferencesKey("dark_bg_offset_y")
        val DARK_BG_OPACITY = floatPreferencesKey("dark_bg_opacity")
        val DARK_BG_BLUR = floatPreferencesKey("dark_bg_blur")
        val DARK_BG_DIM = floatPreferencesKey("dark_bg_dim")

        // Light background
        val LIGHT_BG_URI = stringPreferencesKey("light_bg_uri")
        val LIGHT_BG_SCALE = floatPreferencesKey("light_bg_scale")
        val LIGHT_BG_OFFSET_X = floatPreferencesKey("light_bg_offset_x")
        val LIGHT_BG_OFFSET_Y = floatPreferencesKey("light_bg_offset_y")
        val LIGHT_BG_OPACITY = floatPreferencesKey("light_bg_opacity")
        val LIGHT_BG_BLUR = floatPreferencesKey("light_bg_blur")
        val LIGHT_BG_DIM = floatPreferencesKey("light_bg_dim")
    }

    val settingsFlow: Flow<AppSettings> = context.vioDataStore.data.map { prefs ->
        val themeStr = prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name
        val themeMode = runCatching { ThemeMode.valueOf(themeStr) }.getOrDefault(ThemeMode.DARK)
        AppSettings(
            themeMode = themeMode,
            darkBackground = BackgroundConfig(
                uri = prefs[Keys.DARK_BG_URI] ?: "",
                scale = prefs[Keys.DARK_BG_SCALE] ?: 1f,
                offsetX = prefs[Keys.DARK_BG_OFFSET_X] ?: 0f,
                offsetY = prefs[Keys.DARK_BG_OFFSET_Y] ?: 0f,
                opacity = prefs[Keys.DARK_BG_OPACITY] ?: 0.42f,
                blurDp = prefs[Keys.DARK_BG_BLUR] ?: 4f,
                dimAlpha = prefs[Keys.DARK_BG_DIM] ?: 0.58f
            ),
            lightBackground = BackgroundConfig(
                uri = prefs[Keys.LIGHT_BG_URI] ?: "",
                scale = prefs[Keys.LIGHT_BG_SCALE] ?: 1f,
                offsetX = prefs[Keys.LIGHT_BG_OFFSET_X] ?: 0f,
                offsetY = prefs[Keys.LIGHT_BG_OFFSET_Y] ?: 0f,
                opacity = prefs[Keys.LIGHT_BG_OPACITY] ?: 0.28f,
                blurDp = prefs[Keys.LIGHT_BG_BLUR] ?: 4f,
                dimAlpha = prefs[Keys.LIGHT_BG_DIM] ?: 0.25f
            ),
            terminalFontSizeSp = prefs[Keys.TERMINAL_FONT_SIZE] ?: 13f,
            editorFontSizeSp = prefs[Keys.EDITOR_FONT_SIZE] ?: 13f,
            editorAutoSave = prefs[Keys.EDITOR_AUTO_SAVE] ?: true,
            activeDistroId = prefs[Keys.ACTIVE_DISTRO_ID] ?: "vio-userspace",
            offlineMode = prefs[Keys.OFFLINE_MODE] ?: false,
            requireToolApproval = prefs[Keys.REQUIRE_TOOL_APPROVAL] ?: true,
            githubTokenEncrypted = prefs[Keys.GITHUB_TOKEN_ENC] ?: "",
            githubUsername = prefs[Keys.GITHUB_USERNAME] ?: "",
            lastSelectedAiToolId = prefs[Keys.LAST_SELECTED_AI_TOOL_ID] ?: "quick-kilo-code",
            lastSelectedProfileId = prefs[Keys.LAST_SELECTED_PROFILE_ID] ?: "profile-gemini"
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.vioDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updateBackground(isDark: Boolean, config: BackgroundConfig) {
        context.vioDataStore.edit { prefs ->
            if (isDark) {
                prefs[Keys.DARK_BG_URI] = config.uri
                prefs[Keys.DARK_BG_SCALE] = config.scale
                prefs[Keys.DARK_BG_OFFSET_X] = config.offsetX
                prefs[Keys.DARK_BG_OFFSET_Y] = config.offsetY
                prefs[Keys.DARK_BG_OPACITY] = config.opacity
                prefs[Keys.DARK_BG_BLUR] = config.blurDp
                prefs[Keys.DARK_BG_DIM] = config.dimAlpha
            } else {
                prefs[Keys.LIGHT_BG_URI] = config.uri
                prefs[Keys.LIGHT_BG_SCALE] = config.scale
                prefs[Keys.LIGHT_BG_OFFSET_X] = config.offsetX
                prefs[Keys.LIGHT_BG_OFFSET_Y] = config.offsetY
                prefs[Keys.LIGHT_BG_OPACITY] = config.opacity
                prefs[Keys.LIGHT_BG_BLUR] = config.blurDp
                prefs[Keys.LIGHT_BG_DIM] = config.dimAlpha
            }
        }
    }

    suspend fun setTerminalFontSize(size: Float) {
        context.vioDataStore.edit { it[Keys.TERMINAL_FONT_SIZE] = size.coerceIn(9f, 24f) }
    }

    suspend fun setEditorFontSize(size: Float) {
        context.vioDataStore.edit { it[Keys.EDITOR_FONT_SIZE] = size.coerceIn(9f, 24f) }
    }

    suspend fun setEditorAutoSave(enabled: Boolean) {
        context.vioDataStore.edit { it[Keys.EDITOR_AUTO_SAVE] = enabled }
    }

    suspend fun setActiveDistroId(id: String) {
        context.vioDataStore.edit { it[Keys.ACTIVE_DISTRO_ID] = id }
    }

    suspend fun setOfflineMode(enabled: Boolean) {
        context.vioDataStore.edit { it[Keys.OFFLINE_MODE] = enabled }
    }

    suspend fun setRequireToolApproval(enabled: Boolean) {
        context.vioDataStore.edit { it[Keys.REQUIRE_TOOL_APPROVAL] = enabled }
    }

    suspend fun setGitHubAuth(encryptedToken: String, username: String) {
        context.vioDataStore.edit {
            it[Keys.GITHUB_TOKEN_ENC] = encryptedToken
            it[Keys.GITHUB_USERNAME] = username
        }
    }

    suspend fun setLastSelectedAiSelection(toolId: String?, profileId: String?) {
        context.vioDataStore.edit { prefs ->
            if (!toolId.isNullOrBlank()) prefs[Keys.LAST_SELECTED_AI_TOOL_ID] = toolId
            if (!profileId.isNullOrBlank()) prefs[Keys.LAST_SELECTED_PROFILE_ID] = profileId
        }
    }
}
