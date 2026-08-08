package com.paruh.maxmath.ui.plot.gl

import org.junit.Assert.assertArrayEquals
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

    /**
     * [Mat4.translate] 与 [Mat4.scale] 是原地改列实现的，不再构造矩阵去乘。
     * 上面几个用例全都作用在单位矩阵上——列号写错在那里看不出来，
     * 所以这里拿一个非单位的基底，对着「构造矩阵再通用相乘」逐位比。
     */
    @Test
    fun `in place translate and scale match building the matrix and multiplying`() {
        fun base() = Mat4.identity().rotateY(0.7f).rotateX(-0.4f)

        val inPlace = base().translate(1.5f, -2f, 0.25f).scale(0.5f, 2f, 3f)
        val viaMultiply = base()
            .multiply(Mat4.translation(1.5f, -2f, 0.25f))
            .multiply(Mat4.scaling(0.5f, 2f, 3f))

        for (i in 0 until 16) {
            assertEquals("m[$i]", viaMultiply.m[i], inPlace.m[i], 0f)
        }
    }

    @Test
    fun `translate and scale apply before a rotated base`() {
        // 先平移再绕 Y 转 90°：(0,0,0) → (1,0,0) → (0,0,-1)
        val t = Mat4.identity().rotateY(PI.toFloat() / 2f).translate(1f, 0f, 0f)
        val origin = transformPoint(t, 0f, 0f, 0f)
        assertEquals(0f, origin[0], 1e-5f)
        assertEquals(0f, origin[1], 1e-5f)
        assertEquals(-1f, origin[2], 1e-5f)

        // 各轴缩放系数不同：列号搞混会立刻串味。
        val s = Mat4.identity().rotateY(PI.toFloat() / 2f).scale(2f, 3f, 4f)
        val alongX = transformPoint(s, 1f, 0f, 0f)
        assertEquals(0f, alongX[0], 1e-5f)
        assertEquals(0f, alongX[1], 1e-5f)
        assertEquals(-2f, alongX[2], 1e-5f)
        val alongY = transformPoint(s, 0f, 1f, 0f)
        assertEquals(0f, alongY[0], 1e-5f)
        assertEquals(3f, alongY[1], 1e-5f)
        assertEquals(0f, alongY[2], 1e-5f)
        val alongZ = transformPoint(s, 0f, 0f, 1f)
        assertEquals(4f, alongZ[0], 1e-5f)
        assertEquals(0f, alongZ[1], 1e-5f)
        assertEquals(0f, alongZ[2], 1e-5f)
    }

    /** 原地构造器与分配版本是同一份公式：后者只是前者的封装。 */
    @Test
    fun `in place builders overwrite every entry`() {
        val reused = Mat4.identity().translate(9f, 9f, 9f).scale(7f)
        assertArrayEquals(Mat4.rotationY(1.2f).m, reused.setRotationY(1.2f).m, 0f)
        assertArrayEquals(Mat4.rotationX(-0.3f).m, reused.setRotationX(-0.3f).m, 0f)
        assertArrayEquals(Mat4.rotationZ(2.5f).m, reused.setRotationZ(2.5f).m, 0f)
        assertArrayEquals(Mat4.identity().m, reused.setIdentity().m, 0f)
        assertArrayEquals(Mat4.translation(1f, 2f, 3f).m, reused.setTranslation(1f, 2f, 3f).m, 0f)
        assertArrayEquals(Mat4.scaling(1f, 2f, 3f).m, reused.setScaling(1f, 2f, 3f).m, 0f)
        assertArrayEquals(
            Mat4.perspective(0.8f, 1.5f, 0.1f, 100f).m,
            reused.setPerspective(0.8f, 1.5f, 0.1f, 100f).m,
            0f,
        )
        assertArrayEquals(
            Mat4.ortho(-2f, 2f, -1f, 1f, -1f, 1f).m,
            reused.setOrtho(-2f, 2f, -1f, 1f, -1f, 1f).m,
            0f,
        )
        assertArrayEquals(
            Mat4.lookAt(0f, 0f, 4f, 0f, 0f, 0f, 0f, 1f, 0f).m,
            reused.setLookAt(0f, 0f, 4f, 0f, 0f, 0f, 0f, 1f, 0f).m,
            0f,
        )
    }

    @Test
    fun `multiply reuses its scratch across calls`() {
        // 暂存区是实例字段，连乘与自乘都必须仍然正确。
        val a = Mat4.identity().rotateY(0.5f)
        val squared = Mat4.identity().rotateY(0.5f).multiply(a)
        assertArrayEquals(Mat4.rotationY(1.0f).m, squared.m, 1e-6f)

        val self = Mat4.identity().rotateY(0.5f)
        self.multiply(self)
        assertArrayEquals(Mat4.rotationY(1.0f).m, self.m, 1e-6f)
    }

    @Test
    fun `normal matrix into writes the same values`() {
        val rot = Mat4.rotationY(0.9f)
        val dest = FloatArray(9) { -1f }
        assertArrayEquals(
            Mat4.normalMatrix(rot, 0.5f, 2f, 3f),
            Mat4.normalMatrixInto(dest, rot, 0.5f, 2f, 3f),
            0f,
        )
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
