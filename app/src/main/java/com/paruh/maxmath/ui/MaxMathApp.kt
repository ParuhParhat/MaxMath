package com.paruh.maxmath.ui

import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.paruh.maxmath.ui.screens.CalculusScreen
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
