package com.maxplay.videoplayer.data

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class VideoRepository(
    private val context: Context,
    private val store: PlaybackStore
) {
    /**
     * Syncs all videos from both MediaStore and direct filesystem scan so rare/unindexed
     * containers (.mkv, .avi, .flv, .rmvb, .vob, .wmv, .ts, .divx, etc.) appear immediately.
     */
    suspend fun syncAllVideos(): List<VideoItem> = withContext(Dispatchers.IO) {
        val byPath = LinkedHashMap<String, VideoItem>()

        // 1. Fast MediaStore index scan
        queryMediaStore(byPath)

        // 2. Deep storage scan for any unindexed video files
        val roots = getStorageRoots()
        for (root in roots) {
            if (root.exists() && root.canRead()) {
                scanDirectory(root, byPath, depth = 0)
            }
        }

        // Attach saved playback progress & recency
        byPath.values.map { item ->
            val key = item.stableKey
            val savedPos = store.getPosition(key)
            val savedDur = store.getDuration(key)
            val lastPlayed = store.getLastPlayedEpoch(key)
            item.copy(
                durationMs = if (item.durationMs > 0L) item.durationMs else savedDur,
                lastPositionMs = savedPos,
                lastPlayedEpochMs = lastPlayed
            )
        }
    }

    private fun queryMediaStore(target: MutableMap<String, VideoItem>) {
        val collection: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME
        )

        val sortOrder = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"

        runCatching {
            context.contentResolver.query(collection, projection, null, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val titleCol = cursor.getColumnIndex(MediaStore.Video.Media.TITLE)
                val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                val durCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                val modCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
                val bucketCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val path = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                    val file = if (path.isNotBlank()) File(path) else null
                    if (file != null && (!file.exists() || file.length() == 0L)) continue

                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else (file?.length() ?: 0L)
                    if (size <= 0L) continue

                    val displayName = if (nameCol >= 0) {
                        cursor.getString(nameCol).orEmpty().ifBlank { file?.name ?: "Video" }
                    } else {
                        file?.name ?: "Video"
                    }
                    val title = if (titleCol >= 0) {
                        cursor.getString(titleCol).orEmpty().ifBlank { displayName.substringBeforeLast('.') }
                    } else {
                        displayName.substringBeforeLast('.')
                    }
                    val contentUri = ContentUris.withAppendedId(collection, id)
                    val parentFile = file?.parentFile
                    val folderPath = parentFile?.absolutePath ?: ""
                    val folderName = (if (bucketCol >= 0) cursor.getString(bucketCol) else null)
                        ?.takeIf { it.isNotBlank() }
                        ?: parentFile?.name
                        ?: "Internal Storage"

                    val extension = displayName.substringAfterLast('.', "").lowercase(Locale.US)
                    val canonicalKey = canonicalPathOf(path, contentUri.toString())

                    target[canonicalKey] = VideoItem(
                        id = id,
                        title = title,
                        fileName = displayName,
                        path = path,
                        contentUri = contentUri,
                        folderPath = folderPath,
                        folderName = folderName,
                        durationMs = if (durCol >= 0) cursor.getLong(durCol).coerceAtLeast(0L) else 0L,
                        sizeBytes = size,
                        width = if (widthCol >= 0) cursor.getInt(widthCol).coerceAtLeast(0) else 0,
                        height = if (heightCol >= 0) cursor.getInt(heightCol).coerceAtLeast(0) else 0,
                        dateModifiedSec = if (modCol >= 0) cursor.getLong(modCol).coerceAtLeast(0L) else 0L,
                        mimeType = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else "video/*",
                        extension = extension
                    )
                }
            }
        }
    }

    private fun getStorageRoots(): List<File> {
        val roots = linkedSetOf<File>()
        runCatching {
            val primary = Environment.getExternalStorageDirectory()
            if (primary != null) roots.add(primary)
        }
        // Check removable SD cards or secondary volumes
        runCatching {
            val externalDirs = context.getExternalFilesDirs(null)
            for (dir in externalDirs) {
                var current = dir
                while (current != null && current.name != "Android") {
                    current = current.parentFile
                }
                current?.parentFile?.let { roots.add(it) }
            }
        }
        return roots.toList()
    }

    private fun scanDirectory(
        dir: File,
        target: MutableMap<String, VideoItem>,
        depth: Int
    ) {
        if (depth > MAX_SCAN_DEPTH) return
        val name = dir.name
        if (depth > 0 && (name.startsWith(".") || name.equals("Android", ignoreCase = true))) {
            return
        }
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (child.isDirectory) {
                if (!child.name.startsWith(".")) {
                    scanDirectory(child, target, depth + 1)
                }
            } else if (child.isFile && child.length() > 1024L) {
                val ext = child.extension.lowercase(Locale.US)
                if (ext in SUPPORTED_VIDEO_EXTENSIONS) {
                    val key = canonicalPathOf(child.absolutePath, child.absolutePath)
                    if (!target.containsKey(key)) {
                        val parent = child.parentFile
                        var durMs = 0L
                        var w = 0
                        var h = 0
                        // Skip slow MediaMetadataRetriever on huge (>500 MB) files; LibVLC reads headers on play
                        if (target.size < 250 && child.length() < 500L * 1024L * 1024L) {
                            runCatching {
                                val mmr = MediaMetadataRetriever()
                                mmr.setDataSource(child.absolutePath)
                                durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                    ?.toLongOrNull() ?: 0L
                                w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                                    ?.toIntOrNull() ?: 0
                                h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                                    ?.toIntOrNull() ?: 0
                                mmr.release()
                            }
                        }
                        target[key] = VideoItem(
                            id = key.hashCode().toLong(),
                            title = child.nameWithoutExtension,
                            fileName = child.name,
                            path = child.absolutePath,
                            contentUri = Uri.fromFile(child),
                            folderPath = parent?.absolutePath ?: "",
                            folderName = parent?.name ?: "Storage",
                            durationMs = durMs,
                            sizeBytes = child.length(),
                            width = w,
                            height = h,
                            dateModifiedSec = child.lastModified() / 1000L,
                            mimeType = "video/$ext",
                            extension = ext
                        )
                    }
                }
            }
        }
    }

    fun groupByFolder(videos: List<VideoItem>, sort: SortOption): List<VideoFolder> {
        val grouped = videos.groupBy { it.folderPath.ifBlank { it.folderName } }
        val folders = grouped.values.map { list ->
            val first = list.first()
            VideoFolder(
                folderPath = first.folderPath,
                folderName = first.folderName,
                videos = sortVideos(list, sort)
            )
        }
        return when (sort) {
            SortOption.NAME_ASC -> folders.sortedBy { it.folderName.lowercase(Locale.US) }
            SortOption.NAME_DESC -> folders.sortedByDescending { it.folderName.lowercase(Locale.US) }
            SortOption.DATE_DESC -> folders.sortedByDescending { it.latestModifiedSec }
            SortOption.DATE_ASC -> folders.sortedBy { it.latestModifiedSec }
            SortOption.SIZE_DESC -> folders.sortedByDescending { it.totalSizeBytes }
            SortOption.DURATION_DESC -> folders.sortedByDescending { f -> f.videos.sumOf { it.durationMs } }
        }
    }

    fun sortVideos(videos: List<VideoItem>, sort: SortOption): List<VideoItem> = when (sort) {
        SortOption.NAME_ASC -> videos.sortedBy { it.title.lowercase(Locale.US) }
        SortOption.NAME_DESC -> videos.sortedByDescending { it.title.lowercase(Locale.US) }
        SortOption.DATE_DESC -> videos.sortedByDescending { it.dateModifiedSec }
        SortOption.DATE_ASC -> videos.sortedBy { it.dateModifiedSec }
        SortOption.SIZE_DESC -> videos.sortedByDescending { it.sizeBytes }
        SortOption.DURATION_DESC -> videos.sortedByDescending { it.durationMs }
    }

    fun findNearbySubtitles(videoPath: String): List<File> {
        if (videoPath.isBlank()) return emptyList()
        val videoFile = File(videoPath)
        val parent = videoFile.parentFile ?: return emptyList()
        val baseName = videoFile.nameWithoutExtension.lowercase(Locale.US)
        val files = runCatching { parent.listFiles() }.getOrNull() ?: return emptyList()
        return files.filter { file ->
            file.isFile && file.extension.lowercase(Locale.US) in SUBTITLE_EXTENSIONS
        }.sortedByDescending { file ->
            file.nameWithoutExtension.lowercase(Locale.US).startsWith(baseName)
        }
    }

    private fun canonicalPathOf(path: String, fallback: String): String {
        if (path.isBlank()) return fallback
        return runCatching { File(path).canonicalPath }.getOrDefault(path)
    }

    companion object {
        private const val MAX_SCAN_DEPTH = 7

        val SUPPORTED_VIDEO_EXTENSIONS = setOf(
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "3gp", "3g2",
            "ts", "m2ts", "mts", "m4v", "mpg", "mpeg", "vob", "ogv", "rm",
            "rmvb", "asf", "f4v", "divx", "xvid", "mxf", "dv", "h264", "h265",
            "hevc", "m3u8"
        )

        val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "sub", "smi", "idx")
    }
}
