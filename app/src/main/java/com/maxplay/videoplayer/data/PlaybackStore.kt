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

    fun isLargeFileBoostEnabled(): Boolean = prefs.getBoolean(KEY_LARGE_FILE_BOOST, true)

    fun setLargeFileBoostEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LARGE_FILE_BOOST, enabled).apply()
    }

    fun getEqualizerSettings(): EqualizerSettings {
        val enabled = prefs.getBoolean(KEY_EQ_ENABLED, false)
        val preset = prefs.getString(KEY_EQ_PRESET, "Flat") ?: "Flat"
        val preAmp = prefs.getFloat(KEY_EQ_PREAMP, 0f).coerceIn(-20f, 20f)
        val rawBands = prefs.getString(KEY_EQ_BANDS, null)
        val bands = if (!rawBands.isNullOrBlank()) {
            val parsed = rawBands.split(",").mapNotNull { it.toFloatOrNull()?.coerceIn(-20f, 20f) }
            if (parsed.size == EqualizerSettings.BAND_COUNT) parsed else List(EqualizerSettings.BAND_COUNT) { 0f }
        } else {
            List(EqualizerSettings.BAND_COUNT) { 0f }
        }
        return EqualizerSettings(enabled, preset, preAmp, bands)
    }

    fun saveEqualizerSettings(settings: EqualizerSettings) {
        val bandsCsv = settings.bands.joinToString(",")
        prefs.edit()
            .putBoolean(KEY_EQ_ENABLED, settings.enabled)
            .putString(KEY_EQ_PRESET, settings.presetName)
            .putFloat(KEY_EQ_PREAMP, settings.preAmp.coerceIn(-20f, 20f))
            .putString(KEY_EQ_BANDS, bandsCsv)
            .apply()
    }

    fun getSubtitleStyle(): SubtitleStyleSettings {
        return SubtitleStyleSettings(
            relFontSize = prefs.getInt(KEY_SUB_REL_SIZE, 18),
            colorRgb = prefs.getInt(KEY_SUB_COLOR, 0xFFFFFF),
            bgColorRgb = prefs.getInt(KEY_SUB_BG_COLOR, 0x000000),
            bgOpacity = prefs.getInt(KEY_SUB_BG_OPACITY, 120),
            bold = prefs.getBoolean(KEY_SUB_BOLD, false),
            outlineThickness = prefs.getInt(KEY_SUB_OUTLINE, 4),
            marginPx = prefs.getInt(KEY_SUB_MARGIN, 24)
        )
    }

    fun saveSubtitleStyle(style: SubtitleStyleSettings) {
        prefs.edit()
            .putInt(KEY_SUB_REL_SIZE, style.relFontSize)
            .putInt(KEY_SUB_COLOR, style.colorRgb)
            .putInt(KEY_SUB_BG_COLOR, style.bgColorRgb)
            .putInt(KEY_SUB_BG_OPACITY, style.bgOpacity)
            .putBoolean(KEY_SUB_BOLD, style.bold)
            .putInt(KEY_SUB_OUTLINE, style.outlineThickness)
            .putInt(KEY_SUB_MARGIN, style.marginPx)
            .apply()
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
        private const val KEY_LARGE_FILE_BOOST = "large_file_boost"
        private const val KEY_EQ_ENABLED = "eq_enabled"
        private const val KEY_EQ_PRESET = "eq_preset"
        private const val KEY_EQ_PREAMP = "eq_preamp"
        private const val KEY_EQ_BANDS = "eq_bands"
        private const val KEY_SUB_REL_SIZE = "sub_rel_size"
        private const val KEY_SUB_COLOR = "sub_color"
        private const val KEY_SUB_BG_COLOR = "sub_bg_color"
        private const val KEY_SUB_BG_OPACITY = "sub_bg_opacity"
        private const val KEY_SUB_BOLD = "sub_bold"
        private const val KEY_SUB_OUTLINE = "sub_outline"
        private const val KEY_SUB_MARGIN = "sub_margin"
    }
}
