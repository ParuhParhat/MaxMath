package com.paruh.maxmath.ui.plot.gl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class Mat4Test {

    private fun transformPoint(m: Mat4, x: Float, y: Float, z: Float): FloatArray {
        val v = floatArrayOf(x, y, z, 1f)
        val out = FloatArray(4)
        for (r in 0 until 4) {
            out[r] = m.m[0 * 4 + r] * v[0] + m.m[1 * 4 + r] * v[1] +
                m.m[2 * 4 + r] * v[2] + m.m[3 * 4 + r] * v[3]
        }
        return out
    }

    @Test
    fun `translation moves points`() {
        val t = Mat4.translation(3f, -2f, 1f)
        val p = transformPoint(t, 1f, 1f, 1f)
        assertEquals(4f, p[0], 1e-5f)
        assertEquals(-1f, p[1], 1e-5f)
        assertEquals(2f, p[2], 1e-5f)
    }

    @Test
    fun `rotation y is counterclockwise around y`() {
        val r = Mat4.rotationY(PI.toFloat() / 2f)
        val p = transformPoint(r, 1f, 0f, 0f)
        assertEquals(0f, p[0], 1e-5f)
        assertEquals(0f, p[1], 1e-5f)
        assertEquals(-1f, p[2], 1e-5f)
    }

    @Test
    fun `multiply applies second matrix first`() {
        val m = Mat4.identity().translate(1f, 0f, 0f).rotateY(PI.toFloat())
        val p = transformPoint(m, 1f, 0f, 0f)
        // 先旋转 180° 到 (-1,0,0)，再平移 (1,0,0) → (0,0,0)
        assertEquals(0f, p[0], 1e-5f)
        assertEquals(0f, p[1], 1e-5f)
        assertEquals(0f, p[2], 1e-5f)
    }

    @Test
    fun `ortho maps range to clip space`() {
        val o = Mat4.ortho(-2f, 2f, -1f, 1f, 0f, 10f)
        val near = transformPoint(o, -2f, 1f, 0f)
        val far = transformPoint(o, 2f, -1f, 10f)
        assertTrue(near[0] <= -0.999f && near[1] >= 0.999f)
        assertTrue(far[0] >= 0.999f && far[1] <= -0.999f)
    }

    @Test
    fun `lookAt places camera on z axis`() {
        val v = Mat4.lookAt(0f, 0f, 5f, 0f, 0f, 0f, 0f, 1f, 0f)
        val p = transformPoint(v, 0f, 0f, 0f)
        assertEquals(0f, p[0], 1e-5f)
        assertEquals(0f, p[1], 1e-5f)
        assertEquals(-5f, p[2], 1e-5f)
    }

    private fun transformNormal(m: FloatArray, x: Float, y: Float, z: Float): FloatArray {
        val out = FloatArray(3)
        for (r in 0 until 3) {
            out[r] = m[0 * 3 + r] * x + m[1 * 3 + r] * y + m[2 * 3 + r] * z
        }
        return out
    }

    @Test
    fun `normal matrix inverts non uniform scale for rotated plane`() {
        // 平面 x=1：法线 (1,0,0)；先按 x 放大 2 倍，再绕 y 转 90° 后平面为 z=-2，
        // 法线应垂直于该平面（方向符号取决于网格绕序，这里只验证方向）。
        val rot = Mat4.rotationY(PI.toFloat() / 2f)
        val n = Mat4.normalMatrix(rot, 0.5f, 1f, 1f)
        val p = transformNormal(n, 1f, 0f, 0f)
        assertEquals(0f, p[0], 1e-5f)
        assertEquals(0f, p[1], 1e-5f)
        assertTrue(abs(p[2]) > 0.1f)
    }
}
