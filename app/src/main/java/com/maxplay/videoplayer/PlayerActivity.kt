package com.maxplay.videoplayer

import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Rational
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.maxplay.videoplayer.data.AspectMode
import com.maxplay.videoplayer.data.DecoderMode
import com.maxplay.videoplayer.data.EqualizerSettings
import com.maxplay.videoplayer.data.FormatUtils
import com.maxplay.videoplayer.data.PlaybackStore
import com.maxplay.videoplayer.data.PlaylistHolder
import com.maxplay.videoplayer.data.SubtitleStyleSettings
import com.maxplay.videoplayer.data.VideoItem
import com.maxplay.videoplayer.data.VideoRepository
import com.maxplay.videoplayer.databinding.ActivityPlayerBinding
import com.maxplay.videoplayer.ui.PlayerDialogs
import com.maxplay.videoplayer.ui.QueueAdapter
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private lateinit var store: PlaybackStore
    private lateinit var repository: VideoRepository
    private lateinit var audioManager: AudioManager

    private var libVLC: LibVLC? = null
    private var mediaPlayer: MediaPlayer? = null
    private var activePfd: ParcelFileDescriptor? = null

    private var currentVideo: VideoItem? = null
    private var decoderMode: DecoderMode = DecoderMode.HARDWARE
    private var useTextureView: Boolean = true
    private var largeFileBoostEnabled: Boolean = true
    private var equalizerSettings: EqualizerSettings = EqualizerSettings()
    private var subtitleStyle: SubtitleStyleSettings = SubtitleStyleSettings()
    private var aspectMode: AspectMode = AspectMode.FIT
    private var aspectAppliedForMedia: Boolean = false
    private var playbackSpeed: Float = 1.0f
    private var lastAppliedRate: Float = 1.0f
    private var isLocked: Boolean = false
    private var isControlsVisible: Boolean = true
    private var isMuted: Boolean = false
    private var isUserSeeking: Boolean = false
    private var inPipMode: Boolean = false
    private var wasPlayingBeforePause: Boolean = false
    private var pendingSeekMs: Long = 0L
    private var resumeBannerShown: Boolean = false
    private var lastReportedTimeMs: Long = 0L
    private var lastReportedLengthMs: Long = 0L
    private var subtitleDelayUs: Long = 0L
    private var audioDelayUs: Long = 0L
    private var virtualVolumePercent: Int = 100
    private var currentBrightness: Float = 0.5f
    private var orientationMode: Int = ORIENTATION_AUTO
    private var doubleTapAccumMs: Long = 0L
    private var lastDoubleTapSide: Int = 0
    private var audioFocusRequest: AudioFocusRequest? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private val hideControlsRunnable = Runnable { hideControls() }
    private val showBufferingRunnable = Runnable {
        binding.progressBuffering.visibility = View.VISIBLE
    }
    private val hideHudRunnable = Runnable {
        fadeOut(binding.hudBrightness)
        fadeOut(binding.hudVolume)
        fadeOut(binding.hudCenter)
        fadeOut(binding.hudRewind)
        fadeOut(binding.hudForward)
        doubleTapAccumMs = 0L
        lastDoubleTapSide = 0
    }
    private val hideResumeBannerRunnable = Runnable {
        fadeOut(binding.bannerResume)
    }
    private val sleepTimerRunnable = Runnable {
        mediaPlayer?.pause()
        binding.btnPlayPause.setImageResource(R.drawable.ic_play)
        Toast.makeText(this, "Sleep timer finished — paused", Toast.LENGTH_SHORT).show()
    }

    // Gesture state
    private enum class GestureAxis { NONE, BRIGHTNESS, VOLUME, SEEK }
    private var activeGesture = GestureAxis.NONE
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var gestureStartBrightness = 0.5f
    private var gestureStartVolume = 100
    private var gestureStartSeekMs = 0L
    private var gestureTargetSeekMs = 0L
    private var isScaling = false

    private val subtitlePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            mediaPlayer?.addSlave(IMedia.Slave.Type.Subtitle, uri, true)
            currentVideo?.let { store.saveLastSubtitle(it.stableKey, uri.toString()) }
            showCenterHud("Subtitle Loaded", getDisplayNameFromUri(uri))
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (mediaPlayer?.isPlaying == true) {
                    mediaPlayer?.pause()
                    binding.btnPlayPause.setImageResource(R.drawable.ic_play)
                }
            }
        }
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (mediaPlayer?.isPlaying == true) {
                    mediaPlayer?.pause()
                    binding.btnPlayPause.setImageResource(R.drawable.ic_play)
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                mediaPlayer?.volume = (effectiveVlcVolume() * 0.3f).roundToInt()
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (!isMuted) {
                    mediaPlayer?.volume = effectiveVlcVolume()
                }
            }
        }
    }

    private fun effectiveVlcVolume(): Int = if (virtualVolumePercent > 100) virtualVolumePercent else 100

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = PlaybackStore(this)
        repository = VideoRepository(this, store)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        decoderMode = store.getDecoderMode()
        useTextureView = store.isUseTextureView()
        largeFileBoostEnabled = store.isLargeFileBoostEnabled()
        equalizerSettings = store.getEqualizerSettings()
        subtitleStyle = store.getSubtitleStyle()
        setupBrightnessInitial()
        setupVirtualVolumeInitial()
        hideSystemBars()
        initLibVLC()
        setupControls()
        setupGestures()
        setupBackHandler()

        registerReceiver(becomingNoisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))

        handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        saveCurrentProgress()
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(launchIntent: Intent?) {
        val startFromBeginning = launchIntent?.getBooleanExtra(EXTRA_START_FROM_BEGINNING, false) ?: false

        // External "Open With" video intent
        val externalUri = launchIntent?.data
        if (launchIntent?.action == Intent.ACTION_VIEW && externalUri != null) {
            val name = getDisplayNameFromUri(externalUri)
            val externalItem = VideoItem(
                id = externalUri.toString().hashCode().toLong(),
                title = name.substringBeforeLast('.').ifBlank { name },
                fileName = name,
                path = if (externalUri.scheme == "file") externalUri.path.orEmpty() else "",
                contentUri = externalUri,
                folderPath = "",
                folderName = "External",
                durationMs = 0L,
                sizeBytes = 0L,
                width = 0,
                height = 0,
                dateModifiedSec = 0L,
                mimeType = launchIntent.type ?: "video/*",
                extension = name.substringAfterLast('.', "").lowercase(Locale.US)
            )
            PlaylistHolder.setQueue(listOf(externalItem), 0)
            loadVideo(externalItem, startFromBeginning = false)
            return
        }

        val item = PlaylistHolder.getCurrent()
        if (item == null) {
            Toast.makeText(this, "No video selected", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        loadVideo(item, startFromBeginning = startFromBeginning)
    }

    private fun initLibVLC() {
        val options = arrayListOf(
            "--drop-late-frames",
            "--skip-frames",
            "--file-caching=2000",
            "--disc-caching=2500",
            "--network-caching=2500",
            "--sout-mux-caching=1500",
            "--clock-jitter=0",
            "--clock-synchro=0",
            "--avcodec-threads=0",
            "--avcodec-fast",
            "--sub-autodetect-file",
            "--subsdec-encoding=UTF-8"
        )
        options.addAll(subtitleStyle.toVlcOptions())
        libVLC = LibVLC(this, options)
        mediaPlayer = MediaPlayer(libVLC).also { player ->
            // TextureView keeps the last rendered frame visible on pause/seek/overlay fades
            // (eliminating the SurfaceView black-screen flash on many Android devices).
            player.attachViews(binding.vlcVideoLayout, null, true, useTextureView)
            player.setEventListener(playerEventListener)
        }
        applyEqualizer(equalizerSettings)
    }

    private fun applyEqualizer(settings: EqualizerSettings) {
        val player = mediaPlayer ?: return
        if (!settings.enabled) {
            player.setEqualizer(null)
            return
        }
        val eq = MediaPlayer.Equalizer.create()
        eq.setPreAmp(settings.preAmp.coerceIn(-20f, 20f))
        val bandCount = minOf(MediaPlayer.Equalizer.getBandCount(), settings.bands.size)
        for (i in 0 until bandCount) {
            eq.setAmp(i, settings.bands[i].coerceIn(-20f, 20f))
        }
        player.setEqualizer(eq)
    }

    private fun closeActivePfd() {
        runCatching { activePfd?.close() }
        activePfd = null
    }

    private fun rebuildPlayerKeepingPosition(newUseTextureView: Boolean) {
        val savedPos = lastReportedTimeMs
        val item = currentVideo
        val wasPlaying = mediaPlayer?.isPlaying == true
        useTextureView = newUseTextureView
        store.setUseTextureView(newUseTextureView)

        mediaPlayer?.let {
            it.setEventListener(null)
            it.stop()
            it.detachViews()
            it.release()
        }
        closeActivePfd()
        libVLC?.release()
        mediaPlayer = null
        libVLC = null

        initLibVLC()
        if (item != null) {
            loadVideo(item, startFromBeginning = true, overrideStartMs = savedPos, autoPlay = wasPlaying)
        }
    }

    private val playerEventListener = MediaPlayer.EventListener { event ->
        runOnUiThread {
            when (event.type) {
                MediaPlayer.Event.Opening -> {
                    scheduleShowBuffering()
                }
                MediaPlayer.Event.Buffering -> {
                    if (event.buffering < 100f) {
                        scheduleShowBuffering()
                    } else {
                        hideBuffering()
                    }
                }
                MediaPlayer.Event.Playing -> {
                    hideBuffering()
                    binding.btnPlayPause.setImageResource(R.drawable.ic_pause)
                    binding.playerRoot.keepScreenOn = true
                    if (pendingSeekMs > 0L) {
                        val target = pendingSeekMs
                        pendingSeekMs = 0L
                        mediaPlayer?.time = target
                        lastReportedTimeMs = target
                        if (!resumeBannerShown) {
                            resumeBannerShown = true
                            showResumeBanner(target)
                        }
                    }
                    // Keep LibVLC volume at 100% unless user boosted above 100%
                    if (!isMuted) {
                        mediaPlayer?.volume = effectiveVlcVolume()
                    }
                    // Only apply playback rate if changed to avoid A/V clock reset on unpause
                    if (abs(lastAppliedRate - playbackSpeed) > 0.01f) {
                        mediaPlayer?.rate = playbackSpeed
                        lastAppliedRate = playbackSpeed
                    }
                    // Only apply aspect mode once per loaded video to prevent surface flash on unpause
                    if (!aspectAppliedForMedia) {
                        aspectAppliedForMedia = true
                        applyAspectMode(aspectMode, showToast = false)
                    }
                    scheduleAutoHide()
                }
                MediaPlayer.Event.Paused -> {
                    hideBuffering()
                    binding.btnPlayPause.setImageResource(R.drawable.ic_play)
                    binding.playerRoot.keepScreenOn = false
                    uiHandler.removeCallbacks(hideControlsRunnable)
                    saveCurrentProgress()
                }
                MediaPlayer.Event.Stopped -> {
                    hideBuffering()
                    binding.btnPlayPause.setImageResource(R.drawable.ic_play)
                    binding.playerRoot.keepScreenOn = false
                }
                MediaPlayer.Event.TimeChanged -> {
                    val time = event.timeChanged
                    lastReportedTimeMs = time
                    if (!isUserSeeking && !binding.seekBar.isPressed) {
                        updateProgressUi(time, lastReportedLengthMs)
                    }
                }
                MediaPlayer.Event.LengthChanged -> {
                    val len = event.lengthChanged
                    if (len > 0L) {
                        lastReportedLengthMs = len
                        binding.tvTotalTime.text = FormatUtils.formatDuration(len)
                    }
                }
                MediaPlayer.Event.EndReached -> {
                    hideBuffering()
                    currentVideo?.let {
                        store.savePosition(it.stableKey, 0L, lastReportedLengthMs, it.title)
                    }
                    if (!playNext()) {
                        binding.btnPlayPause.setImageResource(R.drawable.ic_play)
                        showControls()
                    }
                }
                MediaPlayer.Event.EncounteredError -> {
                    hideBuffering()
                    // Automatic MX-style fallback to Software decoder if HW fails!
                    if (decoderMode != DecoderMode.SOFTWARE && currentVideo != null) {
                        val fallbackPos = lastReportedTimeMs
                        decoderMode = DecoderMode.SOFTWARE
                        binding.btnDecoder.text = decoderMode.shortLabel
                        Toast.makeText(this, "Switching to Software Decoder (SW)…", Toast.LENGTH_SHORT).show()
                        loadVideo(currentVideo!!, startFromBeginning = true, overrideStartMs = fallbackPos)
                    } else {
                        Toast.makeText(this, "Unable to play this video format", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun scheduleShowBuffering() {
        uiHandler.removeCallbacks(showBufferingRunnable)
        uiHandler.postDelayed(showBufferingRunnable, 250L)
    }

    private fun hideBuffering() {
        uiHandler.removeCallbacks(showBufferingRunnable)
        binding.progressBuffering.visibility = View.GONE
    }

    private fun loadVideo(
        item: VideoItem,
        startFromBeginning: Boolean,
        overrideStartMs: Long = -1L,
        autoPlay: Boolean = true
    ) {
        val vlc = libVLC ?: return
        val player = mediaPlayer ?: return

        currentVideo = item
        resumeBannerShown = false
        aspectAppliedForMedia = false
        lastAppliedRate = 1.0f
        subtitleDelayUs = 0L
        audioDelayUs = 0L
        lastReportedTimeMs = 0L
        lastReportedLengthMs = item.durationMs

        binding.tvPlayerTitle.text = item.title
        binding.btnDecoder.text = decoderMode.shortLabel
        binding.tvSpeedLabel.text = String.format(Locale.US, "%.2gx", playbackSpeed)
        binding.tvCurrentTime.text = "00:00"
        binding.tvTotalTime.text = FormatUtils.formatDuration(item.durationMs)
        binding.seekBar.progress = 0
        binding.bannerResume.visibility = View.GONE
        scheduleShowBuffering()

        val hasPrev = PlaylistHolder.currentIndex > 0
        val hasNext = PlaylistHolder.currentIndex < PlaylistHolder.currentQueue.lastIndex
        binding.btnPrev.alpha = if (hasPrev) 1f else 0.35f
        binding.btnPrev.isEnabled = hasPrev
        binding.btnNext.alpha = if (hasNext) 1f else 0.35f
        binding.btnNext.isEnabled = hasNext

        val savedPos = when {
            overrideStartMs >= 0L -> overrideStartMs
            startFromBeginning -> 0L
            else -> store.getPosition(item.stableKey)
        }
        pendingSeekMs = if (savedPos > 5000L && (item.durationMs <= 0L || savedPos < item.durationMs * 0.96)) {
            savedPos
        } else {
            0L
        }

        requestAudioFocus()
        closeActivePfd()

        val directFile = if (item.path.isNotBlank()) File(item.path) else null
        val media = when {
            directFile != null && directFile.exists() && directFile.canRead() -> {
                Media(vlc, item.path)
            }
            item.contentUri.scheme == "content" -> {
                val pfd = runCatching { contentResolver.openFileDescriptor(item.contentUri, "r") }.getOrNull()
                if (pfd != null) {
                    activePfd = pfd
                    // True 64-bit kernel FileDescriptor random-access seeking (critical for 100 GB+ files)
                    Media(vlc, pfd.fileDescriptor)
                } else {
                    Media(vlc, item.contentUri)
                }
            }
            else -> Media(vlc, item.contentUri)
        }

        // High-bitrate / 100GB+ remux optimization
        val isLargeFile = item.sizeBytes >= LARGE_FILE_THRESHOLD_BYTES
        if (largeFileBoostEnabled && isLargeFile) {
            media.addOption(":file-caching=3500")
            media.addOption(":disc-caching=3500")
            media.addOption(":avcodec-skiploopfilter=1")
            media.addOption(":avcodec-threads=0")
        } else {
            media.addOption(":file-caching=1500")
        }
        media.addOption(":audio-time-stretch")

        when (decoderMode) {
            DecoderMode.HARDWARE -> media.setHWDecoderEnabled(true, false)
            DecoderMode.HARDWARE_PLUS -> media.setHWDecoderEnabled(true, true)
            DecoderMode.SOFTWARE -> media.setHWDecoderEnabled(false, false)
        }

        // Auto-attach matching external subtitle if present
        autoAttachSubtitles(item, media)

        player.media = media
        media.release()
        applyEqualizer(equalizerSettings)
        if (autoPlay) {
            player.play()
        } else {
            hideBuffering()
            binding.btnPlayPause.setImageResource(R.drawable.ic_play)
        }

        showControls()
    }

    private fun autoAttachSubtitles(item: VideoItem, media: Media) {
        val lastSub = store.getLastSubtitle(item.stableKey)
        if (!lastSub.isNullOrBlank()) {
            runCatching {
                val slave = IMedia.Slave(IMedia.Slave.Type.Subtitle, 4, lastSub)
                media.addSlave(slave)
                return
            }
        }
        if (item.path.isNotBlank()) {
            val base = File(item.path).nameWithoutExtension.lowercase(Locale.US)
            val nearby = repository.findNearbySubtitles(item.path)
            val exact = nearby.firstOrNull {
                it.nameWithoutExtension.lowercase(Locale.US).startsWith(base)
            }
            if (exact != null) {
                val slave = IMedia.Slave(IMedia.Slave.Type.Subtitle, 4, Uri.fromFile(exact).toString())
                media.addSlave(slave)
            }
        }
    }

    private fun setupControls() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnPlayPause.setOnClickListener {
            togglePlayPause()
            scheduleAutoHide()
        }

        binding.btnPrev.setOnClickListener {
            playPrevious()
            scheduleAutoHide()
        }

        binding.btnNext.setOnClickListener {
            playNext()
            scheduleAutoHide()
        }

        binding.btnDecoder.setOnClickListener {
            val currentPos = lastReportedTimeMs
            decoderMode = decoderMode.next()
            store.setDecoderMode(decoderMode)
            binding.btnDecoder.text = decoderMode.shortLabel
            showCenterHud(decoderMode.shortLabel, decoderMode.fullLabel)
            currentVideo?.let {
                loadVideo(it, startFromBeginning = true, overrideStartMs = currentPos)
            }
        }

        binding.btnAudioTrack.setOnClickListener { showAudioTrackDialog() }
        binding.btnSubtitle.setOnClickListener { showSubtitleDialog() }
        binding.btnPlayerMore.setOnClickListener { showPlayerMoreDialog() }

        binding.btnSpeed.setOnClickListener { showSpeedDialog() }

        binding.btnMute.setOnClickListener {
            isMuted = !isMuted
            mediaPlayer?.volume = if (isMuted) 0 else effectiveVlcVolume()
            binding.btnMute.setImageResource(if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume)
            showCenterHud(if (isMuted) "Muted" else "Unmuted", "${if (isMuted) 0 else virtualVolumePercent}%")
            scheduleAutoHide()
        }

        binding.btnEqualizer.setOnClickListener {
            showEqualizerDialog()
        }

        binding.btnPip.setOnClickListener { enterPipIfSupported() }
        binding.btnSleepTimer.setOnClickListener { showSleepTimerDialog() }

        binding.btnLock.setOnClickListener { setLocked(true) }
        binding.btnFloatingUnlock.setOnClickListener { setLocked(false) }

        binding.btnRotate.setOnClickListener { toggleOrientation() }
        binding.btnQueue.setOnClickListener { showQueueBottomSheet() }
        binding.btnAspect.setOnClickListener {
            aspectMode = aspectMode.next()
            applyAspectMode(aspectMode, showToast = true)
            scheduleAutoHide()
        }

        binding.btnStartOver.setOnClickListener {
            mediaPlayer?.time = 0L
            lastReportedTimeMs = 0L
            binding.bannerResume.visibility = View.GONE
            showCenterHud("00:00", "Restarted")
        }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && lastReportedLengthMs > 0L) {
                    val targetMs = (progress.toLong() * lastReportedLengthMs) / SEEK_BAR_MAX.toLong()
                    binding.tvCurrentTime.text = FormatUtils.formatDuration(targetMs)
                    showCenterHud(
                        FormatUtils.formatDuration(targetMs),
                        FormatUtils.formatSignedDelta(targetMs - lastReportedTimeMs)
                    )
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
                uiHandler.removeCallbacks(hideControlsRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                if (lastReportedLengthMs > 0L) {
                    val targetMs = ((seekBar?.progress ?: 0).toLong() * lastReportedLengthMs) / SEEK_BAR_MAX.toLong()
                    mediaPlayer?.time = targetMs
                    lastReportedTimeMs = targetMs
                }
                scheduleAutoHide()
            }
        })
    }

    private fun setupGestures() {
        val edgeGuardPx = 24f * resources.displayMetrics.density
        val touchSlop = 16f * resources.displayMetrics.density

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isLocked) {
                    binding.btnFloatingUnlock.visibility =
                        if (binding.btnFloatingUnlock.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                    return true
                }
                if (isControlsVisible) hideControls() else showControls()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isLocked) return true
                val width = binding.touchOverlay.width.coerceAtLeast(1)
                when {
                    e.x < width * 0.35f -> performDoubleTapSeek(-10_000L, side = -1)
                    e.x > width * 0.65f -> performDoubleTapSeek(10_000L, side = 1)
                    else -> togglePlayPause(showFlash = true)
                }
                return true
            }
        })

        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (isLocked) return false
                isScaling = true
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isScaling = false
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (isLocked) return false
                if (detector.scaleFactor > 1.06f && aspectMode != AspectMode.FILL_CROP) {
                    aspectMode = AspectMode.FILL_CROP
                    applyAspectMode(aspectMode, showToast = true)
                } else if (detector.scaleFactor < 0.94f && aspectMode != AspectMode.FIT) {
                    aspectMode = AspectMode.FIT
                    applyAspectMode(aspectMode, showToast = true)
                }
                return true
            }
        })

        binding.touchOverlay.setOnTouchListener { view, event ->
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)

            if (isLocked || isScaling) {
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    activeGesture = GestureAxis.NONE
                }
                return@setOnTouchListener true
            }

            val width = view.width.coerceAtLeast(1)
            val height = view.height.coerceAtLeast(1)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activeGesture = GestureAxis.NONE
                    gestureStartX = event.x
                    gestureStartY = event.y
                    gestureStartBrightness = currentBrightness
                    gestureStartVolume = virtualVolumePercent
                    gestureStartSeekMs = lastReportedTimeMs
                    gestureTargetSeekMs = lastReportedTimeMs
                }

                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount > 1) return@setOnTouchListener true
                    // Ignore edges so system back / notification gestures work naturally
                    if (activeGesture == GestureAxis.NONE &&
                        (gestureStartX < edgeGuardPx || gestureStartX > width - edgeGuardPx ||
                            gestureStartY < edgeGuardPx || gestureStartY > height - edgeGuardPx)
                    ) {
                        return@setOnTouchListener true
                    }

                    val dx = event.x - gestureStartX
                    val dy = event.y - gestureStartY

                    if (activeGesture == GestureAxis.NONE) {
                        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.3f) {
                            activeGesture = GestureAxis.SEEK
                        } else if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.3f) {
                            activeGesture = if (gestureStartX < width / 2f) {
                                GestureAxis.BRIGHTNESS
                            } else {
                                GestureAxis.VOLUME
                            }
                        }
                    }

                    when (activeGesture) {
                        GestureAxis.BRIGHTNESS -> {
                            val delta = (-dy / (height * 0.7f))
                            val newBright = (gestureStartBrightness + delta).coerceIn(0.01f, 1.0f)
                            applyBrightness(newBright)
                            showBrightnessHud(newBright)
                        }
                        GestureAxis.VOLUME -> {
                            val delta = ((-dy / (height * 0.7f)) * 200f).roundToInt()
                            val newVol = (gestureStartVolume + delta).coerceIn(0, 200)
                            applyVolumePercent(newVol)
                            showVolumeHud(newVol)
                        }
                        GestureAxis.SEEK -> {
                            val duration = lastReportedLengthMs
                            if (duration > 0L) {
                                val maxSeekSpan = minOf(duration, 180_000L).coerceAtLeast(30_000L)
                                val deltaMs = ((dx / width) * maxSeekSpan).toLong()
                                gestureTargetSeekMs = (gestureStartSeekMs + deltaMs).coerceIn(0L, duration)
                                showCenterHud(
                                    FormatUtils.formatDuration(gestureTargetSeekMs),
                                    FormatUtils.formatSignedDelta(gestureTargetSeekMs - gestureStartSeekMs)
                                )
                            }
                        }
                        GestureAxis.NONE -> Unit
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (activeGesture == GestureAxis.SEEK && lastReportedLengthMs > 0L) {
                        mediaPlayer?.time = gestureTargetSeekMs
                        lastReportedTimeMs = gestureTargetSeekMs
                        updateProgressUi(gestureTargetSeekMs, lastReportedLengthMs)
                    }
                    activeGesture = GestureAxis.NONE
                }
            }
            true
        }
    }

    private fun performDoubleTapSeek(deltaMs: Long, side: Int) {
        val player = mediaPlayer ?: return
        val len = lastReportedLengthMs
        val target = (lastReportedTimeMs + deltaMs).let {
            if (len > 0L) it.coerceIn(0L, len) else it.coerceAtLeast(0L)
        }
        player.time = target
        lastReportedTimeMs = target
        updateProgressUi(target, len)

        if (lastDoubleTapSide != side) {
            doubleTapAccumMs = 0L
            lastDoubleTapSide = side
        }
        doubleTapAccumMs += deltaMs

        uiHandler.removeCallbacks(hideHudRunnable)
        if (side < 0) {
            binding.hudForward.visibility = View.GONE
            fadeIn(binding.hudRewind, 110L)
            binding.tvRewindLabel.text = "${doubleTapAccumMs / 1000L}s"
        } else {
            binding.hudRewind.visibility = View.GONE
            fadeIn(binding.hudForward, 110L)
            binding.tvForwardLabel.text = "+${doubleTapAccumMs / 1000L}s"
        }
        uiHandler.postDelayed(hideHudRunnable, 900)
    }

    private fun setupBrightnessInitial() {
        val saved = store.getSavedBrightness()
        currentBrightness = if (saved > 0f) saved else 0.6f
        if (saved > 0f) {
            val lp = window.attributes
            lp.screenBrightness = currentBrightness
            window.attributes = lp
        }
    }

    private fun applyBrightness(value: Float) {
        currentBrightness = value.coerceIn(0.01f, 1.0f)
        val lp = window.attributes
        lp.screenBrightness = currentBrightness
        window.attributes = lp
        store.setSavedBrightness(currentBrightness)
    }

    private fun setupVirtualVolumeInitial() {
        val maxSys = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curSys = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        virtualVolumePercent = ((curSys.toFloat() / maxSys.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
    }

    private fun applyVolumePercent(percent: Int) {
        virtualVolumePercent = percent.coerceIn(0, 200)
        isMuted = virtualVolumePercent == 0
        binding.btnMute.setImageResource(if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume)

        val maxSys = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val sysRatio = (virtualVolumePercent.coerceAtMost(100)) / 100f
        val targetSys = (sysRatio * maxSys).roundToInt().coerceIn(0, maxSys)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetSys, 0)

        // Above 100%, use LibVLC software boost (up to 200% — iconic MX Player feature!)
        val vlcVol = if (virtualVolumePercent > 100) virtualVolumePercent else 100
        mediaPlayer?.volume = if (isMuted) 0 else vlcVol
    }

    private fun fadeIn(view: View, durationMs: Long = 160L) {
        view.animate().cancel()
        if (view.visibility != View.VISIBLE) {
            view.alpha = 0f
            view.visibility = View.VISIBLE
        }
        view.animate().alpha(1f).setDuration(durationMs).start()
    }

    private fun fadeOut(view: View, durationMs: Long = 180L) {
        view.animate().cancel()
        if (view.visibility != View.VISIBLE) return
        view.animate()
            .alpha(0f)
            .setDuration(durationMs)
            .withEndAction {
                view.visibility = View.GONE
                view.alpha = 1f
            }
            .start()
    }

    private fun showBrightnessHud(value: Float) {
        uiHandler.removeCallbacks(hideHudRunnable)
        binding.hudVolume.visibility = View.GONE
        binding.hudCenter.visibility = View.GONE
        fadeIn(binding.hudBrightness, 120L)
        val pct = (value * 100f).roundToInt()
        binding.tvBrightnessValue.text = "$pct%"
        val maxBarPx = (110f * resources.displayMetrics.density)
        binding.barBrightness.layoutParams = binding.barBrightness.layoutParams.apply {
            height = (maxBarPx * value).roundToInt().coerceAtLeast(4)
        }
        uiHandler.postDelayed(hideHudRunnable, 1000)
    }

    private fun showVolumeHud(percent: Int) {
        uiHandler.removeCallbacks(hideHudRunnable)
        binding.hudBrightness.visibility = View.GONE
        binding.hudCenter.visibility = View.GONE
        fadeIn(binding.hudVolume, 120L)
        binding.tvVolumeValue.text = "$percent%"
        binding.imgVolumeHud.setImageResource(if (percent == 0) R.drawable.ic_volume_off else R.drawable.ic_volume)
        val maxBarPx = (110f * resources.displayMetrics.density)
        val fillRatio = percent / 200f
        binding.barVolume.layoutParams = binding.barVolume.layoutParams.apply {
            height = (maxBarPx * fillRatio).roundToInt().coerceAtLeast(4)
        }
        binding.barVolume.setBackgroundColor(
            getColor(if (percent > 100) R.color.mx_amber else R.color.mx_cyan)
        )
        uiHandler.postDelayed(hideHudRunnable, 1000)
    }

    private fun showCenterHud(primary: String, secondary: String) {
        uiHandler.removeCallbacks(hideHudRunnable)
        binding.hudBrightness.visibility = View.GONE
        binding.hudVolume.visibility = View.GONE
        fadeIn(binding.hudCenter, 120L)
        binding.tvCenterHudPrimary.text = primary
        binding.tvCenterHudSecondary.text = secondary
        binding.tvCenterHudSecondary.visibility = if (secondary.isBlank()) View.GONE else View.VISIBLE
        uiHandler.postDelayed(hideHudRunnable, 1100)
    }

    private fun showResumeBanner(posMs: Long) {
        binding.tvResumeInfo.text = "Resumed from ${FormatUtils.formatDuration(posMs)}"
        fadeIn(binding.bannerResume, 180L)
        uiHandler.removeCallbacks(hideResumeBannerRunnable)
        uiHandler.postDelayed(hideResumeBannerRunnable, 5000)
    }

    private fun applyAspectMode(mode: AspectMode, showToast: Boolean) {
        val player = mediaPlayer ?: return
        when (mode) {
            AspectMode.FIT -> {
                player.scale = 0f
                player.videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
            }
            AspectMode.FILL_CROP -> {
                player.scale = 0f
                player.videoScale = MediaPlayer.ScaleType.SURFACE_FILL
            }
            AspectMode.STRETCH -> {
                player.scale = 0f
                player.videoScale = MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
            }
            AspectMode.RATIO_16_9 -> {
                player.scale = 0f
                player.videoScale = MediaPlayer.ScaleType.SURFACE_16_9
            }
            AspectMode.RATIO_4_3 -> {
                player.scale = 0f
                player.videoScale = MediaPlayer.ScaleType.SURFACE_4_3
            }
            AspectMode.ZOOM_130 -> {
                player.videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
                player.scale = 1.3f
            }
        }
        if (showToast) {
            showCenterHud(mode.label, "Aspect Ratio")
        }
    }

    private fun togglePlayPause(showFlash: Boolean = false) {
        val player = mediaPlayer ?: return
        binding.btnPlayPause.animate().cancel()
        binding.btnPlayPause.scaleX = 0.86f
        binding.btnPlayPause.scaleY = 0.86f
        binding.btnPlayPause.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()

        if (player.isPlaying) {
            binding.btnPlayPause.setImageResource(R.drawable.ic_play)
            binding.playerRoot.keepScreenOn = false
            uiHandler.removeCallbacks(hideControlsRunnable)
            player.pause()
            if (showFlash) showCenterHud("Paused", "")
        } else {
            binding.btnPlayPause.setImageResource(R.drawable.ic_pause)
            binding.playerRoot.keepScreenOn = true
            requestAudioFocus()
            player.play()
            if (showFlash) showCenterHud("Playing", "")
            scheduleAutoHide()
        }
    }

    private fun playNext(): Boolean {
        val nextIndex = PlaylistHolder.currentIndex + 1
        if (nextIndex < PlaylistHolder.currentQueue.size) {
            saveCurrentProgress()
            PlaylistHolder.currentIndex = nextIndex
            loadVideo(PlaylistHolder.currentQueue[nextIndex], startFromBeginning = false)
            return true
        }
        return false
    }

    private fun playPrevious(): Boolean {
        val prevIndex = PlaylistHolder.currentIndex - 1
        if (prevIndex >= 0) {
            saveCurrentProgress()
            PlaylistHolder.currentIndex = prevIndex
            loadVideo(PlaylistHolder.currentQueue[prevIndex], startFromBeginning = false)
            return true
        }
        return false
    }

    private fun setLocked(locked: Boolean) {
        isLocked = locked
        if (locked) {
            binding.controlsOverlay.visibility = View.GONE
            binding.btnFloatingUnlock.visibility = View.VISIBLE
            showCenterHud("Locked", "Tap lock icon to unlock")
        } else {
            binding.btnFloatingUnlock.visibility = View.GONE
            showControls()
            showCenterHud("Unlocked", "")
        }
    }

    private fun toggleOrientation() {
        orientationMode = (orientationMode + 1) % 3
        when (orientationMode) {
            ORIENTATION_LANDSCAPE -> {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                showCenterHud("Landscape", "Screen Rotation")
            }
            ORIENTATION_PORTRAIT -> {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                showCenterHud("Portrait", "Screen Rotation")
            }
            else -> {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
                showCenterHud("Auto Rotate", "Screen Rotation")
            }
        }
        scheduleAutoHide()
    }

    private fun showAudioTrackDialog() {
        val player = mediaPlayer ?: return
        val tracks = player.audioTracks?.toList().orEmpty()
        val labels = mutableListOf<String>()
        val ids = mutableListOf<Int>()

        for (t in tracks) {
            labels.add(t.name.ifBlank { "Track ${t.id}" })
            ids.add(t.id)
        }
        labels.add("Adjust Audio Sync (${audioDelayUs / 1000L} ms)")

        val currentTrackId = player.audioTrack
        val checked = ids.indexOf(currentTrackId)

        MaterialAlertDialogBuilder(this)
            .setTitle("Audio Track")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                if (which < ids.size) {
                    player.setAudioTrack(ids[which])
                    showCenterHud("Audio", labels[which])
                } else {
                    showAudioDelayDialog()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAudioDelayDialog() {
        val options = arrayOf("-500 ms", "-100 ms", "Reset (0 ms)", "+100 ms", "+500 ms")
        val deltas = longArrayOf(-500_000L, -100_000L, 0L, 100_000L, 500_000L)
        MaterialAlertDialogBuilder(this)
            .setTitle("Audio Delay (Current: ${audioDelayUs / 1000L} ms)")
            .setItems(options) { _, which ->
                audioDelayUs = if (deltas[which] == 0L) 0L else audioDelayUs + deltas[which]
                mediaPlayer?.setAudioDelay(audioDelayUs)
                showCenterHud("Audio Sync", "${audioDelayUs / 1000L} ms")
            }
            .show()
    }

    private fun showSubtitleDialog() {
        val player = mediaPlayer ?: return
        val tracks = player.spuTracks?.toList().orEmpty()
        val labels = mutableListOf<String>()
        val ids = mutableListOf<Int>()

        for (t in tracks) {
            labels.add(t.name.ifBlank { "Subtitle ${t.id}" })
            ids.add(t.id)
        }
        val loadFileIdx = labels.size
        labels.add("Load subtitle file (.srt / .ass / .vtt)…")
        val styleIdx = labels.size
        labels.add("Subtitle Style (Size / Color / Background)…")
        val delayIdx = labels.size
        labels.add("Adjust Subtitle Sync (${subtitleDelayUs / 1000L} ms)")

        val checked = ids.indexOf(player.spuTrack)

        MaterialAlertDialogBuilder(this)
            .setTitle("Subtitles")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                when (which) {
                    loadFileIdx -> subtitlePickerLauncher.launch(arrayOf("*/*"))
                    styleIdx -> showSubtitleStyleDialog()
                    delayIdx -> showSubtitleDelayDialog()
                    else -> {
                        player.setSpuTrack(ids[which])
                        showCenterHud("Subtitle", labels[which])
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showEqualizerDialog() {
        PlayerDialogs.showEqualizerSheet(this, equalizerSettings) { updated ->
            equalizerSettings = updated
            store.saveEqualizerSettings(updated)
            applyEqualizer(updated)
        }
    }

    private fun showSubtitleStyleDialog() {
        PlayerDialogs.showSubtitleStyleSheet(this, subtitleStyle) { updated ->
            subtitleStyle = updated
            store.saveSubtitleStyle(updated)
            showCenterHud("Subtitle Style", "Applied")
            rebuildPlayerKeepingPosition(useTextureView)
        }
    }

    private fun showSubtitleDelayDialog() {
        val options = arrayOf("-1.0 s", "-0.5 s", "Reset (0 s)", "+0.5 s", "+1.0 s")
        val deltas = longArrayOf(-1_000_000L, -500_000L, 0L, 500_000L, 1_000_000L)
        MaterialAlertDialogBuilder(this)
            .setTitle("Subtitle Delay (Current: ${subtitleDelayUs / 1000L} ms)")
            .setItems(options) { _, which ->
                subtitleDelayUs = if (deltas[which] == 0L) 0L else subtitleDelayUs + deltas[which]
                mediaPlayer?.setSpuDelay(subtitleDelayUs)
                showCenterHud("Subtitle Sync", "${subtitleDelayUs / 1000L} ms")
            }
            .show()
    }

    private fun showSpeedDialog() {
        val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f)
        val labels = speeds.map { "${it}x" }.toTypedArray()
        val checked = speeds.indexOfFirst { abs(it - playbackSpeed) < 0.01f }.coerceAtLeast(3)

        MaterialAlertDialogBuilder(this)
            .setTitle("Playback Speed")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                playbackSpeed = speeds[which]
                lastAppliedRate = playbackSpeed
                mediaPlayer?.rate = playbackSpeed
                binding.tvSpeedLabel.text = "${playbackSpeed}x"
                showCenterHud("${playbackSpeed}x", "Speed")
                dialog.dismiss()
                scheduleAutoHide()
            }
            .show()
    }

    private fun showSleepTimerDialog() {
        val options = arrayOf("Off", "15 minutes", "30 minutes", "45 minutes", "60 minutes")
        val minutes = intArrayOf(0, 15, 30, 45, 60)

        MaterialAlertDialogBuilder(this)
            .setTitle("Sleep Timer")
            .setItems(options) { _, which ->
                uiHandler.removeCallbacks(sleepTimerRunnable)
                val m = minutes[which]
                if (m > 0) {
                    uiHandler.postDelayed(sleepTimerRunnable, m * 60_000L)
                    showCenterHud("Sleep Timer", "$m min")
                } else {
                    showCenterHud("Sleep Timer", "Off")
                }
            }
            .show()
    }

    private fun showPlayerMoreDialog() {
        val item = currentVideo ?: return
        val renderLabel = if (useTextureView) "Smooth (TextureView)" else "Surface (SurfaceView)"
        val eqLabel = if (equalizerSettings.enabled) "ON — ${equalizerSettings.presetName}" else "OFF"
        val boostLabel = if (largeFileBoostEnabled) "ON" else "OFF"
        val options = arrayOf(
            "Audio Equalizer & Boost ($eqLabel)",
            "Subtitle Style (Size / Color / BG)…",
            "100GB+ Large File Boost ($boostLabel)",
            "Aspect Ratio (${aspectMode.label})",
            "Decoder (${decoderMode.fullLabel})",
            "Render Mode ($renderLabel)",
            "Playback Speed (${playbackSpeed}x)",
            "Video Properties",
            "Picture-in-Picture"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(item.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showEqualizerDialog()
                    1 -> showSubtitleStyleDialog()
                    2 -> {
                        largeFileBoostEnabled = !largeFileBoostEnabled
                        store.setLargeFileBoostEnabled(largeFileBoostEnabled)
                        val status = if (largeFileBoostEnabled) "ON" else "OFF"
                        showCenterHud("100GB+ Boost", status)
                        if (item.sizeBytes >= LARGE_FILE_THRESHOLD_BYTES) {
                            rebuildPlayerKeepingPosition(useTextureView)
                        }
                    }
                    3 -> {
                        aspectMode = aspectMode.next()
                        applyAspectMode(aspectMode, showToast = true)
                    }
                    4 -> binding.btnDecoder.performClick()
                    5 -> {
                        val nextTexture = !useTextureView
                        val label = if (nextTexture) "Smooth Mode (TextureView)" else "Surface Mode (SurfaceView)"
                        showCenterHud("Render Mode", label)
                        rebuildPlayerKeepingPosition(nextTexture)
                    }
                    6 -> showSpeedDialog()
                    7 -> {
                        val info = buildString {
                            appendLine("File: ${item.fileName}")
                            appendLine("Format: ${item.extension.uppercase(Locale.US)}")
                            if (item.width > 0 && item.height > 0) {
                                appendLine("Resolution: ${item.width} × ${item.height}")
                            }
                            if (lastReportedLengthMs > 0L) {
                                appendLine("Duration: ${FormatUtils.formatDuration(lastReportedLengthMs)}")
                            }
                            if (item.sizeBytes > 0L) {
                                appendLine("Size: ${FormatUtils.formatSize(item.sizeBytes)}")
                            }
                            appendLine("Decoder: ${decoderMode.fullLabel}")
                            appendLine("Render: $renderLabel")
                            appendLine("100GB+ Boost: $boostLabel${if (item.sizeBytes >= LARGE_FILE_THRESHOLD_BYTES) " (Active)" else ""}")
                            appendLine("Equalizer: $eqLabel")
                            appendLine("Volume: $virtualVolumePercent%")
                            if (item.path.isNotBlank()) appendLine("Path: ${item.path}")
                        }
                        MaterialAlertDialogBuilder(this)
                            .setTitle("Video Properties")
                            .setMessage(info.trim())
                            .setPositiveButton("OK", null)
                            .show()
                    }
                    8 -> enterPipIfSupported()
                }
            }
            .show()
    }

    private fun showQueueBottomSheet() {
        val queue = PlaylistHolder.currentQueue
        if (queue.isEmpty()) return

        val dialog = BottomSheetDialog(this)
        val rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@PlayerActivity)
            setPadding(0, 16, 0, 24)
            adapter = QueueAdapter(queue, PlaylistHolder.currentIndex) { index ->
                dialog.dismiss()
                if (index != PlaylistHolder.currentIndex) {
                    saveCurrentProgress()
                    PlaylistHolder.currentIndex = index
                    loadVideo(queue[index], startFromBeginning = false)
                }
            }
        }
        dialog.setContentView(rv)
        dialog.show()
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ratio = Rational(16, 9)
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(ratio)
                .build()
            enterPictureInPictureMode(params)
        } else {
            Toast.makeText(this, "PiP requires Android 8.0+", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mediaPlayer?.isPlaying == true) {
            enterPipIfSupported()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            binding.controlsOverlay.visibility = View.GONE
            binding.btnFloatingUnlock.visibility = View.GONE
        } else {
            showControls()
        }
    }

    private fun updateProgressUi(timeMs: Long, lengthMs: Long) {
        binding.tvCurrentTime.text = FormatUtils.formatDuration(timeMs)
        if (lengthMs > 0L) {
            binding.tvTotalTime.text = FormatUtils.formatDuration(lengthMs)
            val progress = ((timeMs.toDouble() / lengthMs.toDouble()) * SEEK_BAR_MAX.toDouble())
                .toInt()
                .coerceIn(0, SEEK_BAR_MAX)
            binding.seekBar.progress = progress
        }
    }

    private fun showControls() {
        if (inPipMode || isLocked) return
        isControlsVisible = true
        fadeIn(binding.controlsOverlay, 160L)
        scheduleAutoHide()
    }

    private fun hideControls() {
        if (isUserSeeking) return
        isControlsVisible = false
        fadeOut(binding.controlsOverlay, 200L)
    }

    private fun scheduleAutoHide() {
        uiHandler.removeCallbacks(hideControlsRunnable)
        if (mediaPlayer?.isPlaying == true) {
            uiHandler.postDelayed(hideControlsRunnable, AUTO_HIDE_DELAY_MS)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !inPipMode) {
            hideSystemBars()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mediaPlayer?.updateVideoSurfaces()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, binding.root).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusListener)
        }
    }

    private fun saveCurrentProgress() {
        val item = currentVideo ?: return
        val pos = mediaPlayer?.time ?: lastReportedTimeMs
        val len = mediaPlayer?.length?.takeIf { it > 0L } ?: lastReportedLengthMs
        if (pos > 0L || len > 0L) {
            store.savePosition(item.stableKey, pos, len, item.title)
        }
    }

    private fun getDisplayNameFromUri(uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val name = c.getString(0)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Video"
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isLocked) {
                    showCenterHud("Locked", "Tap lock icon to unlock")
                } else {
                    saveCurrentProgress()
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onPause() {
        super.onPause()
        saveCurrentProgress()
        wasPlayingBeforePause = mediaPlayer?.isPlaying == true
        if (!inPipMode && wasPlayingBeforePause) {
            mediaPlayer?.pause()
            binding.btnPlayPause.setImageResource(R.drawable.ic_play)
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        if (!inPipMode) {
            mediaPlayer?.updateVideoSurfaces()
            if (wasPlayingBeforePause && currentVideo != null) {
                wasPlayingBeforePause = false
                requestAudioFocus()
                mediaPlayer?.play()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        saveCurrentProgress()
        if (!inPipMode && mediaPlayer?.isPlaying == true) {
            mediaPlayer?.pause()
            binding.btnPlayPause.setImageResource(R.drawable.ic_play)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        saveCurrentProgress()
        uiHandler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(becomingNoisyReceiver) }
        abandonAudioFocus()
        mediaPlayer?.let {
            it.setEventListener(null)
            it.stop()
            it.detachViews()
            it.release()
        }
        closeActivePfd()
        libVLC?.release()
        mediaPlayer = null
        libVLC = null
    }

    companion object {
        const val EXTRA_START_FROM_BEGINNING = "extra_start_from_beginning"
        private const val AUTO_HIDE_DELAY_MS = 3500L
        private const val SEEK_BAR_MAX = 10000
        private const val LARGE_FILE_THRESHOLD_BYTES = 4L * 1024L * 1024L * 1024L
        private const val ORIENTATION_AUTO = 0
        private const val ORIENTATION_LANDSCAPE = 1
        private const val ORIENTATION_PORTRAIT = 2
    }
}
