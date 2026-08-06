package com.paruh.maxmath.ui.plot.gl

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * 最小 4x4 列主序矩阵（OpenGL 约定），仅实现渲染器所需操作。
 * 纯 Kotlin 实现以便在 JVM 上单测，不依赖 android.opengl.Matrix。
 */
class Mat4 private constructor(
    val m: FloatArray = FloatArray(16),
) {

    fun set(other: Mat4): Mat4 {
        other.m.copyInto(m)
        return this
    }

    /** this = this * other，先应用 other 再应用 this。 */
    fun multiply(other: Mat4): Mat4 {
        val a = m
        val b = other.m
        val out = FloatArray(16)
        for (c in 0 until 4) {
            for (r in 0 until 4) {
                var v = 0f
                for (k in 0 until 4) {
                    v += a[k * 4 + r] * b[c * 4 + k]
                }
                out[c * 4 + r] = v
            }
        }
        out.copyInto(m)
        return this
    }

    fun translate(x: Float, y: Float, z: Float): Mat4 = multiply(translation(x, y, z))

    fun rotateX(radians: Float): Mat4 = multiply(rotationX(radians))

    fun rotateY(radians: Float): Mat4 = multiply(rotationY(radians))

    fun scale(s: Float): Mat4 = multiply(scaling(s))

    fun scale(x: Float, y: Float, z: Float): Mat4 = multiply(scaling(x, y, z))

    companion object {

        /**
         * 法线矩阵（3x3 列主序）：模型变换 M = R * S（仅旋转与各轴缩放）时，
         * 法线应使用 M^(-T) = R * S^(-1)。[scaleX]/[scaleY]/[scaleZ] 即 S^(-1)
         * 的对角元；调用方在归一化缩放（2/ex、2/ey、2/ez）时传 ex/2、ey/2、ez/2。
         */
        fun normalMatrix(
            rot: Mat4,
            scaleX: Float,
            scaleY: Float,
            scaleZ: Float,
        ): FloatArray = floatArrayOf(
            rot.m[0] * scaleX, rot.m[1] * scaleX, rot.m[2] * scaleX,
            rot.m[4] * scaleY, rot.m[5] * scaleY, rot.m[6] * scaleY,
            rot.m[8] * scaleZ, rot.m[9] * scaleZ, rot.m[10] * scaleZ,
        )

        fun identity(): Mat4 = Mat4().also {
            it.m[0] = 1f
            it.m[5] = 1f
            it.m[10] = 1f
            it.m[15] = 1f
        }

        fun translation(x: Float, y: Float, z: Float): Mat4 = identity().also {
            it.m[12] = x
            it.m[13] = y
            it.m[14] = z
        }

        fun scaling(s: Float): Mat4 = identity().also {
            it.m[0] = s
            it.m[5] = s
            it.m[10] = s
        }

        fun scaling(x: Float, y: Float, z: Float): Mat4 = identity().also {
            it.m[0] = x
            it.m[5] = y
            it.m[10] = z
        }

        fun rotationX(radians: Float): Mat4 {
            val c = cos(radians)
            val s = sin(radians)
            return Mat4(floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, c, s, 0f,
                0f, -s, c, 0f,
                0f, 0f, 0f, 1f,
            ))
        }

        fun rotationY(radians: Float): Mat4 {
            val c = cos(radians)
            val s = sin(radians)
            return Mat4(floatArrayOf(
                c, 0f, -s, 0f,
                0f, 1f, 0f, 0f,
                s, 0f, c, 0f,
                0f, 0f, 0f, 1f,
            ))
        }

        fun rotationZ(radians: Float): Mat4 {
            val c = cos(radians)
            val s = sin(radians)
            return Mat4(floatArrayOf(
                c, s, 0f, 0f,
                -s, c, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 0f, 0f, 1f,
            ))
        }

        /** 透视投影：fovy 弧度、宽高比、近/远平面。 */
        fun perspective(fovy: Float, aspect: Float, near: Float, far: Float): Mat4 {
            val f = 1f / tan(fovy / 2f)
            val range = near - far
            return Mat4(floatArrayOf(
                f / aspect, 0f, 0f, 0f,
                0f, f, 0f, 0f,
                0f, 0f, (far + near) / range, -1f,
                0f, 0f, 2f * far * near / range, 0f,
            ))
        }

        /** 正交投影：left/right/bottom/top 为近平面的左右上下，near/far 为深度。 */
        fun ortho(
            left: Float,
            right: Float,
            bottom: Float,
            top: Float,
            near: Float,
            far: Float,
        ): Mat4 {
            val rl = right - left
            val tb = top - bottom
            val fn = far - near
            return Mat4(floatArrayOf(
                2f / rl, 0f, 0f, 0f,
                0f, 2f / tb, 0f, 0f,
                0f, 0f, -2f / fn, 0f,
                -(right + left) / rl, -(top + bottom) / tb, -(far + near) / fn, 1f,
            ))
        }

        /**
         * 视图矩阵：相机位于 eye，看向 center，up 为上方向。
         * 返回列主序 lookAt 矩阵（GL 约定）。
         */
        fun lookAt(
            eyeX: Float, eyeY: Float, eyeZ: Float,
            centerX: Float, centerY: Float, centerZ: Float,
            upX: Float, upY: Float, upZ: Float,
        ): Mat4 {
            var fX = centerX - eyeX
            var fY = centerY - eyeY
            var fZ = centerZ - eyeZ
            val fLen = length(fX, fY, fZ)
            fX /= fLen
            fY /= fLen
            fZ /= fLen

            var sX = fY * upZ - fZ * upY
            var sY = fZ * upX - fX * upZ
            var sZ = fX * upY - fY * upX
            val sLen = length(sX, sY, sZ)
            sX /= sLen
            sY /= sLen
            sZ /= sLen

            val uX = sY * fZ - sZ * fY
            val uY = sZ * fX - sX * fZ
            val uZ = sX * fY - sY * fX

            return Mat4(floatArrayOf(
                sX, uX, -fX, 0f,
                sY, uY, -fY, 0f,
                sZ, uZ, -fZ, 0f,
                -(sX * eyeX + sY * eyeY + sZ * eyeZ),
                -(uX * eyeX + uY * eyeY + uZ * eyeZ),
                fX * eyeX + fY * eyeY + fZ * eyeZ,
                1f,
            ))
        }

        private fun length(x: Float, y: Float, z: Float): Float {
            val len = kotlin.math.sqrt(x * x + y * y + z * z)
            return if (len == 0f) 1f else len
        }
    }
}
