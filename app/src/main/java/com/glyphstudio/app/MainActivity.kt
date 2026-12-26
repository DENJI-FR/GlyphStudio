package com.glyphstudio.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.glyphstudio.app.ui.AnimatorScreen
import com.glyphstudio.app.ui.DashboardScreen
import com.glyphstudio.app.ui.EditorScreen
import com.glyphstudio.app.ui.LabScreen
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

        // Bind shared Glyph session once; never closed across tab switches.
        studioApp.glyphController.init()

        setContent {
            GlyphStudioTheme {
                GlyphStudioRoot(app = studioApp)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        studioApp.glyphController.resume()
    }

    override fun onPause() {
        // Stop active dynamic loops on pause and turn off LEDs unless Torch override is active.
        val torchActive = studioApp.glyphController.torchEnabled.value
        studioApp.stopActiveGenerators(clearHardware = false)
        if (!torchActive) {
            studioApp.glyphController.pause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing) {
            studioApp.stopActiveGenerators(clearHardware = false)
            studioApp.glyphController.destroy()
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
                composable(StudioTab.ANIMATOR.route) { AnimatorScreen(app) }
                composable(StudioTab.LAB.route) { LabScreen(app) }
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
            .background(SurfaceObsidian)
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
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StudioTab.entries.forEach { tab ->
                val selected = currentRoute == tab.route
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelect(tab) }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = tabIcon(tab),
                        contentDescription = tab.label,
                        tint = if (selected) GlyphWhite else TextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = tab.label.uppercase(),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 9.sp,
                        letterSpacing = 0.5.sp,
                        color = if (selected) GlyphWhite else TextMuted,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(if (selected) NothingRed else SurfaceObsidian)
                    )
                }
            }
        }
    }
}

private fun tabIcon(tab: StudioTab): ImageVector = when (tab) {
    StudioTab.DASHBOARD -> Icons.Outlined.Dashboard
    StudioTab.EDITOR -> Icons.Outlined.Brush
    StudioTab.ANIMATOR -> Icons.Outlined.AutoAwesomeMotion
    StudioTab.LAB -> Icons.Outlined.Science
    StudioTab.UTILITIES -> Icons.Outlined.Build
}
