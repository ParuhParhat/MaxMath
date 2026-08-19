package com.paruh.maxmath.ui.icons

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgIconSourceTest {

    private val uiIconFiles = listOf(
        "ic_module_console_24.svg",
        "ic_module_matrix_24.svg",
        "ic_module_equations_24.svg",
        "ic_module_polynomial_24.svg",
        "ic_module_vector_24.svg",
        "ic_module_quadratic_24.svg",
        "ic_module_calculus_24.svg",
        "ic_module_plot_24.svg",
        "ic_navigation_back_24.svg",
        "ic_navigation_language_24.svg",
        "ic_action_add_24.svg",
        "ic_action_remove_24.svg",
        "ic_action_compute_24.svg",
        "ic_action_run_24.svg",
        "ic_action_stop_24.svg",
        "ic_action_copy_24.svg",
        "ic_action_view_plot_24.svg",
        "ic_action_refresh_24.svg",
        "ic_action_delete_24.svg",
        "ic_action_clear_all_24.svg",
        "ic_action_import_24.svg",
        "ic_action_export_24.svg",
        "ic_action_new_script_24.svg",
        "ic_action_save_image_24.svg",
        "ic_action_history_previous_24.svg",
        "ic_action_history_next_24.svg",
        "ic_action_regenerate_24.svg",
        "ic_action_retry_24.svg",
        "ic_status_warning_24.svg",
        "ic_status_expand_24.svg",
        "ic_status_collapse_24.svg",
        "ic_status_check_24.svg",
        "ic_status_success_24.svg",
    )

    @Test
    fun sourceCatalogContainsEveryComposeIconAndLauncherMark() {
        val directory = iconDirectory()
        val actual = directory.listFiles { file -> file.extension == "svg" }
            .orEmpty()
            .map { it.name }
            .sorted()
        val expected = (uiIconFiles + "ic_launcher_mark_108.svg").sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun uiSourcesUseTheReferenceSvgContract() {
        val directory = iconDirectory()
        uiIconFiles.forEach { name ->
            val svg = directory.resolve(name).readText()
            assertTrue("$name width", svg.contains("width=\"24\""))
            assertTrue("$name height", svg.contains("height=\"24\""))
            assertTrue("$name viewBox", svg.contains("viewBox=\"0 0 24 24\""))
            assertTrue("$name currentColor", svg.contains("currentColor"))
            assertTrue("$name aria-hidden", svg.contains("aria-hidden=\"true\""))
            assertFalse("$name must not hard-code colors", Regex("#[0-9A-Fa-f]{3,8}").containsMatchIn(svg))
        }
    }

    private fun iconDirectory(): File {
        val root = generateSequence(File(requireNotNull(System.getProperty("user.dir"))).absoluteFile) { it.parentFile }
            .first { it.resolve("settings.gradle.kts").isFile }
        return root.resolve("design-artifacts/claude-style-icons/svg").also {
            assertTrue("Missing SVG icon directory: $it", it.isDirectory)
        }
    }
}
