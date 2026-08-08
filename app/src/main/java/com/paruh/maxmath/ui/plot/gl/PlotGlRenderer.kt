package com.paruh.maxmath.ui.plot.gl

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import com.paruh.maxmath.ui.plot.PlotRange
import com.paruh.maxmath.ui.theme.GlPalette
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

enum class GlPlotKind { SURFACE, CONTOUR }

/** 每帧可变的视图状态；由手势更新，GL 线程每帧读取。 */
data class GlViewState(
    val kind: GlPlotKind = GlPlotKind.SURFACE,
    val azimuthDeg: Float = 60f,
    val elevationDeg: Float = 30f,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
)

/**
 * OpenGL ES 2.0 渲染器：绘制 3D 曲面（逐顶点光照）与等高线热力图
 * （等值线覆盖）。渲染只在手势状态/网格变化时触发（RENDERMODE_WHEN_DIRTY）。
 */
internal class PlotGlRenderer : GLSurfaceView.Renderer {

    @Volatile
    var state: GlViewState = GlViewState()

    /**
     * 跟随主题的配色。与 [state] 同样是 UI 线程写、GL 线程每帧读：
     * FloatArray 的**内容**本身不是天然安全发布的，但 volatile 写
     * [GlPalette] 引用建立了 happens-before 边，而这些数组构造后绝不修改。
     */
    @Volatile
    var palette: GlPalette = GlPalette.Light

    /**
     * 截图期间的临时覆盖。导出的 PNG 恒为浅色，理由同
     * [com.paruh.maxmath.ui.plot.Plot2DPainter.renderToBitmap]：否则深色模式下
     * readPixels 会抓到深色帧缓冲，而 2D 那条路径仍然产出白底，同一个
     * 「保存 PNG」会给出两种观感完全不同的文件。
     */
    @Volatile
    var paletteOverride: GlPalette? = null

    private var program = 0
    private var axesProgram = 0
    private var mesh: GlMesh? = null
    private var range: PlotRange? = null
    private var width = 1
    private var height = 1

    private var positionBuf = 0
    private var normalBuf = 0
    private var colorBuf = 0
    private var indexBuf = 0
    private var contourBuf = 0
    private var contourSize = 0

    private var axisXBuf = 0
    private var axisYBuf = 0
    private var axisZBuf = 0
    private var frameBuf = 0

    private var captureCallback: ((Bitmap) -> Unit)? = null

    private val positionAttr = intArrayOf(0)
    private val normalAttr = intArrayOf(0)
    private val colorAttr = intArrayOf(0)
    private val mvpUniform = intArrayOf(0)
    private val normalUniform = intArrayOf(0)
    private val lightUniform = intArrayOf(0)
    private val shadedUniform = intArrayOf(0)
    private val colorUniform = intArrayOf(0)
    // axesProgram 的位置同样在链接后缓存：原先每帧都对它做一次
    // glGetUniformLocation/glGetAttribLocation，那是同步的驱动查询。
    private val axesMvpUniform = intArrayOf(0)
    private val axesPosAttr = intArrayOf(0)

