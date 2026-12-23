package com.maxplay.videoplayer.data

object PlaylistHolder {
    @Volatile
    var currentQueue: List<VideoItem> = emptyList()

    @Volatile
    var currentIndex: Int = 0

    fun setQueue(items: List<VideoItem>, startIndex: Int) {
        currentQueue = items
        currentIndex = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    }

    fun getCurrent(): VideoItem? = currentQueue.getOrNull(currentIndex)
}
