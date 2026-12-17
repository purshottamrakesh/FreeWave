package com.freewave.app.ui.navigation

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.SearchHistoryEntity
import com.freewave.app.data.local.entity.SpotifyAlbumEntity
import com.freewave.app.data.local.entity.SpotifyArtistEntity
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.preferences.AccountSessionState
import com.freewave.app.data.preferences.DefaultMusicSource
import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.data.remote.spotify.SpotifyCollection
import com.freewave.app.data.remote.ytm.YtmSearchFilter
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.playback.PlaybackTrack
import com.freewave.app.playback.PlaybackUiState
import com.freewave.app.playback.RepeatMode
import com.freewave.app.playback.cache.DownloadFormatting
import com.freewave.app.playback.cache.OfflineDownloadEntry
import com.freewave.app.playback.cache.TrackDownloadState
import com.freewave.app.playback.dsp.AudioDspUiState
import com.freewave.app.playback.dsp.AudioSpectrumSnapshot
import com.freewave.app.system.DevicePermissionsAndBatteryHelper
import com.freewave.app.system.DeviceReadinessStatus
import com.freewave.app.update.AppUpdateUiState
import com.freewave.app.update.UpdatePhase
import com.freewave.app.ui.accounts.AccountSyncUiState
import com.freewave.app.ui.accounts.AccountSyncViewModel
import com.freewave.app.ui.accounts.LibraryHubScreen
import com.freewave.app.ui.accounts.SpotifyImportSheetContent
import com.freewave.app.ui.accounts.SpotifyImportUiState
import com.freewave.app.ui.accounts.SpotifyLoginWebViewDialog
import com.freewave.app.ui.accounts.YtmLoginWebViewDialog
import com.freewave.app.ui.components.AppUpdateDialog
import com.freewave.app.ui.components.PermissionsAndBatterySettingsCard
import com.freewave.app.ui.components.SetupPermissionsSheetContent
import com.freewave.app.ui.downloads.FloatingDownloadPill
import com.freewave.app.ui.downloads.TrackDownloadRingButton
import com.freewave.app.ui.dsp.AudioDspSheetContent
import com.freewave.app.ui.playback.AnimatedSegmentedProgressStrip
import com.freewave.app.ui.playback.AnimatedWaveformScrubber
import com.freewave.app.ui.playback.CacheStats
import com.freewave.app.ui.playback.CustomSleepTimerDialog
import com.freewave.app.ui.playback.LiveSpectrumBars
import com.freewave.app.ui.playback.PlaybackViewModel
import com.freewave.app.ui.playback.SleepTimerCountdownBadge
import com.freewave.app.ui.playback.TrackArtworkBadge
import com.freewave.app.ui.playback.formatPlaybackDuration
import com.freewave.app.ui.theme.FreeWaveTheme
import com.freewave.app.ui.theme.liquidGlass
import com.freewave.app.ui.ytm.FixAudioSourceUiState
import com.freewave.app.ui.ytm.YtmBrowseDetailScreen
import com.freewave.app.ui.ytm.YtmBrowseViewModel
import com.freewave.app.ui.ytm.YtmDetailUiState
import com.freewave.app.ui.ytm.YtmHomeScreen
import com.freewave.app.ui.ytm.YtmHomeUiState
import com.freewave.app.ui.ytm.YtmSearchScreen
import com.freewave.app.ui.ytm.YtmSearchUiState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.util.Locale

sealed class TopRoute(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    data object Home : TopRoute("home", "Home", Icons.Rounded.Home)
    data object Search : TopRoute("search", "Search", Icons.Rounded.Search)
    data object Library : TopRoute("library", "Library", Icons.Rounded.LibraryMusic)
    data object Settings : TopRoute("settings", "Settings", Icons.Rounded.Settings)
}

private val topRoutes = listOf(
    TopRoute.Home,
    TopRoute.Search,
    TopRoute.Library,
    TopRoute.Settings,
)

private const val YTM_DETAIL_ROUTE = "ytm_detail?browseId={browseId}&params={params}"

private fun ytmDetailRoute(browseId: String, params: String? = null): String {
    val encodedId = Uri.encode(browseId)
    val encodedParams = params?.let(Uri::encode).orEmpty()
    return "ytm_detail?browseId=$encodedId&params=$encodedParams"
}

