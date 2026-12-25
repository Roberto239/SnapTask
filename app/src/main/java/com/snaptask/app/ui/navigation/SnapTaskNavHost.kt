package com.snaptask.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.snaptask.app.data.TaskEdits
import com.snaptask.app.ui.screens.calendar.CalendarScreen
import com.snaptask.app.ui.screens.settings.SettingsScreen
import com.snaptask.app.ui.screens.taskeditor.TaskEditorScreen
import com.snaptask.app.ui.screens.tasks.TasksScreen
import com.snaptask.app.ui.theme.LocalWallpaperTheme
import com.snaptask.app.ui.theme.WallpaperBackground
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest

private const val HOME_ROUTE = "home"
private const val TASK_EDITOR_ROUTE = "taskEditor"

private fun taskEditorRoute(taskId: Long = 0L, action: String = ""): String =
    if (action.isBlank()) {
        "$TASK_EDITOR_ROUTE/$taskId"
    } else {
        "$TASK_EDITOR_ROUTE/$taskId?action=$action"
    }

/** Главные экраны — страницы горизонтального пейджера в порядке нижних вкладок. */
enum class TopLevelDestination(
    val label: String,
    val icon: ImageVector,
) {
    Tasks("Задачи", Icons.Filled.CheckCircle),
    Calendar("Календарь", Icons.Filled.DateRange),
    Settings("Настройки", Icons.Filled.Settings),
}

@Composable
fun SnapTaskRoot(
    taskEdits: TaskEdits,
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
    val pagerState = rememberPagerState(initialPage = TopLevelDestination.Tasks.ordinal) {
        TopLevelDestination.entries.size
    }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(taskEdits) {
        taskEdits.notice.collectLatest { notice ->
            notice ?: return@collectLatest
            val result = snackbar.showSnackbar(
                notice.message, "Отменить", withDismissAction = true, duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                // undo() clears the notice, which restarts collectLatest. Run it in the screen
                // scope so the cancellation of this collector cannot turn a successful undo into
                // a false "task changed" message.
                scope.launch {
                    if (!runCatching { taskEdits.undo(notice.token) }.getOrDefault(false)) {
                        snackbar.showSnackbar("Задача изменилась. Отмена недоступна")
                    }
                }
            } else taskEdits.dismiss(notice.token)
        }
    }

    LaunchedEffect(openTaskId) {
        val taskId = openTaskId ?: return@LaunchedEffect
        navController.navigate(taskEditorRoute(taskId)) {
            launchSingleTop = true
        }
        onTaskOpened()
    }

    LaunchedEffect(openSharedToken) {
        if (openSharedToken <= 0) return@LaunchedEffect
        navController.navigate(taskEditorRoute(action = "share"))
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

    val showBottomBar = currentRoute == null || currentRoute == HOME_ROUTE

    // С «Календаря» или «Настроек» системная кнопка «Назад» сначала возвращает к «Задачам».
    BackHandler(enabled = showBottomBar && pagerState.currentPage != TopLevelDestination.Tasks.ordinal) {
        scope.launch {
            pagerState.animateScrollToPage(TopLevelDestination.Tasks.ordinal)
        }
    }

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
            snackbarHost = { SnackbarHost(snackbar, modifier = Modifier.imePadding()) },
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            bottomBar = {
                if (showBottomBar) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        TopLevelDestination.entries.forEachIndexed { index, destination ->
                            NavigationBarItem(
                                selected = pagerState.currentPage == index,
                                onClick = {
                                    scope.launch {
                                        pagerState.animateScrollToPage(index)
                                    }
                                },
                                icon = {
                                    Icon(destination.icon, contentDescription = destination.label)
                                },
                                label = { Text(destination.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = HOME_ROUTE,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(HOME_ROUTE) {
                    MainScreenPager(
                        pagerState = pagerState,
                        onAddTask = { navController.navigate(taskEditorRoute()) },
                        onOpenTask = { taskId ->
                            navController.navigate(taskEditorRoute(taskId))
                        },
                    )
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

/**
 * Главные экраны («Задачи», «Календарь», «Настройки») листаются свайпами
 * влево и вправо; нижние вкладки и системный «Назад» синхронизированы с пейджером.
 */
@Composable
private fun MainScreenPager(
    pagerState: PagerState,
    onAddTask: () -> Unit,
    onOpenTask: (Long) -> Unit,
) {
    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        beyondViewportPageCount = 1,
    ) { page ->
        when (TopLevelDestination.entries[page]) {
            TopLevelDestination.Tasks -> TasksScreen(
                onAddTask = onAddTask,
                onOpenTask = onOpenTask,
            )
            TopLevelDestination.Calendar -> CalendarScreen(
                onOpenTask = onOpenTask,
            )
            TopLevelDestination.Settings -> SettingsScreen()
        }
    }
}
