package com.freewave.app.playback.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.freewave.app.MainActivity
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.repository.LibraryRepository
import com.freewave.app.playback.RepeatMode
import com.freewave.app.playback.SleepTimerStateHolder
import com.freewave.app.playback.dsp.AudioEffectsController
import com.freewave.app.playback.dsp.CrossfadeRampController
import com.freewave.app.playback.dsp.SpatialAudioProcessor
import com.freewave.app.playback.dsp.computeReplayGainLinear
import com.freewave.app.playback.source.FreeWaveLoadErrorHandlingPolicy
import com.freewave.app.playback.source.NetworkResilienceMonitor
import com.freewave.app.playback.source.OfflineOnlyException
import com.freewave.app.playback.source.PlaybackDataSourceFactory
import com.freewave.app.playback.source.QueuePreWarmer
import com.freewave.app.playback.source.StreamUriResolver
import com.freewave.app.playback.source.UnplayableTrackHealer
import com.freewave.app.playback.source.YtmStreamProvider
import com.freewave.app.playback.source.YtmStreamResolutionException
import com.freewave.app.playback.toMediaItem
import com.freewave.app.playback.toPlaybackTrack
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class FreeWavePlaybackService : MediaSessionService() {

    @Inject
    lateinit var playbackDataSourceFactory: PlaybackDataSourceFactory

    @Inject
    lateinit var libraryRepository: LibraryRepository

    @Inject
    lateinit var sleepTimerStateHolder: SleepTimerStateHolder

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var spatialAudioProcessor: SpatialAudioProcessor

    @Inject
    lateinit var audioEffectsController: AudioEffectsController

    @Inject
    lateinit var ytmStreamProvider: YtmStreamProvider

    @Inject
    lateinit var networkResilienceMonitor: NetworkResilienceMonitor

    @Inject
    lateinit var unplayableTrackHealer: UnplayableTrackHealer

    @Inject
    lateinit var queuePreWarmer: QueuePreWarmer

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSession? = null
    private var crossfadeRampController: CrossfadeRampController? = null
    private var activeErrorRecoveryJob: Job? = null

    @Volatile
    private var currentTrackLoudnessDb: Float? = null

    @Volatile
    private var pendingNetworkRecovery: Pair<Int, Long>? = null

    @Volatile
    private var lastErrorMediaIndex: Int = -1

    @Volatile
    private var consecutiveErrorsOnIndex: Int = 0

    private var noisyReceiverRegistered: Boolean = false
    private val audioBecomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                mainScope.launch {
                    val activePlayer = mediaSession?.player
                    if (activePlayer != null && (activePlayer.isPlaying || activePlayer.playWhenReady)) {
                        activePlayer.pause()
                    }
                    spatialAudioProcessor.resetSpectrumToSilent()
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(FreeWaveMediaNotificationProvider(this, sleepTimerStateHolder))

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                val silenceProcessor = SilenceSkippingAudioProcessor()
                val processorChain = DefaultAudioSink.DefaultAudioProcessorChain(
                    arrayOf(spatialAudioProcessor),
                    silenceProcessor,
                    SonicAudioProcessor(),
                )
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(true)
                    .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
                    .setAudioProcessorChain(processorChain)
                    .build()
            }
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val loadControl = buildFastStartLoadControl()

        val loadErrorHandlingPolicy = FreeWaveLoadErrorHandlingPolicy { uri, _ ->
            networkResilienceMonitor.onHttpAuthOrSocketStale(uri)
        }

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this)
                    .setDataSourceFactory(playbackDataSourceFactory)
                    .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy),
            )
            .build()

        if (player.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
            audioEffectsController.attachToSession(player.audioSessionId)
        }

        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioSessionIdChanged(
                eventTime: AnalyticsListener.EventTime,
                audioSessionId: Int,
            ) {
                audioEffectsController.attachToSession(audioSessionId)
            }
        })

        val crossfadeController = CrossfadeRampController(
            scope = mainScope,
            spatialAudioProcessor = spatialAudioProcessor,
        ).also { crossfadeRampController = it }

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    crossfadeController.onMediaItemAutoTransition(player)
                }
                val newIdx = player.currentMediaItemIndex
                if (newIdx != lastErrorMediaIndex) {
                    consecutiveErrorsOnIndex = 0
                    lastErrorMediaIndex = newIdx
                }
                prewarmQueueFromPlayer(player)
                val trackId = mediaItem?.mediaId ?: return
                serviceScope.launch {
                    val existing = libraryRepository.observeTrack(trackId).first()
                    currentTrackLoudnessDb = existing?.loudnessDb
                    val prefs = preferencesRepository.preferences.first()
                    spatialAudioProcessor.updateReplayGainLinear(
                        computeReplayGainLinear(
                            trackLoudnessDb = existing?.loudnessDb,
                            targetLufs = prefs.replayGainTargetLufs,
                            enabled = prefs.replayGainEnabled,
                        ),
                    )
                    if (existing != null) {
                        libraryRepository.recordPlay(existing)
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                crossfadeController.onIsPlayingChanged(player, isPlaying)
                if (!isPlaying) {
                    spatialAudioProcessor.resetSpectrumToSilent()
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                refreshMediaButtonPreferences(player)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                refreshMediaButtonPreferences(player)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (hasCause<OfflineOnlyException>(error)) {
                    pendingNetworkRecovery = null
                    return
                }
                val currentItem = player.currentMediaItem ?: return
                val uriStr = currentItem.localConfiguration?.uri?.toString().orEmpty()
                val isYtm = uriStr.startsWith("${StreamUriResolver.YTM_SCHEME}://")
                val isSpotify = uriStr.startsWith("${StreamUriResolver.SPOTIFY_SCHEME}://")
                if (!isYtm && !isSpotify) return

                val currentIndex = player.currentMediaItemIndex
                val recoveryPos = player.currentPosition.coerceAtLeast(0L)
                if (currentIndex != lastErrorMediaIndex) {
                    lastErrorMediaIndex = currentIndex
                    consecutiveErrorsOnIndex = 1
                } else {
                    consecutiveErrorsOnIndex++
                }

                val currentTrack = currentItem.toPlaybackTrack()
                val failedVideoId = if (isYtm) {
                    uriStr.removePrefix("${StreamUriResolver.YTM_SCHEME}://").substringBefore('?')
                } else {
                    currentTrack.ytmVideoId
                }
                failedVideoId?.takeIf { it.isNotBlank() }?.let { ytmStreamProvider.invalidate(it) }

                if (!player.playWhenReady) return

                val resolutionError = firstCause<YtmStreamResolutionException>(error)
                val httpError = firstCause<HttpDataSource.InvalidResponseCodeException>(error)
                val shouldAutoHeal = resolutionError?.isUnplayable == true ||
                    resolutionError != null ||
                    consecutiveErrorsOnIndex >= 2 ||
                    httpError?.responseCode in setOf(403, 404, 410)

                if (shouldAutoHeal && networkResilienceMonitor.isNetworkAvailable.value) {
                    activeErrorRecoveryJob?.cancel()
                    activeErrorRecoveryJob = serviceScope.launch {
                        val healed = unplayableTrackHealer.healTrack(currentTrack, failedVideoId)
                        if (healed != null) {
                            withContext(Dispatchers.Main.immediate) {
                                if (player.currentMediaItemIndex == currentIndex &&
                                    player.currentMediaItem?.mediaId == currentItem.mediaId
                                ) {
                                    consecutiveErrorsOnIndex = 0
                                    pendingNetworkRecovery = null
                                    player.replaceMediaItem(currentIndex, healed.toMediaItem())
                                    if (recoveryPos > 1_000L) {
                                        player.seekTo(currentIndex, recoveryPos)
                                    } else {
                                        player.seekToDefaultPosition(currentIndex)
                                    }
                                    player.prepare()
                                    player.play()
                                }
                            }
                            return@launch
                        }
                        scheduleTransientRecovery(player, currentIndex, recoveryPos)
                    }
                    return
                }

                scheduleTransientRecovery(player, currentIndex, recoveryPos)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                    pendingNetworkRecovery = null
                    consecutiveErrorsOnIndex = 0
                }
            }
        })

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityIntent)
            .setBitmapLoader(FreeWaveBitmapLoader(this))
            .setPeriodicPositionUpdateEnabled(true)
            .setMediaButtonPreferences(buildMediaButtonPreferences(player))
            .setCallback(SessionCallback())
            .build()

        observePreferences(player, crossfadeController)
        observeSleepTimerNotificationUpdates()
        observeNetworkRecovery(player)
        registerBecomingNoisyGuard()
    }

    private fun registerBecomingNoisyGuard() {
        if (noisyReceiverRegistered) return
        runCatching {
            ContextCompat.registerReceiver(
                this,
                audioBecomingNoisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            noisyReceiverRegistered = true
        }
    }

    private fun prewarmQueueFromPlayer(player: Player) {
        val count = player.mediaItemCount
        val idx = player.currentMediaItemIndex
        if (count <= 1 || idx !in 0 until count) return
        val queue = (0 until count).map { player.getMediaItemAt(it).toPlaybackTrack() }
        queuePreWarmer.prewarmUpcoming(
            queue = queue,
            currentIndex = idx,
            repeatMode = RepeatMode.fromPlayerRepeatMode(player.repeatMode),
        )
    }

    private fun scheduleTransientRecovery(player: ExoPlayer, index: Int, recoveryPos: Long) {
        pendingNetworkRecovery = index to recoveryPos
        if (networkResilienceMonitor.isNetworkAvailable.value) {
            mainScope.launch {
                delay(FAST_RETRY_DELAY_MS)
                attemptNetworkRecovery(player)
            }
        }
    }

    private inline fun <reified T : Throwable> firstCause(error: Throwable): T? =
        generateSequence<Throwable>(error) { it.cause }
            .filterIsInstance<T>()
            .firstOrNull()

    private inline fun <reified T : Throwable> hasCause(error: Throwable): Boolean =
        firstCause<T>(error) != null

    private fun observeNetworkRecovery(player: ExoPlayer) {
        mainScope.launch {
            var lastEpoch = networkResilienceMonitor.networkEpoch.value
            networkResilienceMonitor.networkEpoch.collect { epoch ->
                if (epoch != lastEpoch) {
                    lastEpoch = epoch
                    if (networkResilienceMonitor.isNetworkAvailable.value) {
                        attemptNetworkRecovery(player)
                    }
                }
            }
        }
    }

    private fun attemptNetworkRecovery(player: ExoPlayer) {
        val pending = pendingNetworkRecovery ?: return
        val (index, positionMs) = pending
        if (index !in 0 until player.mediaItemCount) {
            pendingNetworkRecovery = null
            return
        }
        if (player.playerError == null && player.playbackState != Player.STATE_IDLE) {
            pendingNetworkRecovery = null
            return
        }
        pendingNetworkRecovery = null
        player.seekTo(index, positionMs)
        player.prepare()
        player.play()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    @OptIn(UnstableApi::class)
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            pauseAllPlayersAndStopSelf()
        }
    }

    override fun onDestroy() {
        if (noisyReceiverRegistered) {
            runCatching { unregisterReceiver(audioBecomingNoisyReceiver) }
            noisyReceiverRegistered = false
        }
        crossfadeRampController?.stopAndReset()
        crossfadeRampController = null
        audioEffectsController.release()
        spatialAudioProcessor.resetSpectrumToSilent()
        mainScope.cancel()
        serviceScope.cancel()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    @OptIn(UnstableApi::class)
    private fun observePreferences(
        player: ExoPlayer,
        crossfadeController: CrossfadeRampController,
    ) {
        mainScope.launch {
            preferencesRepository.preferences.collect { prefs ->
                player.skipSilenceEnabled = prefs.skipSilence
                crossfadeController.setCrossfadeMs(prefs.crossfadeMs, player)
                spatialAudioProcessor.updateReplayGainLinear(
                    computeReplayGainLinear(
                        trackLoudnessDb = currentTrackLoudnessDb,
                        targetLufs = prefs.replayGainTargetLufs,
                        enabled = prefs.replayGainEnabled,
                    ),
                )
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun observeSleepTimerNotificationUpdates() {
        mainScope.launch {
            var lastWasActive = false
            var lastBucket = -1L
            sleepTimerStateHolder.status.collect { status ->
                val remaining = status.remainingMs
                if (remaining == null) {
                    if (lastWasActive) {
                        lastWasActive = false
                        lastBucket = -1L
                        triggerNotificationUpdate()
                    }
                    return@collect
                }
                val bucket = if (remaining <= 10_000L) remaining / 2_000L else remaining / 15_000L
                if (!lastWasActive || bucket != lastBucket) {
                    lastWasActive = true
                    lastBucket = bucket
                    if (mediaSession?.player?.mediaItemCount ?: 0 > 0) {
                        triggerNotificationUpdate()
                    }
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun refreshMediaButtonPreferences(player: Player) {
        mediaSession?.setMediaButtonPreferences(buildMediaButtonPreferences(player))
    }

    @OptIn(UnstableApi::class)
    private fun buildMediaButtonPreferences(player: Player): List<CommandButton> {
        val shuffleIcon = if (player.shuffleModeEnabled) {
            CommandButton.ICON_SHUFFLE_ON
        } else {
            CommandButton.ICON_SHUFFLE_OFF
        }
        val shuffleButton = CommandButton.Builder(shuffleIcon)
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
            .setDisplayName("Shuffle")
            .setSlots(CommandButton.SLOT_BACK_SECONDARY)
            .build()

        val repeatIcon = when (RepeatMode.fromPlayerRepeatMode(player.repeatMode)) {
            RepeatMode.ALL -> CommandButton.ICON_REPEAT_ALL
            RepeatMode.ONE -> CommandButton.ICON_REPEAT_ONE
            RepeatMode.OFF -> CommandButton.ICON_REPEAT_OFF
        }
        val repeatButton = CommandButton.Builder(repeatIcon)
            .setSessionCommand(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
            .setDisplayName("Repeat")
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY)
            .build()

        return listOf(shuffleButton, repeatButton)
    }

    private inner class SessionCallback : MediaSession.Callback {

        @OptIn(UnstableApi::class)
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .add(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        @OptIn(UnstableApi::class)
        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val player = session.player
            when (customCommand.customAction) {
                ACTION_TOGGLE_SHUFFLE -> {
                    player.shuffleModeEnabled = !player.shuffleModeEnabled
                    refreshMediaButtonPreferences(player)
                }
                ACTION_CYCLE_REPEAT -> {
                    val next = RepeatMode.fromPlayerRepeatMode(player.repeatMode).next()
                    player.repeatMode = next.toPlayerRepeatMode()
                    refreshMediaButtonPreferences(player)
                }
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return SettableFuture.create<SessionResult>().apply {
                set(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }

        @OptIn(UnstableApi::class)
        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val event = IntentCompat.getParcelableExtra(
                intent,
                Intent.EXTRA_KEY_EVENT,
                KeyEvent::class.java,
            )
            if (event != null && event.action == KeyEvent.ACTION_DOWN) {
                val player = session.player
                when (event.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY,
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_HEADSETHOOK -> {
                        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
                            player.prepare()
                            player.play()
                            return true
                        }
                    }
                }
            }
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }

        @OptIn(UnstableApi::class)
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val future = SettableFuture.create<MediaItemsWithStartPosition>()
            serviceScope.launch {
                runCatching {
                    val recent = libraryRepository.observeRecentlyPlayed(limit = 20).first()
                    val items = recent.map { it.toPlaybackTrack().toMediaItem() }
                    MediaItemsWithStartPosition(items, 0, 0L)
                }.onSuccess { result ->
                    future.set(result)
                }.onFailure { error ->
                    future.setException(error)
                }
            }
            return future
        }
    }

    companion object {
        const val ACTION_TOGGLE_SHUFFLE = "com.freewave.app.action.TOGGLE_SHUFFLE"
        const val ACTION_CYCLE_REPEAT = "com.freewave.app.action.CYCLE_REPEAT"
        const val FAST_START_MIN_BUFFER_MS = 12_000
        const val FAST_START_MAX_BUFFER_MS = 60_000
        const val FAST_START_PLAYBACK_BUFFER_MS = 300
        const val FAST_START_REBUFFER_BUFFER_MS = 750
        const val FAST_START_BACK_BUFFER_MS = 5_000
        private const val FAST_RETRY_DELAY_MS = 200L

        @OptIn(UnstableApi::class)
        fun buildFastStartLoadControl(): DefaultLoadControl =
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    FAST_START_MIN_BUFFER_MS,
                    FAST_START_MAX_BUFFER_MS,
                    FAST_START_PLAYBACK_BUFFER_MS,
                    FAST_START_REBUFFER_BUFFER_MS,
                )
                .setBackBuffer(FAST_START_BACK_BUFFER_MS, false)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
    }
}
