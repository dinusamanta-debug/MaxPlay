package com.maxplay.videoplayer

import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.maxplay.videoplayer.data.DecoderMode
import com.maxplay.videoplayer.data.FormatUtils
import com.maxplay.videoplayer.data.PlaybackStore
import com.maxplay.videoplayer.data.PlaylistHolder
import com.maxplay.videoplayer.data.SortOption
import com.maxplay.videoplayer.data.VideoFolder
import com.maxplay.videoplayer.data.VideoItem
import com.maxplay.videoplayer.data.VideoRepository
import com.maxplay.videoplayer.databinding.ActivityMainBinding
import com.maxplay.videoplayer.ui.FolderAdapter
import com.maxplay.videoplayer.ui.VideoAdapter
import com.maxplay.videoplayer.util.StoragePermissionHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: PlaybackStore
    private lateinit var repository: VideoRepository

    private lateinit var folderAdapter: FolderAdapter
    private lateinit var videoAdapter: VideoAdapter

    private var allVideos: List<VideoItem> = emptyList()
    private var allFolders: List<VideoFolder> = emptyList()

    private var currentTab: Int = TAB_FOLDERS
    private var openedFolder: VideoFolder? = null
    private var searchQuery: String = ""
    private var isSyncing = false
    private var syncJob: Job? = null
    private var debounceObserverJob: Job? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (StoragePermissionHelper.hasMediaPermission(this)) {
            syncVideos(showSpinner = true)
        } else {
            showPermissionState()
        }
    }

    private val allFilesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateAllFilesBanner()
        if (StoragePermissionHelper.hasMediaPermission(this)) {
            syncVideos(showSpinner = true)
        }
    }

    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            debounceObserverJob?.cancel()
            debounceObserverJob = lifecycleScope.launch {
                delay(650)
                if (StoragePermissionHelper.hasMediaPermission(this@MainActivity)) {
                    syncVideos(showSpinner = false)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = PlaybackStore(this)
        repository = VideoRepository(this, store)

        setupAdapters()
        setupUiListeners()
        setupBackHandler()
        registerMediaObserver()

        if (StoragePermissionHelper.hasMediaPermission(this)) {
            syncVideos(showSpinner = true)
        } else {
            showPermissionState()
            permissionLauncher.launch(StoragePermissionHelper.requiredMediaPermissions())
        }
    }

    override fun onResume() {
        super.onResume()
        updateAllFilesBanner()
        if (StoragePermissionHelper.hasMediaPermission(this)) {
            // Refresh resume progress & any newly downloaded videos automatically
            if (allVideos.isEmpty()) {
                syncVideos(showSpinner = true)
            } else {
                refreshSavedProgressAndRender()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { contentResolver.unregisterContentObserver(mediaObserver) }
    }

    private fun registerMediaObserver() {
        runCatching {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            contentResolver.registerContentObserver(uri, true, mediaObserver)
        }
    }

    private fun setupAdapters() {
        folderAdapter = FolderAdapter { folder ->
            openedFolder = folder
            renderCurrentView()
        }

        videoAdapter = VideoAdapter(
            isGrid = store.isGridView(),
            showFolderName = true,
            onVideoClick = { video, _ ->
                openPlayer(video, startFromBeginning = false)
            },
            onVideoMenuClick = { video, anchor ->
                showVideoOverflowMenu(video, anchor)
            }
        )

        binding.recyclerView.setItemViewCacheSize(20)
        binding.recyclerView.itemAnimator = null

        updateViewModeIcon()
    }

    private fun setupUiListeners() {
        binding.btnGrantPermission.setOnClickListener {
            permissionLauncher.launch(StoragePermissionHelper.requiredMediaPermissions())
        }

        binding.btnEnableAllFiles.setOnClickListener {
            allFilesLauncher.launch(StoragePermissionHelper.createAllFilesAccessIntent(this))
        }

        binding.btnDismissAllFiles.setOnClickListener {
            store.dismissAllFilesBanner()
            binding.bannerAllFiles.visibility = View.GONE
        }

        binding.btnBackFolder.setOnClickListener {
            openedFolder = null
            renderCurrentView()
        }

        binding.btnRefresh.setOnClickListener {
            if (StoragePermissionHelper.hasMediaPermission(this)) {
                syncVideos(showSpinner = true)
            } else {
                permissionLauncher.launch(StoragePermissionHelper.requiredMediaPermissions())
            }
        }

        binding.swipeRefresh.setColorSchemeResources(R.color.mx_blue, R.color.mx_cyan)
        binding.swipeRefresh.setOnRefreshListener {
            if (StoragePermissionHelper.hasMediaPermission(this)) {
                syncVideos(showSpinner = false)
            } else {
                binding.swipeRefresh.isRefreshing = false
                permissionLauncher.launch(StoragePermissionHelper.requiredMediaPermissions())
            }
        }

        binding.btnViewMode.setOnClickListener {
            val newGrid = !store.isGridView()
            store.setGridView(newGrid)
            videoAdapter.setGridMode(newGrid)
            updateViewModeIcon()
            renderCurrentView()
        }

        binding.btnSort.setOnClickListener { showSortDialog() }
        binding.btnMore.setOnClickListener { showMoreMenu(it) }

        binding.btnSearch.setOnClickListener {
            binding.searchBar.visibility = View.VISIBLE
            binding.etSearch.requestFocus()
        }

        binding.btnClearSearch.setOnClickListener {
            binding.etSearch.setText("")
            searchQuery = ""
            binding.searchBar.visibility = View.GONE
            renderCurrentView()
        }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty().trim()
                renderCurrentView()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                currentTab = tab.position
                openedFolder = null
                renderCurrentView()
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) {
                if (tab.position == TAB_FOLDERS && openedFolder != null) {
                    openedFolder = null
                    renderCurrentView()
                }
            }
        })

        binding.fabResume.setOnClickListener {
            val lastKey = store.getLastPlayedKey()
            val target = allVideos.firstOrNull { it.stableKey == lastKey }
                ?: allVideos.maxByOrNull { it.lastPlayedEpochMs }
                ?: allVideos.firstOrNull()
            if (target != null) {
                openPlayer(target, startFromBeginning = false)
            }
        }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    binding.searchBar.visibility == View.VISIBLE -> {
                        binding.etSearch.setText("")
                        searchQuery = ""
                        binding.searchBar.visibility = View.GONE
                        renderCurrentView()
                    }
                    openedFolder != null -> {
                        openedFolder = null
                        renderCurrentView()
                    }
                    currentTab != TAB_FOLDERS -> {
                        binding.tabLayout.getTabAt(TAB_FOLDERS)?.select()
                    }
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    private fun syncVideos(showSpinner: Boolean) {
        if (isSyncing) return
        isSyncing = true
        binding.layoutPermission.visibility = View.GONE
        if (showSpinner) {
            binding.progressSync.visibility = View.VISIBLE
            binding.tvSubtitle.text = getString(R.string.syncing)
        }

        syncJob?.cancel()
        syncJob = lifecycleScope.launch {
            val videos = repository.syncAllVideos()
            val sort = store.getSortOption()
            allVideos = repository.sortVideos(videos, sort)
            allFolders = repository.groupByFolder(allVideos, sort)

            // Keep opened folder refreshed if user is inside a folder
            openedFolder?.let { prev ->
                openedFolder = allFolders.firstOrNull {
                    it.folderPath == prev.folderPath && it.folderName == prev.folderName
                }
            }

            isSyncing = false
            binding.progressSync.visibility = View.GONE
            binding.swipeRefresh.isRefreshing = false
            renderCurrentView()
        }
    }

    private fun refreshSavedProgressAndRender() {
        val sort = store.getSortOption()
        allVideos = repository.sortVideos(
            allVideos.map { item ->
                val key = item.stableKey
                val savedDur = store.getDuration(key)
                item.copy(
                    durationMs = if (item.durationMs > 0L) item.durationMs else savedDur,
                    lastPositionMs = store.getPosition(key),
                    lastPlayedEpochMs = store.getLastPlayedEpoch(key)
                )
            },
            sort
        )
        allFolders = repository.groupByFolder(allVideos, sort)
        openedFolder?.let { prev ->
            openedFolder = allFolders.firstOrNull {
                it.folderPath == prev.folderPath && it.folderName == prev.folderName
            }
        }
        renderCurrentView()
    }

    private fun showPermissionState() {
        binding.layoutPermission.visibility = View.VISIBLE
        binding.swipeRefresh.visibility = View.GONE
        binding.layoutEmpty.visibility = View.GONE
        binding.fabResume.visibility = View.GONE
        binding.tvSubtitle.text = "Storage permission required"
    }

    private fun updateAllFilesBanner() {
        val show = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            StoragePermissionHelper.hasMediaPermission(this) &&
            !StoragePermissionHelper.hasAllFilesAccess() &&
            !store.isAllFilesBannerDismissed()
        binding.bannerAllFiles.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun updateViewModeIcon() {
        val isGrid = store.isGridView()
        binding.btnViewMode.setImageResource(if (isGrid) R.drawable.ic_list else R.drawable.ic_grid)
    }

    private fun renderCurrentView() {
        if (!StoragePermissionHelper.hasMediaPermission(this)) {
            showPermissionState()
            return
        }

        binding.layoutPermission.visibility = View.GONE
        binding.swipeRefresh.visibility = View.VISIBLE
        updateAllFilesBanner()

        val query = searchQuery.lowercase(Locale.US)
        val isGrid = store.isGridView()
        val sort = store.getSortOption()

        // Update top bar state
        val folder = openedFolder
        if (folder != null) {
            binding.btnBackFolder.visibility = View.VISIBLE
            binding.imgLogo.visibility = View.GONE
            binding.tvTitle.text = folder.folderName
            binding.tvSubtitle.text = "${folder.videoCount} videos • ${FormatUtils.formatSize(folder.totalSizeBytes)}"
        } else {
            binding.btnBackFolder.visibility = View.GONE
            binding.imgLogo.visibility = View.VISIBLE
            binding.tvTitle.text = getString(R.string.app_name)
            binding.tvSubtitle.text = "${allVideos.size} videos • ${allFolders.size} folders"
        }

        // FAB visibility
        binding.fabResume.visibility = if (allVideos.isNotEmpty()) View.VISIBLE else View.GONE

        // If searching globally while on Folders root, show matching videos directly
        val showSearchVideos = query.isNotBlank() && folder == null && currentTab == TAB_FOLDERS

        when {
            folder != null -> {
                val filtered = if (query.isBlank()) folder.videos else folder.videos.filter {
                    it.title.lowercase(Locale.US).contains(query) ||
                        it.fileName.lowercase(Locale.US).contains(query)
                }
                showVideoList(repository.sortVideos(filtered, sort), isGrid, emptyMessage = if (query.isNotBlank()) getString(R.string.empty_search) else getString(R.string.empty_desc))
            }
            showSearchVideos || currentTab == TAB_VIDEOS -> {
                val filtered = if (query.isBlank()) allVideos else allVideos.filter {
                    it.title.lowercase(Locale.US).contains(query) ||
                        it.fileName.lowercase(Locale.US).contains(query) ||
                        it.folderName.lowercase(Locale.US).contains(query)
                }
                showVideoList(repository.sortVideos(filtered, sort), isGrid, emptyMessage = if (query.isNotBlank()) getString(R.string.empty_search) else getString(R.string.empty_desc))
            }
            currentTab == TAB_RECENT -> {
                val recent = allVideos
                    .filter { it.lastPlayedEpochMs > 0L }
                    .sortedByDescending { it.lastPlayedEpochMs }
                    .filter {
                        query.isBlank() ||
                            it.title.lowercase(Locale.US).contains(query) ||
                            it.folderName.lowercase(Locale.US).contains(query)
                    }
                showVideoList(
                    recent,
                    isGrid,
                    emptyTitle = getString(R.string.recent_empty_title),
                    emptyMessage = getString(R.string.recent_empty_desc)
                )
            }
            else -> {
                // Folders tab
                binding.recyclerView.layoutManager = LinearLayoutManager(this)
                if (binding.recyclerView.adapter !== folderAdapter) {
                    binding.recyclerView.adapter = folderAdapter
                }
                folderAdapter.submitList(allFolders)
                val empty = allFolders.isEmpty()
                binding.layoutEmpty.visibility = if (empty) View.VISIBLE else View.GONE
                binding.tvEmptyTitle.text = getString(R.string.empty_title)
                binding.tvEmptyDesc.text = getString(R.string.empty_desc)
            }
        }
    }

    private fun showVideoList(
        list: List<VideoItem>,
        isGrid: Boolean,
        emptyTitle: String = getString(R.string.empty_title),
        emptyMessage: String = getString(R.string.empty_desc)
    ) {
        val targetLm = if (isGrid) GridLayoutManager(this, 2) else LinearLayoutManager(this)
        binding.recyclerView.layoutManager = targetLm
        if (binding.recyclerView.adapter !== videoAdapter) {
            binding.recyclerView.adapter = videoAdapter
        }
        videoAdapter.submitList(list)

        val empty = list.isEmpty()
        binding.layoutEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        binding.tvEmptyTitle.text = emptyTitle
        binding.tvEmptyDesc.text = emptyMessage
    }

    private fun openPlayer(video: VideoItem, startFromBeginning: Boolean) {
        val activeList = when {
            openedFolder != null -> openedFolder!!.videos
            currentTab == TAB_RECENT -> allVideos.filter { it.lastPlayedEpochMs > 0L }.sortedByDescending { it.lastPlayedEpochMs }
            else -> allVideos
        }.ifEmpty { listOf(video) }

        val startIndex = activeList.indexOfFirst { it.stableKey == video.stableKey }.coerceAtLeast(0)
        PlaylistHolder.setQueue(activeList, startIndex)

        if (startFromBeginning) {
            store.clearPosition(video.stableKey)
        }

        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_START_FROM_BEGINNING, startFromBeginning)
        }
        startActivity(intent)
    }

    private fun showSortDialog() {
        val options = SortOption.entries.toTypedArray()
        val labels = options.map { it.label }.toTypedArray()
        val currentIdx = options.indexOf(store.getSortOption()).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle("Sort by")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val chosen = options[which]
                store.setSortOption(chosen)
                allVideos = repository.sortVideos(allVideos, chosen)
                allFolders = repository.groupByFolder(allVideos, chosen)
                openedFolder?.let { prev ->
                    openedFolder = allFolders.firstOrNull {
                        it.folderPath == prev.folderPath && it.folderName == prev.folderName
                    }
                }
                renderCurrentView()
                dialog.dismiss()
            }
            .show()
    }

    private fun showMoreMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Rescan All Storage")
            menu.add(0, 2, 1, "Default Decoder (${store.getDecoderMode().shortLabel})")
            val isDark = store.getThemeMode() == AppCompatDelegate.MODE_NIGHT_YES
            menu.add(0, 3, 2, if (isDark) "Switch to Light Theme" else "Switch to Dark Theme")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                menu.add(0, 4, 3, if (StoragePermissionHelper.hasAllFilesAccess()) "All Files Access: Enabled" else "Enable All Files Access")
            }
            menu.add(0, 5, 4, "Supported Formats")

            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> syncVideos(showSpinner = true)
                    2 -> showDecoderPickerDialog()
                    3 -> {
                        val next = if (isDark) AppCompatDelegate.MODE_NIGHT_NO else AppCompatDelegate.MODE_NIGHT_YES
                        store.setThemeMode(next)
                        AppCompatDelegate.setDefaultNightMode(next)
                    }
                    4 -> allFilesLauncher.launch(StoragePermissionHelper.createAllFilesAccessIntent(this@MainActivity))
                    5 -> showFormatsDialog()
                }
                true
            }
            show()
        }
    }

    private fun showDecoderPickerDialog() {
        val modes = DecoderMode.entries.toTypedArray()
        val labels = modes.map { "${it.shortLabel} — ${it.fullLabel}" }.toTypedArray()
        val currentIdx = modes.indexOf(store.getDecoderMode()).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Default Decoder")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                store.setDecoderMode(modes[which])
                Toast.makeText(this, "Decoder set to ${modes[which].fullLabel}", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .show()
    }

    private fun showFormatsDialog() {
        val msg = "Powered by LibVLC engine.\n\n" +
            "Containers: MP4, MKV, AVI, MOV, WMV, FLV, WEBM, 3GP, TS, M2TS, MTS, M4V, MPG, MPEG, VOB, OGV, RM, RMVB, ASF, F4V, DIVX, MXF, M3U8.\n\n" +
            "Codecs: H.264, H.265/HEVC, VP8, VP9, AV1, MPEG-4, AC3, E-AC3, DTS, TrueHD, AAC, MP3, FLAC, Opus.\n\n" +
            "Subtitles: SRT, ASS, SSA, VTT, SUB, SMI & embedded tracks."
        MaterialAlertDialogBuilder(this)
            .setTitle("All Format Support")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showVideoOverflowMenu(video: VideoItem, anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Play")
            if (video.lastPositionMs > 5000L) {
                menu.add(0, 2, 1, "Play from start")
            }
            menu.add(0, 3, 2, "Share")
            menu.add(0, 4, 3, "Video Info")
            menu.add(0, 5, 4, "Delete")
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> openPlayer(video, startFromBeginning = false)
                    2 -> openPlayer(video, startFromBeginning = true)
                    3 -> shareVideo(video)
                    4 -> showVideoInfoDialog(video)
                    5 -> confirmDeleteVideo(video)
                }
                true
            }
            show()
        }
    }

    private fun shareVideo(video: VideoItem) {
        runCatching {
            val uri: Uri = if (video.path.isNotBlank() && File(video.path).exists()) {
                FileProvider.getUriForFile(this, "$packageName.fileprovider", File(video.path))
            } else {
                video.contentUri
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = video.mimeType.ifBlank { "video/*" }
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share video"))
        }.onFailure {
            Toast.makeText(this, "Unable to share this file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showVideoInfoDialog(video: VideoItem) {
        val details = buildString {
            appendLine("File: ${video.fileName}")
            appendLine("Format: ${video.extension.uppercase(Locale.US)}")
            if (video.width > 0 && video.height > 0) {
                appendLine("Resolution: ${video.width} × ${video.height}")
            }
            if (video.durationMs > 0L) {
                appendLine("Duration: ${FormatUtils.formatDuration(video.durationMs)}")
            }
            appendLine("Size: ${FormatUtils.formatSize(video.sizeBytes)}")
            appendLine("Modified: ${FormatUtils.formatDate(video.dateModifiedSec)}")
            if (video.path.isNotBlank()) {
                appendLine("Path: ${video.path}")
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Video Properties")
            .setMessage(details.trim())
            .setPositiveButton("Close", null)
            .show()
    }

    private fun confirmDeleteVideo(video: VideoItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete Video?")
            .setMessage("Remove \"${video.fileName}\" from your device?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                val deleted = runCatching {
                    val file = File(video.path)
                    if (video.path.isNotBlank() && file.exists() && file.delete()) {
                        contentResolver.delete(video.contentUri, null, null)
                        true
                    } else {
                        contentResolver.delete(video.contentUri, null, null) > 0
                    }
                }.getOrDefault(false)

                if (deleted) {
                    Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
                    syncVideos(showSpinner = false)
                } else {
                    Toast.makeText(this, "Could not delete (enable All Files Access for external files)", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    companion object {
        private const val TAB_FOLDERS = 0
        private const val TAB_VIDEOS = 1
        private const val TAB_RECENT = 2
    }
}
