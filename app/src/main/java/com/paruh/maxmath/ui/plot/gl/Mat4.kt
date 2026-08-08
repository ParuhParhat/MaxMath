package com.paruh.maxmath.ui.plot.gl

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * 最小 4x4 列主序矩阵（OpenGL 约定），仅实现渲染器所需操作。
 * 纯 Kotlin 实现以便在 JVM 上单测，不依赖 android.opengl.Matrix。
 *
 * 手势期间每帧都要重算一整套矩阵，所以这里的每个操作都是**原地**的：
 * [multiply] 复用实例自带的暂存数组，[translate]/[scale] 直接改对应的列而不是
 * 现造一个矩阵去乘。[Companion] 里带 `set` 前缀的构造器同样写进已有实例，
 * 分配版本（[rotationY]、[perspective] …）只是它们的一层薄封装，
 * 公式仍然只有一份。
 *
 * 与既有代码一样**不是线程安全的**：一个实例只应由一个线程使用
 * （渲染器的暂存矩阵归 GL 线程）。
 */
class Mat4 private constructor(
    val m: FloatArray = FloatArray(16),
) {

    /**
     * [multiply] 的暂存区。惰性分配：一次性矩阵（`rotationY(...)` 之类）
     * 不必为一个可能永远用不上的数组付钱，而渲染器长期持有的暂存矩阵
     * 只在第一帧分配一次。
     */
    private var product: FloatArray? = null

    fun set(other: Mat4): Mat4 {
        other.m.copyInto(m)
        return this
    }

    /** 单位矩阵，原地写入。 */
    fun setIdentity(): Mat4 {
        m.fill(0f)
        m[0] = 1f
        m[5] = 1f
        m[10] = 1f
        m[15] = 1f
        return this
    }

    /** this = this * other，先应用 other 再应用 this。 */
    fun multiply(other: Mat4): Mat4 {
        val a = m
        val b = other.m
        val out = product ?: FloatArray(16).also { product = it }
        for (c in 0 until 4) {
            for (r in 0 until 4) {
                var v = 0f
                for (k in 0 until 4) {
                    v += a[k * 4 + r] * b[c * 4 + k]
                }
                out[c * 4 + r] = v
            }
        }
        // 先算进 out 再拷回，所以 a.multiply(a) 这样的自乘也是对的。
        out.copyInto(m)
        return this
    }

    /**
     * this = this * T(x, y, z)。右乘平移只影响第 3 列，直接算这一列即可，
     * 不必构造一个平移矩阵再走一遍通用乘法。
     */
    fun translate(x: Float, y: Float, z: Float): Mat4 {
        for (r in 0 until 4) {
            m[12 + r] = m[r] * x + m[4 + r] * y + m[8 + r] * z + m[12 + r]
        }
        return this
    }

    fun rotateX(radians: Float): Mat4 = multiply(rotationX(radians))

    fun rotateY(radians: Float): Mat4 = multiply(rotationY(radians))

    fun scale(s: Float): Mat4 = scale(s, s, s)

    /** this = this * S(x, y, z)。右乘缩放只是给前三列各乘一个系数。 */
    fun scale(x: Float, y: Float, z: Float): Mat4 {
        for (r in 0 until 4) {
            m[r] *= x
            m[4 + r] *= y
            m[8 + r] *= z
        }
        return this
    }

    /** 绕 X 轴旋转，原地写入。 */
    fun setRotationX(radians: Float): Mat4 {
        val c = cos(radians)
        val s = sin(radians)
        m.fill(0f)
        m[0] = 1f
        m[5] = c
        m[6] = s
        m[9] = -s
        m[10] = c
        m[15] = 1f
        return this
    }

    /** 绕 Y 轴旋转，原地写入。 */
    fun setRotationY(radians: Float): Mat4 {
        val c = cos(radians)
        val s = sin(radians)
        m.fill(0f)
        m[0] = c
        m[2] = -s
        m[5] = 1f
        m[8] = s
        m[10] = c
        m[15] = 1f
        return this
    }

    /** 绕 Z 轴旋转，原地写入。 */
    fun setRotationZ(radians: Float): Mat4 {
        val c = cos(radians)
        val s = sin(radians)
        m.fill(0f)
        m[0] = c
        m[1] = s
        m[4] = -s
        m[5] = c
        m[10] = 1f
        m[15] = 1f
        return this
    }

    /** 平移矩阵，原地写入。 */
    fun setTranslation(x: Float, y: Float, z: Float): Mat4 {
        setIdentity()
        m[12] = x
        m[13] = y
        m[14] = z
        return this
    }

    /** 缩放矩阵，原地写入。 */
    fun setScaling(x: Float, y: Float, z: Float): Mat4 {
        m.fill(0f)
        m[0] = x
        m[5] = y
        m[10] = z
        m[15] = 1f
        return this
    }

    /** 透视投影，原地写入。参数含义见 [Companion.perspective]。 */
    fun setPerspective(fovy: Float, aspect: Float, near: Float, far: Float): Mat4 {
        val f = 1f / tan(fovy / 2f)
        val range = near - far
        m.fill(0f)
        m[0] = f / aspect
        m[5] = f
        m[10] = (far + near) / range
        m[11] = -1f
        m[14] = 2f * far * near / range
        return this
    }

    /** 正交投影，原地写入。参数含义见 [Companion.ortho]。 */
    fun setOrtho(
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
        m.fill(0f)
        m[0] = 2f / rl
        m[5] = 2f / tb
        m[10] = -2f / fn
        m[12] = -(right + left) / rl
        m[13] = -(top + bottom) / tb
        m[14] = -(far + near) / fn
        m[15] = 1f
        return this
    }

    /** 视图矩阵，原地写入。参数含义见 [Companion.lookAt]。 */
    fun setLookAt(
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

        m[0] = sX
        m[1] = uX
        m[2] = -fX
        m[3] = 0f
        m[4] = sY
        m[5] = uY
        m[6] = -fY
        m[7] = 0f
        m[8] = sZ
        m[9] = uZ
        m[10] = -fZ
        m[11] = 0f
        m[12] = -(sX * eyeX + sY * eyeY + sZ * eyeZ)
        m[13] = -(uX * eyeX + uY * eyeY + uZ * eyeZ)
        m[14] = fX * eyeX + fY * eyeY + fZ * eyeZ
        m[15] = 1f
        return this
    }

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
        ): FloatArray = normalMatrixInto(FloatArray(9), rot, scaleX, scaleY, scaleZ)

        /** [normalMatrix] 的原地版本，供逐帧复用同一个 [dest]。 */
        fun normalMatrixInto(
            dest: FloatArray,
            rot: Mat4,
            scaleX: Float,
            scaleY: Float,
            scaleZ: Float,
        ): FloatArray {
            val r = rot.m
            dest[0] = r[0] * scaleX
            dest[1] = r[1] * scaleX
            dest[2] = r[2] * scaleX
            dest[3] = r[4] * scaleY
            dest[4] = r[5] * scaleY
            dest[5] = r[6] * scaleY
            dest[6] = r[8] * scaleZ
            dest[7] = r[9] * scaleZ
            dest[8] = r[10] * scaleZ
            return dest
        }

        fun identity(): Mat4 = Mat4().setIdentity()

        fun translation(x: Float, y: Float, z: Float): Mat4 = Mat4().setTranslation(x, y, z)

        fun scaling(s: Float): Mat4 = Mat4().setScaling(s, s, s)

        fun scaling(x: Float, y: Float, z: Float): Mat4 = Mat4().setScaling(x, y, z)

        fun rotationX(radians: Float): Mat4 = Mat4().setRotationX(radians)

        fun rotationY(radians: Float): Mat4 = Mat4().setRotationY(radians)

        fun rotationZ(radians: Float): Mat4 = Mat4().setRotationZ(radians)

        /** 透视投影：fovy 弧度、宽高比、近/远平面。 */
        fun perspective(fovy: Float, aspect: Float, near: Float, far: Float): Mat4 =
            Mat4().setPerspective(fovy, aspect, near, far)

        /** 正交投影：left/right/bottom/top 为近平面的左右上下，near/far 为深度。 */
        fun ortho(
            left: Float,
            right: Float,
            bottom: Float,
            top: Float,
            near: Float,
            far: Float,
        ): Mat4 = Mat4().setOrtho(left, right, bottom, top, near, far)

        /**
         * 视图矩阵：相机位于 eye，看向 center，up 为上方向。
         * 返回列主序 lookAt 矩阵（GL 约定）。
         */
        fun lookAt(
            eyeX: Float, eyeY: Float, eyeZ: Float,
            centerX: Float, centerY: Float, centerZ: Float,
            upX: Float, upY: Float, upZ: Float,
        ): Mat4 = Mat4().setLookAt(eyeX, eyeY, eyeZ, centerX, centerY, centerZ, upX, upY, upZ)

        private fun length(x: Float, y: Float, z: Float): Float {
            val len = kotlin.math.sqrt(x * x + y * y + z * z)
            return if (len == 0f) 1f else len
        }
    }
}
