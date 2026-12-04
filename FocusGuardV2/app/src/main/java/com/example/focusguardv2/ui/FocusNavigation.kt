package com.example.focusguardv2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.focusguardv2.R

internal enum class FocusTab(val label: String, val title: String, val icon: ImageVector) {
    HOME("ホーム", "", FocusIcons.Home),
    RECORDS("記録", "学習記録", FocusIcons.Records),
    AI("AI質問", "AI学習チャット", FocusIcons.Chat),
    SETTINGS("設定", "設定", FocusIcons.Settings),
}

@Composable
internal fun FocusNavigation(
    tab: FocusTab,
    onTab: (FocusTab) -> Unit,
    homeAction: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Scaffold(
        containerColor = colors.background,
        topBar = {
            Surface(color = colors.surface) {
                Box(Modifier.fillMaxWidth().statusBarsPadding(), contentAlignment = Alignment.Center) {
                    Row(
                        Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = 20.dp)
                            .heightIn(min = 54.dp).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        if (tab == FocusTab.HOME) {
                            ManekinekoMark(Modifier.size(34.dp))
                        }
                        Text(if (tab == FocusTab.HOME) stringResource(R.string.app_name) else tab.title,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge)
                        if (tab == FocusTab.HOME) homeAction()
                    }
                }
            }
        },
        bottomBar = {
            if (!keyboardVisible) {
                Column {
                    HorizontalDivider(color = colors.outlineVariant)
                    NavigationBar(containerColor = colors.surface, tonalElevation = 0.dp) {
                        FocusTab.entries.forEach { item ->
                            NavigationBarItem(
                                selected = tab == item, onClick = { onTab(item) },
                                icon = { Icon(item.icon, null, Modifier.size(22.dp)) },
                                label = { Text(item.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    indicatorColor = colors.primaryContainer,
                                    selectedIconColor = colors.primary,
                                    selectedTextColor = colors.primary,
                                    unselectedIconColor = colors.onSurfaceVariant,
                                    unselectedTextColor = colors.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 620.dp).fillMaxSize()) { content() }
        }
    }
}
