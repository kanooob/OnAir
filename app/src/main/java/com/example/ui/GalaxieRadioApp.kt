package com.example.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.SettingsSection
import com.example.model.StudioTab
import com.example.model.TalkState
import com.example.ui.components.StatusToastBanner
import com.example.ui.screens.MixerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SourcesScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.BroadcastCyan
import com.example.ui.theme.BroadcastCyanDim
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioRackDark

@Composable
fun GalaxieRadioApp(
    viewModel: RadioViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var settingsSection by remember { mutableStateOf(SettingsSection.HOME) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val keepScreenOn = state.settings.keepScreenOnWhileLive &&
        (state.isMasterOnAir || state.talkState == TalkState.LIVE_MIC)

    DisposableEffect(view, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addLocalAudioUris(uris)
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.addMusicFolder(treeUri)
        }
    }

    val jinglePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addJingleUris(uris)
        }
    }

    val requestMicWithNotif = {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        micPermissionLauncher.launch(perms.toTypedArray())
    }

    val requestBluetooth = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            btPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            viewModel.refreshPermissions()
        }
    }

    if (state.selectedTab == StudioTab.REGLAGES && settingsSection != SettingsSection.HOME) {
        BackHandler { settingsSection = SettingsSection.HOME }
    } else if (state.selectedTab != StudioTab.STUDIO) {
        BackHandler { viewModel.selectTab(StudioTab.STUDIO) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioObsidian)
    ) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = StudioObsidian,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = StudioRackDark,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        StudioTab.entries.forEach { tab ->
                            val selected = state.selectedTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label, maxLines = 1) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = BroadcastCyan,
                                    selectedTextColor = BroadcastCyan,
                                    indicatorColor = BroadcastCyanDim,
                                    unselectedIconColor = StudioInkMuted,
                                    unselectedTextColor = StudioInkMuted
                                ),
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = StudioRackDark,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            StudioTab.entries.forEach { tab ->
                                val selected = state.selectedTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {
                                        Icon(
                                            imageVector = tabIcon(tab, selected),
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label, maxLines = 1) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = BroadcastCyan,
                                        selectedTextColor = BroadcastCyan,
                                        indicatorColor = BroadcastCyanDim,
                                        unselectedIconColor = StudioInkMuted,
                                        unselectedTextColor = StudioInkMuted
                                    ),
                                    modifier = Modifier.testTag("rail_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        val contentModifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 760.dp)

                        when (state.selectedTab) {
                            StudioTab.STUDIO -> StudioScreen(
                                state = state,
                                onToggleMasterBroadcast = viewModel::toggleMasterBroadcast,
                                onSelectSource = viewModel::selectSource,
                                onTogglePlayPause = viewModel::togglePlayPause,
                                onSkipNext = viewModel::skipNext,
                                onSkipPrevious = viewModel::skipPrevious,
                                onSeekTo = viewModel::seekTo,
                                onSelectTalkMode = viewModel::setTalkMode,
                                onMainTalkClick = viewModel::onMainTalkButtonPressed,
                                onInstantTalkClick = viewModel::triggerInstantTalk,
                                onTriggerJingle = viewModel::triggerJingle,
                                onStopAllJingles = viewModel::stopAllJingles,
                                onPickJingles = { jinglePickerLauncher.launch(arrayOf("audio/*")) },
                                onRequestMicPermission = requestMicWithNotif,
                                onToggleLiveTranscription = viewModel::setLiveTranscriptionEnabled,
                                onClearTranscription = viewModel::clearTranscription,
                                onRetryTranscription = viewModel::retryTranscription,
                                onTogglePrompterEnabled = viewModel::togglePrompterEnabled,
                                onUpdatePrompterConfig = viewModel::updatePrompterConfig,
                                onRefreshPrompterNetwork = { viewModel.refreshPrompterFromNetwork(manual = true) },
                                onAdvancePrompterQueue = viewModel::advancePrompterQueue,
                                onClearPrompterQueue = viewModel::clearPrompterQueue,
                                onNotify = viewModel::notify,
                                onNavigateToTab = viewModel::selectTab,
                                modifier = contentModifier
                            )

                            StudioTab.MIXEUR -> MixerScreen(
                                state = state,
                                onToggleMicInput = viewModel::toggleMicInput,
                                onMicVolumeChange = viewModel::setMicVolume,
                                onToggleMicMute = viewModel::toggleMicMute,
                                onToggleMusicSource = viewModel::toggleMusicSourceInMixer,
                                onMusicSourceVolumeChange = viewModel::setMusicSourceVolume,
                                onToggleMusicMute = viewModel::toggleMusicMute,
                                onJingleVolumeChange = viewModel::setJingleVolume,
                                onToggleJingleMute = viewModel::toggleJingleMute,
                                onMasterVolumeChange = viewModel::setMasterVolume,
                                onToggleMasterMute = viewModel::toggleMasterMute,
                                onRefreshDevices = viewModel::refreshPermissions,
                                onOpenBroadcastSettings = {
                                    settingsSection = SettingsSection.BROADCAST
                                    viewModel.selectTab(StudioTab.REGLAGES)
                                },
                                modifier = contentModifier
                            )

                            StudioTab.MUSIQUE -> SourcesScreen(
                                state = state,
                                onPickLocalFiles = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                                onPickMusicFolder = { folderPickerLauncher.launch(null) },
                                onPickJingles = { jinglePickerLauncher.launch(arrayOf("audio/*")) },
                                onTriggerJingle = viewModel::triggerJingle,
                                onStopAllJingles = viewModel::stopAllJingles,
                                onRenameJingle = viewModel::renameJingle,
                                onRemoveJingle = viewModel::removeJingle,
                                onRescanFolder = viewModel::rescanFolder,
                                onRemoveFolder = viewModel::removeFolder,
                                onPlayLocalAt = viewModel::playLocalTrackAt,
                                onRemoveLocalTrack = viewModel::removeLocalTrack,
                                onPlayStream = viewModel::playExternalStream,
                                onAddStream = viewModel::addExternalStream,
                                onUpdateStream = viewModel::updateExternalStream,
                                onRemoveStream = viewModel::removeExternalStream,
                                modifier = contentModifier
                            )

                            StudioTab.REGLAGES -> SettingsScreen(
                                state = state,
                                currentSection = settingsSection,
                                onSelectSection = { settingsSection = it },
                                onUpdateRadioIdentity = viewModel::updateRadioIdentity,
                                onUpdateSettings = viewModel::updateSettings,
                                onSendMetadataNow = viewModel::sendMetadataNow,
                                onUpdateIcecastConfig = viewModel::updateIcecastConfig,
                                onToggleIcecast = viewModel::toggleIcecastBroadcast,
                                onUpdateLocalServerConfig = viewModel::updateLocalServerConfig,
                                onToggleLocalServer = viewModel::toggleLocalServerBroadcast,
                                onOpenLocalStreamBrowser = viewModel::openLocalStreamInBrowser,
                                onToggleMicInput = viewModel::toggleMicInput,
                                onSetPhoneOutputEnabled = viewModel::setPhoneOutputEnabled,
                                onToggleOutputDevice = viewModel::toggleOutputDeviceInMixer,
                                onTestAudioOutput = viewModel::testAudioOutput,
                                onRefreshDevices = viewModel::refreshPermissions,
                                onOpenBluetoothSettings = viewModel::openBluetoothSettings,
                                onOpenSoundSettings = viewModel::openSoundSettings,
                                onRequestMicPermission = requestMicWithNotif,
                                onRequestBluetoothPermission = requestBluetooth,
                                onNotify = viewModel::notify,
                                modifier = contentModifier
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = state.lastStatusBanner != null,
                    enter = slideInVertically { -it } + fadeIn(),
                    exit = slideOutVertically { -it } + fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .widthIn(max = 560.dp)
                        .windowInsetsPadding(WindowInsets(0))
                ) {
                    state.lastStatusBanner?.let { msg ->
                        StatusToastBanner(
                            message = msg,
                            onDismiss = viewModel::dismissBanner
                        )
                    }
                }
            }
        }
    }
}

private fun tabIcon(tab: StudioTab, selected: Boolean) = when (tab) {
    StudioTab.STUDIO -> if (selected) Icons.Filled.Radio else Icons.Outlined.Radio
    StudioTab.MIXEUR -> if (selected) Icons.Filled.Tune else Icons.Outlined.Tune
    StudioTab.MUSIQUE -> if (selected) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic
    StudioTab.REGLAGES -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}
