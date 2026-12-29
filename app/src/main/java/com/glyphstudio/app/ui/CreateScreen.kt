package com.glyphstudio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.service.RecordingIndicatorService
import com.glyphstudio.app.ui.components.ConnectionInfoSheet
import com.glyphstudio.app.ui.components.MinimalTabRow
import com.glyphstudio.app.ui.components.NothingTopBar
import com.glyphstudio.app.ui.theme.VoidBlack

/**
 * Unified Create hub consolidating the 36-segment **Editor** and **Composer** (Sequencer + Frames)
 * under the clean 4-tab Nothing OS navigation shell.
 */
@Composable
fun CreateScreen(
    app: GlyphStudioApp,
    initialSubTab: Int = 0
) {
    var selectedSubTab by remember(initialSubTab) { mutableIntStateOf(initialSubTab.coerceIn(0, 1)) }
    var showConnectionSheet by remember { mutableStateOf(false) }

    val connectionState by app.glyphController.connectionState.collectAsState()
    val lastError by app.glyphController.lastError.collectAsState()
    val recBlinking by RecordingIndicatorService.isBlinking.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack)
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
            NothingTopBar(
                title = "CREATE",
                connectionState = connectionState,
                isRecordingActive = recBlinking,
                onStatusDotClick = { showConnectionSheet = true }
            )
            MinimalTabRow(
                tabs = listOf("Editor", "Composer"),
                selectedIndex = selectedSubTab,
                onSelect = { idx -> selectedSubTab = idx },
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        if (selectedSubTab == 0) {
            EditorScreen(app = app)
        } else {
            ComposerScreen(app = app)
        }
    }

    if (showConnectionSheet) {
        ConnectionInfoSheet(
            connectionState = connectionState,
            lastError = lastError,
            onReconnect = { app.glyphController.reconnect() },
            onDismiss = { showConnectionSheet = false }
        )
    }
}
