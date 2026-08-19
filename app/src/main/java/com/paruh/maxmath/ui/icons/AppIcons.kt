package com.paruh.maxmath.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * MaxMath's compact, monochrome icon language.
 *
 * Every icon uses the same 24 x 24 canvas, rounded 1.75-unit strokes, and a
 * generous optical safe area. Neutral geometry keeps the set crisp and
 * consistent at Material icon sizes.
 */
object AppIcons {

    object Module {
        val Console: ImageVector by lazy {
            icon(
                name = "AppModuleConsole",
                paths = listOf(
                    "M7,4 H17 A3,3 0 0,1 20,7 V17 A3,3 0 0,1 17,20 H7 " +
                        "A3,3 0 0,1 4,17 V7 A3,3 0 0,1 7,4 Z",
                    "M7.5,9 L11,12 L7.5,15",
                    "M13.5,15 H17",
                ),
            )
        }

        val Matrix: ImageVector by lazy {
            icon(
                name = "AppModuleMatrix",
                paths = listOf(
                    "M7,4 H4 V20 H7",
                    "M17,4 H20 V20 H17",
                    "M9,8 H9.01 M15,8 H15.01 M9,16 H9.01 M15,16 H15.01",
                ),
            )
        }

        val Equations: ImageVector by lazy {
            icon(
                name = "AppModuleEquations",
                paths = listOf(
                    "M8,4 H7 C5.9,4 5.5,4.7 5.5,5.8 V9 C5.5,10.2 4.8,11 3.5,12 " +
                        "C4.8,13 5.5,13.8 5.5,15 V18.2 C5.5,19.3 5.9,20 7,20 H8",
                    "M11,7 H19 M11,9 H19",
                    "M11,15 H19 M11,17 H19",
                ),
            )
        }

        val Polynomial: ImageVector by lazy {
            icon(
                name = "AppModulePolynomial",
                paths = listOf(
                    "M4,19 H20",
                    "M4,15 C7,6 10,6 12,12 C14,18 17,18 20,7",
                ),
            )
        }

        val Vector: ImageVector by lazy {
            icon(
                name = "AppModuleVector",
                paths = listOf(
                    "M5,19 L19,5",
                    "M12,5 H19 V12",
                    "M5,19 H11",
                    "M5,19 V13",
                ),
            )
        }

        val Quadratic: ImageVector by lazy {
            icon(
                name = "AppModuleQuadratic",
                paths = listOf(
                    "M4,18 H20",
                    "M7,20 V4",
                    "M4,7 C7,20 15,20 20,7",
                ),
            )
        }

        val Calculus: ImageVector by lazy {
            icon(
                name = "AppModuleCalculus",
                paths = listOf(
                    "M15,4 C11.5,3 10.5,5 10,8 L8,17 C7.5,20 5.5,21 3.5,19",
                    "M18,10 V18 M18,16 C16.5,18.5 14,17.5 14,15.5 C14,13.5 16.5,12.5 18,14",
                ),
            )
        }

        val Plot: ImageVector by lazy {
            icon(
                name = "AppModulePlot",
                paths = listOf(
                    "M4,4 V20 H20",
                    "M6,16 C8,15 9.5,10 12,11.5 S15,17 19,7",
                ),
            )
        }

        val all: List<ImageVector>
            get() = listOf(Console, Matrix, Equations, Polynomial, Vector, Quadratic, Calculus, Plot)
    }

    object Navigation {
        val Back: ImageVector by lazy {
            icon(
                name = "AppNavigationBack",
                paths = listOf(
                    "M20,12 H5",
                    "M11,18 L5,12 L11,6",
                ),
                autoMirror = true,
            )
        }

        val Language: ImageVector by lazy {
            icon(
                name = "AppNavigationLanguage",
                paths = listOf(
                    "M12,3 A9,9 0 1,1 12,21 A9,9 0 1,1 12,3 Z",
                    "M12,3 C8.5,6.5 8.5,17.5 12,21",
                    "M12,3 C15.5,6.5 15.5,17.5 12,21",
                    "M3.5,12 H20.5",
                ),
            )
        }
    }

    object Action {
        val Add: ImageVector by lazy {
            icon("AppActionAdd", listOf("M12,5 V19", "M5,12 H19"))
        }

        val Remove: ImageVector by lazy {
            icon("AppActionRemove", listOf("M5,12 H19"))
        }

