package com.bernaferrari.wordkeep

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.serialization.json.Json
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import com.bernaferrari.wordkeep.ui.components.ConfigureSystemBars
import com.bernaferrari.wordkeep.ui.components.UserMessageHandler
import com.bernaferrari.wordkeep.ui.components.UserMessageManager
import com.bernaferrari.wordkeep.ui.navigation.MarkorNavigator
import com.bernaferrari.wordkeep.ui.components.LocalSharedTransitionScope
import com.bernaferrari.wordkeep.ui.navigation.MarkorNavDisplay
import com.bernaferrari.wordkeep.ui.navigation.Screen
import com.bernaferrari.wordkeep.ui.theme.MarkorTheme
import org.koin.compose.koinInject

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AppContent(
    systemInternalFilesDir: String,
    onExit: () -> Unit,
    initialFilePath: String? = null,
    initialFileRequestNonce: Long = 0L,
    introViewModel: com.bernaferrari.wordkeep.ui.viewmodel.IntroViewModel = org.koin.compose.viewmodel.koinViewModel()
) {
    val isFirstRun by produceState<Boolean?>(initialValue = null, introViewModel) {
        introViewModel.isFirstRun.collect { value = it }
    }
    val settingsRepository: ISettingsRepository = koinInject()
    val userMessageManager: UserMessageManager = koinInject()
    val snackbarHostState = remember { SnackbarHostState() }

    MarkorTheme(appTheme = settingsRepository.getAppTheme) {
        ConfigureSystemBars(
            useDarkIcons = MaterialTheme.colorScheme.background.luminance() > 0.5f
        )
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            when (isFirstRun) {
                null -> {
                    // Keep a stable background while preferences load to avoid intro/main flashing.
                    Box(modifier = Modifier.fillMaxSize())
                }

                true -> {
                    com.bernaferrari.wordkeep.ui.screens.IntroScreen(
                        onIntroFinished = { introViewModel.markIntroSeen() },
                        systemInternalFilesDir = systemInternalFilesDir
                    )
                }

                false -> {
                    val incomingRequestKey = initialFilePath?.let { "$initialFileRequestNonce:$it" }
                    val backstack = rememberSaveable(saver = Saver(
                        save = { Json.encodeToString(it.toList()) },
                        restore = {
                            val restored = runCatching {
                                Json.decodeFromString<List<Screen>>(it)
                            }.getOrNull().orEmpty().ifEmpty { listOf(Screen.Notebook) }
                            mutableStateListOf(*restored.toTypedArray())
                        },
                    )) {
                        if (initialFilePath != null) {
                            mutableStateListOf<Screen>(Screen.Notebook, Screen.Editor(initialFilePath))
                        } else {
                            mutableStateListOf<Screen>(Screen.Notebook)
                        }
                    }
                    var handledRequestKey by rememberSaveable {
                        mutableStateOf(incomingRequestKey)
                    }
                    LaunchedEffect(incomingRequestKey) {
                        if (incomingRequestKey != null && initialFilePath != null && incomingRequestKey != handledRequestKey) {
                            handledRequestKey = incomingRequestKey
                            if (backstack.isEmpty()) {
                                backstack.add(Screen.Notebook)
                            }
                            val target = Screen.Editor(initialFilePath)
                            if (backstack.lastOrNull() != target) {
                                backstack.add(target)
                            }
                        }
                    }
                    val navigator = remember(backstack) {
                        MarkorNavigator(backstack, onExitWhenEmpty = onExit)
                    }

                    UserMessageHandler(
                        messageManager = userMessageManager,
                        snackbarHostState = snackbarHostState,
                    )

                    Box(modifier = Modifier.fillMaxSize()) {
                        SharedTransitionLayout(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            CompositionLocalProvider(
                                LocalSharedTransitionScope provides this
                            ) {
                                MarkorNavDisplay(
                                    backstack = backstack,
                                    onNavigate = navigator::navigate,
                                    onPopBackStack = navigator::pop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
