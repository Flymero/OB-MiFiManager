package com.flymero.mifimanager.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Settings
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.flymero.mifimanager.ui.auth.InternetAuthScreen
import com.flymero.mifimanager.ui.GlobalMessageBus
import com.flymero.mifimanager.ui.components.LocalAppToast
import com.flymero.mifimanager.ui.components.MiFiLoadingIndicator
import com.flymero.mifimanager.ui.components.rememberAppToast
import com.flymero.mifimanager.ui.theme.LocalSystemBarBackgrounds
import com.flymero.mifimanager.ui.theme.SystemBarBackgrounds
import com.flymero.mifimanager.ui.theme.SystemBarProtection
import com.flymero.mifimanager.ui.theme.SystemBarsEffect
import com.flymero.mifimanager.ui.dashboard.DashboardScreen
import com.flymero.mifimanager.ui.device.DeviceScreen
import com.flymero.mifimanager.ui.devices.DevicesScreen
import com.flymero.mifimanager.ui.login.LoginScreen
import com.flymero.mifimanager.ui.wifi.WifiScreen
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

sealed class Screen(val route: String, val title: String, val icon: ImageVector) {
    data object Dashboard : Screen("dashboard", "仪表盘", Icons.Default.Dashboard)
    data object Wifi : Screen("wifi", "WiFi", Icons.Default.Wifi)
    data object Devices : Screen("devices", "设备", Icons.Default.Devices)
    data object Device : Screen("device", "设置", Icons.Default.Settings)
}

val bottomNavItems = listOf(
    Screen.Dashboard,
    Screen.Wifi,
    Screen.Devices,
    Screen.Device
)

private const val AUTH_ROUTE = "auth"
private const val AUTH_TRANSITION_MS = 280

@EntryPoint
@InstallIn(SingletonComponent::class)
interface GlobalMessageBusEntryPoint {
    fun globalMessageBus(): GlobalMessageBus
}

