package com.glyphstudio.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.glyphstudio.app.data.StudioTab
import com.glyphstudio.app.ui.ComposerScreen
import com.glyphstudio.app.ui.DashboardScreen
import com.glyphstudio.app.ui.EditorScreen
import com.glyphstudio.app.ui.LabScreen
import com.glyphstudio.app.ui.Phone3aLockScreen
import com.glyphstudio.app.ui.PlayScreen
import com.glyphstudio.app.ui.ToysScreen
import com.glyphstudio.app.ui.UtilitiesScreen
import com.glyphstudio.app.ui.theme.GlyphStudioTheme
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineSubtle
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SurfaceObsidian
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.VoidBlack

class MainActivity : ComponentActivity() {

    private val studioApp: GlyphStudioApp
        get() = application as GlyphStudioApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Bind shared Glyph session only on Nothing Phone (3a) / (3a) Pro hardware.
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
            val keepIndicator = com.glyphstudio.app.service.RecordingIndicatorService.isEnabled.value ||
                com.glyphstudio.app.service.RecordingIndicatorService.isServiceRunning.value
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
                if (studioApp.quickTileActiveMode.value != com.glyphstudio.app.data.QuickTileMode.GLYPH_TOYS) {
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
    val currentRoute = backStackEntry?.destination?.route ?: StudioTab.DASHBOARD.route

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack)
            .statusBarsPadding(),
        containerColor = VoidBlack,
        bottomBar = {
            NothingBottomBar(
                currentRoute = currentRoute,
                onSelect = { tab ->
                    navController.navigate(tab.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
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
                startDestination = StudioTab.DASHBOARD.route
            ) {
                composable(StudioTab.DASHBOARD.route) { DashboardScreen(app) }
                composable(StudioTab.EDITOR.route) { EditorScreen(app) }
                composable(StudioTab.COMPOSER.route) { ComposerScreen(app) }
                composable(StudioTab.TOYS.route) { ToysScreen(app) }
                composable(StudioTab.LAB.route) { LabScreen(app) }
                composable(StudioTab.PLAY.route) { PlayScreen(app) }
                composable(StudioTab.UTILITIES.route) { UtilitiesScreen(app) }
            }
        }
    }
}

@Composable
private fun NothingBottomBar(
    currentRoute: String,
    onSelect: (StudioTab) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(VoidBlack)
            .navigationBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(HairlineSubtle)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StudioTab.entries.forEach { tab ->
                val selected = currentRoute == tab.route
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelect(tab) }
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = tabIcon(tab),
                        contentDescription = tab.label,
                        tint = if (selected) GlyphWhite else TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = tab.label,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        fontSize = 9.sp,
                        color = if (selected) GlyphWhite else TextMuted,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .size(3.dp)
                            .clip(CircleShape)
                            .background(if (selected) NothingRed else VoidBlack)
                    )
                }
            }
        }
    }
}

private fun tabIcon(tab: StudioTab): ImageVector = when (tab) {
    StudioTab.DASHBOARD -> Icons.Outlined.Dashboard
    StudioTab.EDITOR -> Icons.Outlined.Brush
    StudioTab.COMPOSER -> Icons.Outlined.LibraryMusic
    StudioTab.TOYS -> Icons.Outlined.Widgets
    StudioTab.LAB -> Icons.Outlined.GraphicEq
    StudioTab.PLAY -> Icons.Outlined.SportsEsports
    StudioTab.UTILITIES -> Icons.Outlined.Build
}
