package com.gapp.proxy.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gapp.proxy.ui.home.HomeScreen
import com.gapp.proxy.ui.logs.LogsScreen
import com.gapp.proxy.ui.routing.AppPickerScreen
import com.gapp.proxy.ui.routing.RoutingScreen
import com.gapp.proxy.ui.scanner.QrScannerScreen
import com.gapp.proxy.ui.settings.SettingsScreen
import com.gapp.proxy.ui.subscriptions.SubscriptionsScreen

private data class BottomNavItem(
    val route: Route,
    val label: String,
    val icon: ImageVector,
)

private val bottomNavItems = listOf(
    BottomNavItem(Route.Home, "Home", Icons.Default.Home),
    BottomNavItem(Route.Subscriptions, "Subscriptions", Icons.Default.List),
    BottomNavItem(Route.Routing, "Routing", Icons.Default.SwapHoriz),
    BottomNavItem(Route.Settings, "Settings", Icons.Default.Settings),
)

@Composable
fun GappNavHost(
    onToggleConnection: () -> Unit,
    navController: NavHostController = rememberNavController(),
    modifier: Modifier = Modifier,
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val showBottomBar = remember(currentDestination) {
        bottomNavItems.any { item -> currentDestination.isTopLevel(item.route) }
    }

    Scaffold(
        modifier = modifier,
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomNavItems.forEach { item ->
                        val selected = currentDestination.isTopLevel(item.route)
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    navController.navigate(item.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label,
                                )
                            },
                            label = { Text(text = item.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            NavHost(
                navController = navController,
                startDestination = Route.Home,
            ) {
                composable<Route.Home> {
                    HomeScreen(
                        onOpenQrScanner = { navController.navigate(Route.QrScanner) },
                        onToggleConnection = onToggleConnection,
                    )
                }
                composable<Route.Subscriptions> {
                    SubscriptionsScreen()
                }
                composable<Route.Routing> {
                    RoutingScreen(
                        onOpenAppPicker = { navController.navigate(Route.AppPicker) },
                    )
                }
                composable<Route.Settings> {
                    SettingsScreen(
                        onOpenLogs = { navController.navigate(Route.Logs) },
                    )
                }
                composable<Route.QrScanner> {
                    QrScannerScreen(
                        onBack = { navController.popBackStack() },
                        onImportComplete = { navController.popBackStack() },
                    )
                }
                composable<Route.AppPicker> {
                    AppPickerScreen(
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<Route.Logs> {
                    LogsScreen(
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}

private fun NavDestination?.isTopLevel(route: Route): Boolean {
    val destination = this ?: return false
    if (bottomNavItems.none { it.route == route }) return false
    return with(NavDestination) { destination.hasRoute(route::class) }
}
