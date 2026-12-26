package com.kaligpt.fullpro.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.navArgument
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.kaligpt.fullpro.data.repo.KaliGptRepository
import com.kaligpt.fullpro.ui.screens.AnalyzerScreen
import com.kaligpt.fullpro.ui.screens.ChatScreen
import com.kaligpt.fullpro.ui.screens.ReportsScreen
import com.kaligpt.fullpro.ui.screens.ScannerScreen
import com.kaligpt.fullpro.ui.screens.SettingsScreen
import com.kaligpt.fullpro.ui.screens.TerminalScreen
import com.kaligpt.fullpro.ui.screens.ToolkitScreen
import com.kaligpt.fullpro.ui.screens.TermuxScreen
import com.kaligpt.fullpro.ui.theme.AccentGreen
import com.kaligpt.fullpro.ui.theme.AccentOrange
import com.kaligpt.fullpro.ui.theme.BgSecondary
import com.kaligpt.fullpro.ui.theme.Danger
import com.kaligpt.fullpro.ui.theme.TextSecondary

sealed class Dest(val route: String, val label: String, val icon: ImageVector) {
    data object Chat : Dest("chat", "Chat", Icons.AutoMirrored.Filled.Chat)
    data object Analyzer : Dest("analyzer", "Analyzer", Icons.Filled.Code)
    data object Scanner : Dest("scanner", "Scanner", Icons.Filled.BugReport)
    data object Termux : Dest("termux", "Termux", Icons.Filled.Terminal)
    data object Toolkit : Dest("toolkit", "Toolkit", Icons.Filled.Construction)
    data object Terminal : Dest("terminal", "Terminal", Icons.Filled.Terminal)
    data object Reports : Dest("reports", "Reports", Icons.Filled.History)
    data object Settings : Dest("settings", "Settings", Icons.Filled.Settings)
}

private val bottomItems = listOf(Dest.Chat, Dest.Toolkit, Dest.Terminal, Dest.Scanner, Dest.Reports)

private fun storageErrorBanner(context: Context): String? =
    try {
        KaliGptRepository(context).storageError
    } catch (_: Exception) {
        null
    }

@Composable
fun KaliGptRoot() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val context = LocalContext.current

    Scaffold(
        containerColor = com.kaligpt.fullpro.ui.theme.BgPrimary,
        bottomBar = {
            NavigationBar(containerColor = BgSecondary) {
                bottomItems.forEach { dest ->
                    val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            navController.navigate(dest.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(dest.icon, contentDescription = dest.label) },
                        label = { Text(dest.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentOrange,
                            selectedTextColor = AccentOrange,
                            indicatorColor = com.kaligpt.fullpro.ui.theme.BgTertiary,
                            unselectedIconColor = TextSecondary,
                            unselectedTextColor = TextSecondary
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        val banner = remember(currentDestination) { storageErrorBanner(context) }
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.fillMaxWidth().padding(innerPadding)
        ) {
            androidx.compose.foundation.layout.Row(
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "KaliGPT FULL PRO",
                    style = MaterialTheme.typography.titleLarge,
                    color = AccentOrange,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            banner?.let {
                Text(
                    "Secure storage unavailable: $it (no plaintext fallback). Settings may not save.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Danger,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
            NavHost(
                navController = navController,
                startDestination = Dest.Chat.route,
                modifier = Modifier.fillMaxWidth().weight(1f)
            ) {
                composable(Dest.Chat.route) { ChatScreen(onOpenSettings = { navController.navigate(Dest.Settings.route) }) }
                composable(Dest.Analyzer.route) { AnalyzerScreen() }
                composable(Dest.Scanner.route) { ScannerScreen() }
                composable(Dest.Termux.route) { TermuxScreen() }
                composable(Dest.Toolkit.route) { ToolkitScreen(onOpenTerminal = { toolId -> navController.navigate("terminal?tool=$toolId") }) }
                composable(Dest.Terminal.route) { TerminalScreen() }
                composable(
                    "${Dest.Terminal.route}?tool={tool}",
                    arguments = listOf(navArgument("tool") { type = NavType.StringType; defaultValue = "nmap" })
                ) { entry -> TerminalScreen(initialToolId = entry.arguments?.getString("tool") ?: "nmap") }
                composable(Dest.Reports.route) { ReportsScreen() }
                composable(Dest.Settings.route) { SettingsScreen(onBack = { navController.popBackStack() }) }
            }
        }
    }
}
