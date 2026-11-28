package com.neilturner.aerialviews.ui.core

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.isVisible
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.data.PlaylistCacheRepository
import com.neilturner.aerialviews.databinding.AerialActivityBinding
import com.neilturner.aerialviews.databinding.ImageViewBinding
import com.neilturner.aerialviews.databinding.OverlayViewBinding
import com.neilturner.aerialviews.databinding.VideoViewBinding
import com.neilturner.aerialviews.models.LoadingStatus
import com.neilturner.aerialviews.models.MediaPlaylist
import com.neilturner.aerialviews.models.enums.AerialMediaType
import com.neilturner.aerialviews.models.enums.DateType
import com.neilturner.aerialviews.models.enums.LocationType
import com.neilturner.aerialviews.models.enums.MetadataType
import com.neilturner.aerialviews.models.enums.OverlayType
import com.neilturner.aerialviews.models.enums.ProgressBarLocation
import com.neilturner.aerialviews.models.music.MusicPlaylist
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.models.prefs.SonosPrefs
import com.neilturner.aerialviews.models.videos.AerialMedia
import com.neilturner.aerialviews.services.KtorServer
import com.neilturner.aerialviews.services.MediaService
import com.neilturner.aerialviews.services.MusicPlayer
import com.neilturner.aerialviews.services.NowPlayingService
import com.neilturner.aerialviews.services.sonos.SonosService
import com.neilturner.aerialviews.services.weather.WeatherService
import com.neilturner.aerialviews.ui.controls.ProgressBar
import com.neilturner.aerialviews.ui.controls.ProgressBarEvent
import com.neilturner.aerialviews.ui.controls.ProgressState
import com.neilturner.aerialviews.ui.core.ImagePlayerView.OnImagePlayerEventListener
import com.neilturner.aerialviews.ui.core.VideoPlayerView.OnVideoPlayerEventListener
import com.neilturner.aerialviews.ui.helpers.ColourHelper
import com.neilturner.aerialviews.ui.helpers.FontHelper
import com.neilturner.aerialviews.ui.helpers.GradientHelper
import com.neilturner.aerialviews.ui.helpers.NotificationHelper
import com.neilturner.aerialviews.ui.helpers.OverlayHelper
import com.neilturner.aerialviews.ui.helpers.OverlayOpacityHelper
import com.neilturner.aerialviews.ui.helpers.PermissionHelper
import com.neilturner.aerialviews.ui.helpers.RefreshRateHelper
import com.neilturner.aerialviews.ui.helpers.WindowHelper
import com.neilturner.aerialviews.ui.overlays.ClockOverlay
import com.neilturner.aerialviews.ui.overlays.DateOverlay
import com.neilturner.aerialviews.ui.overlays.MessageOverlay
import com.neilturner.aerialviews.ui.overlays.MetadataOverlay
import com.neilturner.aerialviews.ui.overlays.NowPlayingOverlay
import com.neilturner.aerialviews.ui.overlays.WeatherForecastOverlay
import com.neilturner.aerialviews.ui.overlays.WeatherNowOverlay
import com.neilturner.aerialviews.ui.overlays.state.MessageOverlayState
import com.neilturner.aerialviews.ui.overlays.state.OverlayEventBridge
import com.neilturner.aerialviews.ui.overlays.state.OverlayStateStore
import com.neilturner.aerialviews.ui.overlays.state.OverlayUiState
import com.neilturner.aerialviews.utils.DreamTiming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.kosert.flowbus.GlobalBus
import timber.log.Timber
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

enum class BlackOutSource {
    NONE,
    USER,
    SLEEP_TIMER,
    SCHEDULED,
}

