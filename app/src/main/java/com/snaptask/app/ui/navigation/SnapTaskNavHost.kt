package com.snaptask.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.snaptask.app.ui.screens.calendar.CalendarScreen
import com.snaptask.app.ui.screens.settings.SettingsScreen
import com.snaptask.app.ui.screens.taskeditor.TaskEditorScreen
import com.snaptask.app.ui.screens.tasks.TasksScreen
import com.snaptask.app.ui.theme.LocalWallpaperTheme
import com.snaptask.app.ui.theme.WallpaperBackground

private const val TASK_EDITOR_ROUTE = "taskEditor"

private fun taskEditorRoute(taskId: Long = 0L, action: String = ""): String =
    if (action.isBlank()) {
        "$TASK_EDITOR_ROUTE/$taskId"
    } else {
        "$TASK_EDITOR_ROUTE/$taskId?action=$action"
    }

enum class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    Tasks("tasks", "Задачи", Icons.Filled.CheckCircle),
    Calendar("calendar", "Календарь", Icons.Filled.DateRange),
    Settings("settings", "Настройки", Icons.Filled.Settings),
}

@Composable
fun SnapTaskRoot(
    openTaskId: Long? = null,
    onTaskOpened: () -> Unit = {},
    openSharedToken: Int = 0,
    onSharedOpened: () -> Unit = {},
    openNewTaskAction: String? = null,
    openNewTaskToken: Int = 0,
    onNewTaskActionOpened: () -> Unit = {},
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    LaunchedEffect(openTaskId) {
        val taskId = openTaskId ?: return@LaunchedEffect
        navController.navigate(taskEditorRoute(taskId)) {
            launchSingleTop = true
        }
        onTaskOpened()
    }

    LaunchedEffect(openSharedToken) {
        if (openSharedToken <= 0) return@LaunchedEffect
        navController.navigate(taskEditorRoute()) {
            launchSingleTop = true
        }
        onSharedOpened()
    }

    LaunchedEffect(openNewTaskToken) {
        val action = openNewTaskAction ?: return@LaunchedEffect
        if (openNewTaskToken <= 0) return@LaunchedEffect
        // Всегда новый экран редактора, чтобы действие шортката сработало
        // и при уже открытом редакторе.
        navController.navigate(taskEditorRoute(action = action))
        onNewTaskActionOpened()
    }

    val showBottomBar = currentRoute == null ||
        TopLevelDestination.entries.any { it.route == currentRoute }

    val background = MaterialTheme.colorScheme.background
    val gradientEnd = if (background.luminance() < 0.5f) {
        Color(0xFF191A2E)
    } else {
        Color(0xFFEDF0FA)
    }
    val wallpaperTheme = LocalWallpaperTheme.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(background, gradientEnd))),
    ) {
        if (wallpaperTheme != null) {
            WallpaperBackground(mode = wallpaperTheme, modifier = Modifier.fillMaxSize())
        }
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            bottomBar = {
                if (showBottomBar) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface.copy(
                            alpha = if (wallpaperTheme != null) 0.78f else 0.96f,
                        ),
                    ) {
                        TopLevelDestination.entries.forEach { destination ->
                            NavigationBarItem(
                                selected = currentRoute == destination.route,
                                onClick = {
                                    navController.navigate(destination.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(destination.icon, contentDescription = destination.label)
                                },
                                label = { Text(destination.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                ),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = TopLevelDestination.Tasks.route,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(TopLevelDestination.Tasks.route) {
                    TasksScreen(
                        onAddTask = { navController.navigate(taskEditorRoute()) },
                        onOpenTask = { taskId ->
                            navController.navigate(taskEditorRoute(taskId))
                        },
                    )
                }
                composable(TopLevelDestination.Calendar.route) {
                    CalendarScreen(
                        onOpenTask = { taskId ->
                            navController.navigate(taskEditorRoute(taskId))
                        },
                    )
                }
                composable(TopLevelDestination.Settings.route) {
                    SettingsScreen()
                }
                composable(
                    route = "$TASK_EDITOR_ROUTE/{taskId}?action={action}",
                    arguments = listOf(
                        navArgument("taskId") {
                            type = NavType.LongType
                            defaultValue = 0L
                        },
                        navArgument("action") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                    ),
                ) {
                    TaskEditorScreen(
                        onClose = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}
