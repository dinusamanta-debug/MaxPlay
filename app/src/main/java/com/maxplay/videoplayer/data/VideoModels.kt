package com.maxplay.videoplayer.data

import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

data class VideoItem(
    val id: Long,
    val title: String,
    val fileName: String,
    val path: String,
    val contentUri: Uri,
    val folderPath: String,
    val folderName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateModifiedSec: Long,
    val mimeType: String,
    val extension: String,
    val lastPositionMs: Long = 0L,
    val lastPlayedEpochMs: Long = 0L
) {
    val stableKey: String
        get() = path.ifBlank { contentUri.toString() }

    val progressPercent: Int
        get() {
            if (durationMs <= 0L || lastPositionMs <= 0L) return 0
            return ((lastPositionMs.toDouble() / durationMs.toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 100)
        }

    val isNew: Boolean
        get() {
            if (lastPlayedEpochMs > 0L) return false
            val sevenDaysSec = 7L * 24L * 3600L
            val nowSec = System.currentTimeMillis() / 1000L
            return (nowSec - dateModifiedSec) in 0..sevenDaysSec
        }

    val resolutionLabel: String
        get() {
            val maxDim = maxOf(width, height)
            val minDim = minOf(width, height)
            return when {
                maxDim >= 3800 || minDim >= 2100 -> "4K"
                maxDim >= 2500 || minDim >= 1400 -> "2K"
                maxDim >= 1900 || minDim >= 1000 -> "1080p"
                maxDim >= 1200 || minDim >= 700 -> "720p"
                minDim >= 480 -> "480p"
                else -> ""
            }
        }

    val badgeLabel: String
        get() = when {
            resolutionLabel == "4K" || resolutionLabel == "2K" -> "$resolutionLabel ${extension.uppercase(Locale.US)}"
            extension.isNotBlank() -> extension.uppercase(Locale.US)
            resolutionLabel.isNotBlank() -> resolutionLabel
            else -> "VIDEO"
        }
}

data class VideoFolder(
    val folderPath: String,
    val folderName: String,
    val videos: List<VideoItem>
) {
    val videoCount: Int get() = videos.size
    val totalSizeBytes: Long get() = videos.sumOf { it.sizeBytes }
    val latestModifiedSec: Long get() = videos.maxOfOrNull { it.dateModifiedSec } ?: 0L
    val newCount: Int get() = videos.count { it.isNew }
}

enum class SortOption(val label: String) {
    NAME_ASC("Name (A–Z)"),
    NAME_DESC("Name (Z–A)"),
    DATE_DESC("Date (Newest first)"),
    DATE_ASC("Date (Oldest first)"),
    SIZE_DESC("Size (Largest first)"),
    DURATION_DESC("Duration (Longest first)")
}

enum class DecoderMode(val shortLabel: String, val fullLabel: String) {
    HARDWARE("HW", "Hardware Decoder"),
    HARDWARE_PLUS("HW+", "Hardware+ Decoder"),
    SOFTWARE("SW", "Software Decoder");

    fun next(): DecoderMode = when (this) {
        HARDWARE -> HARDWARE_PLUS
        HARDWARE_PLUS -> SOFTWARE
        SOFTWARE -> HARDWARE
    }
}

enum class AspectMode(val label: String) {
    FIT("Best Fit"),
    FILL_CROP("Crop / Fill"),
    STRETCH("Stretch"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3"),
    ZOOM_130("Zoom 130%");

    fun next(): AspectMode {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }
}

object FormatUtils {
    private val dateFormat = SimpleDateFormat("dd MMM yyyy", Locale.US)

    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "00:00"
        val totalSeconds = ms / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt()
            .coerceIn(0, units.lastIndex)
        val value = bytes / 1024.0.pow(digitGroups.toDouble())
        return if (digitGroups >= 2) {
            String.format(Locale.US, "%.1f %s", value, units[digitGroups])
        } else {
            String.format(Locale.US, "%.0f %s", value, units[digitGroups])
        }
    }

    fun formatDate(epochSec: Long): String {
        if (epochSec <= 0L) return ""
        return dateFormat.format(Date(epochSec * 1000L))
    }

    fun formatSignedDelta(deltaMs: Long): String {
        val prefix = if (deltaMs >= 0) "+" else "-"
        return "[$prefix${formatDuration(kotlin.math.abs(deltaMs))}]"
    }
}
