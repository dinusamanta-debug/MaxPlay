package com.maxplay.videoplayer.data

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

class PlaybackStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun savePosition(key: String, positionMs: Long, durationMs: Long, title: String) {
        val normalizedPos = if (durationMs > 0L && positionMs >= durationMs * 0.96) {
            0L
        } else {
            positionMs.coerceAtLeast(0L)
        }
        val now = System.currentTimeMillis()
        prefs.edit()
            .putLong(POS_PREFIX + key, normalizedPos)
            .putLong(DUR_PREFIX + key, durationMs)
            .putLong(TIME_PREFIX + key, now)
            .putString(LAST_PLAYED_KEY, key)
            .putString(LAST_PLAYED_TITLE, title)
            .apply()
    }

    fun getPosition(key: String): Long = prefs.getLong(POS_PREFIX + key, 0L)

    fun getDuration(key: String): Long = prefs.getLong(DUR_PREFIX + key, 0L)

    fun getLastPlayedEpoch(key: String): Long = prefs.getLong(TIME_PREFIX + key, 0L)

    fun getLastPlayedKey(): String? = prefs.getString(LAST_PLAYED_KEY, null)

    fun clearPosition(key: String) {
        prefs.edit()
            .putLong(POS_PREFIX + key, 0L)
            .apply()
    }

    fun getSortOption(): SortOption {
        val name = prefs.getString(KEY_SORT, SortOption.DATE_DESC.name)
        return SortOption.entries.firstOrNull { it.name == name } ?: SortOption.DATE_DESC
    }

    fun setSortOption(option: SortOption) {
        prefs.edit().putString(KEY_SORT, option.name).apply()
    }

    fun isGridView(): Boolean = prefs.getBoolean(KEY_GRID_VIEW, false)

    fun setGridView(grid: Boolean) {
        prefs.edit().putBoolean(KEY_GRID_VIEW, grid).apply()
    }

    fun getThemeMode(): Int = prefs.getInt(KEY_THEME_MODE, AppCompatDelegate.MODE_NIGHT_YES)

    fun setThemeMode(mode: Int) {
        prefs.edit().putInt(KEY_THEME_MODE, mode).apply()
    }

    fun getDecoderMode(): DecoderMode {
        val name = prefs.getString(KEY_DECODER, DecoderMode.HARDWARE.name)
        return DecoderMode.entries.firstOrNull { it.name == name } ?: DecoderMode.HARDWARE
    }

    fun setDecoderMode(mode: DecoderMode) {
        prefs.edit().putString(KEY_DECODER, mode.name).apply()
    }

    fun getSavedBrightness(): Float = prefs.getFloat(KEY_BRIGHTNESS, -1f)

    fun setSavedBrightness(brightness: Float) {
        prefs.edit().putFloat(KEY_BRIGHTNESS, brightness.coerceIn(0.01f, 1.0f)).apply()
    }

    fun isAllFilesBannerDismissed(): Boolean = prefs.getBoolean(KEY_BANNER_DISMISSED, false)

    fun dismissAllFilesBanner() {
        prefs.edit().putBoolean(KEY_BANNER_DISMISSED, true).apply()
    }

    fun saveLastSubtitle(key: String, subPath: String) {
        prefs.edit().putString(SUB_PREFIX + key, subPath).apply()
    }

    fun getLastSubtitle(key: String): String? = prefs.getString(SUB_PREFIX + key, null)

    fun isUseTextureView(): Boolean = prefs.getBoolean(KEY_USE_TEXTURE_VIEW, true)

    fun setUseTextureView(useTexture: Boolean) {
        prefs.edit().putBoolean(KEY_USE_TEXTURE_VIEW, useTexture).apply()
    }

    companion object {
        private const val PREFS_NAME = "maxplay_store"
        private const val POS_PREFIX = "pos_"
        private const val DUR_PREFIX = "dur_"
        private const val TIME_PREFIX = "time_"
        private const val SUB_PREFIX = "sub_"
        private const val LAST_PLAYED_KEY = "last_played_key"
        private const val LAST_PLAYED_TITLE = "last_played_title"
        private const val KEY_SORT = "sort_option"
        private const val KEY_GRID_VIEW = "grid_view"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DECODER = "decoder_mode"
        private const val KEY_BRIGHTNESS = "player_brightness"
        private const val KEY_BANNER_DISMISSED = "all_files_banner_dismissed"
        private const val KEY_USE_TEXTURE_VIEW = "use_texture_view"
    }
}
