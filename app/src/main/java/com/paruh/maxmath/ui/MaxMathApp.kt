package com.paruh.maxmath.ui

import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import com.paruh.maxmath.ui.screens.CalculusScreen
import com.paruh.maxmath.ui.console.ConsoleScreen
import com.paruh.maxmath.ui.console.ConsoleViewModel
import com.paruh.maxmath.ui.console.OctavePlotScreen
import com.paruh.maxmath.ui.console.VariableDetailScreen
import com.paruh.maxmath.engine.OctaveClient
import com.paruh.maxmath.ui.screens.HomeScreen
import com.paruh.maxmath.ui.screens.MatrixScreen
import com.paruh.maxmath.ui.screens.PlotScreen
import com.paruh.maxmath.ui.screens.PolynomialScreen
import com.paruh.maxmath.ui.screens.QuadraticFormScreen
import com.paruh.maxmath.ui.screens.SystemScreen
import com.paruh.maxmath.ui.screens.VectorSpaceScreen

/** 路由常量：首页的模块表和这里的 NavHost 都引用它，避免两处字符串写岔。 */
object Routes {
    const val HOME = "home"
    const val MATRIX = "matrix"
    const val SYSTEM = "system"
    const val POLYNOMIAL = "polynomial"
    const val VECTOR = "vector"
    const val QUADRATIC = "quadratic"
    const val CALCULUS = "calculus"
    const val PLOT = "plot"
    const val CONSOLE = "console"
    const val CONSOLE_HOME = "console/home"
    const val CONSOLE_VARIABLE = "console/variable"
    const val CONSOLE_PLOT = "console/plot"
}

private const val NAV_DURATION_MS = 280

@Composable
fun MaxMathApp() {
    val nav = rememberNavController()
    NavHost(
        navController = nav,
        startDestination = Routes.HOME,
        // 前进向左推、返回向右推：给「首页 → 模块」这层关系一个方向感，
        // 原先是默认淡入淡出，看不出层级。
        enterTransition = {
            slideIntoContainer(SlideDirection.Start, tween(NAV_DURATION_MS)) +
                fadeIn(tween(NAV_DURATION_MS))
        },
        exitTransition = {
            slideOutOfContainer(SlideDirection.Start, tween(NAV_DURATION_MS)) +
                fadeOut(tween(NAV_DURATION_MS))
        },
        popEnterTransition = {
            slideIntoContainer(SlideDirection.End, tween(NAV_DURATION_MS)) +
                fadeIn(tween(NAV_DURATION_MS))
        },
        popExitTransition = {
            slideOutOfContainer(SlideDirection.End, tween(NAV_DURATION_MS)) +
                fadeOut(tween(NAV_DURATION_MS))
        },
    ) {
        composable(Routes.HOME) {
            HomeScreen(onNavigate = { route -> nav.navigate(route) })
        }
        navigation(startDestination = Routes.CONSOLE_HOME, route = Routes.CONSOLE) {
            composable(Routes.CONSOLE_HOME) { entry ->
                val parent = remember(entry) { nav.getBackStackEntry(Routes.CONSOLE) }
                val vm = sharedConsoleViewModel(parent)
                ConsoleScreen(
                    onBack = { nav.popBackStack() },
                    onOpenVariable = {
                        nav.navigate(Routes.CONSOLE_VARIABLE) { launchSingleTop = true }
                    },
                    onOpenPlot = {
                        nav.navigate(Routes.CONSOLE_PLOT) { launchSingleTop = true }
                    },
                    viewModelOverride = vm,
                )
            }
            composable(Routes.CONSOLE_VARIABLE) { entry ->
                val parent = remember(entry) { nav.getBackStackEntry(Routes.CONSOLE) }
                val vm = sharedConsoleViewModel(parent)
                val state by vm.state.collectAsState()
                VariableDetailScreen(state, vm, onBack = { nav.popBackStack() })
            }
            composable(Routes.CONSOLE_PLOT) { entry ->
                val parent = remember(entry) { nav.getBackStackEntry(Routes.CONSOLE) }
                val vm = sharedConsoleViewModel(parent)
                val state by vm.state.collectAsState()
                OctavePlotScreen(state, onBack = { nav.popBackStack() })
            }
        }
        composable(Routes.MATRIX) {
            MatrixScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.SYSTEM) {
            SystemScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.POLYNOMIAL) {
            PolynomialScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.VECTOR) {
            VectorSpaceScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.QUADRATIC) {
            QuadraticFormScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.CALCULUS) {
            CalculusScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.PLOT) {
            PlotScreen(onBack = { nav.popBackStack() })
        }
    }
}

@Composable
private fun sharedConsoleViewModel(owner: NavBackStackEntry): ConsoleViewModel {
    val context = LocalContext.current.applicationContext
    return viewModel(
        viewModelStoreOwner = owner,
        factory = viewModelFactory {
            initializer { ConsoleViewModel(OctaveClient(context)) }
        },
    )
}
