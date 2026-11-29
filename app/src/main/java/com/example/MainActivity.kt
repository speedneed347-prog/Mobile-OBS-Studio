package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.mobileobs.ui.StudioViewModel
import com.example.mobileobs.ui.components.BroadcastStatusBadge
import com.example.mobileobs.ui.screens.AudioRecordingScreen
import com.example.mobileobs.ui.screens.DashboardScreen
import com.example.mobileobs.ui.screens.MediaLibraryScreen
import com.example.mobileobs.ui.screens.OverlayEditorScreen
import com.example.mobileobs.ui.screens.SettingsMonitorScreen
import com.example.ui.theme.MobileObsStudioTheme
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RackSurface
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

object StudioRoutes {
    const val STUDIO = "studio_dashboard"
    const val MEDIA = "media_library"
    const val OVERLAY = "overlay_editor"
    const val AUDIO_REC = "audio_recording"
    const val CONFIG = "settings_monitor"
}

private data class StudioNavItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(ObsidianBg.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(RackSurface.toArgb())
        )
        setContent {
            MobileObsStudioTheme {
                MobileObsStudioApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileObsStudioApp(
    viewModel: StudioViewModel = viewModel()
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: StudioRoutes.STUDIO

    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var configInitialTab by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        viewModel.userMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val navItems = remember {
        listOf(
            StudioNavItem(StudioRoutes.STUDIO, R.string.nav_studio, Icons.Filled.LiveTv, Icons.Outlined.LiveTv),
            StudioNavItem(StudioRoutes.MEDIA, R.string.nav_media, Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary),
            StudioNavItem(StudioRoutes.OVERLAY, R.string.nav_overlay, Icons.Filled.Layers, Icons.Outlined.Layers),
            StudioNavItem(StudioRoutes.AUDIO_REC, R.string.nav_audio_rec, Icons.Filled.GraphicEq, Icons.Outlined.GraphicEq),
            StudioNavItem(StudioRoutes.CONFIG, R.string.nav_config, Icons.Filled.Settings, Icons.Outlined.Settings)
        )
    }

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 680.dp
        val isExpandedWidth = maxWidth >= 840.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = ObsidianBg,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                    },
                    actions = {
                        BroadcastStatusBadge(
                            connectionState = telemetry.connectionState,
                            recordingStatus = telemetry.recordingStatus,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = RackSurface,
                        titleContentColor = TextPrimary
                    )
                )
            },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = RackSurface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        navItems.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes),
                                        modifier = Modifier.size(22.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(item.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = SignalCyan,
                                    selectedTextColor = SignalCyan,
                                    indicatorColor = SignalCyan.copy(alpha = 0.14f),
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                ),
                                modifier = Modifier.testTag("nav_${item.route}")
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
                if (useNavRail) {
                    NavigationRail(
                        containerColor = RackSurface
                    ) {
                        navItems.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(item.labelRes),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = SignalCyan,
                                    selectedTextColor = SignalCyan,
                                    indicatorColor = SignalCyan.copy(alpha = 0.14f),
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                ),
                                modifier = Modifier.testTag("nav_rail_${item.route}")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = StudioRoutes.STUDIO,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(StudioRoutes.STUDIO) {
                        DashboardScreen(
                            viewModel = viewModel,
                            isExpandedWidth = isExpandedWidth,
                            onNavigateToMedia = { navigateTo(StudioRoutes.MEDIA) },
                            onNavigateToOverlay = { navigateTo(StudioRoutes.OVERLAY) },
                            onNavigateToAudioRec = { navigateTo(StudioRoutes.AUDIO_REC) },
                            onNavigateToDestinations = {
                                configInitialTab = 0
                                navigateTo(StudioRoutes.CONFIG)
                            },
                            onNavigateToMonitor = {
                                configInitialTab = 2
                                navigateTo(StudioRoutes.CONFIG)
                            }
                        )
                    }
                    composable(StudioRoutes.MEDIA) {
                        MediaLibraryScreen(
                            viewModel = viewModel,
                            onNavigateToStudio = { navigateTo(StudioRoutes.STUDIO) }
                        )
                    }
                    composable(StudioRoutes.OVERLAY) {
                        OverlayEditorScreen(viewModel = viewModel)
                    }
                    composable(StudioRoutes.AUDIO_REC) {
                        AudioRecordingScreen(viewModel = viewModel)
                    }
                    composable(StudioRoutes.CONFIG) {
                        SettingsMonitorScreen(
                            viewModel = viewModel,
                            initialTab = configInitialTab
                        )
                    }
                }
            }
        }
    }
}