        val Compute: ImageVector by lazy {
            icon(
                name = "AppActionCompute",
                paths = listOf(
                    "M6.5,3.5 H17.5 A2.5,2.5 0 0,1 20,6 V18 A2.5,2.5 0 0,1 17.5,20.5 " +
                        "H6.5 A2.5,2.5 0 0,1 4,18 V6 A2.5,2.5 0 0,1 6.5,3.5 Z",
                    "M8,8 H16",
                    "M8,15 H10.5 M15.5,12.5 V17.5 M13,15 H18",
                ),
            )
        }

        val Run: ImageVector by lazy {
            icon(
                name = "AppActionRun",
                paths = emptyList(),
                filledPaths = listOf(
                    "M9.4,5.4 C8.8,5.05 8,5.48 8,6.2 V17.8 C8,18.52 8.8,18.95 9.4,18.6 " +
                        "L18.4,13.2 C19.2,12.72 19.2,11.28 18.4,10.8 Z",
                ),
            )
        }

        val Stop: ImageVector by lazy {
            icon(
                name = "AppActionStop",
                paths = emptyList(),
                filledPaths = listOf(
                    "M9,7 H15 A2,2 0 0,1 17,9 V15 A2,2 0 0,1 15,17 H9 " +
                        "A2,2 0 0,1 7,15 V9 A2,2 0 0,1 9,7 Z",
                ),
            )
        }

        val Copy: ImageVector by lazy {
            icon(
                name = "AppActionCopy",
                paths = listOf(
                    "M10.5,8 H17.5 A2.5,2.5 0 0,1 20,10.5 V17.5 A2.5,2.5 0 0,1 17.5,20 " +
                        "H10.5 A2.5,2.5 0 0,1 8,17.5 V10.5 A2.5,2.5 0 0,1 10.5,8 Z",
                    "M16,8 V6.5 A2.5,2.5 0 0,0 13.5,4 H6.5 A2.5,2.5 0 0,0 4,6.5 " +
                        "V13.5 A2.5,2.5 0 0,0 6.5,16 H8",
                ),
            )
        }

        val ViewPlot: ImageVector by lazy {
            icon(
                name = "AppActionViewPlot",
                paths = listOf(
                    "M3,12 C5.2,8.5 8.2,6.5 12,6.5 C15.8,6.5 18.8,8.5 21,12 " +
                        "C18.8,15.5 15.8,17.5 12,17.5 C8.2,17.5 5.2,15.5 3,12 Z",
                    "M8.5,13.5 L11,10.5 L13,13 L15.5,10",
                ),
            )
        }

        val Refresh: ImageVector by lazy {
            icon(
                name = "AppActionRefresh",
                paths = listOf(
                    "M20,5 V11 H14",
                    "M19.2,10 A7.8,7.8 0 1,0 19.6,15",
                ),
            )
        }

        val Delete: ImageVector by lazy {
            icon(
                name = "AppActionDelete",
                paths = listOf(
                    "M4,7 H20",
                    "M9,7 V4 H15 V7",
                    "M6.5,7 L7.3,20 H16.7 L17.5,7",
                    "M10,11 V16 M14,11 V16",
                ),
            )
        }

        val ClearAll: ImageVector by lazy {
            icon(
                name = "AppActionClearAll",
                paths = listOf(
                    "M5.2,14.8 L13.5,6.5 A2,2 0 0,1 16.3,6.5 L19.5,9.7 A2,2 0 0,1 19.5,12.5 " +
                        "L12.8,19.2 H7 A2,2 0 0,1 5.6,18.6 L4.6,17.6 A2,2 0 0,1 5.2,14.8 Z",
                    "M9.5,19.2 L17.7,11 M15.5,19.2 H20",
                ),
            )
        }

        val Import: ImageVector by lazy {
            icon(
                name = "AppActionImport",
                paths = listOf(
                    "M12,4 V16",
                    "M7.5,11.5 L12,16 L16.5,11.5",
                    "M5,19.5 H19",
                ),
            )
        }

        val Export: ImageVector by lazy {
            icon(
                name = "AppActionExport",
                paths = listOf(
                    "M12,16 V4 M7.5,8.5 L12,4 L16.5,8.5",
                    "M7,12 H5.5 A1.5,1.5 0 0,0 4,13.5 V19 A1.5,1.5 0 0,0 5.5,20.5 " +
                        "H18.5 A1.5,1.5 0 0,0 20,19 V13.5 A1.5,1.5 0 0,0 18.5,12 H17",
                ),
            )
        }

