package com.paruh.maxmath.ui.console

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class PlotDataMeshTest {

    @Test
    fun `surface preserves full meshgrid x and y coordinates`() {
        val mesh = PlotDataMesh.surface(
            xs = doubleArrayOf(-1.0, 1.0, -1.0, 1.0, -1.0, 1.0),
            ys = doubleArrayOf(-2.0, -2.0, 0.0, 0.0, 2.0, 2.0),
            z = doubleArrayOf(0.0, 1.0, 2.0, 3.0, 4.0, 5.0),
            rows = 3,
            cols = 2,
        )

        assertNotNull(mesh)
        assertArrayEquals(
            floatArrayOf(
                -1f, -2f, 0f,
                1f, -2f, 1f,
                -1f, 0f, 2f,
                1f, 0f, 3f,
                -1f, 2f, 4f,
                1f, 2f, 5f,
            ),
            mesh!!.positions,
            0f,
        )
    }

    @Test
    fun `surface still accepts compact coordinate vectors`() {
        val mesh = PlotDataMesh.surface(
            xs = doubleArrayOf(-1.0, 1.0),
            ys = doubleArrayOf(-2.0, 0.0, 2.0),
            z = doubleArrayOf(0.0, 1.0, 2.0, 3.0, 4.0, 5.0),
            rows = 3,
            cols = 2,
        )

        assertNotNull(mesh)
        assertArrayEquals(
            floatArrayOf(
                -1f, -2f, 0f,
                1f, -2f, 1f,
                -1f, 0f, 2f,
                1f, 0f, 3f,
                -1f, 2f, 4f,
                1f, 2f, 5f,
            ),
            mesh!!.positions,
            0f,
        )
    }

    @Test
    fun `contour interpolation preserves full meshgrid y rows`() {
        val mesh = PlotDataMesh.contour(
            xs = doubleArrayOf(-1.0, 1.0, -1.0, 1.0, -1.0, 1.0),
            ys = doubleArrayOf(-2.0, -2.0, 0.0, 0.0, 2.0, 2.0),
            z = doubleArrayOf(-1.0, 1.0, -1.0, 1.0, -1.0, 1.0),
            rows = 3,
            cols = 2,
            levelCount = 1,
        )

        assertNotNull(mesh)
        assertArrayEquals(
            floatArrayOf(0f, -2f, 0f, 0f, 0f, 0f, 0f, 2f),
            mesh!!.contourLines,
            1e-6f,
        )
    }
}