    override fun onSurfaceCreated(
        unused: javax.microedition.khronos.opengles.GL10?,
        config: javax.microedition.khronos.egl.EGLConfig?,
    ) {
        // glClearColor 挪到 onDrawFrame：底色要跟随主题，而 onSurfaceCreated
        // 只在上下文创建时跑一次。
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        program = compileProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        axesProgram = compileProgram(AXES_VERTEX_SHADER, AXES_FRAGMENT_SHADER)
        if (program != 0) {
            positionAttr[0] = GLES20.glGetAttribLocation(program, "aPos")
            normalAttr[0] = GLES20.glGetAttribLocation(program, "aNormal")
            colorAttr[0] = GLES20.glGetAttribLocation(program, "aColor")
            mvpUniform[0] = GLES20.glGetUniformLocation(program, "uMvp")
            normalUniform[0] = GLES20.glGetUniformLocation(program, "uNormalMat")
            lightUniform[0] = GLES20.glGetUniformLocation(program, "uLightDir")
            shadedUniform[0] = GLES20.glGetUniformLocation(program, "uShaded")
        }
        if (axesProgram != 0) {
            colorUniform[0] = GLES20.glGetUniformLocation(axesProgram, "uColor")
            axesMvpUniform[0] = GLES20.glGetUniformLocation(axesProgram, "uMvp")
            axesPosAttr[0] = GLES20.glGetAttribLocation(axesProgram, "aPos")
        }
        axisXBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, AXIS_X)
        axisYBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, AXIS_Y)
        axisZBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, AXIS_Z)
        frameBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, CONTOUR_FRAME)
        uploadMesh(mesh, range)
    }

    override fun onSurfaceChanged(
        unused: javax.microedition.khronos.opengles.GL10?,
        w: Int,
        h: Int,
    ) {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(unused: javax.microedition.khronos.opengles.GL10?) {
        // 每帧读一次 volatile 并设一次状态，不分配。
        val p = paletteOverride ?: palette
        val bg = p.background
        GLES20.glClearColor(bg[0], bg[1], bg[2], bg[3])
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        drawMesh()
        drawOverlays(p)
        captureCallback?.let { cb ->
            captureCallback = null
            cb(readPixels())
        }
    }

    /** 必须在 GL 线程调用。 */
    fun uploadMesh(newMesh: GlMesh?, newRange: PlotRange?) {
        mesh = newMesh
        range = newRange
        deleteBuffers()
        if (newMesh == null || newRange == null) return
        positionBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, newMesh.positions)
        normalBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, newMesh.normals)
        colorBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, newMesh.colors)
        indexBuf = createElementBuffer(newMesh.indices)
        contourBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, newMesh.contourLines)
        contourSize = newMesh.contourLines.size / 3
    }

    /** 必须在 GL 线程调用。 */
    fun requestCapture(callback: (Bitmap) -> Unit) {
        captureCallback = callback
    }

    private fun drawMesh() {
        val current = mesh ?: return
        val currentRange = range ?: return
        if (program == 0 || positionBuf == 0 || current.indices.isEmpty()) return

        val kind = state.kind
        val rotY = Mat4.rotationY(Math.toRadians(state.azimuthDeg.toDouble()).toFloat())
        val rotX = Mat4.rotationX(Math.toRadians(state.elevationDeg.toDouble()).toFloat())
        val zoom = state.zoom
        val normalize = surfaceNormalize(currentRange, current.zMin, current.zMax)

        val model: Mat4
        val proj: Mat4
        val view: Mat4
        if (kind == GlPlotKind.SURFACE) {
            model = Mat4.identity()
                .translate(state.panX, state.panY, 0f)
                .multiply(rotY)
                .multiply(rotX)
                .scale(zoom)
                .multiply(normalize)
            view = Mat4.lookAt(0f, 0f, 4f / zoom, 0f, 0f, 0f, 0f, 1f, 0f)
            proj = Mat4.perspective(Math.toRadians(45.0).toFloat(), width.toFloat() / height, 0.1f, 100f)
        } else {
            model = contourLineModel(state, currentRange)
            view = Mat4.identity()
            proj = Mat4.ortho(
                -width.toFloat() / height,
                width.toFloat() / height,
                -1f,
                1f,
                -1f,
                1f,
            )
        }

        val mvp = Mat4.identity().set(proj).multiply(view).multiply(model)
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(mvpUniform[0], 1, false, mvp.m, 0)
        // 法线矩阵 = (R * S)^(-T) = R * S^(-1)：每列（即 S^(-1) 的第 j 个对角元）
        // 修正非均匀归一化缩放（2/ex、2/ey、2/ez），否则光照会偏斜。
        val normalMat = if (kind == GlPlotKind.SURFACE) {
            val ex = (currentRange.xMax - currentRange.xMin).toFloat().coerceAtLeast(1e-6f)
            val ey = (currentRange.yMax - currentRange.yMin).toFloat().coerceAtLeast(1e-6f)
            val ez = (current.zMax - current.zMin).coerceAtLeast(1e-6f)
            val rot = Mat4.identity().multiply(rotY).multiply(rotX)
            Mat4.normalMatrix(rot, ex / 2f, ey / 2f, ez / 2f)
        } else {
            IDENTITY_MAT3
        }
        GLES20.glUniformMatrix3fv(normalUniform[0], 1, false, normalMat, 0)
        GLES20.glUniform3fv(lightUniform[0], 1, LIGHT_DIR, 0)
        GLES20.glUniform1i(shadedUniform[0], if (kind == GlPlotKind.SURFACE) 1 else 0)

        GLES20.glEnableVertexAttribArray(positionAttr[0])
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, positionBuf)
        GLES20.glVertexAttribPointer(positionAttr[0], 3, GLES20.GL_FLOAT, false, 0, 0)
        if (kind == GlPlotKind.SURFACE) {
            GLES20.glEnableVertexAttribArray(normalAttr[0])
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, normalBuf)
            GLES20.glVertexAttribPointer(normalAttr[0], 3, GLES20.GL_FLOAT, false, 0, 0)
        }
        GLES20.glEnableVertexAttribArray(colorAttr[0])
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, colorBuf)
        GLES20.glVertexAttribPointer(colorAttr[0], 4, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, indexBuf)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, current.indices.size, GLES20.GL_UNSIGNED_SHORT, 0)

        GLES20.glDisableVertexAttribArray(positionAttr[0])
        GLES20.glDisableVertexAttribArray(normalAttr[0])
        GLES20.glDisableVertexAttribArray(colorAttr[0])
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun drawOverlays(palette: GlPalette) {
        if (axesProgram == 0) return
        val kind = state.kind
        val rotY = Mat4.rotationY(Math.toRadians(state.azimuthDeg.toDouble()).toFloat())
        val rotX = Mat4.rotationX(Math.toRadians(state.elevationDeg.toDouble()).toFloat())
        val zoom = state.zoom
        val view = if (kind == GlPlotKind.SURFACE) {
            Mat4.lookAt(0f, 0f, 4f / zoom, 0f, 0f, 0f, 0f, 1f, 0f)
        } else {
            Mat4.identity()
        }
        val proj = if (kind == GlPlotKind.SURFACE) {
            Mat4.perspective(Math.toRadians(45.0).toFloat(), width.toFloat() / height, 0.1f, 100f)
        } else {
            Mat4.ortho(
                -width.toFloat() / height,
                width.toFloat() / height,
                -1f,
                1f,
                -1f,
                1f,
            )
        }
        GLES20.glUseProgram(axesProgram)
        val mvpLoc = axesMvpUniform[0]
        val posLoc = axesPosAttr[0]
        GLES20.glEnableVertexAttribArray(posLoc)

        if (kind == GlPlotKind.SURFACE) {
            val model = Mat4.identity()
                .translate(state.panX, state.panY, 0f)
                .multiply(rotY)
                .multiply(rotX)
                .scale(zoom)
            GLES20.glUniformMatrix4fv(
                mvpLoc, 1, false,
                Mat4.identity().set(proj).multiply(view).multiply(model).m, 0,
            )
            drawLines(posLoc, colorUniform[0], axisXBuf, 2, palette.axisX)
            drawLines(posLoc, colorUniform[0], axisYBuf, 2, palette.axisY)
            drawLines(posLoc, colorUniform[0], axisZBuf, 2, palette.axisZ)
        } else {
            val currentRange = range ?: return
            // 热力图与等值线/边框都在 z=0：开启深度测试时后画的线会被
            // 同一深度的热力图遮挡，因此画线前临时关闭深度测试。
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            // 边框顶点已是归一化 [-1,1] 坐标，只应用 pan/zoom；
            // 等值线顶点是数据坐标，需要先归一化，两者不能共用一个模型。
            GLES20.glUniformMatrix4fv(
                mvpLoc, 1, false,
                Mat4.identity().set(proj).multiply(view).multiply(contourFrameModel(state)).m, 0,
            )
            drawLines(posLoc, colorUniform[0], frameBuf, 8, palette.frame)
            if (contourBuf != 0 && contourSize > 0) {
                GLES20.glUniformMatrix4fv(
                    mvpLoc, 1, false,
                    Mat4.identity().set(proj).multiply(view)
                        .multiply(contourLineModel(state, currentRange)).m, 0,
                )
                drawLines(posLoc, colorUniform[0], contourBuf, contourSize, palette.contour)
            }
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        }

        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun drawLines(posLoc: Int, colorLoc: Int, buffer: Int, count: Int, color: FloatArray) {
        if (buffer == 0 || count <= 0) return
        GLES20.glUniform4fv(colorLoc, 1, color, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
        GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, count)
    }

    private fun readPixels(): Bitmap {
        val bytes = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
        val src = IntArray(width * height)
        bytes.asIntBuffer().get(src)
        val dst = IntArray(width * height)
        for (row in 0 until height) {
            for (col in 0 until width) {
                val v = src[(height - 1 - row) * width + col]
                val r = v and 0xFF
                val g = (v shr 8) and 0xFF
                val b = (v shr 16) and 0xFF
                val a = (v shr 24) and 0xFF
                dst[row * width + col] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(dst, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun deleteBuffers() {
        val list = intArrayOf(positionBuf, normalBuf, colorBuf, indexBuf, contourBuf)
            .filter { it != 0 }
            .toIntArray()
        if (list.isNotEmpty()) {
            GLES20.glDeleteBuffers(list.size, list, 0)
        }
        positionBuf = 0
        normalBuf = 0
        colorBuf = 0
        indexBuf = 0
        contourBuf = 0
        contourSize = 0
    }

    private fun createBuffer(target: Int, data: FloatArray): Int {
        if (data.isEmpty()) return 0
        val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(data)
        buf.position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        GLES20.glBindBuffer(target, ids[0])
        GLES20.glBufferData(target, buf.capacity(), buf, GLES20.GL_STATIC_DRAW)
        return ids[0]
    }

    private fun createElementBuffer(data: IntArray): Int {
        if (data.isEmpty()) return 0
        require(data.all { it in 0..0xFFFF }) { "GL ES 2.0 索引必须能用 unsigned short 表示" }
        val shorts = ShortArray(data.size) { data[it].toShort() }
        val buf = ByteBuffer.allocateDirect(shorts.size * 2).order(ByteOrder.nativeOrder())
        buf.asShortBuffer().put(shorts)
        buf.position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, buf.capacity(), buf, GLES20.GL_STATIC_DRAW)
        return ids[0]
    }

    private fun compileProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc) ?: return 0
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc) ?: return 0
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e("MaximaEngine", "GL program link failed: ${GLES20.glGetProgramInfoLog(prog)}")
            GLES20.glDeleteProgram(prog)
            return 0
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, source: String): Int? {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e("MaximaEngine", "GL shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return null
        }
        return shader
    }

    companion object {

        /**
         * 光照方向是常量，不必每帧重新构造数组。
         * 线条颜色已挪进 [GlPalette]（同样是构造一次的常量数组）。
         */
        private val LIGHT_DIR = normalize(floatArrayOf(0.4f, 0.7f, 0.8f))
        private val IDENTITY_MAT3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        private fun normalize(v: FloatArray): FloatArray {
            val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            return if (len == 0f) {
                floatArrayOf(0f, 0f, 1f)
            } else {
                floatArrayOf(v[0] / len, v[1] / len, v[2] / len)
            }
        }

        /**
         * 曲面网格归一化：数据坐标 → [-1,1]^3，中心平移到原点。
         * 必须先平移再缩放（S*T），否则中心不会落在原点。
         */
        fun surfaceNormalize(range: PlotRange, zMin: Float, zMax: Float): Mat4 {
            val ex = (range.xMax - range.xMin).toFloat().coerceAtLeast(1e-6f)
            val ey = (range.yMax - range.yMin).toFloat().coerceAtLeast(1e-6f)
            val ez = (zMax - zMin).coerceAtLeast(1e-6f)
            return Mat4.identity()
                .scale(2f / ex, 2f / ey, 2f / ez)
                .translate(-range.centerX.toFloat(), -range.centerY.toFloat(), -(zMin + zMax) / 2f)
        }

        /**
         * 等高线边框模型：顶点已是归一化 [-1,1] 坐标，只应用 pan/zoom。
         */
        fun contourFrameModel(state: GlViewState): Mat4 =
            Mat4.identity()
                .translate(state.panX, state.panY, 0f)
                .scale(state.zoom)

        /**
         * 等高线等值线模型：顶点是数据坐标，需先归一化（与热力图 mesh 完全一致）。
         */
        fun contourLineModel(state: GlViewState, range: PlotRange): Mat4 {
            val ex = (range.xMax - range.xMin).toFloat().coerceAtLeast(1e-6f)
            val ey = (range.yMax - range.yMin).toFloat().coerceAtLeast(1e-6f)
            val normalizeXY = Mat4.identity()
                .scale(2f / ex, 2f / ey, 1f)
                .translate(-range.centerX.toFloat(), -range.centerY.toFloat(), 0f)
            return contourFrameModel(state).multiply(normalizeXY)
        }

        private const val VERTEX_SHADER = """
            attribute vec3 aPos;
            attribute vec3 aNormal;
            attribute vec4 aColor;
            uniform mat4 uMvp;
            uniform mat3 uNormalMat;
            varying vec3 vNormal;
            varying vec4 vColor;
            void main() {
                gl_Position = uMvp * vec4(aPos, 1.0);
                vNormal = normalize(uNormalMat * aNormal);
                vColor = aColor;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec3 vNormal;
            varying vec4 vColor;
            uniform vec3 uLightDir;
            uniform int uShaded;
            void main() {
                float diff = max(dot(normalize(vNormal), normalize(uLightDir)), 0.0);
                float light = uShaded == 1 ? 0.35 + 0.65 * diff : 1.0;
                gl_FragColor = vec4(vColor.rgb * light, vColor.a);
            }
        """

        private const val AXES_VERTEX_SHADER = """
            attribute vec3 aPos;
            uniform mat4 uMvp;
            void main() {
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        private const val AXES_FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
        """

        private val AXIS_X = floatArrayOf(-1.2f, 0f, 0f, 1.2f, 0f, 0f)
        private val AXIS_Y = floatArrayOf(0f, -1.2f, 0f, 0f, 1.2f, 0f)
        private val AXIS_Z = floatArrayOf(0f, 0f, -1.2f, 0f, 0f, 1.2f)
        private val CONTOUR_FRAME = floatArrayOf(
            -1f, -1f, 0f, 1f, -1f, 0f,
            1f, -1f, 0f, 1f, 1f, 0f,
            1f, 1f, 0f, -1f, 1f, 0f,
            -1f, 1f, 0f, -1f, -1f, 0f,
        )
    }
}