        val NewScript: ImageVector by lazy {
            icon(
                name = "AppActionNewScript",
                paths = listOf(
                    "M6,3.5 H14 L19,8.5 V20.5 H6 Z",
                    "M14,3.5 V8.5 H19",
                    "M12.5,11.5 V17.5 M9.5,14.5 H15.5",
                ),
            )
        }

        val SaveImage: ImageVector by lazy {
            icon(
                name = "AppActionSaveImage",
                paths = listOf(
                    "M6.5,4 H17.5 A3,3 0 0,1 20.5,7 V17 A3,3 0 0,1 17.5,20 H6.5 " +
                        "A3,3 0 0,1 3.5,17 V7 A3,3 0 0,1 6.5,4 Z",
                    "M12,7 V15 M8.5,11.5 L12,15 L15.5,11.5 M8,18 H16",
                ),
            )
        }

        val HistoryPrevious: ImageVector by lazy {
            icon(
                name = "AppActionHistoryPrevious",
                paths = listOf(
                    "M12,20 V7",
                    "M6.5,12.5 L12,7 L17.5,12.5",
                ),
            )
        }

        val HistoryNext: ImageVector by lazy {
            icon(
                name = "AppActionHistoryNext",
                paths = listOf(
                    "M12,4 V17",
                    "M6.5,11.5 L12,17 L17.5,11.5",
                ),
            )
        }

        val Regenerate: ImageVector by lazy {
            icon(
                name = "AppActionRegenerate",
                paths = listOf(
                    "M20,7 V12 H15 M4,17 V12 H9",
                    "M6.1,8 A7.5,7.5 0 0,1 19.2,12 M4.8,12 A7.5,7.5 0 0,0 17.9,16",
                ),
            )
        }

        val Retry: ImageVector by lazy {
            icon(
                name = "AppActionRetry",
                paths = listOf(
                    "M20,7 V12 H15",
                    "M19.2,12 A7.5,7.5 0 1,0 18,16.1",
                ),
            )
        }
    }

    object Status {
        val Warning: ImageVector by lazy {
            icon(
                name = "AppStatusWarning",
                paths = listOf(
                    "M12,3.5 A8.5,8.5 0 1,1 12,20.5 A8.5,8.5 0 1,1 12,3.5 Z",
                    "M12,7.5 V13 M12,16.5 H12.01",
                ),
            )
        }

        val Expand: ImageVector by lazy {
            icon("AppStatusExpand", listOf("M6,9 L12,15 L18,9"))
        }

        val Collapse: ImageVector by lazy {
            icon("AppStatusCollapse", listOf("M6,15 L12,9 L18,15"))
        }

        val Check: ImageVector by lazy {
            icon(
                name = "AppStatusCheck",
                paths = listOf("M6,12.5 L10.5,17 L18.5,8"),
            )
        }

        val Success: ImageVector by lazy {
            icon(
                name = "AppStatusSuccess",
                paths = listOf(
                    "M12,3.5 A8.5,8.5 0 1,1 12,20.5 A8.5,8.5 0 1,1 12,3.5 Z",
                    "M8,12.2 L10.7,15 L16.5,9",
                ),
            )
        }
    }

    val all: List<ImageVector>
        get() = Module.all + listOf(
            Navigation.Back,
            Navigation.Language,
            Action.Add,
            Action.Remove,
            Action.Compute,
            Action.Run,
            Action.Stop,
            Action.Copy,
            Action.ViewPlot,
            Action.Refresh,
            Action.Delete,
            Action.ClearAll,
            Action.Import,
            Action.Export,
            Action.NewScript,
            Action.SaveImage,
            Action.HistoryPrevious,
            Action.HistoryNext,
            Action.Regenerate,
            Action.Retry,
            Status.Warning,
            Status.Expand,
            Status.Collapse,
            Status.Check,
            Status.Success,
        )

    private fun icon(
        name: String,
        paths: List<String>,
        filledPaths: List<String> = emptyList(),
        autoMirror: Boolean = false,
    ): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = autoMirror,
        )
        paths.forEach { path ->
            builder.addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        filledPaths.forEach { path ->
            builder.addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                fill = SolidColor(Color.Black),
            )
        }
        return builder.build()
    }
}