@Composable
fun MiFiNavHost() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val currentBaseRoute = currentRoute?.substringBefore("?")
    var openOnline by rememberSaveable { mutableStateOf(false) }
    var pendingWifiTab by remember { mutableStateOf<Screen?>(null) }

    fun navigateTab(screen: Screen) {
        if (navController.currentDestination?.route == screen.route) return
        navController.navigate(screen.route) {
            popUpTo(Screen.Dashboard.route) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val isLoginRoute = currentBaseRoute?.startsWith("login") == true
    val sessionViewModel: SessionViewModel = hiltViewModel()
    val authenticated by sessionViewModel.authenticated.collectAsState()
    LifecycleStartEffect(Unit) {
        sessionViewModel.setForeground(true)
        onStopOrDispose { sessionViewModel.setForeground(false) }
    }
    val sessionExpired by sessionViewModel.expired.collectAsState()
    LaunchedEffect(authenticated, sessionExpired, currentBaseRoute) {
        // Restored navigation state after process death is not proof of authentication.
        if (!authenticated && currentBaseRoute != null && !isLoginRoute) {
            openOnline = false
            pendingWifiTab = null
            // Saved bottom-tab stacks retain their ViewModels; they belong to the old login.
            bottomNavItems.forEach { navController.clearBackStack(it.route) }
            navController.clearBackStack(AUTH_ROUTE)
            navController.navigate("login?fromLogout=$sessionExpired") {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
    val showBottomBar = authenticated && currentBaseRoute != null && !isLoginRoute

    val appToast = rememberAppToast()
    val globalMessageBus = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, GlobalMessageBusEntryPoint::class.java)
            .globalMessageBus()
    }

    LaunchedEffect(globalMessageBus, appToast) {
        globalMessageBus.messages.collect { message ->
            appToast.show(message)
        }
    }

    val systemBarBackgrounds = SystemBarBackgrounds(
        status = MaterialTheme.colorScheme.background,
        navigation = if (showBottomBar) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.background
    )
    SystemBarsEffect(systemBarBackgrounds)
    CompositionLocalProvider(
        LocalAppToast provides appToast,
        LocalSystemBarBackgrounds provides systemBarBackgrounds
    ) {
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
                containerColor = MaterialTheme.colorScheme.background,
                bottomBar = {
                    if (showBottomBar) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp
                        ) {
                            bottomNavItems.forEach { screen ->
                                NavigationBarItem(
                                    icon = { Icon(screen.icon, contentDescription = screen.title) },
                                    label = { Text(screen.title) },
                                    selected = navBackStackEntry?.destination?.hierarchy?.any {
                                        it.route == screen.route
                                    } == true,
                                    onClick = {
                                        if (currentBaseRoute == Screen.Wifi.route && screen != Screen.Wifi) {
                                            pendingWifiTab = screen
                                        } else navigateTab(screen)
                                    }
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = "login",
                    modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).clipToBounds(),
                    enterTransition = {
                        val target = targetState.destination.route?.substringBefore("?")
                        val initial = initialState.destination.route?.substringBefore("?")
                        when {
                            initial == "devices" && target == AUTH_ROUTE -> {
                                slideIntoContainer(
                                    AnimatedContentTransitionScope.SlideDirection.Left,
                                    animationSpec = tween(AUTH_TRANSITION_MS)
                                ) + fadeIn(tween(180, delayMillis = 40))
                            }
                            initial == AUTH_ROUTE && target == "devices" -> {
                                slideIntoContainer(
                                    AnimatedContentTransitionScope.SlideDirection.Right,
                                    animationSpec = tween(AUTH_TRANSITION_MS)
                                ) + fadeIn(tween(180, delayMillis = 40))
                            }
                            target == "dashboard" -> fadeIn(tween(0))
                            else -> fadeIn(tween(220))
                        }
                    },
                    exitTransition = {
                        val target = targetState.destination.route?.substringBefore("?")
                        val initial = initialState.destination.route?.substringBefore("?")
                        when {
                            initial == "devices" && target == AUTH_ROUTE -> {
                                slideOutOfContainer(
                                    AnimatedContentTransitionScope.SlideDirection.Left,
                                    animationSpec = tween(AUTH_TRANSITION_MS)
                                ) + fadeOut(tween(140))
                            }
                            initial == AUTH_ROUTE && target == "devices" -> {
                                slideOutOfContainer(
                                    AnimatedContentTransitionScope.SlideDirection.Right,
                                    animationSpec = tween(AUTH_TRANSITION_MS)
                                ) + fadeOut(tween(140))
                            }
                            target == "dashboard" -> fadeOut(tween(0))
                            else -> fadeOut(tween(180))
                        }
                    },
                    popEnterTransition = {
                        val target = targetState.destination.route?.substringBefore("?")
                        val initial = initialState.destination.route?.substringBefore("?")
                        if (initial == AUTH_ROUTE && target == "devices") {
                            slideIntoContainer(
                                AnimatedContentTransitionScope.SlideDirection.Right,
                                animationSpec = tween(AUTH_TRANSITION_MS)
                            ) + fadeIn(tween(180, delayMillis = 40))
                        } else {
                            fadeIn(tween(220))
                        }
                    },
                    popExitTransition = {
                        val target = targetState.destination.route?.substringBefore("?")
                        val initial = initialState.destination.route?.substringBefore("?")
                        if (initial == AUTH_ROUTE && target == "devices") {
                            slideOutOfContainer(
                                AnimatedContentTransitionScope.SlideDirection.Right,
                                animationSpec = tween(AUTH_TRANSITION_MS)
                            ) + fadeOut(tween(140))
                        } else {
                            fadeOut(tween(180))
                        }
                    }
                ) {
                    composable(
                        "login?fromLogout={fromLogout}",
                        arguments = listOf(navArgument("fromLogout") {
                            type = NavType.BoolType
                            defaultValue = false
                        })
                    ) { backStackEntry ->
                        val fromLogout = backStackEntry.arguments?.getBoolean("fromLogout") ?: false
                        LoginScreen(
                            fromLogout = fromLogout,
                            onLoginSuccess = {
                                bottomNavItems.forEach { navController.clearBackStack(it.route) }
                                navController.clearBackStack(AUTH_ROUTE)
                                if (sessionViewModel.authenticated.value) navController.navigate("dashboard") {
                                    popUpTo(0) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }
                    composable("dashboard") {
                        if (authenticated) DashboardScreen(onOpenDevices = {
                            openOnline = true
                            navigateTab(Screen.Devices)
                        }) else SessionLoading()
                    }
                    composable("wifi") {
                        if (authenticated) WifiScreen(
                            leaveRequested = pendingWifiTab != null,
                            onBack = { if (navController.currentDestination?.route == Screen.Wifi.route) navController.popBackStack() },
                            onLeaveResult = { leave ->
                                val target = pendingWifiTab
                                pendingWifiTab = null
                                if (leave && target != null && navController.currentDestination?.route == Screen.Wifi.route) {
                                    navigateTab(target)
                                }
                            }
                        ) else SessionLoading()
                    }
                    composable("devices") {
                        if (authenticated) DevicesScreen(
                            openOnline = openOnline,
                            onOnlineOpened = { openOnline = false },
                            onNavigateToAuth = { navController.navigate(AUTH_ROUTE) }
                        ) else SessionLoading()
                    }
                    composable(AUTH_ROUTE) {
                        if (authenticated) InternetAuthScreen(
                            onNavigateBack = {
                                if (navController.currentDestination?.route == AUTH_ROUTE) {
                                    navController.popBackStack()
                                }
                            }
                        ) else SessionLoading()
                    }
                    composable("device") {
                        if (authenticated) DeviceScreen(
                            onLogout = {
                                navController.navigate("login?fromLogout=true") {
                                    popUpTo(0) { inclusive = true }
                                }
                            }
                        ) else SessionLoading()
                    }
                }
            }
            SystemBarProtection(systemBarBackgrounds)
        }
    }
}

@Composable
private fun SessionLoading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { MiFiLoadingIndicator() }
}