class ScreenController(
    val context: Context,
) : OnVideoPlayerEventListener,
    OnImagePlayerEventListener {
    private val mainScope = CoroutineScope(Dispatchers.Main)
    private lateinit var playlist: MediaPlaylist
    private var overlayHelper: OverlayHelper
    private val resources by lazy { context.resources }
    private var isStopped = false

    private var nowPlayingService: NowPlayingService? = null
    private var sonosService: SonosService? = null
    private var weatherService: WeatherService? = null
    private var musicPlayer: MusicPlayer? = null
    private val overlayStateStore = OverlayStateStore()
    private val overlayEventBridge = OverlayEventBridge(overlayStateStore)
    private val metadataResolver = MetadataResolver()

    private val shouldAlternateOverlays = GeneralPrefs.alternateTextPosition
    private val overlayVisibilityMode = GeneralPrefs.overlayVisibility
    private val overlayVisibilityDelay = GeneralPrefs.overlayVisibilityDelay.toLong()
    private val overlayRevealTimeout = GeneralPrefs.overlayRevealTimeout.toLong()
    private val overlayFadeOut: Long = GeneralPrefs.overlayFadeOutDuration.toLong()
    private val overlayFadeIn: Long = GeneralPrefs.overlayFadeInDuration.toLong()
    private val mediaFadeIn = GeneralPrefs.mediaFadeInDuration.toLong()
    private val mediaFadeOut = GeneralPrefs.mediaFadeOutDuration.toLong()
    private val overlayVisibleAlpha = OverlayOpacityHelper.visibleAlpha(context)
    private val backgroundVideosColour = ColourHelper.colourFromString(GeneralPrefs.backgroundVideos)

    private var canShowOverlays = false
    private var alternate = false
    private var previousItem = false
    private var explicitSkip = false
    private var canSkip = false
    private var isPaused = false
    private var loopUntilSkipped = GeneralPrefs.loopUntilSkipped
    private var pauseStartTime: Long = 0
    private var sleepTimerJob: Job? = null
    private val metadataJobs = mutableMapOf<OverlayType, Job>()
    private var currentMedia: AerialMedia? = null
    private var forcedMuteVideo = false
    private var userMutedVideo = !GeneralPrefs.playsVideoAudio
    private val cacheRepository = PlaylistCacheRepository(context)
    private lateinit var videoViewBinding: VideoViewBinding

    // [frame-patch] Two-player crossfade: the standby view loads the next clip while the current one
    // plays, then the two dissolve. videoViewBinding/videoPlayer always mean the *current* player.
    private lateinit var standbyVideoBinding: VideoViewBinding
    private var crossfading = false
    private var crossfadeOutgoing: VideoViewBinding? = null
    private var crossfadeIncomingOnTop = false
    private var captionOutUntil = 0L
    private val imageViewBinding: ImageViewBinding
    private val overlayViewBinding: OverlayViewBinding
    private val loadingView: View
    private val transitionView: android.widget.ImageView // [frame-patch] transition layer below overlays
    private val overlayView: View
    private var loadingText: TextView
    private var loadingSpinner: View
    private var loadingContainer: View
    private lateinit var videoPlayer: VideoPlayerView
    private var imagePlayer: ImagePlayerView
    private val brightnessView: View
    private val gradientTopView: View
    private val gradientBottomView: View
    private val progressBarView: ProgressBar
    private val notificationContainer: ViewGroup
    val view: View

    private val topLeftIds: List<Int>
    private val topRightIds: List<Int>
    private val bottomLeftIds: List<Int>
    private val bottomRightIds: List<Int>

    var blackOutMode = false
        private set
    var blackOutSource: BlackOutSource = BlackOutSource.NONE
        private set
    private var scheduledBlackoutJob: Job? = null
    private var wasInScheduledBlackoutWindow: Boolean? = null

    init {
        val inflater = LayoutInflater.from(context)
        val binding = AerialActivityBinding.inflate(inflater)

        val backgroundLoading = ColourHelper.colourFromString(GeneralPrefs.backgroundLoading)
        val backgroundPhotos = ColourHelper.colourFromString(GeneralPrefs.backgroundPhotos)

        // Setup binding for all views and controls
        view = binding.root
        loadingView = binding.loadingView.root
        loadingView.setBackgroundColor(backgroundLoading)
        loadingText = binding.loadingView.loadingText
        loadingSpinner = binding.loadingView.loadingSpinner
        loadingContainer = binding.loadingView.loadingContainer
        transitionView = binding.transitionView // [frame-patch]

        overlayViewBinding = binding.overlayView
        overlayView = overlayViewBinding.root
        gradientTopView = overlayViewBinding.gradientTop
        gradientBottomView = overlayViewBinding.gradientBottom

        val initialVideoRoot = binding.videoView.root
        val videoParent = initialVideoRoot.parent as? ViewGroup
        val videoRoot =
            if (videoParent != null) {
                val index = videoParent.indexOfChild(initialVideoRoot)
                // The player from the inflated layout is discarded here, so release it. Otherwise its
                // ExoPlayer is kept alive by the DefaultBandwidthMeter singleton, which retains the
                // discarded view hierarchy and the Activity for the life of the process.
                binding.videoView.videoPlayer.release()
                videoParent.removeView(initialVideoRoot)
                val replacementVideoRoot = LayoutInflater.from(context).inflate(R.layout.video_view, videoParent, false)
                videoParent.addView(replacementVideoRoot, index)
                replacementVideoRoot
            } else {
                initialVideoRoot
            }

        installVideoView(videoRoot)

        // [frame-patch] standby video view for crossfades, stacked directly above the first
        (videoRoot.parent as? ViewGroup)?.let { parent ->
            val standbyRoot = LayoutInflater.from(context).inflate(R.layout.video_view, parent, false)
            parent.addView(standbyRoot, parent.indexOfChild(videoRoot) + 1)
            standbyVideoBinding = VideoViewBinding.bind(standbyRoot)
            standbyRoot.setBackgroundColor(backgroundVideosColour)
            standbyRoot.visibility = View.INVISIBLE
            standbyVideoBinding.videoPlayer.setMuteState(forcedMuteVideo, userMutedVideo)
        }

        imageViewBinding = binding.imageView
        imageViewBinding.root.setBackgroundColor(backgroundPhotos)
        imagePlayer = imageViewBinding.imagePlayer
        imagePlayer.setOnPlayerListener(this)

        brightnessView = binding.brightnessView
        progressBarView = binding.progressBar
        notificationContainer = view.findViewById(R.id.notification_container)

        // Setup loading message or hide it
        if (GeneralPrefs.showLoadingText) {
            loadingText.apply {
                textSize = GeneralPrefs.loadingTextSize.toFloat()
                typeface = FontHelper.getTypeface(context, GeneralPrefs.fontTypeface, GeneralPrefs.loadingTextWeight)
                includeFontPadding = false
                val offset = FontHelper.getFontVerticalOffset(context, GeneralPrefs.fontTypeface, textSize)
                setPadding(0, offset, 0, -offset)
            }
        } else {
            loadingContainer.visibility = View.INVISIBLE
        }

        // Setup overlays and set initial positions
        overlayHelper = OverlayHelper(context, GeneralPrefs)
        val overlayIds = overlayHelper.buildOverlaysAndIds(overlayViewBinding)
        this.bottomLeftIds = overlayIds.bottomLeftIds
        this.bottomRightIds = overlayIds.bottomRightIds
        this.topLeftIds = overlayIds.topLeftIds
        this.topRightIds = overlayIds.topRightIds
        bindOverlayState()
        overlayEventBridge.start()

        // Setup progress bar
        if (GeneralPrefs.progressBarLocation != ProgressBarLocation.DISABLED) {
            val gravity = if (GeneralPrefs.progressBarLocation == ProgressBarLocation.TOP) Gravity.TOP else Gravity.BOTTOM
            (progressBarView.layoutParams as FrameLayout.LayoutParams).gravity = gravity

            val alpha = GeneralPrefs.progressBarOpacity.toFloat() / 100
            progressBarView.alpha = alpha
            Timber.i("Progress bar: $alpha, ${GeneralPrefs.progressBarLocation}")

            progressBarView.visibility = View.VISIBLE
        }

        // Setup brightness/dimness
        if (GeneralPrefs.videoBrightness != "100") {
            val view = brightnessView
            view.setBackgroundColor(Color.BLACK)
            view.alpha = abs((GeneralPrefs.videoBrightness.toFloat() - 100) / 100)
            view.visibility = View.VISIBLE
        }

        // Reset animation speed if needed
        if (GeneralPrefs.ignoreAnimationScale) {
            WindowHelper.resetSystemAnimationDuration(context)
        }

        // Gradients - set up backgrounds but visibility will be managed with overlays
        if (GeneralPrefs.showTopGradient) {
            gradientTopView.background = GradientHelper.smoothBackgroundAlt(GradientDrawable.Orientation.TOP_BOTTOM)
            gradientTopView.visibility = View.VISIBLE
        }

        if (GeneralPrefs.showBottomGradient) {
            gradientBottomView.background = GradientHelper.smoothBackgroundAlt(GradientDrawable.Orientation.BOTTOM_TOP)
            gradientBottomView.visibility = View.VISIBLE
        }

        DreamTiming.mark("screen.built")

        mainScope.launch {
            // Launch if we have permission
            // Used for a) Skip music tracks b) music info widget
            if (PermissionHelper.hasNotificationListenerPermission(context)) {
                nowPlayingService = NowPlayingService(context)
            }

            if (SonosPrefs.enabled && SonosPrefs.ipAddress.isNotEmpty()) {
                if (PermissionHelper.hasLocalNetworkPermission(context)) {
                    sonosService = SonosService(SonosPrefs.ipAddress, SonosPrefs.pollInterval).also { it.start() }
                } else {
                    Timber.w("SonosService not started: ACCESS_LOCAL_NETWORK permission not granted")
                }
            }

            if (overlayHelper.findOverlay<MessageOverlay>().isNotEmpty() && GeneralPrefs.messageApiEnabled) {
                KtorServer.start(context) { messageEvent ->
                    GlobalBus.post(messageEvent)
                }
            }

            // Build playlist and start screensaver
            val mediaResult =
                MediaService(context).fetchMedia { status ->
                    mainScope.launch {
                        loadingText.text =
                            when (status) {
                                LoadingStatus.RESUMING -> resources.getString(R.string.loading_resuming)
                                LoadingStatus.BUILDING -> resources.getString(R.string.loading_building)
                                LoadingStatus.LOADING -> resources.getString(R.string.loading_title)
                            }
                        loadingSpinner.visibility = View.VISIBLE
                    }
                }
            playlist = mediaResult.mediaPlaylist
            DreamTiming.mark("playlist.resolved", "size=${playlist.size};cached=${mediaResult.isFromCache}")
            if (playlist.size > 0) {
                Timber.i("Playlist size: ${playlist.size}")
                var startPlayback = true
                if (mediaResult.isFromCache) {
                    Timber.i("Playlist restored from cache - delaying ${CACHE_RESUME_DELAY}ms before starting playback")
                    delay(CACHE_RESUME_DELAY.milliseconds)
                    // stop() cancels mainScope, so a stopped session cannot be observed here;
                    // only a blackout entered while waiting should defer playback. Music, weather
                    // and scheduled blackout must still be set up.
                    startPlayback = !blackOutMode
                    if (!startPlayback) {
                        Timber.i("Blackout entered during cache resume delay, deferring playback start")
                    }
                }
                if (startPlayback) {
                    DreamTiming.mark("playback.start", "cached=${mediaResult.isFromCache}")
                    loadNextItem()
                    scheduleSleepTimer()
                }
                scheduleScheduledBlackout()
            } else {
                showLoadingError()
            }

            // Setup music service
            setupMusicPlayer(mediaResult.musicPlaylist, mediaResult.musicResumeIndex)

            // Setup weather service
            val hasWeatherNowOverlay = overlayHelper.findOverlay<WeatherNowOverlay>().isNotEmpty()
            val hasForecastOverlay = overlayHelper.findOverlay<WeatherForecastOverlay>().isNotEmpty()
            if (hasWeatherNowOverlay || hasForecastOverlay) {
                weatherService =
                    WeatherService(context).apply {
                        startUpdates(
                            fetchCurrentWeather = hasWeatherNowOverlay,
                            fetchForecast = hasForecastOverlay,
                        )
                    }
            }
        }
        // 1. Load playlist
        // 2. load video, setup location/POI, start playback call
        // 3. playback started callback, fade out loading text, fade out loading view
        // 4. when video is almost finished - or skip - fade in loading view
        // 5. goto 2
    }

    private fun scheduleSleepTimer() {
        sleepTimerJob?.cancel()
        val minutes = GeneralPrefs.sleepTimer.toLongOrNull() ?: 0L
        if (minutes <= 0L) {
            Timber.i("Sleep timer disabled")
            return
        }
        Timber.i("Scheduling sleep timer for $minutes minute(s)")
        sleepTimerJob =
            mainScope.launch {
                delay((minutes * 60_000L).milliseconds)
                if (!blackOutMode) {
                    Timber.i("Sleep timer finished - toggling blackout mode")
                    toggleBlackOutMode(BlackOutSource.SLEEP_TIMER)
                }
            }
    }

    private fun scheduleScheduledBlackout() {
        scheduledBlackoutJob?.cancel()
        wasInScheduledBlackoutWindow = null
        if (!GeneralPrefs.scheduledBlackoutEnabled) {
            Timber.i("Scheduled blackout disabled")
            return
        }
        Timber.i("Scheduling blackout check ticker")
        scheduledBlackoutJob =
            mainScope.launch {
                while (true) {
                    checkScheduledBlackout()
                    delay(15_000L.milliseconds)
                }
            }
    }

    private fun checkScheduledBlackout() {
        if (!GeneralPrefs.scheduledBlackoutEnabled) return

        val startTime = parseLocalTime(GeneralPrefs.scheduledBlackoutStart) ?: return
        val endTime = parseLocalTime(GeneralPrefs.scheduledBlackoutEnd) ?: return
        val now = java.time.LocalTime.now()

        val isNowInWindow = ScheduledBlackoutWindow.contains(startTime, endTime, now)

        if (wasInScheduledBlackoutWindow == null) {
            wasInScheduledBlackoutWindow = isNowInWindow
            if (isNowInWindow && !blackOutMode) {
                Timber.i("Initial check: inside scheduled blackout window ($startTime to $endTime)")
                enterBlackOutMode(BlackOutSource.SCHEDULED)
            }
        } else if (isNowInWindow != wasInScheduledBlackoutWindow) {
            wasInScheduledBlackoutWindow = isNowInWindow
            if (isNowInWindow && !blackOutMode) {
                Timber.i("Scheduled blackout window started ($startTime to $endTime)")
                enterBlackOutMode(BlackOutSource.SCHEDULED)
            } else if (!isNowInWindow && blackOutMode && blackOutSource == BlackOutSource.SCHEDULED) {
                Timber.i("Scheduled blackout window ended ($startTime to $endTime)")
                exitBlackOutMode()
            }
        }
    }

    private fun parseLocalTime(timeStr: String): java.time.LocalTime? =
        try {
            val parts = timeStr.split(":")
            if (parts.size == 2) {
                java.time.LocalTime.of(parts[0].trim().toInt(), parts[1].trim().toInt())
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }

    private fun setVideoForcedMute(enabled: Boolean) {
        forcedMuteVideo = enabled
        videoPlayer.setMuteState(forcedMuteVideo, userMutedVideo)
    }

    private fun setupMusicPlayer(
        musicPlaylist: MusicPlaylist?,
        resumeIndex: Int = 0,
    ) {
        val backgroundMusicSelected = GeneralPrefs.playsBackgroundMusic

        if (!backgroundMusicSelected) {
            Timber.i("MusicPlayer: background music not selected, skipping")
            setVideoForcedMute(false)
            return
        }

        if (musicPlaylist == null || musicPlaylist.size == 0) {
            Timber.i("MusicPlayer: no music playlist available, skipping")
            setVideoForcedMute(false)
            return
        }

        setVideoForcedMute(true)

        musicPlayer = MusicPlayer(context, musicPlaylist)
        musicPlayer?.onMediaItemChanged = { saveMusicTrackPosition() }
        musicPlayer?.onPlaybackFailed = { handleMusicPlaybackFailed() }
        musicPlayer?.createPlayer()
        musicPlayer?.load(resumeIndex)
        if (blackOutMode) {
            musicPlayer?.pause()
            Timber.i("MusicPlayer: not starting while blackout is active")
        } else {
            musicPlayer?.play()
            Timber.i("MusicPlayer: playing ${musicPlaylist.size} tracks")
        }
    }

    /**
     * Background music could not recover from a playback error. Release it and stay silent: the
     * user asked for background music, so video audio is not restored over the top of it.
     */
    private fun handleMusicPlaybackFailed() {
        Timber.i("MusicPlayer: playback abandoned, staying silent")
        musicPlayer?.release()
        musicPlayer = null
    }

    private fun loadItem(media: AerialMedia) {
        // Reset pause state when loading new item
        isPaused = false
        pauseStartTime = 0
        currentMedia = media
        // [frame-patch] mid-crossfade, don't blank the outgoing caption while it is still fading out
        if (!crossfading) overlayStateStore.resetForNextMedia()

        if (media.uri.toString().contains("smb://")) {
            val pattern = Regex("(smb://)([^:]+):([^@]+)@([\\d.]+)/")
            val replacement = "$1****:****@****/"
            val url = pattern.replace(media.uri.toString(), replacement)
            Timber.i("Loading: ${media.metadata.shortDescription} - $url (${media.metadata.pointsOfInterest})")
        } else {
            Timber.i("Loading: ${media.metadata.shortDescription} - ${media.uri} (${media.metadata.pointsOfInterest})")
        }

        updateMetadataOverlayData(media)

        // Set overlay positions
        overlayHelper.assignOverlaysAndIds(
            overlayViewBinding.flowBottomLeft,
            overlayViewBinding.flowBottomRight,
            bottomLeftIds,
            bottomRightIds,
            alternate,
        )

        overlayHelper.assignOverlaysAndIds(
            overlayViewBinding.flowTopLeft,
            overlayViewBinding.flowTopRight,
            topLeftIds,
            topRightIds,
            alternate,
        )

        pinWeatherBesideClock() // [frame-patch]

        if (shouldAlternateOverlays) {
            alternate = !alternate
        }

        // Videos
        if (media.type == AerialMediaType.VIDEO) {
            videoPlayer.setVideo(media)
            videoViewBinding.root.visibility = View.VISIBLE
            imageViewBinding.root.visibility = View.INVISIBLE
        }

        // Images
        if (media.type == AerialMediaType.IMAGE) {
            // A video that was skipped, trimmed or looping would otherwise keep playing behind the
            // photo, and its finish callbacks would advance the photo before its timer elapses.
            videoPlayer.suspendPlayback()
            imagePlayer.setImage(media)
            imageViewBinding.root.visibility = View.VISIBLE
            videoViewBinding.root.visibility = View.INVISIBLE
        }

        // Best to rest progress bar (if enabled) before media playback
        if (GeneralPrefs.progressBarLocation != ProgressBarLocation.DISABLED) {
            GlobalBus.post(ProgressBarEvent(ProgressState.RESET))
        }

        // Only a video has playback to start here: starting for a photo would resume the video
        // that was suspended above.
        if (media.type == AerialMediaType.VIDEO) {
            videoPlayer.start()
        }
    }

    private fun fadeOutLoadingText() {
        // Fade out container (text + spinner)
        loadingContainer
            .animate()
            .alpha(0f)
            .setDuration(LOADING_FADE_OUT)
            .withEndAction {
                loadingContainer.visibility = View.GONE
            }.start()
    }

    private fun fadeInNextItem() {
        if (blackOutMode) return

        // [frame-patch] adaptive scrim: start on first item, then set it for the new scene while
        // the curtain still hides the change
        if (scrimJob == null) startAdaptiveScrim()
        if (crossfading) {
            scrimHandler.postDelayed(
                { sampleScrim(snap = true) },
                // +400 ms so the incoming clip's first frames have reached its TextureView
                (captionOutUntil - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L) + 400L,
            )
        } else {
            sampleScrim(snap = true)
        }

        savePlaybackPosition()

        canShowOverlays = false
        var startDelay: Long = 0
        val overlayDelay = (overlayVisibilityDelay * 1000) + mediaFadeIn

        // If first video (ie. screensaver startup), fade out 'loading...' text/spinner
        if (loadingContainer.isVisible) {
            fadeOutLoadingText()
            startDelay = LOADING_DELAY
        }

        // Reset any overlay animations
        overlayHelper.getOverlaysToFade().forEach { view ->
            view.animate()?.cancel()
            view.clearAnimation()
        }

        // Hide overlays immediately
//        if (autoHideOverlayDelay.toInt() == 0) {
//            overlayHelper.isHidden = true
//            setOverlayInstancesHidden(true)
//            overlayHelper.getOverlaysToFade().forEach { it.alpha = 0f }
//            // Also hide gradients immediately if they have fading overlays
//            // AND no persistent overlays
//            if (GeneralPrefs.showTopGradient && overlayHelper.hasTopOverlaysToFade() && !overlayHelper.hasTopPersistentOverlays()) {
//                gradientTopView.alpha = 0f
        when (overlayVisibilityMode) {
            "ALWAYS_VISIBLE" -> {
                // Overlays stay visible, no hiding
                overlayHelper.getOverlaysToFade().forEach { it.alpha = overlayVisibleAlpha }
                if (GeneralPrefs.showTopGradient && overlayHelper.hasTopOverlaysToFade()) {
                    gradientTopView.alpha = 1f
                }
                if (GeneralPrefs.showBottomGradient && overlayHelper.hasBottomOverlaysToFade()) {
                    gradientBottomView.alpha = 1f
                }
                canShowOverlays = true
            }

            "ALWAYS_HIDDEN" -> {
                // Hide overlays immediately, only show on user reveal
                overlayHelper.getOverlaysToFade().forEach { it.alpha = 0f }
                if (GeneralPrefs.showTopGradient && overlayHelper.hasTopOverlaysToFade() && !overlayHelper.hasTopPersistentOverlays()) {
                    gradientTopView.alpha = 0f
                }
                if (GeneralPrefs.showBottomGradient && overlayHelper.hasBottomOverlaysToFade() &&
                    !overlayHelper.hasBottomPersistentOverlays()
                ) {
                    gradientBottomView.alpha = 0f
                }
                canShowOverlays = true
            }

            "HIDE_AFTER_DELAY" -> {
                // Show overlays, then hide after delay
                overlayHelper.getOverlaysToFade().forEach { it.alpha = overlayVisibleAlpha }
                if (GeneralPrefs.showTopGradient && overlayHelper.hasTopOverlaysToFade()) {
                    gradientTopView.alpha = 1f
                }
                if (GeneralPrefs.showBottomGradient && overlayHelper.hasBottomOverlaysToFade()) {
                    gradientBottomView.alpha = 1f
                }
                hideOverlays(overlayDelay)
            }

            "SHOW_AFTER_DELAY" -> {
                // Hide overlays initially, show after delay, stay visible
                overlayHelper.getOverlaysToFade().forEach { it.alpha = 0f }
                if (GeneralPrefs.showTopGradient && overlayHelper.hasTopOverlaysToFade() && !overlayHelper.hasTopPersistentOverlays()) {
                    gradientTopView.alpha = 0f
                }
                if (GeneralPrefs.showBottomGradient && overlayHelper.hasBottomOverlaysToFade() &&
                    !overlayHelper.hasBottomPersistentOverlays()
                ) {
                    gradientBottomView.alpha = 0f
                }
                mainScope.launch {
                    delay(overlayDelay.milliseconds)
                    val overlaysToFade = overlayHelper.getOverlaysToFade()
                    overlaysToFade.forEachIndexed { index, view ->
                        val animator =
                            view
                                .animate()
                                .alpha(overlayVisibleAlpha)
                                .setStartDelay(0)
                                .setDuration(overlayFadeIn)
                        if (index == overlaysToFade.lastIndex) {
                            animator.withEndAction { canShowOverlays = true }
                        }
                        animator.start()
                    }
                    if (GeneralPrefs.showTopGradient && overlayHelper.hasTopOverlaysToFade()) {
                        gradientTopView
                            .animate()
                            .alpha(1f)
                            .setStartDelay(0)
                            .setDuration(overlayFadeIn)
                            .start()
                    }
                    if (GeneralPrefs.showBottomGradient && overlayHelper.hasBottomOverlaysToFade()) {
                        gradientBottomView
                            .animate()
                            .alpha(1f)
                            .setStartDelay(0)
                            .setDuration(overlayFadeIn)
                            .start()
                    }
                }
            }
        }

        // [frame-patch] Fade the caption (metadata) back in together with the new item,
        // instead of popping in, so only it appears to transition with the media.
        // Overlays in "corners to fade" just had their alpha set by the visibility mode above;
        // persistent ones were not touched, so restore them to the normal visible alpha.
        val fadeManaged = overlayHelper.getOverlaysToFade()
        // During a crossfade, the new caption waits until the dissolve has finished.
        val dissolving = crossfading || (transitionView.isVisible && transitionView.alpha > 0f)
        val transitionMs = if (crossfading || transitionView.drawable != null) CROSSFADE_MS else mediaFadeIn
        // A crossfade waits until the outgoing caption has faded out before dissolving.
        val dissolveDelay =
            if (crossfading) (captionOutUntil - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L) else startDelay
        val captionDelay = if (dissolving) dissolveDelay + transitionMs else startDelay
        if (crossfading) runCrossfadeDissolve(dissolveDelay)
        overlayHelper.findOverlay<MetadataOverlay>().forEach { caption ->
            val target = if (fadeManaged.contains(caption)) caption.alpha else overlayVisibleAlpha
            if (target > 0f) {
                caption.alpha = 0f
                caption
                    .animate()
                    .alpha(target)
                    .setStartDelay(captionDelay)
                    .setDuration(mediaFadeIn)
                    .start()
            }
        }

        // [frame-patch] Dissolve the held outgoing frame into the new clip (or lift the black
        // fallback curtain). Gentle ease so it starts and ends softly, like Apple TV's aerials.
        transitionView
            .animate()
            .alpha(0f)
            .setStartDelay(startDelay)
            .setDuration(transitionMs)
            .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            .withEndAction {
                transitionView.alpha = 0f
                transitionView.visibility = View.INVISIBLE
                transitionView.setImageDrawable(null)
            }.start()

        // Fade out LoadingView
        // Video should be playing underneath
        loadingView
            .animate()
            .alpha(0f)
            .setStartDelay(startDelay)
            .setDuration(mediaFadeIn)
            .withEndAction {
                loadingView.alpha = 0f
                loadingView.visibility = View.INVISIBLE
                if (!crossfading) canSkip = true // [frame-patch] a crossfade re-enables skipping when it ends
            }.start()
    }

    private fun fadeOutCurrentItem() {
        if (!canSkip) return
        canSkip = false

        overlayHelper.findOverlay<MetadataOverlay>().forEach {
            it.isFadingOutMedia = true
        }

        if (currentMedia?.type == AerialMediaType.VIDEO) {
            videoPlayer.fadeOutAudio(mediaFadeOut)
        }

        // [frame-patch] Fade out only the caption with the media; clock/date/weather stay.
        overlayHelper.findOverlay<MetadataOverlay>().forEach { caption ->
            caption
                .animate()
                .alpha(0f)
                .setStartDelay(0)
                .setDuration(mediaFadeOut)
                .start()
        }

        // [frame-patch] True crossfade for video: load the next clip in the standby player while this
        // one keeps playing, then dissolve (see fadeInNextItem). The dissolve waits for the caption.
        captionOutUntil = android.os.SystemClock.uptimeMillis() + mediaFadeOut
        if (canCrossfade()) {
            beginCrossfade()
            return
        }

        // Fallback (photos): once the caption is out, hold a still of the outgoing
        // clip's last frame over the video (an invisible swap), load the next clip underneath, then
        // dissolve the still away in fadeInNextItem(). Falls back to the old black curtain.
        scrimHandler.postDelayed({
            captureOutgoingFrame { ok ->
                if (ok) {
                    transitionView.animate().cancel()
                    transitionView.alpha = 1f
                    transitionView.visibility = View.VISIBLE
                    onTransitionCovered()
                } else {
                    transitionView.setImageDrawable(null)
                    transitionView
                        .animate()
                        .alpha(1f)
                        .setDuration(mediaFadeOut)
                        .withStartAction {
                            transitionView.visibility = View.VISIBLE
                            transitionView.alpha = 0f
                        }.withEndAction { onTransitionCovered() }
                        .start()
                }
            }
        }, mediaFadeOut)
    }

    // [frame-patch] Reused bitmap for the outgoing frame (allocated once per surface size)
    private var transitionBitmap: android.graphics.Bitmap? = null

    /** [frame-patch] Copies the current video frame into [transitionView], matching the video's on-screen geometry. */
    private fun captureOutgoingFrame(done: (Boolean) -> Unit) {
        if (currentMedia?.type != AerialMediaType.VIDEO || !::videoPlayer.isInitialized) return done(false)
        val surfaceView = videoPlayer.videoSurfaceView as? android.view.SurfaceView ?: return done(false)
        val holder = surfaceView.holder
        val frame = holder.surfaceFrame
        if (!holder.surface.isValid || frame.width() <= 0 || frame.height() <= 0 || surfaceView.width == 0) return done(false)
        val bmp =
            transitionBitmap?.takeIf { it.width == frame.width() && it.height == frame.height() }
                ?: android.graphics.Bitmap.createBitmap(frame.width(), frame.height(), android.graphics.Bitmap.Config.ARGB_8888).also {
                    transitionBitmap = it
                }
        try {
            android.view.PixelCopy.request(surfaceView, bmp, { result ->
                if (result != android.view.PixelCopy.SUCCESS) return@request done(false)
                // Map the bitmap onto the surface view's exact on-screen rect (it is usually larger
                // than the screen because the video is scaled to fill with cropping).
                val sv = IntArray(2).also { surfaceView.getLocationInWindow(it) }
                val tv = IntArray(2).also { transitionView.getLocationInWindow(it) }
                val m = android.graphics.Matrix()
                m.setScale(surfaceView.width.toFloat() / bmp.width, surfaceView.height.toFloat() / bmp.height)
                m.postTranslate((sv[0] - tv[0]).toFloat(), (sv[1] - tv[1]).toFloat())
                transitionView.imageMatrix = m
                transitionView.setImageBitmap(bmp)
                done(true)
            }, scrimHandler)
        } catch (e: Exception) {
            done(false)
        }
    }

    private fun canCrossfade(): Boolean =
        currentMedia?.type == AerialMediaType.VIDEO &&
            !blackOutMode &&
            ::standbyVideoBinding.isInitialized &&
            this::playlist.isInitialized &&
            playlist.size > 1

    /** [frame-patch] Picks the next item and starts it in the standby player (the old clip keeps playing). */
    private fun beginCrossfade() {
        val wasExplicitSkip = explicitSkip
        val loadPrevious = previousItem
        explicitSkip = false
        previousItem = false
        val media =
            when {
                wasExplicitSkip -> if (loadPrevious) playlist.previousItem() else playlist.nextItem()
                loopUntilSkipped && currentMedia != null -> currentMedia
                else -> playlist.nextItem()
            }
        if (media == null) {
            showLoadingError()
            return
        }
        isPaused = false
        pauseStartTime = 0

        if (media.type != AerialMediaType.VIDEO) {
            // Next item is a photo: use the black curtain, then load it.
            transitionView.setImageDrawable(null)
            transitionView
                .animate()
                .alpha(1f)
                .setDuration(mediaFadeOut)
                .withStartAction {
                    transitionView.visibility = View.VISIBLE
                    transitionView.alpha = 0f
                }.withEndAction {
                    videoViewBinding.root.visibility = View.INVISIBLE
                    if (!blackOutMode) loadItem(media)
                }.start()
            return
        }

        val outgoing = videoViewBinding
        val incoming = standbyVideoBinding
        outgoing.videoPlayer.setOnPlayerListener(null) // its end/finish events no longer matter
        standbyVideoBinding = outgoing
        installVideoView(incoming.root, View.VISIBLE) // incoming becomes the current player

        val parent = incoming.root.parent as? ViewGroup
        crossfadeIncomingOnTop = parent != null && parent.indexOfChild(incoming.root) > parent.indexOfChild(outgoing.root)
        incoming.root.animate().cancel()
        outgoing.root.animate().cancel()
        incoming.root.alpha = if (crossfadeIncomingOnTop) 0f else 1f // hidden until the dissolve
        outgoing.root.alpha = 1f
        outgoing.root.visibility = View.VISIBLE
        crossfadeOutgoing = outgoing
        crossfading = true
        android.util.Log.i("FrameXfade", "begin: loading next clip, incomingOnTop=$crossfadeIncomingOnTop")

        loadItem(media) // fadeInNextItem() runs the dissolve once the new clip is playing
    }

    /** [frame-patch] Dissolves outgoing → incoming while both play. */
    private fun runCrossfadeDissolve(delay: Long) {
        val outgoing = crossfadeOutgoing ?: return finishCrossfade()
        val target = if (crossfadeIncomingOnTop) videoViewBinding.root else outgoing.root
        val toAlpha = if (crossfadeIncomingOnTop) 1f else 0f
        android.util.Log.i("FrameXfade", "dissolve in ${delay}ms (both playing)")
        target
            .animate()
            .alpha(toAlpha)
            .setStartDelay(delay)
            .setDuration(CROSSFADE_MS)
            .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            .withEndAction { finishCrossfade() }
            .start()
    }

    /** [frame-patch] Stops the outgoing player (frees its decoder) and resets the views. */
    private fun finishCrossfade() {
        crossfadeOutgoing?.let { outgoing ->
            outgoing.root.animate().cancel()
            outgoing.videoPlayer.stop()
            outgoing.root.visibility = View.INVISIBLE
            outgoing.root.alpha = 1f
        }
        videoViewBinding.root.alpha = 1f
        if (crossfading) android.util.Log.i("FrameXfade", "done: outgoing player stopped")
        crossfadeOutgoing = null
        crossfading = false
        canSkip = true
    }

    /** [frame-patch] Runs once the screen is covered (still frame or black): swap to the next item. */
    private fun onTransitionCovered() {
        // Hide content views after faded out
        videoViewBinding.root.visibility = View.INVISIBLE
        // Let setVideo() replace the source without forcing a Realtek codec teardown.

        imageViewBinding.root.visibility = View.INVISIBLE
        imageViewBinding.imagePlayer.stop()

        // Reset pause state when transitioning between items
        isPaused = false
        pauseStartTime = 0

        if (!blackOutMode) {
            val wasExplicitSkip = explicitSkip
            val loadPreviousItem = previousItem
            explicitSkip = false
            previousItem = false

            if (wasExplicitSkip) {
                loadNextItem(loadPreviousItem)
            } else if (loopUntilSkipped && currentMedia != null) {
                replayCurrentItem()
            } else {
                loadNextItem(false)
            }
        } else {
            explicitSkip = false
            previousItem = false
        }
    }

    /**
     * [frame-patch] Nest Hub style: when both a clock and current weather are shown, the weather
     * leaves its corner stack and sits to the right of the clock, sharing the clock's baseline.
     * Called after every overlay (re)assignment.
     */
    private fun pinWeatherBesideClock() {
        val clock = overlayHelper.findOverlay<ClockOverlay>().firstOrNull() ?: return
        val weather = overlayHelper.findOverlay<WeatherNowOverlay>().firstOrNull() ?: return
        val flows =
            listOf(
                overlayViewBinding.flowBottomLeft,
                overlayViewBinding.flowBottomRight,
                overlayViewBinding.flowTopLeft,
                overlayViewBinding.flowTopRight,
            )
        if (flows.none { it.referencedIds.contains(clock.id) }) return
        flows.forEach { flow ->
            if (flow.referencedIds.contains(weather.id)) {
                flow.referencedIds = flow.referencedIds.filter { it != weather.id }.toIntArray()
            }
        }

        val layout = overlayViewBinding.layout
        val gap = (clock.textSize * 0.22f).toInt()
        androidx.constraintlayout.widget.ConstraintSet().apply {
            clone(layout)
            clear(weather.id)
            constrainWidth(weather.id, androidx.constraintlayout.widget.ConstraintSet.WRAP_CONTENT)
            constrainHeight(weather.id, androidx.constraintlayout.widget.ConstraintSet.WRAP_CONTENT)
            connect(
                weather.id,
                androidx.constraintlayout.widget.ConstraintSet.START,
                clock.id,
                androidx.constraintlayout.widget.ConstraintSet.END,
                gap,
            )
            connect(
                weather.id,
                androidx.constraintlayout.widget.ConstraintSet.BOTTOM,
                clock.id,
                androidx.constraintlayout.widget.ConstraintSet.BOTTOM,
                0,
            )
            applyTo(layout)
        }

        // Long captions wrap to (at most) two right-aligned lines, capped at ~45% of the screen
        // width so they never reach the weather. Set here, outside any layout pass.
        val captionMaxW = (resources.displayMetrics.widthPixels * 0.45f).toInt()
        overlayHelper.findOverlay<MetadataOverlay>().forEach { caption ->
            if (caption.maxWidth != captionMaxW) {
                caption.maxWidth = captionMaxW
                caption.maxLines = 2
                caption.ellipsize = android.text.TextUtils.TruncateAt.END
                caption.gravity = android.view.Gravity.END
                // Split into roughly equal lines instead of a long line plus an orphan
                caption.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
                caption.requestLayout()
            }
        }

        // Re-align on every layout pass (weather text arrives later, clips change captions).
        if (weather.getTag(R.id.layout) == null) {
            weather.setTag(R.id.layout, true)
            val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignToClockBaseline(clock, weather) }
            weather.addOnLayoutChangeListener(listener)
            clock.addOnLayoutChangeListener(listener)
            overlayHelper.findOverlay<DateOverlay>().forEach { it.addOnLayoutChangeListener(listener) }
            overlayHelper.findOverlay<MetadataOverlay>().forEach { it.addOnLayoutChangeListener(listener) }
        }
    }

    /**
     * [frame-patch] Optical alignment, like the Nest Hub: large clock digits carry empty space on
     * their left, so the date is indented to where a typical digit's ink starts, plus a small nudge
     * (~0.45% of screen width). Measured with a fixed reference digit, so the date never moves when
     * the time changes.
     */
    private fun alignDateToClockInk(clock: ClockOverlay) {
        val date = overlayHelper.findOverlay<DateOverlay>().firstOrNull() ?: return
        val dateText = date.text?.toString().orEmpty()
        if (dateText.isEmpty() || clock.width == 0 || date.width == 0) return
        val r = android.graphics.Rect()
        clock.paint.getTextBounds("0", 0, 1, r)
        val clockInk = clock.left + clock.totalPaddingLeft + r.left.toFloat()
        date.paint.getTextBounds("M", 0, 1, r) // fixed reference letter: same spot every weekday
        val dateInk = date.left + date.totalPaddingLeft + r.left.toFloat()
        val nudge = resources.displayMetrics.widthPixels * 0.0045f
        val dx = clockInk + nudge - dateInk
        if (date.translationX != dx) date.translationX = dx
    }

    /**
     * [frame-patch] Put the temperature on the clock's baseline, and vertically centre any
     * bottom caption on the temperature digits (like the Nest Hub's photo credit).
     */
    private fun alignToClockBaseline(
        clock: ClockOverlay,
        weather: WeatherNowOverlay,
    ) {
        alignDateToClockInk(clock)
        val temp = (0 until weather.childCount).map { weather.getChildAt(it) }.filterIsInstance<TextView>().firstOrNull() ?: return
        if (temp.baseline <= 0 || clock.baseline <= 0) return
        val clockBaseline = clock.top + clock.baseline
        val tempBaseline = weather.top + temp.top + temp.baseline // baseline includes top padding
        val dy = (clockBaseline - tempBaseline).toFloat()
        if (weather.translationY != dy) weather.translationY = dy

        val capRatio = 0.72f // Google Sans cap height / font size
        val tempCapCentre = clockBaseline - temp.textSize * capRatio / 2f
        val bottomFlows = overlayViewBinding.flowBottomLeft.referencedIds + overlayViewBinding.flowBottomRight.referencedIds
        overlayHelper.findOverlay<MetadataOverlay>().filter { bottomFlows.contains(it.id) && it.baseline > 0 }.forEach { caption ->
            // Long captions wrap to (at most) two right-aligned lines that grow upward, so the
            // LAST line is the one centred on the temperature.
            val textLayout = caption.layout ?: return@forEach
            val lastBaseline = caption.extendedPaddingTop + textLayout.getLineBaseline(textLayout.lineCount - 1)
            val captionCapCentre = caption.top + lastBaseline - caption.textSize * capRatio / 2f
            val cdy = tempCapCentre - captionCapCentre
            if (caption.translationY != cdy) caption.translationY = cdy
        }
    }

    // [frame-patch] Adaptive scrim: like Google's ambient screens, the bottom gradient gets a little
    // stronger over bright scenes and lighter over dark ones. Built to be imperceptible:
    //  - on clip changes the new scene is measured while the black curtain still covers it, and
    //    the scrim is set instantly (no visible change);
    //  - during a clip, samples are smoothed over several seconds, tiny differences are ignored,
    //    and real changes ease over ~3 s.
    private var scrimStrength = SCRIM_MIN + 0.15f
    private var scrimSmoothed = scrimStrength
    private var scrimAnimator: android.animation.ValueAnimator? = null
    private var scrimJob: Job? = null
    private val scrimBitmaps = List(2) { android.graphics.Bitmap.createBitmap(32, 8, android.graphics.Bitmap.Config.ARGB_8888) }
    private val scrimHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun startAdaptiveScrim() {
        applyScrim(scrimStrength)
        scrimJob?.cancel()
        scrimJob =
            mainScope.launch {
                while (true) {
                    delay(SCRIM_SAMPLE_MS.milliseconds)
                    sampleScrim(snap = false)
                }
            }
    }

    private fun sampleScrim(snap: Boolean) {
        if (blackOutMode || !GeneralPrefs.showBottomGradient || gradientBottomView.background == null) return
        // Mid-transition the video is dark/hidden; only the snap at clip start may sample then.
        if (!snap && transitionView.isVisible) return
        if (!snap && crossfading) return // two clips blended: wait for the dissolve to finish
        if (!::videoPlayer.isInitialized) return
        // Video renders into a TextureView (needed for crossfades): read a tiny copy of the frame.
        (videoPlayer.videoSurfaceView as? android.view.TextureView)?.let { tv ->
            if (!tv.isAvailable) return
            val small = tv.getBitmap(64, 36) ?: return
            val w = small.width
            val h = small.height
            val left = android.graphics.Bitmap.createBitmap(small, 0, (h * 0.70f).toInt(), (w * 0.38f).toInt(), (h * 0.26f).toInt())
            val right =
                android.graphics.Bitmap.createBitmap(
                    small,
                    (w * 0.52f).toInt(),
                    (h * 0.74f).toInt(),
                    (w * 0.48f).toInt(),
                    (
                        h *
                            0.22f
                    ).toInt(),
                )
            val l = maxOf(textBackgroundLuminance(left), textBackgroundLuminance(right))
            left.recycle()
            right.recycle()
            small.recycle()
            onScrimSample(l, snap)
            return
        }
        val surfaceView = videoPlayer.videoSurfaceView as? android.view.SurfaceView ?: return
        val holder = surfaceView.holder
        val frame = holder.surfaceFrame
        if (!holder.surface.isValid || frame.width() <= 0 || frame.height() <= 0) return
        val w = frame.width()
        val h = frame.height()
        // Areas behind the bottom-left (date/clock/weather) and bottom-right (caption) text.
        val regions =
            listOf(
                android.graphics.Rect(0, (h * 0.70f).toInt(), (w * 0.38f).toInt(), (h * 0.96f).toInt()),
                android.graphics.Rect((w * 0.52f).toInt(), (h * 0.74f).toInt(), w, (h * 0.96f).toInt()),
            )
        val results = FloatArray(regions.size) { -1f }
        var remaining = regions.size
        regions.forEachIndexed { i, rect ->
            try {
                android.view.PixelCopy.request(surfaceView, rect, scrimBitmaps[i], { result ->
                    if (result == android.view.PixelCopy.SUCCESS) results[i] = textBackgroundLuminance(scrimBitmaps[i])
                    remaining--
                    if (remaining == 0) {
                        val l = results.maxOrNull() ?: -1f
                        if (l >= 0f) onScrimSample(l, snap)
                    }
                }, scrimHandler)
            } catch (e: Exception) {
                remaining--
            }
        }
    }

    /** Perceived brightness behind text: average blended with the bright highlights (90th pct). */
    private fun textBackgroundLuminance(bmp: android.graphics.Bitmap): Float {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val lum =
            FloatArray(px.size) { i ->
                val c = px[i]
                (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
            }
        val mean = lum.average().toFloat()
        lum.sort()
        val p90 = lum[(lum.size * 0.9f).toInt().coerceAtMost(lum.size - 1)]
        return 0.5f * mean + 0.5f * p90
    }

    private fun onScrimSample(
        luminance: Float,
        snap: Boolean,
    ) {
        // Dark scenes keep a light scrim; it builds smoothly between ~30% and ~70% brightness.
        val t = ((luminance - 0.30f) / 0.40f).coerceIn(0f, 1f)
        val eased = t * t * (3 - 2 * t)
        val target = SCRIM_MIN + (SCRIM_MAX - SCRIM_MIN) * eased
        if (snap) {
            // New clip: ease to its scrim level across the dissolve, so the change is hidden in it.
            android.util.Log.i("FrameScrim", "clip lum=%.2f strength=%.2f".format(luminance, target))
            scrimAnimator?.cancel()
            scrimSmoothed = target
            scrimAnimator =
                android.animation.ValueAnimator.ofFloat(scrimStrength, target).apply {
                    duration = CROSSFADE_MS
                    interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                    addUpdateListener {
                        scrimStrength = it.animatedValue as Float
                        applyScrim(scrimStrength)
                    }
                    start()
                }
            return
        }
        scrimSmoothed += (target - scrimSmoothed) * 0.35f // smooth over several samples
        if (kotlin.math.abs(scrimSmoothed - scrimStrength) < SCRIM_DEADBAND) return
        // Let an ease finish before starting another: one smooth glide, never a stop-start motion.
        if (scrimAnimator?.isRunning == true) return
        android.util.Log.i("FrameScrim", "ease lum=%.2f %.2f -> %.2f".format(luminance, scrimStrength, scrimSmoothed))
        scrimAnimator?.cancel()
        scrimAnimator =
            android.animation.ValueAnimator.ofFloat(scrimStrength, scrimSmoothed).apply {
                duration = SCRIM_EASE_MS
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                addUpdateListener {
                    scrimStrength = it.animatedValue as Float
                    applyScrim(scrimStrength)
                }
                start()
            }
    }

    private fun applyScrim(strength: Float) {
        gradientBottomView.background?.alpha = (strength * 255).toInt().coerceIn(0, 255)
    }

    private fun replayCurrentItem() {
        val media = currentMedia
        if (media != null) {
            loadItem(media)
        } else {
            loadNextItem()
        }
    }

    private fun showLoadingError() {
        loadingText.text = resources.getString(R.string.loading_error)
        loadingSpinner.visibility = View.GONE
    }

    private fun hideOverlays(delay: Long = 0L) {
        val overlaysToFade = overlayHelper.getOverlaysToFade()

        if (overlaysToFade.isEmpty()) {
            canShowOverlays = true
            return
        }

        overlayHelper.isHidden = true
        setOverlayInstancesHidden(true)

        overlaysToFade.forEachIndexed { index, view ->
            val animator =
                view
                    .animate()
                    .alpha(0f)
                    .setStartDelay(delay)
                    .setDuration(overlayFadeOut)

            // Only set the end action on the last overlay
            if (index == overlaysToFade.lastIndex) {
                animator.withEndAction { canShowOverlays = true }
            }
            animator.start()
        }

        // Fade out gradients if their corresponding region has fading overlays
        // AND no persistent overlays (otherwise gradient should stay visible)
        if (GeneralPrefs.showTopGradient && overlayHelper.hasTopOverlaysToFade() && !overlayHelper.hasTopPersistentOverlays()) {
            gradientTopView
                .animate()
                .alpha(0f)
                .setStartDelay(delay)
                .setDuration(overlayFadeOut)
                .start()
        }
        if (GeneralPrefs.showBottomGradient && overlayHelper.hasBottomOverlaysToFade() && !overlayHelper.hasBottomPersistentOverlays()) {
            gradientBottomView
                .animate()
                .alpha(0f)
                .setStartDelay(delay)
                .setDuration(overlayFadeOut)
                .start()
        }
    }

    private fun setOverlayInstancesHidden(hidden: Boolean) {
        overlayHelper.findOverlay<NowPlayingOverlay>().forEach { it.isHidden = hidden }
        overlayHelper.findOverlay<WeatherNowOverlay>().forEach { it.isHidden = hidden }
        overlayHelper.findOverlay<WeatherForecastOverlay>().forEach { it.isHidden = hidden }
    }

    private fun renderMetadataOverlays(state: OverlayUiState) {
        overlayHelper.findOverlay<MetadataOverlay>().forEach { overlay ->
            state.metadata[overlay.type]?.let { overlay.render(it, videoPlayer) }
        }
    }

    fun showOverlays() {
        // Only allow reveal when overlays can be hidden
        if (overlayVisibilityMode == "ALWAYS_VISIBLE") return

        // If blackout mode is on, exit
        if (blackOutMode) return

        // If media fading in/out
        if (!canSkip) return

        // Are overlays already visible
        if (!canShowOverlays) return

        val overlaysToFade = overlayHelper.getOverlaysToFade()

        if (overlaysToFade.isEmpty()) return

        canShowOverlays = false
        overlayHelper.isHidden = false
        setOverlayInstancesHidden(false)

        overlaysToFade.forEachIndexed { index, view ->
            val animator =
                view
                    .animate()
                    .alpha(overlayVisibleAlpha)
                    .setStartDelay(0)
                    .setDuration(overlayFadeIn)

            // Only set the end action on the last overlay
            if (index == overlaysToFade.lastIndex) {
                animator.withEndAction { hideOverlays(overlayRevealTimeout * 1000) }
            }
            animator.start()
        }

        // Fade in gradients if their corresponding region has fading overlays
        if (GeneralPrefs.showTopGradient && overlayHelper.hasTopOverlaysToFade()) {
            gradientTopView
                .animate()
                .alpha(1f)
                .setStartDelay(0)
                .setDuration(overlayFadeIn)
                .start()
        }
        if (GeneralPrefs.showBottomGradient && overlayHelper.hasBottomOverlaysToFade()) {
            gradientBottomView
                .animate()
                .alpha(1f)
                .setStartDelay(0)
                .setDuration(overlayFadeIn)
                .start()
        }
    }

    private fun loadNextItem(previous: Boolean = false) {
        if (!this::playlist.isInitialized || playlist.size == 0) {
            Timber.w("ScreenController: Cannot load an item from an empty playlist")
            showLoadingError()
            return
        }

        val media =
            if (previous) {
                playlist.previousItem()
            } else {
                playlist.nextItem()
            }

        if (media == null) {
            Timber.e("ScreenController: Playlist could not supply an item")
            showLoadingError()
            return
        }

        loadItem(media)
    }

    private fun savePlaybackPosition() {
        if (this::playlist.isInitialized && GeneralPrefs.playlistCache) {
            mainScope.launch {
                Timber.d("PlaylistCache: Saving playback position: ${playlist.currentPosition}")
                cacheRepository.saveMediaPosition(playlist.currentPosition)
            }
        }
    }

    private fun saveMusicTrackPosition() {
        if (GeneralPrefs.playlistCache) {
            mainScope.launch {
                musicPlayer?.let {
                    cacheRepository.saveMusicTrackIndex(it.getCurrentTrackIndex())
                }
            }
        }
    }

    fun stop() {
        if (isStopped) return
        isStopped = true
        scrimJob?.cancel() // [frame-patch]
        scrimAnimator?.cancel()

        if (GeneralPrefs.playlistCache) {
            // ExoPlayer must be accessed on the main thread
            val trackIndex = musicPlayer?.getCurrentTrackIndex() ?: 0
            runBlocking(Dispatchers.IO) {
                cacheRepository.saveMusicTrackIndex(trackIndex)
            }
        }
        RefreshRateHelper.restoreOriginalMode(context)
        overlayEventBridge.stop()
        // Release before detaching: View.removeCallbacks() does nothing once mAttachInfo is null,
        // which would leave pending delayed messages holding the view and the Activity alive.
        videoPlayer.release()
        if (::standbyVideoBinding.isInitialized) standbyVideoBinding.videoPlayer.release() // [frame-patch]
        // Remove video view from parent to break context reference chain
        val videoParent = videoViewBinding.root.parent as? ViewGroup
        videoParent?.removeView(videoViewBinding.root)
        imagePlayer.release()
        KtorServer.stop()
        nowPlayingService?.stop()
        sonosService?.stop()
        weatherService?.stop()
        musicPlayer?.pause()
        musicPlayer?.release()
        sleepTimerJob?.cancel()
        scheduledBlackoutJob?.cancel()
        metadataJobs.values.forEach { it.cancel() }
        metadataJobs.clear()
        mainScope.cancel()
    }

    fun skipItem(previous: Boolean = false) {
        explicitSkip = true
        previousItem = previous
        fadeOutCurrentItem()
    }

    fun toggleBlackOutMode(source: BlackOutSource = BlackOutSource.USER) {
        if (!this::playlist.isInitialized || playlist.size == 0) {
            return
        }

        if (!blackOutMode) {
            enterBlackOutMode(source)
        } else if (
            blackOutSource != BlackOutSource.SCHEDULED || source == BlackOutSource.SCHEDULED
        ) {
            exitBlackOutMode()
        }
    }

    /**
     * Enters blackout immediately, including during initial media preparation. The normal
     * fade-out path intentionally requires a fully displayed item, which made scheduled
     * blackout ineffective when the first item was still loading.
     */
    private fun enterBlackOutMode(source: BlackOutSource) {
        if (crossfading) finishCrossfade() // [frame-patch]
        blackOutMode = true
        blackOutSource = source
        sleepTimerJob?.cancel()
        canSkip = false

        loadingView.animate().cancel()
        loadingView.setBackgroundColor(Color.BLACK)
        loadingContainer.visibility = View.GONE
        loadingView.alpha = 1f
        loadingView.visibility = View.VISIBLE

        videoViewBinding.root.visibility = View.INVISIBLE
        videoViewBinding.videoPlayer.stop()
        imageViewBinding.root.visibility = View.INVISIBLE
        imageViewBinding.imagePlayer.stop()

        // The loading view sits below these layers, so hide them for a true blackout.
        overlayView.visibility = View.INVISIBLE
        progressBarView.visibility = View.INVISIBLE
        brightnessView.visibility = View.INVISIBLE
        notificationContainer.visibility = View.INVISIBLE
        musicPlayer?.pause()
    }

    private fun exitBlackOutMode() {
        blackOutMode = false
        blackOutSource = BlackOutSource.NONE
        loadingView.setBackgroundColor(ColourHelper.colourFromString(GeneralPrefs.backgroundLoading))
        overlayView.visibility = View.VISIBLE
        progressBarView.visibility =
            if (GeneralPrefs.progressBarLocation == ProgressBarLocation.DISABLED) View.GONE else View.VISIBLE
        brightnessView.visibility =
            if (GeneralPrefs.videoBrightness == "100") View.GONE else View.VISIBLE
        notificationContainer.visibility = View.VISIBLE
        loadNextItem()
        musicPlayer?.resume()
        scheduleSleepTimer()
    }

    fun nextTrack() {
        val music = musicPlayer
        if (music != null && music.hasMusic()) {
            music.nextTrack()
            saveMusicTrackPosition()
        } else {
            nowPlayingService?.nextTrack()
        }
    }

    fun previousTrack() {
        val music = musicPlayer
        if (music != null && music.hasMusic()) {
            music.previousTrack()
            saveMusicTrackPosition()
        } else {
            nowPlayingService?.previousTrack()
        }
    }

    fun increaseSpeed() {
        if (blackOutMode) {
            return
        }
        videoPlayer.increaseSpeed()
    }

    fun decreaseSpeed() {
        if (blackOutMode) {
            return
        }
        videoPlayer.decreaseSpeed()
    }

    fun seekForward() {
        if (blackOutMode) {
            return
        }
        videoPlayer.seekForward()
    }

    fun seekBackward() {
        if (blackOutMode) {
            return
        }
        videoPlayer.seekBackward()
    }

    fun togglePause() {
        if (isPaused) {
            resumeMedia()
        } else {
            pauseMedia()
        }
    }

    fun toggleLooping() {
        loopUntilSkipped = !loopUntilSkipped
        // Persist the toggle so the player and the next launch agree on the current state
        GeneralPrefs.loopUntilSkipped = loopUntilSkipped
        videoPlayer.refreshFinishTimer()
        val message =
            if (loopUntilSkipped) {
                resources.getString(
                    R.string.playlist_loop_enabled,
                )
            } else {
                resources.getString(R.string.playlist_loop_disabled)
            }
        NotificationHelper.show(notificationContainer, message)
    }

    fun restartVideo() {
        if (blackOutMode) return
        if (currentMedia?.type != AerialMediaType.VIDEO) return
        // Restart resumes playback, so clear any paused state
        if (isPaused) resumeMedia()
        videoPlayer.restart()
    }

    fun increaseBrightness() = changeBrightness(true)

    fun decreaseBrightness() = changeBrightness(false)

    private fun changeBrightness(increase: Boolean) {
        if (blackOutMode) return

        val brightnessValues = resources.getStringArray(R.array.percentage1_values)
        val currentBrightness = GeneralPrefs.videoBrightness
        val currentIndex = brightnessValues.indexOf(currentBrightness)

        if (currentIndex == -1) return

        if (increase && currentIndex == brightnessValues.size - 1) return
        if (!increase && currentIndex == 0) return

        val newIndex = if (increase) currentIndex + 1 else currentIndex - 1
        val newBrightness = brightnessValues[newIndex]

        GeneralPrefs.videoBrightness = newBrightness

        // Update view
        val view = brightnessView
        if (newBrightness == "100") {
            view.visibility = View.GONE
        } else {
            view.setBackgroundColor(Color.BLACK)
            view.alpha = abs((newBrightness.toFloat() - 100) / 100)
            view.visibility = View.VISIBLE
        }

        // Show notification
        NotificationHelper.show(notificationContainer, resources.getString(R.string.brightness_notification, newBrightness))
    }

    fun toggleMute() {
        videoPlayer.toggleMute()
        userMutedVideo = videoPlayer.mutedState
    }

    private fun pauseMedia() {
        if (isPaused) return

        isPaused = true
        pauseStartTime = System.currentTimeMillis()

        // Pause video if currently showing
        if (videoViewBinding.root.isVisible) {
            videoPlayer.pause()
        }

        // Pause image timer if currently showing
        if (imageViewBinding.root.isVisible) {
            imagePlayer.pauseTimer()
        }

        // Pause progress bar
        if (GeneralPrefs.progressBarLocation != ProgressBarLocation.DISABLED) {
            GlobalBus.post(ProgressBarEvent(ProgressState.PAUSE))
        }
    }

    private fun resumeMedia() {
        if (!isPaused) return

        isPaused = false
        val pauseDuration = System.currentTimeMillis() - pauseStartTime

        // Resume video if currently showing
        if (videoViewBinding.root.isVisible) {
            videoPlayer.resume()
        }

        // Resume image timer if currently showing
        if (imageViewBinding.root.isVisible) {
            imagePlayer.resumeTimer(pauseDuration)
        }

        // Resume progress bar
        if (GeneralPrefs.progressBarLocation != ProgressBarLocation.DISABLED) {
            GlobalBus.post(ProgressBarEvent(ProgressState.RESUME))
        }
    }

    private fun handleError() {
        if (blackOutMode) return

        // [frame-patch] The incoming clip failed mid-crossfade: the outgoing clip stays visible while
        // the next one is tried in the (recreated) incoming player.
        if (crossfading) {
            recreateVideoPlayer()
            videoViewBinding.root.alpha = if (crossfadeIncomingOnTop) 0f else 1f
            mainScope.launch {
                delay(ERROR_DELAY.milliseconds)
                if (crossfading && !blackOutMode) loadNextItem()
            }
            return
        }

        recreateVideoPlayer()

        mainScope.launch {
            delay(ERROR_DELAY.milliseconds)
            // [frame-patch] also treat the transition curtain as "between items"
            if (loadingView.isVisible || transitionView.isVisible) {
                loadNextItem()
            } else {
                explicitSkip = true
                fadeOutCurrentItem()
            }
        }
    }

    private fun installVideoView(
        root: View,
        visibility: Int = View.VISIBLE,
    ) {
        videoViewBinding = VideoViewBinding.bind(root)
        videoViewBinding.root.setBackgroundColor(backgroundVideosColour)
        videoViewBinding.root.visibility = visibility
        videoPlayer = videoViewBinding.videoPlayer
        videoPlayer.setOnPlayerListener(this)
        videoPlayer.setMuteState(forcedMuteVideo, userMutedVideo)
    }

    private fun recreateVideoPlayer() {
        val oldRoot = videoViewBinding.root
        val videoParent = oldRoot.parent as? ViewGroup ?: return
        val index = videoParent.indexOfChild(oldRoot)
        val previousVisibility = oldRoot.visibility
        videoPlayer.release()
        videoParent.removeView(oldRoot)

        val replacement = LayoutInflater.from(context).inflate(R.layout.video_view, videoParent, false)
        videoParent.addView(replacement, index)
        installVideoView(replacement, previousVisibility)

        // The metadata overlays hold a reference to the old player for POI timings.
        renderMetadataOverlays(overlayStateStore.uiState.value)
    }

    private fun handlePlaybackSpeedChanged() {
        val message = resources.getString(R.string.playlist_playback_speed_changed, GeneralPrefs.playbackSpeed + "x")
        NotificationHelper.show(notificationContainer, message)
    }

    override fun onVideoPlaybackSpeedChanged() = handlePlaybackSpeedChanged()

    override fun onVideoAlmostFinished() {
        // A video can still report a finish after the screen has moved on to a photo.
        if (!PlaybackCallbacks.videoEventAppliesTo(currentMedia?.type)) return
        fadeOutCurrentItem()
    }

    override fun onVideoPrepared() {
        if (!blackOutMode && PlaybackCallbacks.videoEventAppliesTo(currentMedia?.type)) fadeInNextItem()
    }

    override fun onVideoError() {
        // A late error from a video must not skip the photo that replaced it.
        if (!PlaybackCallbacks.videoEventAppliesTo(currentMedia?.type)) return
        handleError()
    }

    override fun onVideoMetadataExtracted(metadata: ExtractedVideoMetadata) {
        // A late metadata report from the previous video must not overwrite the photo's details.
        val media = currentMedia?.takeIf { PlaybackCallbacks.videoEventAppliesTo(it.type) } ?: return
        Timber.i("Video metadata: %s", formatVideoMetadataForLog(metadata))
        val changed = applyVideoMetadataToMedia(media, metadata)

        if (changed) {
            updateMetadataOverlayData(media)
        }
    }

    override fun onImageFinished() = fadeOutCurrentItem()

    override fun onImageError() = handleError()

    private fun updateMetadataOverlayData(media: AerialMedia) {
        // [frame-patch] mid-crossfade, swap caption text only once the old caption has faded out
        val captionWait = if (crossfading) captionOutUntil - android.os.SystemClock.uptimeMillis() else 0L
        if (captionWait > 0) {
            scrimHandler.postDelayed({ if (currentMedia === media) updateMetadataOverlayData(media) }, captionWait)
            return
        }
        val metadataSlots =
            listOf(
                OverlayType.METADATA1,
                OverlayType.METADATA2,
                OverlayType.METADATA3,
                OverlayType.METADATA4,
            )

        metadataSlots.forEach { slot ->
            metadataJobs[slot]?.cancel()
            metadataJobs[slot] =
                mainScope.launch {
                    try {
                        val preferences = getMetadataPreferences(slot)
                        val resolved = metadataResolver.resolve(context, media, preferences)
                        if (currentMedia !== media) return@launch

                        overlayStateStore.setMetadata(
                            slot,
                            resolved.text,
                            resolved.poi,
                            resolved.metadataType,
                        )
                    } catch (e: Exception) {
                        Timber.e(e, "Metadata slot $slot resolver failed")
                        if (currentMedia === media) {
                            overlayStateStore.setMetadata(slot, "", emptyMap(), MetadataType.STATIC)
                        }
                    }
                }
        }
    }

    private fun getMetadataPreferences(slot: OverlayType): MetadataResolver.Preferences =
        when (slot) {
            OverlayType.METADATA1 -> {
                MetadataResolver.Preferences(
                    videoSelection = GeneralPrefs.overlayMetadata1Videos,
                    videoFolderDepth = GeneralPrefs.overlayMetadata1VideosFolderLevel.toIntOrNull() ?: 1,
                    videoLocationType =
                        GeneralPrefs.overlayMetadata1VideosLocationType ?: LocationType.CITY_COUNTRY,
                    photoSelection = GeneralPrefs.overlayMetadata1Photos,
                    photoFolderDepth = GeneralPrefs.overlayMetadata1PhotosFolderLevel.toIntOrNull() ?: 1,
                    photoLocationType =
                        GeneralPrefs.overlayMetadata1PhotosLocationType ?: LocationType.CITY_COUNTRY,
                    photoDateType =
                        GeneralPrefs.overlayMetadata1PhotosDateType ?: DateType.COMPACT,
                    photoDateCustom = GeneralPrefs.overlayMetadata1PhotosDateCustom,
                )
            }

            OverlayType.METADATA2 -> {
                MetadataResolver.Preferences(
                    videoSelection = GeneralPrefs.overlayMetadata2Videos,
                    videoFolderDepth = GeneralPrefs.overlayMetadata2VideosFolderLevel.toIntOrNull() ?: 1,
                    videoLocationType =
                        GeneralPrefs.overlayMetadata2VideosLocationType ?: LocationType.CITY_COUNTRY,
                    photoSelection = GeneralPrefs.overlayMetadata2Photos,
                    photoFolderDepth = GeneralPrefs.overlayMetadata2PhotosFolderLevel.toIntOrNull() ?: 1,
                    photoLocationType =
                        GeneralPrefs.overlayMetadata2PhotosLocationType ?: LocationType.CITY_COUNTRY,
                    photoDateType =
                        GeneralPrefs.overlayMetadata2PhotosDateType ?: DateType.COMPACT,
                    photoDateCustom = GeneralPrefs.overlayMetadata2PhotosDateCustom,
                )
            }

            OverlayType.METADATA3 -> {
                MetadataResolver.Preferences(
                    videoSelection = GeneralPrefs.overlayMetadata3Videos,
                    videoFolderDepth = GeneralPrefs.overlayMetadata3VideosFolderLevel.toIntOrNull() ?: 1,
                    videoLocationType =
                        GeneralPrefs.overlayMetadata3VideosLocationType ?: LocationType.CITY_COUNTRY,
                    photoSelection = GeneralPrefs.overlayMetadata3Photos,
                    photoFolderDepth = GeneralPrefs.overlayMetadata3PhotosFolderLevel.toIntOrNull() ?: 1,
                    photoLocationType =
                        GeneralPrefs.overlayMetadata3PhotosLocationType ?: LocationType.CITY_COUNTRY,
                    photoDateType =
                        GeneralPrefs.overlayMetadata3PhotosDateType ?: DateType.COMPACT,
                    photoDateCustom = GeneralPrefs.overlayMetadata3PhotosDateCustom,
                )
            }

            else -> {
                MetadataResolver.Preferences(
                    videoSelection = GeneralPrefs.overlayMetadata4Videos,
                    videoFolderDepth = GeneralPrefs.overlayMetadata4VideosFolderLevel.toIntOrNull() ?: 1,
                    videoLocationType =
                        GeneralPrefs.overlayMetadata4VideosLocationType ?: LocationType.CITY_COUNTRY,
                    photoSelection = GeneralPrefs.overlayMetadata4Photos,
                    photoFolderDepth = GeneralPrefs.overlayMetadata4PhotosFolderLevel.toIntOrNull() ?: 1,
                    photoLocationType =
                        GeneralPrefs.overlayMetadata4PhotosLocationType ?: LocationType.CITY_COUNTRY,
                    photoDateType =
                        GeneralPrefs.overlayMetadata4PhotosDateType ?: DateType.COMPACT,
                    photoDateCustom = GeneralPrefs.overlayMetadata4PhotosDateCustom,
                )
            }
        }

    override fun onImagePrepared() {
        Timber.d("onImagePrepared")
        if (blackOutMode) return
        currentMedia
            ?.takeIf { it.type == AerialMediaType.IMAGE }
            ?.let { updateMetadataOverlayData(it) }
        fadeInNextItem()
    }

    private fun bindOverlayState() {
        mainScope.launch {
            overlayStateStore.uiState.collectLatest { state ->
                renderOverlayState(state)
            }
        }
    }

    private fun renderOverlayState(state: OverlayUiState) {
        renderMetadataOverlays(state)

        overlayHelper.findOverlay<NowPlayingOverlay>().forEach {
            it.render(state.nowPlaying)
        }

        overlayHelper.findOverlay<WeatherNowOverlay>().forEach {
            it.render(state.weather)
        }

        overlayHelper.findOverlay<WeatherForecastOverlay>().forEach {
            it.render(state.forecast)
        }

        overlayHelper.findOverlay<MessageOverlay>().forEach { overlay ->
            overlay.render(state.message[overlay.type] ?: MessageOverlayState())
        }

        progressBarView.render(state.progress)
    }

    companion object {
        // [frame-patch] adaptive scrim tuning (fraction of the full gradient)
        private const val SCRIM_MIN = 0.30f
        private const val SCRIM_MAX = 0.55f
        private const val SCRIM_DEADBAND = 0.03f
        private const val SCRIM_SAMPLE_MS = 1500L
        private const val SCRIM_EASE_MS = 3000L
        private const val CROSSFADE_MS = 1600L // [frame-patch] Apple-style dissolve between clips

        const val LOADING_FADE_OUT: Long = 300 // Fade out loading text
        const val LOADING_DELAY: Long = 400 // Delay before fading out loading view
        const val ERROR_DELAY: Long = 1000 // Delay before loading next item, after error
        const val CACHE_RESUME_DELAY: Long = 1000 // Delay before starting playback when restoring from cache
    }
}
