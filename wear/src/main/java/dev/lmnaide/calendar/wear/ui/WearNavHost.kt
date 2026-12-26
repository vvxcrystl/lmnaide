package dev.lmnaide.calendar.wear.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.wear.WearAppContainer
import dev.lmnaide.calendar.wear.WearLink
import kotlinx.coroutines.launch

private object Routes {
    const val HOME = "home"
    const val EVENT = "event/{eventId}/{instanceId}"
    const val CALENDARS = "calendars"
    const val QUICK_ADD = "quick_add?text={text}"

    fun event(eventId: Long, instanceId: Long) = "event/$eventId/$instanceId"
    fun quickAdd(text: String? = null) =
        if (text.isNullOrBlank()) "quick_add" else "quick_add?text=${Uri.encode(text)}"
}

private const val PAGE_SCHEDULE = 0
private const val PAGE_TASKS = 1

@Composable
fun WearNavHost(container: WearAppContainer, link: WearLink?, onLinkOpened: () -> Unit) {
    val navController = rememberSwipeDismissableNavController()
    val pagerState = rememberPagerState(initialPage = PAGE_SCHEDULE, pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val index by container.index.collectAsStateWithLifecycle(null)
    val sync by container.wearSettings.state.collectAsStateWithLifecycle()

    val openEvent: (Occurrence) -> Unit = remember(navController) {
        { navController.navigate(Routes.event(it.event.id, it.instanceId)) }
    }
    val setTaskCompleted: (Occurrence, Boolean) -> Unit = remember(container) {
        // Runs outside the screen, so leaving right after a tick doesn't cancel it.
        { task, completed ->
            container.appScope.launch {
                container.wearSync.setTaskCompleted(task.event, task.startDate, completed)
            }
        }
    }
    val syncNow: () -> Unit = remember(container) { { container.wearSync.requestSyncAsync() } }

    AppScaffold {
        SwipeDismissableNavHost(navController, startDestination = Routes.HOME) {
            composable(Routes.HOME) {
                HorizontalPagerScaffold(pagerState = pagerState) {
                    HorizontalPager(state = pagerState) { page ->
                        AnimatedPage(pageIndex = page, pagerState = pagerState) {
                            when (page) {
                                PAGE_SCHEDULE -> ScheduleScreen(
                                    index = index,
                                    sync = sync,
                                    onOpenEvent = openEvent,
                                    onSetTaskCompleted = setTaskCompleted,
                                    onOpenTasks = { scope.launch { pagerState.animateScrollToPage(PAGE_TASKS) } },
                                    onOpenCalendars = { navController.navigate(Routes.CALENDARS) },
                                    onQuickAdd = { navController.navigate(Routes.quickAdd()) },
                                    onSync = syncNow,
                                )
                                else -> TasksScreen(
                                    index = index,
                                    use24h = sync.use24Hour,
                                    onOpenTask = openEvent,
                                    onSetTaskCompleted = setTaskCompleted,
                                )
                            }
                        }
                    }
                }
            }
            composable(
                Routes.EVENT,
                arguments = listOf(
                    navArgument("eventId") { type = NavType.LongType },
                    navArgument("instanceId") { type = NavType.LongType },
                ),
            ) { entry ->
                EventDetailScreen(
                    container = container,
                    eventId = entry.arguments?.getLong("eventId") ?: 0L,
                    instanceId = entry.arguments?.getLong("instanceId") ?: 0L,
                    use24h = sync.use24Hour,
                    onSetTaskCompleted = setTaskCompleted,
                    onClose = { navController.popBackStack(Routes.EVENT, inclusive = true) },
                )
            }
            composable(Routes.CALENDARS) {
                CalendarsScreen(container, sync, onSync = syncNow)
            }
            composable(
                Routes.QUICK_ADD,
                arguments = listOf(navArgument("text") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                QuickAddScreen(
                    container = container,
                    use24h = sync.use24Hour,
                    initialText = entry.arguments?.getString("text"),
                    onClose = { navController.popBackStack() },
                )
            }
        }
    }

    // After the nav host, so its graph is set by the time the first link opens.
    LaunchedEffect(link) {
        if (link == null) return@LaunchedEffect
        navController.popBackStack(Routes.HOME, inclusive = false)
        when (link) {
            is WearLink.Event -> navController.navigate(Routes.event(link.eventId, link.instanceId))
            WearLink.Tasks -> pagerState.scrollToPage(PAGE_TASKS)
            is WearLink.QuickAdd -> navController.navigate(Routes.quickAdd(link.initialText))
            WearLink.Schedule -> pagerState.scrollToPage(PAGE_SCHEDULE)
        }
        onLinkOpened()
    }
}