@Composable
fun FreeWaveShell(
    openDownloadsSignal: Int = 0,
    openUpdateSignal: Int = 0,
    viewModel: PlaybackViewModel = hiltViewModel(),
    ytmViewModel: YtmBrowseViewModel = hiltViewModel(),
    accountViewModel: AccountSyncViewModel = hiltViewModel(),
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val dspState by viewModel.dspState.collectAsStateWithLifecycle()
    val spectrum by viewModel.spectrumState.collectAsStateWithLifecycle()
    val localTracks by viewModel.localTracks.collectAsStateWithLifecycle()
    val cacheStats by viewModel.cacheStats.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val backupStatusMessage by viewModel.backupStatusMessage.collectAsStateWithLifecycle()
    val pendingInstallPermissionIntent by viewModel.pendingInstallPermissionIntent.collectAsStateWithLifecycle()

    val ytmHomeState by ytmViewModel.homeState.collectAsStateWithLifecycle()
    val ytmSearchState by ytmViewModel.searchState.collectAsStateWithLifecycle()
    val recentSearches by ytmViewModel.recentSearches.collectAsStateWithLifecycle()
    val recentlyPlayed by ytmViewModel.recentlyPlayed.collectAsStateWithLifecycle()
    val ytmDetailStates by ytmViewModel.detailStates.collectAsStateWithLifecycle()
    val downloadsById by ytmViewModel.downloadsById.collectAsStateWithLifecycle()
    val activeMusicSource by ytmViewModel.activeMusicSource.collectAsStateWithLifecycle()
    val fixAudioState by ytmViewModel.fixAudioState.collectAsStateWithLifecycle()

    val playlists by accountViewModel.playlists.collectAsStateWithLifecycle()
    val spotifyFollowedArtists by accountViewModel.spotifyFollowedArtists.collectAsStateWithLifecycle()
    val spotifySavedAlbums by accountViewModel.spotifySavedAlbums.collectAsStateWithLifecycle()
    val selectedPlaylistId by accountViewModel.selectedPlaylistId.collectAsStateWithLifecycle()
    val selectedPlaylistTracks by accountViewModel.selectedPlaylistTracks.collectAsStateWithLifecycle()
    val accountSession by accountViewModel.accountSession.collectAsStateWithLifecycle()
    val accountSyncUiState by accountViewModel.syncUiState.collectAsStateWithLifecycle()
    val spotifyImportState by accountViewModel.spotifyState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.importAndPlayLocalFiles(uris)
        }
    }

    val autoEqPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importAutoEqUri(uri)
        }
    }

    val spotifyFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            accountViewModel.importSpotifyFileUri(uri)
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportBackupToUri(uri)
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importBackupFromUri(uri)
        }
    }

    LaunchedEffect(pendingInstallPermissionIntent) {
        val intentToLaunch = pendingInstallPermissionIntent ?: return@LaunchedEffect
        runCatching { context.startActivity(intentToLaunch) }
        viewModel.consumePendingInstallPermissionIntent()
    }

    FreeWaveShellContent(
        openDownloadsSignal = openDownloadsSignal,
        openUpdateSignal = openUpdateSignal,
        playbackState = playbackState,
        dspState = dspState,
        spectrum = spectrum,
        localTracks = localTracks,
        cacheStats = cacheStats,
        updateState = updateState,
        backupStatusMessage = backupStatusMessage,
        downloadsById = downloadsById,
        playlists = playlists,
        spotifyFollowedArtists = spotifyFollowedArtists,
        spotifySavedAlbums = spotifySavedAlbums,
        selectedPlaylistId = selectedPlaylistId,
        selectedPlaylistTracks = selectedPlaylistTracks,
        accountSession = accountSession,
        accountSyncUiState = accountSyncUiState,
        spotifyImportState = spotifyImportState,
        ytmHomeState = ytmHomeState,
        ytmSearchState = ytmSearchState,
        recentSearches = recentSearches,
        recentlyPlayed = recentlyPlayed,
        ytmDetailStates = ytmDetailStates,
        activeMusicSource = activeMusicSource,
        fixAudioState = fixAudioState,
        onSelectMusicSource = { target ->
            if (target == DefaultMusicSource.SPOTIFY && !accountSession.spotifyConnected) {
                accountViewModel.openSpotifyLoginDialog()
            } else {
                ytmViewModel.selectDefaultMusicSource(target)
            }
        },
        onOpenFixAudioSource = ytmViewModel::openFixAudioSource,
        onApplyAlternateAudio = ytmViewModel::applyAlternateAudioSource,
        onDismissFixAudio = ytmViewModel::dismissFixAudioSource,
        onRefreshHome = { ytmViewModel.loadHome(forceRefresh = true) },
        onLoadMoreHome = ytmViewModel::loadMoreHome,
        onPlayRecentlyPlayed = ytmViewModel::playRecentlyPlayed,
        onSearchQueryChange = ytmViewModel::updateSearchQuery,
        onSubmitSearch = { override -> ytmViewModel.submitSearch(overrideQuery = override) },
        onSelectSearchFilter = ytmViewModel::selectSearchFilter,
        onLoadMoreSearch = ytmViewModel::loadMoreSearch,
        onClearSearchHistory = ytmViewModel::clearSearchHistory,
        onLoadYtmDetail = ytmViewModel::loadDetail,
        onReloadYtmDetail = ytmViewModel::reloadDetail,
        onPlayYtmTrack = ytmViewModel::playTrackWithRadio,
        onPlayYtmCollection = ytmViewModel::playTrackCollection,
        onPlayNextYtm = ytmViewModel::playNext,
        onAddToQueueYtm = ytmViewModel::addToQueue,
        onDownloadYtmTrack = ytmViewModel::downloadTrack,
        onDownloadYtmCollection = ytmViewModel::downloadTracks,
        onDownloadCurrentTrack = ytmViewModel::downloadPlaybackTrack,
        onRemoveDownload = ytmViewModel::removeDownload,
        onRetryDownload = ytmViewModel::retryDownload,
        onCancelAllDownloads = ytmViewModel::cancelAllActiveDownloads,
        onRetryAllFailedDownloads = ytmViewModel::retryAllFailedDownloads,
        onPlayLocalTrack = ytmViewModel::playLocalTrack,
        onSelectPlaylist = accountViewModel::selectPlaylist,
        onDeletePlaylist = accountViewModel::deletePlaylist,
        onPlayPlaylistTracks = accountViewModel::playPlaylistTracks,
        onDownloadPlaylistTracks = accountViewModel::downloadPlaylistTracks,
        onDownloadTrackEntity = accountViewModel::downloadTrack,
        onYtmAuthenticatedCookie = accountViewModel::onYtmCookieCaptured,
        onSyncYtmLibrary = accountViewModel::syncYtmLibrary,
        onSignOutYtm = accountViewModel::signOutYtm,
        onOpenSpotifyLogin = accountViewModel::openSpotifyLoginDialog,
        onDismissSpotifyLogin = accountViewModel::dismissSpotifyLoginDialog,
        onSpotifySpDcCaptured = accountViewModel::onSpotifySpDcCaptured,
        onSyncSpotifyLibrary = accountViewModel::syncSpotifyLibrary,
        onSignOutSpotify = accountViewModel::signOutSpotifyAccount,
        onDismissSyncBanner = accountViewModel::clearSyncBanner,
        onRefreshCacheStats = viewModel::refreshCacheStats,
        onSpotifyUrlChange = accountViewModel::updateSpotifyUrlInput,
        onSpotifyImportUrl = { accountViewModel.startSpotifyUrlImport() },
        onPickSpotifyFile = { spotifyFileLauncher.launch(arrayOf("text/*", "application/json", "*/*")) },
        onSelectSpotifyCollection = accountViewModel::switchActiveSpotifyCollection,
        onReplaceSpotifyAlternate = accountViewModel::replaceMatchWithAlternate,
        onSaveSpotifyPlaylist = accountViewModel::confirmSaveSpotifyPlaylist,
        onSaveSpotifyByoToken = accountViewModel::saveOptionalSpotifyToken,
        onClearSpotifyByoToken = accountViewModel::clearSpotifyToken,
        onResetSpotifyImport = accountViewModel::resetSpotifyImport,
        onPickLocalAudio = { audioPickerLauncher.launch(arrayOf("audio/*")) },
        onPlayLocalAt = viewModel::playLocalLibrary,
        onPlayNext = viewModel::playNext,
        onAddToQueue = viewModel::addToQueue,
        onTogglePlayPause = viewModel::togglePlayPause,
        onSkipNext = viewModel::skipToNext,
        onSkipPrevious = viewModel::skipToPrevious,
        onSeekTo = viewModel::seekTo,
        onToggleShuffle = viewModel::toggleShuffle,
        onCycleRepeat = viewModel::cycleRepeatMode,
        onSkipToQueueIndex = viewModel::skipToQueueIndex,
        onRemoveFromQueue = viewModel::removeFromQueue,
        onStartSleepTimer = viewModel::startSleepTimer,
        onStartCustomSleepTimer = viewModel::startCustomSleepTimer,
        onCancelSleepTimer = viewModel::cancelSleepTimer,
        onClearStreamCache = viewModel::clearStreamCache,
        onSetStreamingQuality = viewModel::setStreamingQuality,
        onSetOfflineOnly = viewModel::setOfflineOnly,
        onSetPrewarmWifiOnly = viewModel::setPrewarmWifiOnly,
        onDismissPermissionsOnboarding = { viewModel.setPermissionsOnboardingDismissed(true) },
        onCheckForUpdates = { viewModel.checkForUpdates(force = true) },
        onDownloadOrResumeUpdate = viewModel::startOrResumeUpdateDownload,
        onPauseUpdateDownload = viewModel::pauseUpdateDownload,
        onInstallUpdate = viewModel::installDownloadedUpdate,
        onSetAutoUpdateCheck = viewModel::setAutoUpdateCheckEnabled,
        onExportBackup = { exportBackupLauncher.launch("freewave_backup.json") },
        onImportBackup = { importBackupLauncher.launch(arrayOf("application/json", "text/*", "*/*")) },
        onDismissBackupStatus = viewModel::clearBackupStatus,
        onSelectEqPreset = viewModel::selectEqPreset,
        onUpdateEqBand = viewModel::updateEqBand,
        onUpdatePreAmp = viewModel::updatePreAmp,
        onUpdateSpatialParams = viewModel::updateSpatialParams,
        onCommitEqChanges = viewModel::commitEqChanges,
        onSetCompressorEnabled = viewModel::setCompressorEnabled,
        onSaveEqPresetAs = viewModel::saveEqPresetAs,
        onDeleteCustomEqPreset = viewModel::deleteCustomEqPreset,
        onResetEqToFlat = viewModel::resetEqToFlat,
        onImportAutoEq = { autoEqPickerLauncher.launch(arrayOf("text/*", "*/*")) },
        onDismissDspBanner = viewModel::clearDspBanner,
        onSetSkipSilence = viewModel::setSkipSilence,
        onSetCrossfadeMs = viewModel::setCrossfadeMs,
        onSetReplayGain = viewModel::setReplayGain,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FreeWaveShellContent(
    openDownloadsSignal: Int = 0,
    openUpdateSignal: Int = 0,
    playbackState: PlaybackUiState,
    dspState: AudioDspUiState = AudioDspUiState(),
    spectrum: AudioSpectrumSnapshot = AudioSpectrumSnapshot.SILENT,
    localTracks: List<TrackEntity>,
    cacheStats: CacheStats,
    updateState: AppUpdateUiState = AppUpdateUiState(),
    backupStatusMessage: String? = null,
    downloadsById: Map<String, OfflineDownloadEntry> = emptyMap(),
    playlists: List<PlaylistEntity> = emptyList(),
    spotifyFollowedArtists: List<SpotifyArtistEntity> = emptyList(),
    spotifySavedAlbums: List<SpotifyAlbumEntity> = emptyList(),
    selectedPlaylistId: String? = null,
    selectedPlaylistTracks: List<TrackEntity> = emptyList(),
    accountSession: AccountSessionState = AccountSessionState(),
    accountSyncUiState: AccountSyncUiState = AccountSyncUiState(),
    spotifyImportState: SpotifyImportUiState = SpotifyImportUiState(),
    ytmHomeState: YtmHomeUiState = YtmHomeUiState(),
    ytmSearchState: YtmSearchUiState = YtmSearchUiState(),
    recentSearches: List<SearchHistoryEntity> = emptyList(),
    recentlyPlayed: List<TrackEntity> = emptyList(),
    ytmDetailStates: Map<String, YtmDetailUiState> = emptyMap(),
    activeMusicSource: DefaultMusicSource = DefaultMusicSource.YTM,
    fixAudioState: FixAudioSourceUiState = FixAudioSourceUiState(),
    onSelectMusicSource: (DefaultMusicSource) -> Unit = {},
    onOpenFixAudioSource: (PlaybackTrack) -> Unit = {},
    onApplyAlternateAudio: (YtmTrackItem) -> Unit = {},
    onDismissFixAudio: () -> Unit = {},
    onRefreshHome: () -> Unit = {},
    onLoadMoreHome: () -> Unit = {},
    onPlayRecentlyPlayed: (List<TrackEntity>, Int) -> Unit = { _, _ -> },
    onSearchQueryChange: (String) -> Unit = {},
    onSubmitSearch: (String?) -> Unit = {},
    onSelectSearchFilter: (YtmSearchFilter) -> Unit = {},
    onLoadMoreSearch: () -> Unit = {},
    onClearSearchHistory: () -> Unit = {},
    onLoadYtmDetail: (String, String?) -> Unit = { _, _ -> },
    onReloadYtmDetail: (String, String?) -> Unit = { _, _ -> },
    onPlayYtmTrack: (YtmTrackItem) -> Unit = {},
    onPlayYtmCollection: (List<YtmTrackItem>, Int) -> Unit = { _, _ -> },
    onPlayNextYtm: (YtmTrackItem) -> Unit = {},
    onAddToQueueYtm: (YtmTrackItem) -> Unit = {},
    onDownloadYtmTrack: (YtmTrackItem) -> Unit = {},
    onDownloadYtmCollection: (List<YtmTrackItem>) -> Unit = {},
    onDownloadCurrentTrack: (PlaybackTrack) -> Unit = {},
    onRemoveDownload: (String) -> Unit = {},
    onRetryDownload: (String) -> Unit = {},
    onCancelAllDownloads: () -> Unit = {},
    onRetryAllFailedDownloads: () -> Unit = {},
    onPlayLocalTrack: (TrackEntity) -> Unit = {},
    onSelectPlaylist: (String?) -> Unit = {},
    onDeletePlaylist: (String) -> Unit = {},
    onPlayPlaylistTracks: (List<TrackEntity>, Int) -> Unit = { _, _ -> },
    onDownloadPlaylistTracks: (List<TrackEntity>) -> Unit = {},
    onDownloadTrackEntity: (TrackEntity) -> Unit = {},
    onYtmAuthenticatedCookie: (String, String) -> Unit = { _, _ -> },
    onSyncYtmLibrary: () -> Unit = {},
    onSignOutYtm: () -> Unit = {},
    onOpenSpotifyLogin: () -> Unit = {},
    onDismissSpotifyLogin: () -> Unit = {},
    onSpotifySpDcCaptured: (String, String) -> Unit = { _, _ -> },
    onSyncSpotifyLibrary: () -> Unit = {},
    onSignOutSpotify: () -> Unit = {},
    onDismissSyncBanner: () -> Unit = {},
    onRefreshCacheStats: () -> Unit = {},
    onSpotifyUrlChange: (String) -> Unit = {},
    onSpotifyImportUrl: () -> Unit = {},
    onPickSpotifyFile: () -> Unit = {},
    onSelectSpotifyCollection: (SpotifyCollection) -> Unit = {},
    onReplaceSpotifyAlternate: (Int, YtmTrackItem) -> Unit = { _, _ -> },
    onSaveSpotifyPlaylist: (Boolean, Boolean) -> Unit = { _, _ -> },
    onSaveSpotifyByoToken: (String) -> Unit = {},
    onClearSpotifyByoToken: () -> Unit = {},
    onResetSpotifyImport: () -> Unit = {},
    onPickLocalAudio: () -> Unit,
    onPlayLocalAt: (Int) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSkipToQueueIndex: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onStartSleepTimer: (Int) -> Unit,
    onStartCustomSleepTimer: (Long) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onClearStreamCache: () -> Unit,
    onSetStreamingQuality: (StreamingQuality) -> Unit = {},
    onSetOfflineOnly: (Boolean) -> Unit = {},
    onSetPrewarmWifiOnly: (Boolean) -> Unit = {},
    onDismissPermissionsOnboarding: () -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    onDownloadOrResumeUpdate: () -> Unit = {},
    onPauseUpdateDownload: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onSetAutoUpdateCheck: (Boolean) -> Unit = {},
    onExportBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {},
    onDismissBackupStatus: () -> Unit = {},
    onSelectEqPreset: (String) -> Unit = {},
    onUpdateEqBand: (Int, Float) -> Unit = { _, _ -> },
    onUpdatePreAmp: (Float) -> Unit = {},
    onUpdateSpatialParams: (Float, Float) -> Unit = { _, _ -> },
    onCommitEqChanges: () -> Unit = {},
    onSetCompressorEnabled: (Boolean) -> Unit = {},
    onSaveEqPresetAs: (String) -> Unit = {},
    onDeleteCustomEqPreset: (String) -> Unit = {},
    onResetEqToFlat: () -> Unit = {},
    onImportAutoEq: () -> Unit = {},
    onDismissDspBanner: () -> Unit = {},
    onSetSkipSilence: (Boolean) -> Unit = {},
    onSetCrossfadeMs: (Int) -> Unit = {},
    onSetReplayGain: (Boolean, Float) -> Unit = { _, _ -> },
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val hazeState = rememberHazeState()
    var showPlayerSheet by remember { mutableStateOf(false) }
    var showEqSheet by remember { mutableStateOf(false) }
    var showYtmLoginDialog by remember { mutableStateOf(false) }
    var showSpotifySheet by remember { mutableStateOf(false) }
    var openDownloadsNonce by remember { mutableIntStateOf(0) }
    var showPermissionsManualSheet by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    val artworkById = remember(localTracks) { localTracks.associate { it.id to it.artworkUrl } }

    val context = LocalContext.current
    val isInspection = LocalInspectionMode.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var readinessStatus by remember {
        mutableStateOf(
            if (isInspection) {
                DeviceReadinessStatus(
                    notificationsGranted = true,
                    mediaAudioGranted = true,
                    installUnknownAppsGranted = true,
                    batteryUnrestricted = true,
                    manufacturerDisplay = "Android",
                    oemBatteryGuidance = "",
                )
            } else {
                DevicePermissionsAndBatteryHelper.readinessStatus(context)
            },
        )
    }

    DisposableEffect(lifecycleOwner, isInspection) {
        if (isInspection) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    readinessStatus = DevicePermissionsAndBatteryHelper.readinessStatus(context)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }

    val notificationsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        readinessStatus = DevicePermissionsAndBatteryHelper.readinessStatus(context)
    }
    val mediaAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        readinessStatus = DevicePermissionsAndBatteryHelper.readinessStatus(context)
    }

    val requestNotificationsPermission: () -> Unit = {
        if (DevicePermissionsAndBatteryHelper.isNotificationsPermissionRequired()) {
            notificationsPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val requestMediaAudioPermission: () -> Unit = {
        mediaAudioPermissionLauncher.launch(DevicePermissionsAndBatteryHelper.audioReadPermissionForSdk())
    }
    val openUnknownAppSources: () -> Unit = {
        runCatching {
            context.startActivity(DevicePermissionsAndBatteryHelper.createUnknownAppSourcesIntent(context))
        }
    }
    val requestBatteryUnrestricted: () -> Unit = {
        runCatching {
            context.startActivity(DevicePermissionsAndBatteryHelper.createBatteryUnrestrictedIntent(context))
        }
    }
    val grantRemainingPermissions: () -> Unit = {
        when {
            !readinessStatus.notificationsGranted -> requestNotificationsPermission()
            !readinessStatus.mediaAudioGranted -> requestMediaAudioPermission()
            !readinessStatus.installUnknownAppsGranted -> openUnknownAppSources()
            !readinessStatus.batteryUnrestricted -> requestBatteryUnrestricted()
        }
    }

    val shouldShowAutoPermissionsOnboarding = !isInspection &&
        DevicePermissionsAndBatteryHelper.shouldShowPermissionsOnboarding(
            dismissed = dspState.preferences.permissionsOnboardingDismissed,
            status = readinessStatus,
        )

    val navigateToDownloads: () -> Unit = {
        openDownloadsNonce++
        navController.navigate(TopRoute.Library.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(openDownloadsSignal) {
        if (openDownloadsSignal > 0) {
            navigateToDownloads()
        }
    }

    LaunchedEffect(openUpdateSignal) {
        if (openUpdateSignal > 0) {
            showUpdateDialog = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                MiniPlayerBar(
                    playbackState = playbackState,
                    spectrum = spectrum,
                    resolvedArtworkUri = playbackState.currentTrack?.let { it.artworkUri ?: artworkById[it.id] },
                    hazeState = hazeState,
                    onClick = { showPlayerSheet = true },
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipNext = onSkipNext,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
                NavigationBar(
                    containerColor = Color.Black.copy(alpha = 0.85f),
                ) {
                    topRoutes.forEach { screen ->
                        val selected = currentDestination?.hierarchy?.any { it.route == screen.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(screen.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(screen.icon, contentDescription = screen.label) },
                            label = { Text(screen.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF0A141E),
                            MaterialTheme.colorScheme.background,
                        ),
                    ),
                ),
        ) {
            val openBrowseDetail: (String, String?) -> Unit = { browseId, params ->
                navController.navigate(ytmDetailRoute(browseId, params))
            }

            NavHost(
                navController = navController,
                startDestination = TopRoute.Home.route,
                modifier = Modifier.fillMaxSize(),
            ) {
                composable(TopRoute.Home.route) {
                    YtmHomeScreen(
                        uiState = ytmHomeState,
                        playbackState = playbackState,
                        downloadsById = downloadsById,
                        recentlyPlayed = recentlyPlayed,
                        activeSource = activeMusicSource,
                        spotifyConnected = accountSession.spotifyConnected,
                        updateAvailable = updateState.hasAvailableUpdate,
                        onUpdateBadgeClick = { showUpdateDialog = true },
                        onOpenPermissionsClick = if (!readinessStatus.allEssentialGranted) {
                            { showPermissionsManualSheet = true }
                        } else {
                            null
                        },
                        onSelectSource = onSelectMusicSource,
                        onPlayRecentlyPlayed = onPlayRecentlyPlayed,
                        hazeState = hazeState,
                        contentPadding = innerPadding,
                        onRefresh = onRefreshHome,
                        onLoadMore = onLoadMoreHome,
                        onPlayTrack = onPlayYtmTrack,
                        onPlayNext = onPlayNextYtm,
                        onAddToQueue = onAddToQueueYtm,
                        onDownloadTrack = onDownloadYtmTrack,
                        onRemoveDownload = onRemoveDownload,
                        onOpenBrowse = openBrowseDetail,
                    )
                }
                composable(TopRoute.Search.route) {
                    YtmSearchScreen(
                        uiState = ytmSearchState,
                        recentSearches = recentSearches,
                        playbackState = playbackState,
                        downloadsById = downloadsById,
                        activeSource = activeMusicSource,
                        spotifyConnected = accountSession.spotifyConnected,
                        onSelectSource = onSelectMusicSource,
                        hazeState = hazeState,
                        contentPadding = innerPadding,
                        onQueryChange = onSearchQueryChange,
                        onSubmitSearch = onSubmitSearch,
                        onSelectFilter = onSelectSearchFilter,
                        onLoadMore = onLoadMoreSearch,
                        onClearHistory = onClearSearchHistory,
                        onPlayYtmTrack = onPlayYtmTrack,
                        onPlayNext = onPlayNextYtm,
                        onAddToQueue = onAddToQueueYtm,
                        onDownloadTrack = onDownloadYtmTrack,
                        onRemoveDownload = onRemoveDownload,
                        onPlayLocalTrack = onPlayLocalTrack,
                        onOpenBrowse = openBrowseDetail,
                    )
                }
                composable(
                    route = YTM_DETAIL_ROUTE,
                    arguments = listOf(
                        navArgument("browseId") { type = NavType.StringType },
                        navArgument("params") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                    ),
                ) { backStackEntry ->
                    val rawBrowseId = backStackEntry.arguments?.getString("browseId").orEmpty()
                    val browseId = Uri.decode(rawBrowseId)
                    val rawParams = backStackEntry.arguments?.getString("params").orEmpty()
                    val params = rawParams.takeIf { it.isNotBlank() }?.let(Uri::decode)

                    LaunchedEffect(browseId, params) {
                        onLoadYtmDetail(browseId, params)
                    }

                    val key = YtmBrowseViewModel.detailKey(browseId, params)
                    val detailUiState = ytmDetailStates[key] ?: YtmDetailUiState(
                        browseId = browseId,
                        isLoading = true,
                    )
                    YtmBrowseDetailScreen(
                        uiState = detailUiState,
                        playbackState = playbackState,
                        downloadsById = downloadsById,
                        hazeState = hazeState,
                        contentPadding = innerPadding,
                        onBack = { navController.popBackStack() },
                        onRetry = { onReloadYtmDetail(browseId, params) },
                        onPlayTrack = onPlayYtmTrack,
                        onPlayCollection = onPlayYtmCollection,
                        onPlayNext = onPlayNextYtm,
                        onAddToQueue = onAddToQueueYtm,
                        onDownloadTrack = onDownloadYtmTrack,
                        onDownloadAll = onDownloadYtmCollection,
                        onRemoveDownload = onRemoveDownload,
                        onOpenBrowse = openBrowseDetail,
                    )
                }
                composable(TopRoute.Library.route) {
                    LibraryHubScreen(
                        playlists = playlists,
                        selectedPlaylistId = selectedPlaylistId,
                        selectedPlaylistTracks = selectedPlaylistTracks,
                        downloadsById = downloadsById,
                        localTracks = localTracks,
                        spotifyFollowedArtists = spotifyFollowedArtists,
                        spotifySavedAlbums = spotifySavedAlbums,
                        accountSession = accountSession,
                        syncUiState = accountSyncUiState,
                        playbackState = playbackState,
                        hazeState = hazeState,
                        contentPadding = innerPadding,
                        onSelectPlaylist = onSelectPlaylist,
                        onDeletePlaylist = onDeletePlaylist,
                        onPlayPlaylistTracks = onPlayPlaylistTracks,
                        onDownloadPlaylistTracks = onDownloadPlaylistTracks,
                        onDownloadTrack = onDownloadTrackEntity,
                        onRemoveDownload = onRemoveDownload,
                        onRetryDownload = onRetryDownload,
                        onPlayNext = onPlayNext,
                        onAddToQueue = onAddToQueue,
                        onPickLocalAudio = onPickLocalAudio,
                        onPlayLocalAt = onPlayLocalAt,
                        onOpenYtmLogin = { showYtmLoginDialog = true },
                        onSyncYtmLibrary = onSyncYtmLibrary,
                        onSignOutYtm = onSignOutYtm,
                        onOpenSpotifyLogin = onOpenSpotifyLogin,
                        onSyncSpotifyLibrary = onSyncSpotifyLibrary,
                        onSignOutSpotify = onSignOutSpotify,
                        onOpenSpotifyImport = { showSpotifySheet = true },
                        onOpenBrowse = openBrowseDetail,
                        onDismissSyncBanner = onDismissSyncBanner,
                        openDownloadsTrigger = openDownloadsNonce,
                        onCancelAllDownloads = onCancelAllDownloads,
                        onRetryAllFailedDownloads = onRetryAllFailedDownloads,
                    )
                }
                composable(TopRoute.Settings.route) {
                    SettingsCacheScreen(
                        cacheStats = cacheStats,
                        dspState = dspState,
                        readinessStatus = readinessStatus,
                        updateState = updateState,
                        backupStatusMessage = backupStatusMessage,
                        hazeState = hazeState,
                        activeSource = activeMusicSource,
                        spotifyConnected = accountSession.spotifyConnected,
                        onSelectSource = onSelectMusicSource,
                        contentPadding = innerPadding,
                        onRefreshCacheStats = onRefreshCacheStats,
                        onClearStreamCache = onClearStreamCache,
                        onSetStreamingQuality = onSetStreamingQuality,
                        onSetOfflineOnly = onSetOfflineOnly,
                        onSetPrewarmWifiOnly = onSetPrewarmWifiOnly,
                        onRequestNotifications = requestNotificationsPermission,
                        onRequestMediaAudio = requestMediaAudioPermission,
                        onOpenInstallUnknownApps = openUnknownAppSources,
                        onRequestBatteryUnrestricted = requestBatteryUnrestricted,
                        onCheckForUpdates = {
                            onCheckForUpdates()
                            showUpdateDialog = true
                        },
                        onOpenUpdateDialog = { showUpdateDialog = true },
                        onSetAutoUpdateCheck = onSetAutoUpdateCheck,
                        onExportBackup = onExportBackup,
                        onImportBackup = onImportBackup,
                        onDismissBackupStatus = onDismissBackupStatus,
                        onOpenAudioDsp = { showEqSheet = true },
                    )
                }
            }

            FloatingDownloadPill(
                downloadsById = downloadsById,
                hazeState = hazeState,
                bottomClearance = innerPadding.calculateBottomPadding(),
                topClearance = innerPadding.calculateTopPadding(),
                onOpenDownloadsTab = navigateToDownloads,
                onCancelAllActive = onCancelAllDownloads,
                onRetryAllFailed = onRetryAllFailedDownloads,
            )
        }
    }

    if (showPlayerSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPlayerSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            NowPlayingSheetContent(
                playbackState = playbackState,
                spectrum = spectrum,
                activePresetName = dspState.effectivePreset.name,
                artworkById = artworkById,
                downloadsById = downloadsById,
                onTogglePlayPause = onTogglePlayPause,
                onSkipNext = onSkipNext,
                onSkipPrevious = onSkipPrevious,
                onSeekTo = onSeekTo,
                onToggleShuffle = onToggleShuffle,
                onCycleRepeat = onCycleRepeat,
                onSkipToQueueIndex = onSkipToQueueIndex,
                onRemoveFromQueue = onRemoveFromQueue,
                onDownloadCurrentTrack = onDownloadCurrentTrack,
                onRemoveDownload = onRemoveDownload,
                onRetryDownload = onRetryDownload,
                onStartSleepTimer = onStartSleepTimer,
                onStartCustomSleepTimer = onStartCustomSleepTimer,
                onCancelSleepTimer = onCancelSleepTimer,
                onFixAudioSource = onOpenFixAudioSource,
                onOpenAudioDsp = { showEqSheet = true },
            )
        }
    }

    if (showUpdateDialog && updateState.availableRelease != null) {
        AppUpdateDialog(
            state = updateState,
            hazeState = hazeState,
            onDownloadOrResume = onDownloadOrResumeUpdate,
            onPauseDownload = onPauseUpdateDownload,
            onInstallNow = onInstallUpdate,
            onDismiss = { showUpdateDialog = false },
        )
    }

    if (showPermissionsManualSheet || shouldShowAutoPermissionsOnboarding) {
        ModalBottomSheet(
            onDismissRequest = {
                showPermissionsManualSheet = false
                onDismissPermissionsOnboarding()
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            SetupPermissionsSheetContent(
                status = readinessStatus,
                onRequestNotifications = requestNotificationsPermission,
                onRequestMediaAudio = requestMediaAudioPermission,
                onOpenInstallUnknownApps = openUnknownAppSources,
                onRequestBatteryUnrestricted = requestBatteryUnrestricted,
                onGrantAllRemaining = grantRemainingPermissions,
                onDismiss = {
                    showPermissionsManualSheet = false
                    onDismissPermissionsOnboarding()
                },
            )
        }
    }

    if (showYtmLoginDialog) {
        YtmLoginWebViewDialog(
            onDismiss = { showYtmLoginDialog = false },
            onAuthenticatedCookie = { cookie, label ->
                showYtmLoginDialog = false
                onYtmAuthenticatedCookie(cookie, label)
            },
        )
    }

    if (accountSyncUiState.showSpotifyLoginDialog) {
        SpotifyLoginWebViewDialog(
            isVerifying = accountSyncUiState.isVerifyingSpotifyAuth,
            authErrorMessage = accountSyncUiState.spotifyAuthErrorMessage,
            onDismiss = onDismissSpotifyLogin,
            onSpDcCaptured = onSpotifySpDcCaptured,
        )
    }

    if (showSpotifySheet) {
        ModalBottomSheet(
            onDismissRequest = { showSpotifySheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            SpotifyImportSheetContent(
                state = spotifyImportState,
                hasByoSpotifyToken = accountSession.spotifyTokenConfigured,
                onUrlChange = onSpotifyUrlChange,
                onImportUrl = onSpotifyImportUrl,
                onPickCsvOrJsonFile = onPickSpotifyFile,
                onSelectCollection = onSelectSpotifyCollection,
                onReplaceAlternate = onReplaceSpotifyAlternate,
                onSavePlaylist = onSaveSpotifyPlaylist,
                onSaveByoToken = onSaveSpotifyByoToken,
                onClearByoToken = onClearSpotifyByoToken,
                onReset = onResetSpotifyImport,
                onClose = { showSpotifySheet = false },
            )
        }
    }

    if (showEqSheet) {
        ModalBottomSheet(
            onDismissRequest = { showEqSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            AudioDspSheetContent(
                dspState = dspState,
                spectrum = spectrum,
                onSelectPreset = onSelectEqPreset,
                onUpdateBand = onUpdateEqBand,
                onUpdatePreAmp = onUpdatePreAmp,
                onUpdateSpatialParams = onUpdateSpatialParams,
                onCommitChanges = onCommitEqChanges,
                onSetCompressorEnabled = onSetCompressorEnabled,
                onSavePresetAs = onSaveEqPresetAs,
                onDeleteCustomPreset = onDeleteCustomEqPreset,
                onResetToFlat = onResetEqToFlat,
                onImportAutoEq = onImportAutoEq,
                onDismissBanner = onDismissDspBanner,
                onSetSkipSilence = onSetSkipSilence,
                onSetCrossfadeMs = onSetCrossfadeMs,
                onSetReplayGain = onSetReplayGain,
            )
        }
    }

    if (fixAudioState.isOpen) {
        AlertDialog(
            onDismissRequest = onDismissFixAudio,
            title = { Text("Fix Audio Source") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${fixAudioState.trackTitle} • ${fixAudioState.trackArtist}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                    if (fixAudioState.isSearching) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Finding alternate audio streams...")
                        }
                    } else if (!fixAudioState.errorMessage.isNullOrBlank()) {
                        Text(
                            text = fixAudioState.errorMessage,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        fixAudioState.candidates.forEach { candidate ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onApplyAlternateAudio(candidate) }
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = candidate.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val dur = if (candidate.durationMs > 0L) {
                                        " • ${formatPlaybackDuration(candidate.durationMs)}"
                                    } else {
                                        ""
                                    }
                                    Text(
                                        text = "${candidate.artist}$dur",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissFixAudio) {
                    Text("Close")
                }
            },
        )
    }
}

@Composable
private fun MiniPlayerBar(
    playbackState: PlaybackUiState,
    spectrum: AudioSpectrumSnapshot,
    resolvedArtworkUri: String?,
    hazeState: HazeState,
    onClick: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = playbackState.currentTrack
    val progress = if (playbackState.durationMs > 0L) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(
        modifier = modifier
            .liquidGlass(
                hazeState = hazeState,
                cornerRadius = 22.dp,
                useRefraction = true,
            )
            .background(
                color = Color(0xFF070C17).copy(alpha = 0.78f),
                shape = RoundedCornerShape(22.dp),
            )
            .border(
                width = 1.dp,
                color = if (playbackState.isPlaying) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                } else {
                    Color.White.copy(alpha = 0.12f)
                },
                shape = RoundedCornerShape(22.dp),
            )
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrackArtworkBadge(
                artworkUri = resolvedArtworkUri,
                seedKey = current?.id ?: "idle",
                isPlaying = playbackState.isPlaying,
                size = 44.dp,
                cornerRadius = 12.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = current?.title ?: "Nothing Playing",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (current != null) {
                        LiveSpectrumBars(
                            isPlaying = playbackState.isPlaying,
                            spectrum = spectrum,
                            modifier = Modifier.size(width = 18.dp, height = 14.dp),
                        )
                    }
                }
                Text(
                    text = if (current != null) {
                        val timerSuffix = playbackState.sleepTimerRemainingMs
                            ?.let { " • Sleep ${formatPlaybackDuration(it)}" }
                            .orEmpty()
                        "${current.artist}$timerSuffix"
                    } else {
                        "Pick local audio in Library • Media3 Ready"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            IconButton(onClick = onClick) {
                Icon(Icons.Rounded.Equalizer, contentDescription = "Now Playing & Queue")
            }
            IconButton(onClick = onTogglePlayPause, enabled = current != null) {
                Icon(
                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                )
            }
            IconButton(onClick = onSkipNext, enabled = playbackState.queue.size > 1) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next Track")
            }
        }
        if (current != null) {
            AnimatedSegmentedProgressStrip(
                progressFraction = progress,
                isPlaying = playbackState.isPlaying,
                spectrum = spectrum,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 8.dp)
                    .height(8.dp),
            )
        }
    }
}

@Composable
private fun SettingsCacheScreen(
    cacheStats: CacheStats,
    dspState: AudioDspUiState,
    readinessStatus: DeviceReadinessStatus,
    updateState: AppUpdateUiState = AppUpdateUiState(),
    backupStatusMessage: String? = null,
    hazeState: HazeState?,
    activeSource: DefaultMusicSource = DefaultMusicSource.YTM,
    spotifyConnected: Boolean = false,
    onSelectSource: (DefaultMusicSource) -> Unit = {},
    contentPadding: PaddingValues,
    onRefreshCacheStats: () -> Unit,
    onClearStreamCache: () -> Unit,
    onSetStreamingQuality: (StreamingQuality) -> Unit,
    onSetOfflineOnly: (Boolean) -> Unit,
    onSetPrewarmWifiOnly: (Boolean) -> Unit = {},
    onRequestNotifications: () -> Unit = {},
    onRequestMediaAudio: () -> Unit = {},
    onOpenInstallUnknownApps: () -> Unit = {},
    onRequestBatteryUnrestricted: () -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    onOpenUpdateDialog: () -> Unit = {},
    onSetAutoUpdateCheck: (Boolean) -> Unit = {},
    onExportBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {},
    onDismissBackupStatus: () -> Unit = {},
    onOpenAudioDsp: () -> Unit,
) {
    LaunchedEffect(Unit) {
        onRefreshCacheStats()
    }
    val preset = dspState.effectivePreset
    val prefs = dspState.preferences
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = contentPadding.calculateTopPadding() + 16.dp,
                bottom = contentPadding.calculateBottomPadding() + 16.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Storage & Playback",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Stream Cache (LRU): ${formatBytes(cacheStats.streamCacheBytes)}",
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = "Offline Downloads (Isolated): ${formatBytes(cacheStats.downloadCacheBytes)}",
            style = MaterialTheme.typography.bodyLarge,
        )
        OutlinedButton(onClick = onClearStreamCache) {
            Text("Clear Stream Cache")
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Default Music Source",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = activeSource == DefaultMusicSource.YTM,
                onClick = { onSelectSource(DefaultMusicSource.YTM) },
                label = { Text("YouTube Music") },
            )
            FilterChip(
                selected = activeSource == DefaultMusicSource.SPOTIFY,
                onClick = { onSelectSource(DefaultMusicSource.SPOTIFY) },
                label = { Text(if (spotifyConnected) "Spotify" else "Spotify (Connect)") },
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "YouTube Music Streaming Quality",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreamingQuality.entries.forEach { quality ->
                FilterChip(
                    selected = prefs.streamingQuality == quality,
                    onClick = { onSetStreamingQuality(quality) },
                    label = {
                        Text(
                            when (quality) {
                                StreamingQuality.AUTO -> "Auto"
                                StreamingQuality.HIGH -> "High"
                                StreamingQuality.LOW -> "Data Saver"
                            },
                        )
                    },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Offline Only Mode",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Block all network stream resolution and play local/downloaded audio only",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                )
            }
            Switch(
                checked = prefs.offlineOnly,
                onCheckedChange = onSetOfflineOnly,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Pre-warm Queue on Wi-Fi Only",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Data Saver: preload next tracks only on unmetered Wi-Fi instead of 5G/LTE",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                )
            }
            Switch(
                checked = prefs.prewarmWifiOnly,
                onCheckedChange = onSetPrewarmWifiOnly,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Audio DSP & Frequency Switcher",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Active Profile: ${preset.name} • Width ${(preset.stereoWidth * 100f).toInt()}% • Crossfade ${if (prefs.crossfadeMs == 0) "Off" else "${prefs.crossfadeMs / 1000f}s"}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
        )
        Button(onClick = onOpenAudioDsp) {
            Icon(Icons.Rounded.GraphicEq, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Open 15-Band EQ & Spatializer")
        }
        Spacer(modifier = Modifier.height(6.dp))
        PermissionsAndBatterySettingsCard(
            status = readinessStatus,
            hazeState = hazeState,
            onRequestNotifications = onRequestNotifications,
            onRequestMediaAudio = onRequestMediaAudio,
            onOpenInstallUnknownApps = onOpenInstallUnknownApps,
            onRequestBatteryUnrestricted = onRequestBatteryUnrestricted,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(hazeState = hazeState, cornerRadius = 20.dp, useRefraction = false)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "App Updates & Data Safeguard",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Installed: v${updateState.currentVersionName}" +
                    (updateState.availableRelease?.let { " • Update v${it.versionName} ready" }.orEmpty()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f),
            )
            updateState.statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            updateState.errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Daily Background Update Check",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = updateState.autoCheckEnabled,
                    onCheckedChange = onSetAutoUpdateCheck,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = if (updateState.hasAvailableUpdate) onOpenUpdateDialog else onCheckForUpdates,
                    enabled = updateState.phase != UpdatePhase.CHECKING,
                ) {
                    Text(
                        when {
                            updateState.phase == UpdatePhase.CHECKING -> "Checking..."
                            updateState.hasAvailableUpdate -> "Update to v${updateState.availableRelease?.versionName}"
                            else -> "Check for Updates"
                        },
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Portable Settings & Playlists Backup",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "All updates preserve your Room database, accounts, EQ presets, and Music/FreeWave files automatically. Export JSON backup anytime for extra safety.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
            )
            backupStatusMessage?.let { bMsg ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = bMsg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismissBackupStatus) { Text("OK") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExportBackup) { Text("Export JSON") }
                OutlinedButton(onClick = onImportBackup) { Text("Restore JSON") }
            }
        }
    }
}

@Composable
private fun NowPlayingSheetContent(
    playbackState: PlaybackUiState,
    spectrum: AudioSpectrumSnapshot,
    activePresetName: String,
    artworkById: Map<String, String?>,
    downloadsById: Map<String, OfflineDownloadEntry> = emptyMap(),
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSkipToQueueIndex: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onDownloadCurrentTrack: (PlaybackTrack) -> Unit = {},
    onRemoveDownload: (String) -> Unit = {},
    onRetryDownload: (String) -> Unit = {},
    onStartSleepTimer: (Int) -> Unit,
    onStartCustomSleepTimer: (Long) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onFixAudioSource: (PlaybackTrack) -> Unit = {},
    onOpenAudioDsp: () -> Unit,
) {
    val track = playbackState.currentTrack
    val resolvedArtwork = track?.let { it.artworkUri ?: artworkById[it.id] }
    val presetMinutes = remember { listOf(1, 15, 30, 45, 60) }
    var showCustomTimerDialog by remember { mutableStateOf(false) }

    val remainingMs = playbackState.sleepTimerRemainingMs
    val totalSleepMs = playbackState.sleepTimerTotalMs
    val isCustomTimerActive = remainingMs != null &&
        presetMinutes.none { mins -> totalSleepMs == mins * 60_000L }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TrackArtworkBadge(
                artworkUri = resolvedArtwork,
                seedKey = track?.id ?: "empty",
                isPlaying = playbackState.isPlaying,
                size = 64.dp,
                cornerRadius = 16.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = track?.title ?: "Nothing Playing",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (track != null) {
                        LiveSpectrumBars(
                            isPlaying = playbackState.isPlaying,
                            spectrum = spectrum,
                            modifier = Modifier.size(width = 20.dp, height = 16.dp),
                        )
                    }
                }
                Text(
                    text = listOfNotNull(
                        track?.artist ?: "Pick audio in Library to begin",
                        track?.album?.takeIf { it.isNotBlank() },
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val currentDl = track?.takeIf { !it.isLocal }?.let { downloadsById[it.cacheKey] }
                if (currentDl != null &&
                    (currentDl.state == TrackDownloadState.DOWNLOADING ||
                        currentDl.state == TrackDownloadState.QUEUED)
                ) {
                    Text(
                        text = DownloadFormatting.formatProgressSummary(
                            bytesDownloaded = currentDl.bytesDownloaded,
                            contentLength = currentDl.contentLength,
                            speedBytesPerSec = currentDl.speedBytesPerSec,
                            isWaitingForNetwork = currentDl.isWaitingForNetwork,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (track != null && !track.isLocal) {
                val dl = downloadsById[track.cacheKey]
                TrackDownloadRingButton(
                    entry = dl,
                    onDownload = { onDownloadCurrentTrack(track) },
                    onRemoveOrCancel = { onRemoveDownload(track.cacheKey) },
                    onRetry = { onRetryDownload(track.cacheKey) },
                )
                if (track.spotifyId != null || track.id.startsWith("spotify:")) {
                    IconButton(onClick = { onFixAudioSource(track) }) {
                        Icon(
                            imageVector = Icons.Rounded.SwapHoriz,
                            contentDescription = "Fix audio source",
                        )
                    }
                }
            }
            if (playbackState.queue.isNotEmpty() && playbackState.currentIndex >= 0) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = "${playbackState.currentIndex + 1}/${playbackState.queue.size}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }

        AnimatedWaveformScrubber(
            positionMs = playbackState.positionMs,
            durationMs = playbackState.durationMs,
            isPlaying = playbackState.isPlaying,
            seedKey = track?.id ?: "idle",
            spectrum = spectrum,
            onSeekTo = onSeekTo,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatPlaybackDuration(playbackState.positionMs),
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                text = formatPlaybackDuration(playbackState.durationMs),
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onToggleShuffle) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (playbackState.shuffleEnabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                )
            }
            IconButton(onClick = onSkipPrevious, enabled = track != null) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(32.dp))
            }
            FloatingActionButton(
                onClick = onTogglePlayPause,
                shape = CircleShape,
            ) {
                Icon(
                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                )
            }
            IconButton(onClick = onSkipNext, enabled = playbackState.queue.size > 1) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", modifier = Modifier.size(32.dp))
            }
            IconButton(onClick = onCycleRepeat) {
                Icon(
                    imageVector = if (playbackState.repeatMode == RepeatMode.ONE) {
                        Icons.Rounded.RepeatOne
                    } else {
                        Icons.Rounded.Repeat
                    },
                    contentDescription = "Repeat Mode",
                    tint = if (playbackState.repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Sleep Timer",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (remainingMs != null) {
                SleepTimerCountdownBadge(
                    remainingMs = remainingMs,
                    totalDurationMs = totalSleepMs,
                )
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = remainingMs == null,
                    onClick = onCancelSleepTimer,
                    label = { Text("Off") },
                )
            }
            item {
                FilterChip(
                    selected = isCustomTimerActive,
                    onClick = { showCustomTimerDialog = true },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = {
                        Text(
                            if (isCustomTimerActive) {
                                "Custom (${formatPlaybackDuration(remainingMs)})"
                            } else {
                                "Custom"
                            },
                        )
                    },
                )
            }
            itemsIndexed(presetMinutes) { _, mins ->
                val isSelected = remainingMs != null && totalSleepMs == mins * 60_000L
                FilterChip(
                    selected = isSelected,
                    onClick = { onStartSleepTimer(mins) },
                    label = { Text("${mins}m") },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Queue (${playbackState.queue.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            AssistChip(
                onClick = onOpenAudioDsp,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = {
                    Text(
                        text = "EQ • $activePresetName",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(playbackState.queue) { index, item ->
                val isCurrent = index == playbackState.currentIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        )
                        .clickable { onSkipToQueueIndex(index) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = item.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { onRemoveFromQueue(index) }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    if (showCustomTimerDialog) {
        val remainingTrackMs = (playbackState.durationMs - playbackState.positionMs).coerceAtLeast(0L)
        CustomSleepTimerDialog(
            remainingTrackMs = remainingTrackMs,
            onDismiss = { showCustomTimerDialog = false },
            onConfirmDurationMs = onStartCustomSleepTimer,
        )
    }
}

private fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}

@Preview(showBackground = true)
@Composable
private fun FreeWaveShellPreview() {
    FreeWaveTheme(amoledDark = true, dynamicColor = false) {
        FreeWaveShellContent(
            playbackState = PlaybackUiState(
                currentTrack = PlaybackTrack(
                    id = "preview:1",
                    title = "Midnight Waves",
                    artist = "FreeWave Demo",
                    uri = "file:///sample.mp3",
                    isLocal = true,
                ),
                positionMs = 45_000L,
                durationMs = 180_000L,
            ),
            localTracks = emptyList(),
            cacheStats = CacheStats(),
            onPickLocalAudio = {},
            onPlayLocalAt = {},
            onPlayNext = {},
            onAddToQueue = {},
            onTogglePlayPause = {},
            onSkipNext = {},
            onSkipPrevious = {},
            onSeekTo = {},
            onToggleShuffle = {},
            onCycleRepeat = {},
            onSkipToQueueIndex = {},
            onRemoveFromQueue = {},
            onStartSleepTimer = {},
            onStartCustomSleepTimer = {},
            onCancelSleepTimer = {},
            onClearStreamCache = {},
        )
    }
}
