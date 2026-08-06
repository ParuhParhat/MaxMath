package com.paruh.maxmath.ui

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

@Composable
fun MaxMathApp() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = "home") {
        composable("home") {
            HomeScreen(onNavigate = { route -> nav.navigate(route) })
        }
        composable("matrix") {
            MatrixScreen(onBack = { nav.popBackStack() })
        }
        composable("system") {
            SystemScreen(onBack = { nav.popBackStack() })
        }
        composable("polynomial") {
            PolynomialScreen(onBack = { nav.popBackStack() })
        }
        composable("vector") {
            VectorSpaceScreen(onBack = { nav.popBackStack() })
        }
        composable("quadratic") {
            QuadraticFormScreen(onBack = { nav.popBackStack() })
        }
        composable("calculus") {
            CalculusScreen(onBack = { nav.popBackStack() })
        }
        composable("plot") {
            PlotScreen(onBack = { nav.popBackStack() })
        }
    }
}
