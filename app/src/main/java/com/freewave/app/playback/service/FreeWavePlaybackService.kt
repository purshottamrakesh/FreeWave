package com.freewave.app.playback.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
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
import com.freewave.app.playback.source.PlaybackDataSourceFactory
import com.freewave.app.playback.source.YtmStreamProvider
import com.freewave.app.playback.toMediaItem
import com.freewave.app.playback.toPlaybackTrack
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSession? = null
    private var crossfadeRampController: CrossfadeRampController? = null

    @Volatile
    private var currentTrackLoudnessDb: Float? = null

    @Volatile
    private var pendingNetworkRecovery: Pair<Int, Long>? = null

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

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 1_500, 2_500)
            .build()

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
                val uriStr = player.currentMediaItem?.localConfiguration?.uri?.toString() ?: return
                if (uriStr.startsWith("ytm://")) {
                    val videoId = uriStr.removePrefix("ytm://").substringBefore('?')
                    ytmStreamProvider.invalidate(videoId)
                    if (player.playWhenReady) {
                        val recoveryPos = player.currentPosition.coerceAtLeast(0L)
                        pendingNetworkRecovery = player.currentMediaItemIndex to recoveryPos
                        if (networkResilienceMonitor.isNetworkAvailable.value) {
                            mainScope.launch {
                                kotlinx.coroutines.delay(900L)
                                attemptNetworkRecovery(player)
                            }
                        }
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                    pendingNetworkRecovery = null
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
    }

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
    }
}
