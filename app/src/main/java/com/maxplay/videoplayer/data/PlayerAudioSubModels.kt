package com.maxplay.videoplayer.data

data class EqualizerSettings(
    val enabled: Boolean = false,
    val presetName: String = "Flat",
    val preAmp: Float = 0f,
    val bands: List<Float> = List(BAND_COUNT) { 0f }
) {
    companion object {
        const val BAND_COUNT = 10
        val BAND_LABELS = arrayOf("31Hz", "63Hz", "125Hz", "250Hz", "500Hz", "1kHz", "2kHz", "4kHz", "8kHz", "16kHz")
    }
}

data class EqualizerPreset(
    val name: String,
    val preAmp: Float,
    val bands: List<Float>
)

object EqualizerPresets {
    val ALL: List<EqualizerPreset> = listOf(
        EqualizerPreset("Flat", 0f, listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
        EqualizerPreset("Bass Boost", 2f, listOf(8f, 7f, 5.5f, 3f, 0.5f, 0f, 0f, 0f, 0f, 0f)),
        EqualizerPreset("Voice / Dialogue", 4f, listOf(-3f, -2f, 0f, 3f, 6f, 7f, 5.5f, 2f, 0f, -1f)),
        EqualizerPreset("Cinema", 3f, listOf(6f, 5f, 3f, 0.5f, 2.5f, 4f, 3f, 4f, 5f, 4f)),
        EqualizerPreset("Night Mode", 5f, listOf(-4f, -3f, -1f, 3f, 5f, 6f, 4f, 1f, -2f, -4f)),
        EqualizerPreset("Treble Boost", 1f, listOf(0f, 0f, 0f, 0f, 0f, 2f, 4f, 6f, 7.5f, 8f)),
        EqualizerPreset("Pop", 1f, listOf(-1f, 1f, 4f, 5f, 3f, 0f, -1f, 1f, 3f, 4f)),
        EqualizerPreset("Rock", 2f, listOf(6f, 5f, 3f, -2f, -3f, 1f, 4f, 6f, 7f, 7f)),
        EqualizerPreset("Classical", 1f, listOf(4f, 3f, 1f, 0f, -1f, -1f, 0f, 2f, 4f, 5f))
    )
}

data class SubtitleStyleSettings(
    /**
     * VLC --freetype-rel-fontsize (smaller number = larger subtitle on screen).
     * 24=Small, 20=Medium, 16=Large, 13=Extra Large, 10=Huge
     */
    val relFontSize: Int = 18,
    val colorRgb: Int = 0xFFFFFF,
    val bgColorRgb: Int = 0x000000,
    val bgOpacity: Int = 120,
    val bold: Boolean = false,
    /**
     * VLC --freetype-outline-thickness: 0=None, 2=Thin, 4=Normal, 6=Thick
     */
    val outlineThickness: Int = 4,
    /**
     * VLC --sub-margin (bottom margin in px)
     */
    val marginPx: Int = 24
) {
    fun fontSizeDisplaySp(): Float = when {
        relFontSize <= 11 -> 22f
        relFontSize <= 14 -> 19f
        relFontSize <= 17 -> 17f
        relFontSize <= 21 -> 15f
        else -> 13f
    }

    fun toVlcOptions(): List<String> {
        val opts = mutableListOf(
            "--freetype-rel-fontsize=$relFontSize",
            "--freetype-color=$colorRgb",
            "--freetype-background-color=$bgColorRgb",
            "--freetype-background-opacity=${bgOpacity.coerceIn(0, 255)}",
            "--freetype-outline-thickness=${outlineThickness.coerceIn(0, 6)}",
            "--sub-margin=${marginPx.coerceIn(0, 180)}"
        )
        if (bold) {
            opts.add("--freetype-bold")
        }
        return opts
    }

    companion object {
        val COLOR_OPTIONS = listOf(
            "White" to 0xFFFFFF,
            "Yellow" to 0xFFE033,
            "Cyan" to 0x00E5FF,
            "Green" to 0x69F0AE,
            "Orange" to 0xFFB74D
        )
        val BG_COLOR_OPTIONS = listOf(
            "Black" to 0x000000,
            "Dark Navy" to 0x0A1526,
            "Charcoal" to 0x22262E
        )
        val SIZE_OPTIONS = listOf(
            "Small" to 24,
            "Normal" to 18,
            "Large" to 15,
            "XL" to 12,
            "Huge" to 10
        )
        val BG_OPACITY_OPTIONS = listOf(
            "Off" to 0,
            "Light" to 110,
            "Medium" to 175,
            "Solid" to 235
        )
        val OUTLINE_OPTIONS = listOf(
            "None" to 0,
            "Thin" to 2,
            "Normal" to 4,
            "Thick" to 6
        )
    }
}
