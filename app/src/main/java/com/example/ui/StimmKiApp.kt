package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import com.example.R
import com.example.core.ChatPersona
import com.example.core.NetworkMode
import com.example.core.VoiceEngineMode
import com.example.ui.screens.CallOverlay
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.HubModelActions
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.OfflineSpeechActions
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VoicesScreen
import com.example.voice.OfflineSpeechCatalog

@Composable
fun StimmKiApp(
    state: StimmKiUiState,
    viewModel: StimmKiViewModel
) {
    if (state.selectedTab != AppDestination.CHAT) {
        BackHandler {
            viewModel.selectTab(AppDestination.CHAT)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp
        val isExpandedLayout = maxWidth >= 840.dp

        val navItems = listOf(
            NavItem(
                destination = AppDestination.CHAT,
                label = stringResource(R.string.nav_chat),
                selectedIcon = Icons.Filled.ChatBubble,
                unselectedIcon = Icons.Outlined.ChatBubbleOutline,
                testTag = "nav_chat"
            ),
            NavItem(
                destination = AppDestination.VOICES,
                label = stringResource(R.string.nav_voices),
                selectedIcon = Icons.Filled.RecordVoiceOver,
                unselectedIcon = Icons.Outlined.RecordVoiceOver,
                testTag = "nav_voices"
            ),
            NavItem(
                destination = AppDestination.MODELS,
                label = stringResource(R.string.nav_models),
                selectedIcon = Icons.Filled.Memory,
                unselectedIcon = Icons.Outlined.Memory,
                testTag = "nav_models"
            ),
            NavItem(
                destination = AppDestination.SETTINGS,
                label = stringResource(R.string.nav_settings),
                selectedIcon = Icons.Filled.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                testTag = "nav_settings"
            )
        )

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        navItems.forEach { item ->
                            val selected = state.selectedTab == item.destination
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(item.destination) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Spacer(Modifier.height(12.dp))
                        navItems.forEach { item ->
                            val selected = state.selectedTab == item.destination
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(item.destination) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    when (state.selectedTab) {
                        AppDestination.CHAT -> ChatScreen(
                            state = state,
                            isExpandedLayout = isExpandedLayout,
                            onSendMessage = { viewModel.sendMessage(it) },
                            onComposerChange = viewModel::updateComposerText,
                            onToggleForceOnline = viewModel::toggleForceOnlineResearch,
                            onStartVoice = viewModel::startVoiceInput,
                            onStopVoice = viewModel::stopVoiceInput,
                            onStartCall = { viewModel.startVoiceCall(preferLive = true) },
                            onSpeakMessage = viewModel::speakMessage,
                            onStopSpeaking = viewModel::stopSpeaking,
                            onSelectPersona = viewModel::selectPersona,
                            onNewChat = viewModel::startNewChat,
                            onSelectSession = viewModel::selectSession,
                            onDeleteSession = viewModel::deleteSession,
                            onOpenModels = { viewModel.selectTab(AppDestination.MODELS) },
                            onDismissError = viewModel::dismissError,
                            onAnswerResearch = viewModel::answerResearchQuestion,
                            onDownloadWhisper = viewModel::downloadWhisperModel,
                            onCancelDownload = viewModel::cancelModelDownload
                        )

                        AppDestination.VOICES -> VoicesScreen(
                            state = state,
                            onSelectSystemVoice = viewModel::selectSystemVoice,
                            onPreviewSystemVoice = viewModel::previewSystemVoice,
                            offlineSpeechActions = OfflineSpeechActions(
                                onDownloadVoice = viewModel::downloadPiperVoice,
                                onSelectVoice = viewModel::selectPiperVoice,
                                onPreviewVoice = viewModel::previewPiperVoice,
                                onDeleteVoice = viewModel::deletePiperVoice,
                                onDownloadWhisper = viewModel::downloadWhisperModel,
                                onSelectWhisper = viewModel::selectWhisperModel,
                                onDeleteWhisper = viewModel::deleteWhisperModel,
                                onCancelDownload = viewModel::cancelModelDownload,
                                onDismissError = viewModel::dismissModelError
                            ),
                            onRefreshDeviceVoices = viewModel::refreshDeviceVoices,
                            onDismissVoiceError = viewModel::dismissVoiceError
                        )

                        AppDestination.MODELS -> ModelsScreen(
                            state = state,
                            onImportModel = viewModel::importLocalModel,
                            hubModelActions = HubModelActions(
                                onDownload = viewModel::downloadHubModel,
                                onUse = viewModel::useHubModel,
                                onDelete = viewModel::deleteHubModel,
                                onCancelDownload = viewModel::cancelModelDownload,
                                onSearch = viewModel::searchHubModels,
                                onSearchUncensored = viewModel::searchUncensoredHubModels,
                                onUnlock = viewModel::unlockAdultArea,
                                onLock = viewModel::lockAdultArea,
                                onUseServer = viewModel::setUseVolunteerServer,
                                onDismissError = viewModel::dismissModelError
                            ),
                            onToggleActiveModel = viewModel::toggleActiveModel,
                            onDeleteModel = viewModel::deleteModel,
                            onUnloadEngine = viewModel::unloadLocalEngine,
                            onDismissFeedback = viewModel::dismissImportFeedback
                        )

                        AppDestination.SETTINGS -> SettingsScreen(
                            state = state,
                            onSetNetworkMode = viewModel::setNetworkMode,
                            onSetAutoResearch = viewModel::setAutoResearch,
                            onSetAutoSpeak = viewModel::setAutoSpeak,
                            onSetSpeechRate = viewModel::setSpeechRate,
                            onSetSpeechPitch = viewModel::setSpeechPitch,
                            onTestVoice = viewModel::testVoice,
                            onSetThemeMode = viewModel::setThemeMode,
                            onSetLargeTextMode = viewModel::setLargeTextMode,
                            onClearAllChats = viewModel::clearAllSessions
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = state.callState.isActive,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            val voiceLabel = if (state.voiceEngineMode == VoiceEngineMode.PIPER) {
                OfflineSpeechCatalog.voice(state.selectedPiperVoiceId)?.displayName ?: "Offline-Stimme"
            } else {
                "Offline-Stimme"
            }
            val personaLabel = when (state.activePersona) {
                ChatPersona.LISTENER -> stringResource(R.string.persona_listener_name)
                ChatPersona.FACTS -> stringResource(R.string.persona_facts_name)
                ChatPersona.ROLEPLAY -> stringResource(R.string.persona_roleplay_name)
                ChatPersona.TECH -> stringResource(R.string.persona_tech_name)
                ChatPersona.OPEN -> stringResource(R.string.persona_open_name)
            }
            CallOverlay(
                callState = state.callState,
                researchQuestion = state.researchQuestion,
                onAnswerResearch = viewModel::answerResearchQuestion,
                voiceLabel = voiceLabel,
                personaLabel = personaLabel,
                canUseLiveMode = state.isOnline && state.networkMode != NetworkMode.OFFLINE_ONLY &&
                    viewModel.isGeminiAvailable(),
                onHangUp = viewModel::endVoiceCall,
                onToggleMute = viewModel::toggleCallMute,
                onToggleSubtitles = viewModel::toggleCallSubtitles,
                onSwitchMode = viewModel::switchCallMode,
                isModelLoading = state.isEngineLoading
            )
        }
    }
}

private data class NavItem(
    val destination: AppDestination,
    val label: String,
    val selectedIcon: androidx.compose.ui.graphics.vector.ImageVector,
    val unselectedIcon: androidx.compose.ui.graphics.vector.ImageVector,
    val testTag: String
)
