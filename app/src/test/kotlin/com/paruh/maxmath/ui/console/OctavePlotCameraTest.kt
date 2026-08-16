package com.paruh.maxmath.ui.console

import com.paruh.maxmath.engine.OctaveAxes
import com.paruh.maxmath.ui.plot.gl.GlPlotKind
import org.junit.Assert.assertEquals
import org.junit.Test

class OctavePlotCameraTest {

    @Test
    fun bridgeCameraInitializesSurfaceRenderer() {
        val state = octaveGlViewState(
            OctaveAxes(azimuth = 45.0, elevation = 30.0),
            GlPlotKind.SURFACE,
        )

        assertEquals(GlPlotKind.SURFACE, state.kind)
        assertEquals(45f, state.azimuthDeg, 0f)
        assertEquals(30f, state.elevationDeg, 0f)
    }
}
