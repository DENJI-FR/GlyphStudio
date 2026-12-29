package com.glyphstudio.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.glyphstudio.app.data.QuickTileMode
import com.glyphstudio.app.service.RecordingIndicatorService
import com.glyphstudio.app.ui.CreateScreen
import com.glyphstudio.app.ui.DashboardScreen
import com.glyphstudio.app.ui.Phone3aLockScreen
import com.glyphstudio.app.ui.PlayHubScreen
import com.glyphstudio.app.ui.UtilitiesScreen
import com.glyphstudio.app.ui.theme.GlyphStudioTheme
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SansFamily
import com.glyphstudio.app.ui.theme.SurfaceObsidian
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack

enum class RootTab(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "Home", Icons.Outlined.GridView),
    CREATE("create", "Create", Icons.Outlined.Brush),
    PLAY("play", "Play", Icons.Outlined.AutoAwesome),
    TOOLS("tools", "Tools", Icons.Outlined.Tune)
}

class MainActivity : ComponentActivity() {

    private val studioApp: GlyphStudioApp
        get() = application as GlyphStudioApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Bind shared Glyph session only on Nothing Phone (3a) hardware.
        if (studioApp.glyphController.isHardwarePhone3a) {
            studioApp.glyphController.init()
        }

        setContent {
            GlyphStudioTheme {
                var isPhone3a by remember { mutableStateOf(studioApp.glyphController.isHardwarePhone3a) }
                if (!isPhone3a) {
                    Phone3aLockScreen(
                        onRecheck = {
                            val detected = studioApp.glyphController.isHardwarePhone3a
                            isPhone3a = detected
                            if (detected) {
                                studioApp.glyphController.init()
                            }
                        }
                    )
                } else {
                    GlyphStudioRoot(app = studioApp)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (studioApp.glyphController.isHardwarePhone3a) {
            studioApp.glyphController.resume()
            studioApp.utilityEngine.resumeFlipMonitorIfEnabled()
        }
    }

    override fun onPause() {
        // Always stop foreground-only sensors/games; NEVER turn off or close the Glyph session
        // while RecordingIndicatorService, Torch, Glyph3A Tile, Bedside, or Thermal Alert is active.
        studioApp.pauseForegroundOnlyEngines()
        super.onPause()
    }

    override fun onStop() {
        // Explicitly preserve GlyphController & RecordingIndicatorService when moving behind Camera.
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) {
            val keepIndicator = RecordingIndicatorService.isEnabled.value ||
                RecordingIndicatorService.isServiceRunning.value
            val keepAlive = keepIndicator || studioApp.shouldKeepHardwareAliveInBackground()
            if (!keepAlive) {
                studioApp.composerEngine.release()
                studioApp.stopActiveGenerators(clearHardware = true)
                studioApp.flexEngine.stopAll(clearHardware = false)
                studioApp.systemFeedbackEngine.destroy()
                studioApp.glyphController.destroy()
            } else {
                studioApp.physicsEngine.stop(clearHardware = false)
                studioApp.playEngine.stopAll(clearHardware = false)
                studioApp.flexEngine.stopForegroundOnly(clearHardware = false)
                if (studioApp.quickTileActiveMode.value != QuickTileMode.GLYPH_TOYS) {
                    studioApp.glyphToysEngine.stop(clearHardware = false)
                }
                if (!studioApp.keepForegroundMediaAlive()) {
                    studioApp.playbackEngine.stop(clearHardware = false)
                    studioApp.composerEngine.stop(clearHardware = false)
                    studioApp.audioVisualizerEngine.stop(clearHardware = false)
                    studioApp.systemFeedbackEngine.stopTransient(clearHardware = false)
                }
            }
        }
        super.onDestroy()
    }
}

@Composable
private fun GlyphStudioRoot(app: GlyphStudioApp) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: RootTab.HOME.route

    var createSubTab by remember { mutableIntStateOf(0) }
    var playSubTab by remember { mutableIntStateOf(0) }

    fun navigateTo(tab: RootTab, subTab: Int? = null) {
        if (subTab != null) {
            when (tab) {
                RootTab.CREATE -> createSubTab = subTab
                RootTab.PLAY -> playSubTab = subTab
                else -> {}
            }
        }
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack)
            .statusBarsPadding(),
        containerColor = VoidBlack,
        bottomBar = {
            NothingFloatingBottomBar(
                currentRoute = currentRoute,
                onSelect = { tab -> navigateTo(tab) }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(VoidBlack)
        ) {
            NavHost(
                navController = navController,
                startDestination = RootTab.HOME.route
            ) {
                composable(RootTab.HOME.route) {
                    DashboardScreen(
                        app = app,
                        onOpenToys = { navigateTo(RootTab.PLAY, 0) },
                        onOpenVisualizer = { navigateTo(RootTab.PLAY, 1) },
                        onOpenTools = { navigateTo(RootTab.TOOLS) }
                    )
                }
                composable(RootTab.CREATE.route) {
                    CreateScreen(app = app, initialSubTab = createSubTab)
                }
                composable(RootTab.PLAY.route) {
                    PlayHubScreen(app = app, initialSubTab = playSubTab)
                }
                composable(RootTab.TOOLS.route) {
                    UtilitiesScreen(app = app)
                }
            }
        }
    }
}

/**
 * Ultra-minimal floating dark pill navigation bar with exactly 4 monochrome items.
 */
@Composable
private fun NothingFloatingBottomBar(
    currentRoute: String,
    onSelect: (RootTab) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(VoidBlack)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(SurfaceObsidian)
                .border(1.dp, HairlineBorder, CircleShape)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            RootTab.entries.forEach { tab ->
                val selected = currentRoute == tab.route
                val interaction = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (selected) VoidBlack else SurfaceObsidian)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onSelect(tab) }
                        )
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) GlyphWhite else TextSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                    Text(
                        text = tab.label,
                        fontFamily = SansFamily,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        fontSize = 10.sp,
                        color = if (selected) GlyphWhite else TextSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        modifier = Modifier
                            .size(3.dp)
                            .clip(CircleShape)
                            .background(if (selected) NothingRed else VoidBlack.copy(alpha = 0f))
                    )
                }
            }
        }
    }
}
